// Director: GL -> D3D11 -> AMF DX11 converter -> hardware AVC.
// Only compressed Annex B access units are ever accessed on the host.
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
#include <jni.h>
#include "interop.h"
#include <core/Factory.h>
#include <components/VideoConverter.h>
#include <components/VideoEncoderVCE.h>
#include <algorithm>
#include <atomic>
#include <vector>

namespace {
using namespace amf;
using Bytes = std::vector<jbyte>;

struct Runtime {
    HMODULE dll = nullptr;
    ~Runtime() { if (dll) FreeLibrary(dll); }

    AMFFactory* load() {
        dll = LoadLibraryExW(AMF_DLL_NAME, nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        if (!dll) throw std::runtime_error("AMD AMF driver runtime amfrt64.dll unavailable");
        auto init = reinterpret_cast<AMFInit_Fn>(GetProcAddress(dll, AMF_INIT_FUNCTION_NAME));
        auto version = reinterpret_cast<AMFQueryVersion_Fn>(GetProcAddress(dll, AMF_QUERY_VERSION_FUNCTION_NAME));
        if (!init || !version) throw std::runtime_error("Incompatible AMD AMF runtime");
        amf_uint64 available = 0;
        check(version(&available), "AMFQueryVersion");
        AMFFactory* factory = nullptr;
        check(init(std::min<amf_uint64>(available, AMF_FULL_VERSION), &factory), "AMFInit");
        return factory;
    }
};

// Check the first access unit before publishing bytes to FFmpeg.
void checkHeaders(const jbyte* bytes, size_t count) {
    bool sps = false, pps = false;
    for (size_t i = 2; i + 1 < count; ++i) {
        if (bytes[i] != 1 || bytes[i-1] || bytes[i-2]) continue;
        const int type = bytes[i+1] & 31;
        if (type == 7) sps = true;
        if (type == 8) pps = true;
        if (type == 5 && sps && pps) return;
    }
    throw std::runtime_error("AMF did not produce Annex B SPS/PPS and IDR");
}

struct Session {
    Runtime runtime;
    Device device;
    AMFContextPtr context;
    AMFComponentPtr converter, encoder;
    std::unique_ptr<Target> target;
    HGLRC owner = wglGetCurrentContext();
    int width, height, fps;
    int64_t submitted = 0, received = 0;
    bool finished = false, firstLock = true;

    Session(int w, int h, int rate) : width(w), height(h), fps(rate) {}
    ~Session() {
        target.reset();
        if (encoder) encoder->Terminate();
        if (converter) converter->Terminate();
        encoder.Release();
        converter.Release();
        if (context) context->Terminate();
    }

    void open() {
        if (width < 2 || width > 4096 || height < 2 || height > 2160 || ((width | height) & 1) ||
            fps < 1 || fps > 1000)
            throw std::runtime_error("Invalid AMF output size or frame rate");
        device.open();
        AMFFactory* factory = runtime.load();
        check(factory->CreateContext(&context), "AMF CreateContext");
        check(context->InitDX11(device.device.Get()), "AMF InitDX11");
        check(factory->CreateComponent(context, AMFVideoConverter, &converter), "AMF DX11 converter");
        check(factory->CreateComponent(context, AMFVideoEncoderVCE_AVC, &encoder), "AMF AVC encoder");
        AMFCapsPtr caps;
        check(encoder->GetCaps(&caps), "AMF AVC GetCaps");
        if (!caps || caps->GetAccelerationType() != AMF_ACCEL_HARDWARE)
            throw std::runtime_error("AMF hardware AVC encoder unavailable");
#define SET(component, property, value) check(component->SetProperty(property, value), #property)
        SET(converter, AMF_VIDEO_CONVERTER_MEMORY_TYPE, AMF_MEMORY_DX11);
        SET(converter, AMF_VIDEO_CONVERTER_OUTPUT_FORMAT, AMF_SURFACE_NV12);
        SET(converter, AMF_VIDEO_CONVERTER_COLOR_PROFILE, AMF_VIDEO_CONVERTER_COLOR_PROFILE_709);
        check(converter->Init(AMF_SURFACE_RGBA, width, height), "AMF DX11 RGBA -> NV12");
        SET(encoder, AMF_VIDEO_ENCODER_USAGE, AMF_VIDEO_ENCODER_USAGE_LOW_LATENCY);
        SET(encoder, AMF_VIDEO_ENCODER_PROFILE, AMF_VIDEO_ENCODER_PROFILE_HIGH);
        SET(encoder, AMF_VIDEO_ENCODER_FRAMESIZE, AMFConstructSize(width, height));
        SET(encoder, AMF_VIDEO_ENCODER_FRAMERATE, AMFConstructRate(fps, 1));
        SET(encoder, AMF_VIDEO_ENCODER_RATE_CONTROL_METHOD, AMF_VIDEO_ENCODER_RATE_CONTROL_METHOD_CONSTANT_QP);
        SET(encoder, AMF_VIDEO_ENCODER_RATE_CONTROL_SKIP_FRAME_ENABLE, false);
        SET(encoder, AMF_VIDEO_ENCODER_QP_I, 15);
        SET(encoder, AMF_VIDEO_ENCODER_QP_P, 18);
        SET(encoder, AMF_VIDEO_ENCODER_B_PIC_PATTERN, 0);
        SET(encoder, AMF_VIDEO_ENCODER_IDR_PERIOD, fps * 2);
        SET(encoder, AMF_VIDEO_ENCODER_OUTPUT_COLOR_PROFILE, AMF_VIDEO_CONVERTER_COLOR_PROFILE_709);
        SET(encoder, AMF_VIDEO_ENCODER_OUTPUT_COLOR_PRIMARIES, AMF_COLOR_PRIMARIES_BT709);
        SET(encoder, AMF_VIDEO_ENCODER_OUTPUT_TRANSFER_CHARACTERISTIC, AMF_COLOR_TRANSFER_CHARACTERISTIC_BT709);
        check(encoder->Init(AMF_SURFACE_NV12, width, height), "AMF AVC Init");
        target = share(device, width, height);
    }

    GLuint begin() {
        if (finished) throw std::runtime_error("AMF encoder already drained");
        if (firstLock) {
            firstLock = false;
            return target->gl; // share() already acquired the first frame.
        }
        AMFContext::AMFDX11Locker lock(context);
        return target->begin(device);
    }

    AMFDataPtr convert() {
        // Borrow a separate AMF pool texture. The encoder can retain it while the
        // game starts rendering the next frame into the shared GL texture.
        AMFSurfacePtr rgba;
        check(context->AllocSurface(AMF_MEMORY_DX11, AMF_SURFACE_RGBA, width, height, &rgba),
              "AMF DX11 AllocSurface");
        {
            AMFContext::AMFDX11Locker lock(context);
            auto plane = rgba->GetPlaneAt(0);
            auto destination = plane ? static_cast<ID3D11Texture2D*>(plane->GetNative()) : nullptr;
            if (!destination) throw std::runtime_error("Missing AMF DX11 texture");
            D3D11_TEXTURE2D_DESC desc{};
            destination->GetDesc(&desc);
            if (desc.Width < UINT(width) || desc.Height < UINT(height) ||
                (desc.Format != DXGI_FORMAT_R8G8B8A8_UNORM && desc.Format != DXGI_FORMAT_R8G8B8A8_TYPELESS) ||
                desc.ArraySize != 1 || desc.SampleDesc.Count != 1)
                throw std::runtime_error("Incompatible AMF DX11 RGBA texture");
            target->copy(device, destination);
        }
        check(converter->SubmitInput(rgba), "AMF converter SubmitInput");
        const auto start = GetTickCount64();
        for (;;) {
            AMFDataPtr data;
            AMF_RESULT result = converter->QueryOutput(&data);
            if (result != AMF_REPEAT) check(result, "AMF converter QueryOutput");
            if (data) {
                if (data->GetMemoryType() != AMF_MEMORY_DX11)
                    throw std::runtime_error("AMF converter did not return a D3D11 surface");
                return data;
            }
            timeout(start, "AMF DX11 conversion");
        }
    }

    // Consume every available access unit. If draining, EOF is mandatory.
    void receive(Bytes& bytes, bool draining = false) {
        auto start = GetTickCount64();
        for (;;) {
            AMFDataPtr data;
            AMF_RESULT result = encoder->QueryOutput(&data);
            if (result == AMF_EOF && draining) return;
            if (result != AMF_REPEAT) check(result, "AMF encoder QueryOutput");
            if (!data) {
                if (!draining) return;
                timeout(start, "AMF encoder drain");
                continue;
            }
            AMFBufferPtr packet(data);
            if (!packet || !packet->GetNative() || !packet->GetSize())
                throw std::runtime_error("AMF returned an empty AVC packet");
            auto first = static_cast<const jbyte*>(packet->GetNative());
            if (!received) checkHeaders(first, packet->GetSize());
            bytes.insert(bytes.end(), first, first + packet->GetSize());
            ++received;
            start = GetTickCount64();
        }
    }

    Bytes submit(jint index) {
        if (finished || firstLock || index != submitted || !target->locked)
            throw std::runtime_error("Invalid AMF frame sequence");
        auto frame = convert();
        const amf_pts now = submitted * AMF_SECOND / fps;
        frame->SetPts(now);
        frame->SetDuration((submitted + 1) * AMF_SECOND / fps - now);
        if (index % (2 * fps) == 0) {
            SET(frame, AMF_VIDEO_ENCODER_FORCE_PICTURE_TYPE, AMF_VIDEO_ENCODER_PICTURE_TYPE_IDR);
            SET(frame, AMF_VIDEO_ENCODER_INSERT_SPS, true);
            SET(frame, AMF_VIDEO_ENCODER_INSERT_PPS, true);
        }
#undef SET
        Bytes bytes;
        const auto start = GetTickCount64();
        for (;;) {
            AMF_RESULT result = encoder->SubmitInput(frame);
            if (result == AMF_OK || result == AMF_NEED_MORE_INPUT) break;
            if (result != AMF_INPUT_FULL) check(result, "AMF encoder SubmitInput");
            receive(bytes);
            timeout(start, "AMF encoder input");
        }
        ++submitted;
        receive(bytes);
        return bytes;
    }

    Bytes finish() {
        if (finished || target->locked) throw std::runtime_error("Invalid AMF finish");
        finished = true;
        Bytes bytes;
        const auto start = GetTickCount64();
        // Each converter submission has already yielded exactly one DX11 frame.
        for (;;) {
            AMF_RESULT result = encoder->Drain();
            if (result == AMF_OK) break;
            if (result != AMF_INPUT_FULL) check(result, "AMF encoder Drain");
            receive(bytes);
            timeout(start, "AMF encoder Drain");
        }
        receive(bytes, true);
        if (received != submitted) throw std::runtime_error("AMF AVC frame count mismatch");
        return bytes;
    }
};

// Handles are local to the render thread. A stale/foreign handle cannot be
// dereferenced, and destroy() is idempotent even after an interrupted frame.
struct Entry {
    jlong id;
    std::unique_ptr<Session> session;
    Entry* next;
};
thread_local Entry* active = nullptr;
std::atomic<jlong> nextId{1};

Session& lookup(jlong id) {
    for (Entry* e = active; e; e = e->next) {
        if (e->id == id && e->session->owner == wglGetCurrentContext()) return *e->session;
    }
    throw std::runtime_error("Invalid AMF session or OpenGL context");
}

jbyteArray array(JNIEnv* env, const Bytes& data) {
    if (data.size() > INT_MAX) throw std::runtime_error("AMF packet exceeds Java array limit");
    jsize n = static_cast<jsize>(data.size());
    jbyteArray result = env->NewByteArray(n);
    if (result && n) env->SetByteArrayRegion(result, 0, n, data.data());
    return result;
}

template<typename F>
auto invoke(JNIEnv* env, F f) -> decltype(f()) {
    try {
        return f();
    } catch (const std::exception& ex) {
        if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"), ex.what());
    } catch (...) {
        if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"), "AMF failure");
    }
    return {};
}
}

extern "C" JNIEXPORT jlong JNICALL Java_director_capture_AmfBridge_open(JNIEnv* env, jclass, jint w, jint h, jint fps) {
    return invoke(env, [&] {
        auto session = std::make_unique<Session>(w, h, fps);
        session->open();
        active = new Entry{nextId++, std::move(session), active};
        return active->id;
    });
}

extern "C" JNIEXPORT jint JNICALL Java_director_capture_AmfBridge_begin(JNIEnv* env, jclass, jlong id) {
    return invoke(env, [&] { return static_cast<jint>(lookup(id).begin()); });
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_director_capture_AmfBridge_submit(JNIEnv* env, jclass, jlong id, jint index) {
    return invoke(env, [&] { return array(env, lookup(id).submit(index)); });
}

extern "C" JNIEXPORT jbyteArray JNICALL Java_director_capture_AmfBridge_finish(JNIEnv* env, jclass, jlong id) {
    return invoke(env, [&] { return array(env, lookup(id).finish()); });
}

extern "C" JNIEXPORT void JNICALL Java_director_capture_AmfBridge_destroy(JNIEnv*, jclass, jlong id) {
    for (Entry** p = &active; *p; p = &(*p)->next) {
        if ((*p)->id != id) continue;
        Entry* old = *p;
        *p = old->next;
        delete old;
        return;
    }
}
