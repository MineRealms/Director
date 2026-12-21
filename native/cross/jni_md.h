#pragma once
// JNI ABI for Zig cross builds. Native CMake builds use the target JDK's header.
#if !(defined(__x86_64__) || defined(__aarch64__))
#error "Only x86-64 and AArch64"
#endif
#if defined(_WIN64)
#define JNIEXPORT __declspec(dllexport)
#define JNIIMPORT __declspec(dllimport)
#define JNICALL __stdcall
typedef long jint;
typedef long long jlong;
#elif (defined(__linux__) || defined(__APPLE__)) && defined(__LP64__)
#define JNIEXPORT __attribute__((visibility("default")))
#define JNIIMPORT
#define JNICALL
typedef int jint;
#ifdef __APPLE__
typedef long long jlong;
#else
typedef long jlong;
#endif
#else
#error "Unsupported JNI ABI"
#endif
typedef signed char jbyte;
