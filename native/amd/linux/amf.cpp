// Director: OpenGL -> shared Vulkan RGBA -> AMF Vulkan NV12 -> hardware AVC.
#include <jni.h>
#include "vulkan.h"
#include <components/VideoConverter.h>
#include <components/VideoEncoderVCE.h>
#include <atomic>
#include <chrono>
#include <climits>
#include <memory>

namespace {
using namespace amf;
using Bytes = std::vector<jbyte>;
using Clock = std::chrono::steady_clock;

void retry(Clock::time_point start, const char* operation) {
    require(Clock::now() - start < std::chrono::seconds(15), operation);
    usleep(1000);
}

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
    Library runtime{AMF_DLL_NAMEA};
    Vulkan vk;
    GL gl;
    AMFContext1Ptr context;
    AMFComponentPtr converter, encoder;
    int width, height, fps;
    int64_t submitted = 0, received = 0;
    bool acquired = false, finished = false;

    Session(int w, int h, int rate) : width(w), height(h), fps(rate) {}
    ~Session() {
        if (encoder) encoder->Terminate();
        if (converter) converter->Terminate();
        encoder.Release();
        converter.Release();
        if (context) context->Terminate();
        // Order of member destruction: AMF context, GL imports, Vulkan, AMF runtime.
    }

    void open() {
        gl.identify();
        amf_uint64 version = 0;
        check(runtime.load<AMFQueryVersion_Fn>(AMF_QUERY_VERSION_FUNCTION_NAME)(&version), "AMFQueryVersion");
        AMFFactory* factory = nullptr;
        auto init = runtime.load<AMFInit_Fn>(AMF_INIT_FUNCTION_NAME);
        check(init(std::min<amf_uint64>(version, AMF_FULL_VERSION), &factory), "AMFInit");
        AMFContextPtr base;
        check(factory->CreateContext(&base), "AMF CreateContext");
        context = AMFContext1Ptr(base);
        require(context, "AMF runtime lacks Vulkan context");
        vk.init(gl, context, width, height);
        check(context->InitVulkan(&vk.native), "AMF InitVulkan");
        check(factory->CreateComponent(context, AMFVideoConverter, &converter), "AMF Vulkan converter");
        check(factory->CreateComponent(context, AMFVideoEncoderVCE_AVC, &encoder), "AMF AVC encoder");
        AMFCapsPtr caps;
        check(encoder->GetCaps(&caps), "AMF AVC GetCaps");
        require(caps && caps->GetAccelerationType() == AMF_ACCEL_HARDWARE, "AMF hardware AVC encoder unavailable");
#define SET(component, property, value) check(component->SetProperty(property, value), #property)
        SET(converter, AMF_VIDEO_CONVERTER_MEMORY_TYPE, AMF_MEMORY_VULKAN);
        SET(converter, AMF_VIDEO_CONVERTER_OUTPUT_FORMAT, AMF_SURFACE_NV12);
        SET(converter, AMF_VIDEO_CONVERTER_COLOR_PROFILE, AMF_VIDEO_CONVERTER_COLOR_PROFILE_709);
        check(converter->Init(AMF_SURFACE_RGBA, width, height), "AMF Vulkan RGBA -> NV12");
        SET(encoder, AMF_VIDEO_ENCODER_USAGE, AMF_VIDEO_ENCODER_USAGE_LOW_LATENCY);
        SET(encoder, AMF_VIDEO_ENCODER_MEMORY_TYPE, AMF_MEMORY_VULKAN);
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
    }

    unsigned begin() {
        require(!finished, "AMF encoder already drained");
        if (!acquired) {
            gl.wait();
            acquired = true;
        }
        return gl.texture;
    }

    AMFDataPtr convert() {
        AMFSurfacePtr rgba;
        check(context->AllocSurfaceEx(AMF_MEMORY_VULKAN, AMF_SURFACE_RGBA, width, height,
                                      AMF_SURFACE_USAGE_DEFAULT, AMF_MEMORY_CPU_LOCAL, &rgba),
              "AMF Vulkan AllocSurfaceEx");
        require(rgba && rgba->GetMemoryType() == AMF_MEMORY_VULKAN, "AMF requires a Vulkan RGBA surface");
        {
            AMFContext1::AMFVulkanLocker lock(context);
            auto plane = rgba->GetPlane(AMF_PLANE_PACKED);
            auto view = plane ? static_cast<AMFVulkanView*>(plane->GetNative()) : nullptr;
            auto dst = view ? view->pSurface : nullptr;
            require(dst && dst->hImage && dst->eFormat == VK_FORMAT_R8G8B8A8_UNORM &&
                    dst->iWidth >= width && dst->iHeight >= height, "Invalid AMF Vulkan RGBA texture");
            gl.signal();
            acquired = false;
            vk.transfer(dst);
        }
        check(converter->SubmitInput(rgba), "AMF converter SubmitInput");
        const auto start = Clock::now();
        for (;;) {
            AMFDataPtr data;
            AMF_RESULT result = converter->QueryOutput(&data);
            if (result != AMF_REPEAT) check(result, "AMF converter QueryOutput");
            if (data) {
                AMFSurfacePtr nv12(data);
                require(nv12 && nv12->GetMemoryType() == AMF_MEMORY_VULKAN && nv12->GetFormat() == AMF_SURFACE_NV12,
                        "AMF converter did not return Vulkan NV12");
                return data;
            }
            retry(start, "AMF Vulkan conversion timeout");
        }
    }

    void receive(Bytes& bytes, bool draining = false) {
        auto start = Clock::now();
        for (;;) {
            AMFDataPtr data;
            AMF_RESULT result = encoder->QueryOutput(&data);
            if (result == AMF_EOF && draining) return;
            if (result != AMF_REPEAT) check(result, "AMF encoder QueryOutput");
            if (!data) {
                if (!draining) return;
                retry(start, "AMF encoder output timeout");
                continue;
            }
            AMFBufferPtr packet(data);
            require(packet && packet->GetNative() && packet->GetSize(), "AMF returned an empty AVC packet");
            auto first = static_cast<const jbyte*>(packet->GetNative());
            if (!received) checkHeaders(first, packet->GetSize());
            require(packet->GetSize() <= INT_MAX - bytes.size(), "AMF packet exceeds Java array limit");
            bytes.insert(bytes.end(), first, first + packet->GetSize());
            ++received;
            start = Clock::now();
        }
    }

    Bytes encode(AMFData* frame) {
        Bytes bytes;
        const auto start = Clock::now();
        for (;;) {
            AMF_RESULT result = frame ? encoder->SubmitInput(frame) : encoder->Drain();
            if (result == AMF_OK || (frame && result == AMF_NEED_MORE_INPUT)) break;
            if (result != AMF_INPUT_FULL) check(result, frame ? "AMF encoder SubmitInput" : "AMF encoder Drain");
            receive(bytes);
            retry(start, "AMF encoder input timeout");
        }
        if (frame) ++submitted;
        receive(bytes, !frame);
        return bytes;
    }

    Bytes submit(jint index) {
        require(!finished && acquired && index == submitted, "Invalid AMF frame sequence");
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
        return encode(frame);
    }

    Bytes finish() {
        require(!finished, "AMF encoder already drained");
        finished = true;
        // Every converter submission already yielded exactly one NV12 surface.
        auto bytes = encode(nullptr);
        require(received == submitted, "AMF AVC frame count mismatch");
        return bytes;
    }
};

// Handles belong to the render thread. A stale ID is never a native address.
struct Entry {
    jlong id;
    std::unique_ptr<Session> session;
    Entry* next;
};
thread_local Entry* active = nullptr;
std::atomic<jlong> nextId{1};

Session& lookup(jlong id) {
    for (Entry* e = active; e; e = e->next)
        if (e->id == id) return *e->session;
    throw std::runtime_error("Invalid AMF session or render thread");
}

jbyteArray array(JNIEnv* env, const Bytes& data) {
    jsize n = static_cast<jsize>(data.size());
    jbyteArray result = env->NewByteArray(n);
    if (result && n) env->SetByteArrayRegion(result, 0, n, data.data());
    return result;
}

template<class F>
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
        require(w >= 2 && h >= 2 && w <= 4096 && h <= 2160 && !((w | h) & 1) && fps >= 1 && fps <= 1000,
                "Invalid AMF output size or frame rate");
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
