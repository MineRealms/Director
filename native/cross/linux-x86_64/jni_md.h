#pragma once
// JNI machine types for the x86_64 GNU/Linux LP64 ABI when cross-compiling
// from a Windows JDK. A native Linux build uses JAVA_HOME/include/linux.
#if !defined(__linux__) || !defined(__x86_64__) || !defined(__LP64__)
#error "Only x86-64 Linux LP64"
#endif
#define JNIEXPORT __attribute__((visibility("default")))
#define JNIIMPORT
#define JNICALL
typedef int jint;
typedef long jlong;
typedef signed char jbyte;
