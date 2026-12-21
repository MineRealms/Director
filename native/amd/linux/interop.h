// OpenGL/Vulkan interop on the render thread. No GL/Vulkan link dependency.
#pragma once
#include <dlfcn.h>
#include <unistd.h>
#include <cstring>
#include <cstdint>
#include <stdexcept>
#include <string>
#include <vector>
#include <core/VulkanAMF.h>
#include <core/Factory.h>

namespace {
void require(bool ok, const char* what) {
    if (!ok) throw std::runtime_error(what);
}
void check(int result, const char* what) {
    if (result) throw std::runtime_error(std::string(what) + " (" + std::to_string(result) + ")");
}

struct Library {
    void* handle;
    explicit Library(const char* name) : handle(dlopen(name, RTLD_NOW | RTLD_LOCAL)) {
        require(handle, name);
    }
    ~Library() { dlclose(handle); }
    template<class T> T load(const char* name) {
        auto fn = dlsym(handle, name);
        require(fn, name);
        return reinterpret_cast<T>(fn);
    }
};

struct Fd {
    int value = -1;
    ~Fd() { if (value >= 0) close(value); }
};

struct GL {
    Library lib{"libGL.so.1"};
    using Proc = void(*)();
    using Lookup = Proc(*)(const unsigned char*);
    Lookup lookup = lib.load<Lookup>("glXGetProcAddressARB");
    template<class T> T load(const char* name) {
        auto fn = lookup(reinterpret_cast<const unsigned char*>(name));
        require(fn, name);
        return reinterpret_cast<T>(fn);
    }

    using U = unsigned;
    static constexpr U texture2D = 0x0DE1, opaqueFd = 0x9586, general = 0x958D;
    U texture{}, memory{}, ready{}, rendered{};
    unsigned char deviceUUID[VK_UUID_SIZE]{}, driverUUID[VK_UUID_SIZE]{};
#define GL_FN(ret, name, ...) ret (*name)(__VA_ARGS__) = load<decltype(name)>("gl" #name)
    GL_FN(U, GetError);
    GL_FN(void, GetIntegerv, U, int*);
    GL_FN(const unsigned char*, GetStringi, U, U);
    GL_FN(void, GetUnsignedBytevEXT, U, unsigned char*);
    GL_FN(void, GetUnsignedBytei_vEXT, U, U, unsigned char*);
    GL_FN(void, CreateMemoryObjectsEXT, int, U*);
    GL_FN(void, DeleteMemoryObjectsEXT, int, const U*);
    GL_FN(void, MemoryObjectParameterivEXT, U, U, const int*);
    GL_FN(void, ImportMemoryFdEXT, U, uint64_t, U, int);
    GL_FN(void, GenTextures, int, U*);
    GL_FN(void, DeleteTextures, int, const U*);
    GL_FN(void, BindTexture, U, U);
    GL_FN(void, TexParameteri, U, U, int);
    GL_FN(void, TexStorageMem2DEXT, U, int, U, int, int, U, uint64_t);
    GL_FN(void, GenSemaphoresEXT, int, U*);
    GL_FN(void, DeleteSemaphoresEXT, int, const U*);
    GL_FN(void, ImportSemaphoreFdEXT, U, U, int);
    GL_FN(void, WaitSemaphoreEXT, U, U, const U*, U, const U*, const U*);
    GL_FN(void, SignalSemaphoreEXT, U, U, const U*, U, const U*, const U*);
    GL_FN(void, Flush);
    GL_FN(void, Finish);
#undef GL_FN

    void identify() {
        int count = 0;
        GetIntegerv(0x821D, &count); // GL_NUM_EXTENSIONS
        for (auto needed : {"GL_EXT_memory_object", "GL_EXT_memory_object_fd",
                            "GL_EXT_semaphore", "GL_EXT_semaphore_fd"}) {
            bool found = false;
            for (int i = 0; i < count; ++i) {
                auto ext = reinterpret_cast<const char*>(GetStringi(0x1F03, i));
                if (ext && !strcmp(ext, needed)) { found = true; break; }
            }
            require(found, needed);
        }
        GetIntegerv(0x9596, &count); // GL_NUM_DEVICE_UUIDS_EXT
        require(count == 1, "AMF requires one OpenGL device");
        GetUnsignedBytei_vEXT(0x9597, 0, deviceUUID);
        GetUnsignedBytevEXT(0x9598, driverUUID);
        check(GetError(), "OpenGL device UUID");
    }
    void importTexture(Fd& fd, uint64_t size, int width, int height) {
        int saved = 0, dedicated = 1;
        GetIntegerv(0x8069, &saved); // GL_TEXTURE_BINDING_2D of the active unit
        CreateMemoryObjectsEXT(1, &memory);
        MemoryObjectParameterivEXT(memory, 0x9581, &dedicated);
        check(GetError(), "GL dedicated memory");
        ImportMemoryFdEXT(memory, size, opaqueFd, fd.value);
        check(GetError(), "glImportMemoryFdEXT");
        fd.value = -1; // GL owns a successfully imported fd.
        GenTextures(1, &texture);
        check(GetError(), "glGenTextures");
        require(texture, "GL shared texture");
        BindTexture(texture2D, texture);
        auto err = GetError();
        if (!err) {
            TexParameteri(texture2D, 0x9580, 0x9584); // GL_OPTIMAL_TILING_EXT
            TexParameteri(texture2D, 0x2801, 0x2601); // GL_LINEAR, no mipmaps
            TexStorageMem2DEXT(texture2D, 1, 0x8058, width, height, memory, 0); // RGBA8
        }
        BindTexture(texture2D, saved);
        check(err, "glBindTexture");
        check(GetError(), "glTexStorageMem2DEXT (RGBA8 optimal)");
    }
    void importSemaphore(Fd& fd, U& semaphore) {
        GenSemaphoresEXT(1, &semaphore);
        check(GetError(), "glGenSemaphoresEXT");
        ImportSemaphoreFdEXT(semaphore, opaqueFd, fd.value);
        check(GetError(), "glImportSemaphoreFdEXT");
        fd.value = -1;
    }
    void wait() {
        WaitSemaphoreEXT(ready, 0, nullptr, 1, &texture, &general);
        check(GetError(), "glWaitSemaphoreEXT");
    }
    void signal() {
        SignalSemaphoreEXT(rendered, 0, nullptr, 1, &texture, &general);
        Flush();
        check(GetError(), "glSignalSemaphoreEXT");
    }
    ~GL() {
        if (texture) {
            Finish(); // Also covers cancellation between wait() and signal().
            DeleteTextures(1, &texture);
        }
        if (memory) DeleteMemoryObjectsEXT(1, &memory);
        if (ready) DeleteSemaphoresEXT(1, &ready);
        if (rendered) DeleteSemaphoresEXT(1, &rendered);
    }
};
}
