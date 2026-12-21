// GPU ownership of one GL render target shared with D3D11.
// No GL headers beyond the Windows SDK are required.
#pragma once
#include <d3d11.h>
#include <dxgi1_2.h>
#include <gl/GL.h>
#include <wrl/client.h>
#include <cstdint>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>

namespace {
using Microsoft::WRL::ComPtr;

void check(long code, const char* operation) {
    if (code != 0)
        throw std::runtime_error(std::string(operation) + " (" + std::to_string(code) + ")");
}

void timeout(ULONGLONG start, const char* operation) {
    if (GetTickCount64() - start > 10000)
        throw std::runtime_error(std::string(operation) + " timed out");
    Sleep(1);
}

template<typename Fn>
Fn proc(const char* name) {
    PROC p = wglGetProcAddress(name);
    if (reinterpret_cast<uintptr_t>(p) <= 3 || reinterpret_cast<intptr_t>(p) == -1)
        throw std::runtime_error(std::string("Missing OpenGL function: ") + name);
    return reinterpret_cast<Fn>(p);
}

bool extension(const char* name) {
    const auto getString = proc<const GLubyte* (APIENTRY*)(GLenum, GLuint)>("glGetStringi");
    GLint count = 0;
    glGetIntegerv(0x821D /* GL_NUM_EXTENSIONS */, &count);
    for (GLint i = 0; i < count; ++i) {
        auto str = reinterpret_cast<const char*>(getString(GL_EXTENSIONS, i));
        if (str && !std::strcmp(str, name)) return true;
    }
    return false;
}

bool wglInterop() {
    try {
        const auto getString = proc<const char* (WINAPI*)(HDC)>("wglGetExtensionsStringARB");
        const char* str = getString(wglGetCurrentDC());
        return str && std::strstr(str, "WGL_NV_DX_interop2");
    } catch (const std::runtime_error&) {
        return false;
    }
}

struct Device {
    ComPtr<ID3D11Device> device;
    ComPtr<ID3D11DeviceContext> dx;
    bool external = false;
    bool keyed = false;
    bool wgl = false;

    void open() {
        if (!wglGetCurrentContext()) throw std::runtime_error("AMF requires a current Windows OpenGL context");
        external = extension("GL_EXT_memory_object") && extension("GL_EXT_memory_object_win32");
        keyed = external && extension("GL_EXT_win32_keyed_mutex");
        wgl = wglInterop();
        if (!external && !wgl)
            throw std::runtime_error("AMF requires GL_EXT_memory_object_win32 or WGL_NV_DX_interop2");

        LUID luid{};
        if (external) {
            auto getBytes = proc<void (APIENTRY*)(GLenum, GLubyte*)>("glGetUnsignedBytevEXT");
            getBytes(0x9599 /* GL_DEVICE_LUID_EXT */, reinterpret_cast<GLubyte*>(&luid));
            check(glGetError(), "GL_DEVICE_LUID_EXT");
        }
        ComPtr<IDXGIFactory1> factory;
        check(CreateDXGIFactory1(IID_PPV_ARGS(&factory)), "CreateDXGIFactory1");
        for (UINT i = 0; ; ++i) {
            ComPtr<IDXGIAdapter1> adapter;
            HRESULT hr = factory->EnumAdapters1(i, &adapter);
            if (hr == DXGI_ERROR_NOT_FOUND) break;
            check(hr, "EnumAdapters1");
            DXGI_ADAPTER_DESC1 desc{};
            check(adapter->GetDesc1(&desc), "GetDesc1");
            if (desc.VendorId != 0x1002 || (desc.Flags & DXGI_ADAPTER_FLAG_SOFTWARE)) continue;
            if (external && std::memcmp(&desc.AdapterLuid, &luid, sizeof(luid))) continue;
            D3D_FEATURE_LEVEL feature = D3D_FEATURE_LEVEL_11_0;
            check(D3D11CreateDevice(adapter.Get(), D3D_DRIVER_TYPE_UNKNOWN, nullptr,
                D3D11_CREATE_DEVICE_BGRA_SUPPORT | D3D11_CREATE_DEVICE_VIDEO_SUPPORT,
                &feature, 1, D3D11_SDK_VERSION, &device, nullptr, &dx), "D3D11CreateDevice (AMD)");
            return;
        }
        throw std::runtime_error("AMF needs the Minecraft OpenGL context on an AMD Radeon D3D11 adapter");
    }
};

enum class Sharing { NT, KMT, WGL };

struct Target {
    Sharing sharing;
    ComPtr<ID3D11Texture2D> texture;
    ComPtr<IDXGIKeyedMutex> mutex;
    ComPtr<ID3D11Query> copied;
    bool pending = false;
    bool locked = false;
    GLuint gl = 0, memory = 0;
    HANDLE interop = nullptr, object = nullptr;
    BOOL (WINAPI* closeDevice)(HANDLE) = nullptr;
    BOOL (WINAPI* unregister)(HANDLE, HANDLE) = nullptr;
    BOOL (WINAPI* lock)(HANDLE, GLint, HANDLE*) = nullptr;
    BOOL (WINAPI* unlock)(HANDLE, GLint, HANDLE*) = nullptr;
    void (APIENTRY* deleteMemory)(GLsizei, const GLuint*) = nullptr;
    GLboolean (APIENTRY* acquire)(GLuint, uint64_t, GLuint) = nullptr;
    GLboolean (APIENTRY* release)(GLuint, uint64_t) = nullptr;

    explicit Target(Sharing mode) : sharing(mode) {}
    ~Target() {
        if (locked && object) unlock(interop, 1, &object);
        if (locked && mutex) {
            release(memory, 0);
            glFlush();
        }
        if (object) unregister(interop, object);
        if (interop) closeDevice(interop);
        if (gl) glDeleteTextures(1, &gl);
        if (memory) deleteMemory(1, &memory);
    }

    void open(Device& d, UINT w, UINT h) {
        D3D11_TEXTURE2D_DESC desc{};
        desc.Width = w;
        desc.Height = h;
        desc.MipLevels = desc.ArraySize = desc.SampleDesc.Count = 1;
        desc.Format = DXGI_FORMAT_R8G8B8A8_UNORM;
        desc.BindFlags = D3D11_BIND_RENDER_TARGET | D3D11_BIND_SHADER_RESOURCE;
        if (sharing == Sharing::NT)
            desc.MiscFlags = D3D11_RESOURCE_MISC_SHARED_NTHANDLE | D3D11_RESOURCE_MISC_SHARED_KEYEDMUTEX;
        if (sharing == Sharing::KMT)
            desc.MiscFlags = D3D11_RESOURCE_MISC_SHARED;
        check(d.device->CreateTexture2D(&desc, nullptr, &texture), "CreateTexture2D (AMF interop)");
        glGenTextures(1, &gl);
        check(glGetError(), "glGenTextures");
        if (sharing == Sharing::WGL) {
            auto openDevice = proc<HANDLE (WINAPI*)(void*)>("wglDXOpenDeviceNV");
            auto registerObject = proc<HANDLE (WINAPI*)(HANDLE, void*, GLuint, GLenum, GLenum)>("wglDXRegisterObjectNV");
            closeDevice = proc<decltype(closeDevice)>("wglDXCloseDeviceNV");
            unregister = proc<decltype(unregister)>("wglDXUnregisterObjectNV");
            lock = proc<decltype(lock)>("wglDXLockObjectsNV");
            unlock = proc<decltype(unlock)>("wglDXUnlockObjectsNV");
            interop = openDevice(d.device.Get());
            if (!interop) throw std::runtime_error("wglDXOpenDeviceNV failed");
            object = registerObject(interop, texture.Get(), gl, GL_TEXTURE_2D, 0x0001 /* WGL_ACCESS_READ_WRITE_NV */);
            if (!object) throw std::runtime_error("wglDXRegisterObjectNV failed");
            return;
        }

        auto create = proc<void (APIENTRY*)(GLsizei, GLuint*)>("glCreateMemoryObjectsEXT");
        deleteMemory = proc<decltype(deleteMemory)>("glDeleteMemoryObjectsEXT");
        auto parameter = proc<void (APIENTRY*)(GLuint, GLenum, const GLint*)>("glMemoryObjectParameterivEXT");
        auto import = proc<void (APIENTRY*)(GLuint, uint64_t, GLenum, void*)>("glImportMemoryWin32HandleEXT");
        auto storage = proc<void (APIENTRY*)(GLenum, GLsizei, GLenum, GLsizei, GLsizei, GLuint, uint64_t)>("glTexStorageMem2DEXT");
        create(1, &memory);
        const GLint dedicated = GL_TRUE;
        parameter(memory, 0x9581 /* GL_DEDICATED_MEMORY_OBJECT_EXT */, &dedicated);
        check(glGetError(), "GL dedicated memory object");
        HANDLE handle = nullptr;
        // Khronos EXT_external_objects_win32: size=0 for D3D images; ownership stays here.
        if (sharing == Sharing::NT) {
            acquire = proc<decltype(acquire)>("glAcquireKeyedMutexWin32EXT");
            release = proc<decltype(release)>("glReleaseKeyedMutexWin32EXT");
            check(texture.As(&mutex), "IDXGIKeyedMutex");
            ComPtr<IDXGIResource1> resource;
            check(texture.As(&resource), "IDXGIResource1");
            check(resource->CreateSharedHandle(nullptr, DXGI_SHARED_RESOURCE_READ | DXGI_SHARED_RESOURCE_WRITE,
                                               nullptr, &handle), "CreateSharedHandle");
            import(memory, 0, 0x958B /* GL_HANDLE_TYPE_D3D11_IMAGE_EXT */, handle);
            CloseHandle(handle);
        } else {
            D3D11_QUERY_DESC query{D3D11_QUERY_EVENT, 0};
            check(d.device->CreateQuery(&query, &copied), "D3D11_QUERY_EVENT");
            ComPtr<IDXGIResource> resource;
            check(texture.As(&resource), "IDXGIResource");
            check(resource->GetSharedHandle(&handle), "GetSharedHandle");
            import(memory, 0, 0x958C /* GL_HANDLE_TYPE_D3D11_IMAGE_KMT_EXT */, handle);
            // KMT handles belong to the texture and must not be closed.
        }
        check(glGetError(), "glImportMemoryWin32HandleEXT");
        GLint previous = 0;
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &previous);
        glBindTexture(GL_TEXTURE_2D, gl);
        storage(GL_TEXTURE_2D, 1, GL_RGBA8, w, h, memory, 0);
        glBindTexture(GL_TEXTURE_2D, previous);
        check(glGetError(), "glTexStorageMem2DEXT");
    }

    GLuint begin(Device& d) {
        if (locked) throw std::runtime_error("AMF frame already begun");
        // KMT: Java waits for GL completion before submit; wait for D3D to finish
        // reading the shared image before allowing GL to overwrite it.
        if (pending) {
            const auto start = GetTickCount64();
            HRESULT hr;
            while ((hr = d.dx->GetData(copied.Get(), nullptr, 0, D3D11_ASYNC_GETDATA_DONOTFLUSH)) == S_FALSE)
                timeout(start, "D3D11 texture copy");
            check(hr, "D3D11 texture copy");
            pending = false;
        }
        if (object && !lock(interop, 1, &object)) throw std::runtime_error("wglDXLockObjectsNV failed");
        if (mutex && !acquire(memory, 0, 5000)) {
            check(glGetError(), "glAcquireKeyedMutexWin32EXT");
            throw std::runtime_error("GL keyed mutex acquire failed");
        }
        locked = true;
        return gl;
    }

    void copy(Device& d, ID3D11Texture2D* destination) {
        if (!locked) throw std::runtime_error("Missing AMF begin");
        if (object && !unlock(interop, 1, &object)) throw std::runtime_error("wglDXUnlockObjectsNV failed");
        if (mutex && !release(memory, 1)) throw std::runtime_error("GL keyed mutex release failed");
        locked = false;
        if (mutex) {
            glFlush();
            check(mutex->AcquireSync(1, 5000), "D3D11 keyed mutex acquire");
        }
        // AMF may pad the destination, especially for non-macroblock-aligned sizes.
        d.dx->CopySubresourceRegion(destination, 0, 0, 0, 0, texture.Get(), 0, nullptr);
        if (copied) {
            d.dx->End(copied.Get());
            pending = true;
        }
        d.dx->Flush();
        if (mutex) check(mutex->ReleaseSync(0), "D3D11 keyed mutex release");
        check(d.device->GetDeviceRemovedReason(), "D3D11 device removed");
    }
};

std::unique_ptr<Target> share(Device& device, UINT width, UINT height) {
    std::string errors;
    for (auto mode : { Sharing::NT, Sharing::KMT, Sharing::WGL }) {
        if (mode == Sharing::NT && !device.keyed) continue;
        if (mode == Sharing::KMT && !device.external) continue;
        if (mode == Sharing::WGL && !device.wgl) continue;
        try {
            auto target = std::make_unique<Target>(mode);
            target->open(device, width, height);
            // Some drivers expose the import extension but cannot lock a D3D
            // keyed mutex. Try the other sharing modes before failing open().
            target->begin(device);
            return target;
        } catch (const std::runtime_error& ex) {
            errors += std::string("; ") + ex.what();
        }
    }
    throw std::runtime_error("AMF texture sharing failed" + errors);
}
}
