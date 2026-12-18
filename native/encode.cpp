// CUDA graphics interop + NVENC. Only the compressed Annex B packets leave the GPU.
// CUDA driver symbols are resolved at runtime so no CUDA toolkit is required.
#include <jni.h>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <memory>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#else
#include <dlfcn.h>
#endif
#include "include/encoder_api.h"

namespace {
void check(int rc,const char *api){
    if(rc) throw std::runtime_error(std::string(api)+" ("+std::to_string(rc)+")");
}
struct Library {
#ifdef _WIN32
    HMODULE h;
    Library(const char *win,const char *):h(LoadLibraryExA(win,nullptr,LOAD_LIBRARY_SEARCH_SYSTEM32)){
        if(!h) throw std::runtime_error(win);
    }
    ~Library(){FreeLibrary(h);}
    auto symbol(const char *name){return GetProcAddress(h,name);}
#else
    void *h;
    Library(const char *,const char *so):h(dlopen(so,RTLD_NOW|RTLD_LOCAL)){
        if(!h) throw std::runtime_error(so);
    }
    ~Library(){dlclose(h);}
    auto symbol(const char *name){return dlsym(h,name);}
#endif
    template<class T> T load(const char *name){
        auto fn=symbol(name);
        if(!fn) throw std::runtime_error(name);
        return reinterpret_cast<T>(fn);
    }
};
struct Driver {
    Library cu{"nvcuda.dll","libcuda.so.1"}, nv{"nvEncodeAPI64.dll","libnvidia-encode.so.1"};
#define API(name,...) int (*name)(__VA_ARGS__)=cu.load<decltype(name)>(#name)
    API(cuInit,unsigned);
    API(cuGLGetDevices,unsigned*,int*,unsigned,int);
    API(cuDevicePrimaryCtxRetain,void**,int);
    API(cuDevicePrimaryCtxRelease_v2,int);
    API(cuCtxPushCurrent_v2,void*);
    API(cuCtxPopCurrent_v2,void**);
    API(cuGraphicsGLRegisterBuffer,void**,unsigned,unsigned);
    API(cuGraphicsUnregisterResource,void*);
    API(cuGraphicsMapResources,unsigned,void**,void*);
    API(cuGraphicsUnmapResources,unsigned,void**,void*);
    API(cuGraphicsResourceGetMappedPointer_v2,uint64_t*,size_t*,void*);
#undef API
};
struct Bind {
    Driver &d;
    Bind(Driver& d,void* ctx):d(d){check(d.cuCtxPushCurrent_v2(ctx),"cuCtxPushCurrent");}
    ~Bind(){void *prev=nullptr;d.cuCtxPopCurrent_v2(&prev);}
};
struct Encoder:Driver {
    NV_ENCODE_API_FUNCTION_LIST f{};
    void *context=nullptr,*enc=nullptr,*bits=nullptr,*buffers[3]{};
    int dev=-1;
    unsigned w,h,stride;
    NV_ENC_BUFFER_FORMAT format;
    void init(jint *ids,unsigned width,unsigned height,unsigned pitch,unsigned fps,bool pq){
        w=width;h=height;stride=pitch;
        format=pq?NV_ENC_BUFFER_FORMAT_YUV420_10BIT:NV_ENC_BUFFER_FORMAT_NV12;
        check(cuInit(0),"cuInit");
        unsigned count=0;
        check(cuGLGetDevices(&count,&dev,1,1),"cuGLGetDevices (Minecraft must run on NVIDIA)");
        if(count!=1) throw std::runtime_error("Expected one OpenGL CUDA device");
        check(cuDevicePrimaryCtxRetain(&context,dev),"cuDevicePrimaryCtxRetain");
        Bind bind(*this,context);
        for(int i=0;i<3;i++) check(cuGraphicsGLRegisterBuffer(&buffers[i],ids[i],1),"cuGraphicsGLRegisterBuffer");
        f.version=NV_ENCODE_API_FUNCTION_LIST_VER;
        check(nv.load<decltype(&NvEncodeAPICreateInstance)>("NvEncodeAPICreateInstance")(&f),"NVENC API 13");
        NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS open{};
        open.version=NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS_VER;
        open.apiVersion=NVENCAPI_VERSION;open.deviceType=NV_ENC_DEVICE_TYPE_CUDA;open.device=context;
        check(f.nvEncOpenEncodeSessionEx(&open,&enc),"nvEncOpenEncodeSessionEx");
        NV_ENC_INITIALIZE_PARAMS p{};
        p.version=NV_ENC_INITIALIZE_PARAMS_VER;
        p.encodeGUID=pq?NV_ENC_CODEC_HEVC_GUID:NV_ENC_CODEC_H264_GUID;
        p.presetGUID=NV_ENC_PRESET_P5_GUID;
        p.tuningInfo=NV_ENC_TUNING_INFO_LOW_LATENCY;
        p.encodeWidth=p.darWidth=w;p.encodeHeight=p.darHeight=h;
        p.frameRateNum=fps;p.frameRateDen=1;p.enablePTD=1;
        NV_ENC_PRESET_CONFIG preset{};
        preset.version=NV_ENC_PRESET_CONFIG_VER;
        auto &c=preset.presetCfg;
        c.version=NV_ENC_CONFIG_VER;
        check(f.nvEncGetEncodePresetConfigEx(enc,p.encodeGUID,p.presetGUID,p.tuningInfo,&preset),"NVENC preset");
        p.encodeConfig=&c;c.gopLength=fps*2;c.frameIntervalP=1;
        c.profileGUID=pq?NV_ENC_HEVC_PROFILE_MAIN10_GUID:NV_ENC_H264_PROFILE_HIGH_GUID;
        c.rcParams.enableLookahead=0;c.rcParams.lookaheadDepth=0;
        c.rcParams.rateControlMode=NV_ENC_PARAMS_RC_CONSTQP;
        c.rcParams.constQP.qpIntra=15;c.rcParams.constQP.qpInterP=18;c.rcParams.constQP.qpInterB=20;
        auto &hevc=c.encodeCodecConfig.hevcConfig;
        auto &avc=c.encodeCodecConfig.h264Config;
        if(pq){
            hevc.inputBitDepth=hevc.outputBitDepth=NV_ENC_BIT_DEPTH_10;
            hevc.idrPeriod=c.gopLength;hevc.repeatSPSPPS=1;
        }else{
            avc.idrPeriod=c.gopLength;avc.repeatSPSPPS=1;
        }
        auto &v=pq?hevc.hevcVUIParameters:avc.h264VUIParameters;
        v.videoSignalTypePresentFlag=1;v.videoFullRangeFlag=0;v.colourDescriptionPresentFlag=1;v.videoFormat=NV_ENC_VUI_VIDEO_FORMAT_UNSPECIFIED;
        v.colourPrimaries=pq?NV_ENC_VUI_COLOR_PRIMARIES_BT2020:NV_ENC_VUI_COLOR_PRIMARIES_BT709;
        v.transferCharacteristics=pq?NV_ENC_VUI_TRANSFER_CHARACTERISTIC_SMPTE2084:NV_ENC_VUI_TRANSFER_CHARACTERISTIC_BT709;
        v.colourMatrix=pq?NV_ENC_VUI_MATRIX_COEFFS_BT2020_NCL:NV_ENC_VUI_MATRIX_COEFFS_BT709;
        check(f.nvEncInitializeEncoder(enc,&p),"nvEncInitializeEncoder");
        NV_ENC_CREATE_BITSTREAM_BUFFER b{};b.version=NV_ENC_CREATE_BITSTREAM_BUFFER_VER;
        check(f.nvEncCreateBitstreamBuffer(enc,&b),"nvEncCreateBitstreamBuffer");bits=b.bitstreamBuffer;
        // Probe the actual mapped pointer before any movie is published.
        Input test(*this,0);
    }
    struct Input {
        Encoder &e;void *resource=nullptr;
        NV_ENC_REGISTER_RESOURCE reg{};
        NV_ENC_MAP_INPUT_RESOURCE map{};
        Input(Encoder &e,int slot):e(e){
            void *id=e.buffers[slot];
            check(e.cuGraphicsMapResources(1,&id,nullptr),"cuGraphicsMapResources");
            resource=id;
            try {
                uint64_t ptr=0;size_t size=0;
                check(e.cuGraphicsResourceGetMappedPointer_v2(&ptr,&size,id),"CUDA GL pointer");
                if(size<size_t(e.stride)*e.h*3/2)throw std::runtime_error("Short OpenGL buffer");
                // Mapped addresses may change each frame. Never retain registrations across unmap.
                reg.version=NV_ENC_REGISTER_RESOURCE_VER;
                reg.resourceType=NV_ENC_INPUT_RESOURCE_TYPE_CUDADEVICEPTR;
                reg.resourceToRegister=reinterpret_cast<void*>(ptr);
                reg.pitch=e.stride;reg.width=e.w;reg.height=e.h;reg.bufferFormat=e.format;
                check(e.f.nvEncRegisterResource(e.enc,&reg),"NVENC register GL pointer");
                map.version=NV_ENC_MAP_INPUT_RESOURCE_VER;map.registeredResource=reg.registeredResource;
                check(e.f.nvEncMapInputResource(e.enc,&map),"nvEncMapInputResource");
            } catch(...) {release();throw;}
        }
        void release(){
            if(map.mappedResource)e.f.nvEncUnmapInputResource(e.enc,map.mappedResource);
            if(reg.registeredResource)e.f.nvEncUnregisterResource(e.enc,reg.registeredResource);
            if(resource)e.cuGraphicsUnmapResources(1,&resource,nullptr);
        }
        ~Input(){release();}
    };
    jbyteArray frame(JNIEnv *env,int slot,int index){
        if(slot<0||slot>=3)throw std::runtime_error("Bad ring index");
        Bind bind(*this,context);Input in(*this,slot);
        NV_ENC_PIC_PARAMS pic{};
        pic.version=NV_ENC_PIC_PARAMS_VER;
        pic.inputBuffer=in.map.mappedResource;pic.bufferFmt=format;pic.pictureStruct=NV_ENC_PIC_STRUCT_FRAME;
        pic.inputWidth=w;pic.inputHeight=h;pic.inputPitch=stride;pic.outputBitstream=bits;
        pic.inputTimeStamp=index;pic.inputDuration=1;pic.frameIdx=index;
        check(f.nvEncEncodePicture(enc,&pic),"nvEncEncodePicture");
        NV_ENC_LOCK_BITSTREAM lock{};lock.version=NV_ENC_LOCK_BITSTREAM_VER;lock.outputBitstream=bits;
        check(f.nvEncLockBitstream(enc,&lock),"nvEncLockBitstream");
        auto packet=env->NewByteArray(lock.bitstreamSizeInBytes);
        if(packet)env->SetByteArrayRegion(packet,0,lock.bitstreamSizeInBytes,(jbyte*)lock.bitstreamBufferPtr);
        check(f.nvEncUnlockBitstream(enc,bits),"nvEncUnlockBitstream");
        return packet;
    }
    ~Encoder(){
        if(!context)return;
        bool pushed=cuCtxPushCurrent_v2(context)==0;
        if(bits){
            NV_ENC_PIC_PARAMS eos{};eos.version=NV_ENC_PIC_PARAMS_VER;eos.encodePicFlags=NV_ENC_PIC_FLAG_EOS;
            f.nvEncEncodePicture(enc,&eos);
            f.nvEncDestroyBitstreamBuffer(enc,bits);
        }
        if(enc)f.nvEncDestroyEncoder(enc);
        for(auto b:buffers)if(b)cuGraphicsUnregisterResource(b);
        if(pushed){void *prev;cuCtxPopCurrent_v2(&prev);}
        cuDevicePrimaryCtxRelease_v2(dev);
    }
};
void fail(JNIEnv *env,const std::exception &e){
    if(!env->ExceptionCheck())env->ThrowNew(env->FindClass("java/io/IOException"),e.what());
}
}
extern "C" {
JNIEXPORT jlong JNICALL Java_director_capture_NativeEncoder_open(JNIEnv *env,jclass,jintArray ids,jint w,jint h,jint pitch,jint fps,jboolean pq){
    try{
        jint gl[3];env->GetIntArrayRegion(ids,0,3,gl);
        if(env->ExceptionCheck())return 0;
        auto e=std::make_unique<Encoder>();
        e->init(gl,w,h,pitch,fps,pq);return reinterpret_cast<jlong>(e.release());
    }catch(const std::exception &e){fail(env,e);return 0;}
}
JNIEXPORT jbyteArray JNICALL Java_director_capture_NativeEncoder_encode(JNIEnv *env,jclass,jlong handle,jint slot,jint index){
    try{return reinterpret_cast<Encoder*>(handle)->frame(env,slot,index);}
    catch(const std::exception &e){fail(env,e);return nullptr;}
}
JNIEXPORT void JNICALL Java_director_capture_NativeEncoder_destroy(JNIEnv*,jclass,jlong handle){
    delete reinterpret_cast<Encoder*>(handle);
}
}
