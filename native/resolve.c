// Portable 4x SSAA for the readback path. Both buffers are bottom-up RGBA8.
// The Java owner keeps all buffers alive and unmapped only after this call.
#include <jni.h>
#include <stdint.h>

JNIEXPORT jboolean JNICALL Java_director_capture_NativeResolve_half(
        JNIEnv *env, jclass cls, jobject source, jobject dest, jobject tables, jint w, jint h) {
    (void)cls;
    if (!source || !dest || !tables || w < 2 || h < 2 || w > 8192 || h > 4320 ||
            (w & 1) || (h & 1) ||
            (*env)->GetDirectBufferCapacity(env, source) < (jlong)w * h * 4 ||
            (*env)->GetDirectBufferCapacity(env, dest) < (jlong)w * h ||
            (*env)->GetDirectBufferCapacity(env, tables) < 1024 + 262144) return JNI_FALSE;
    const uint8_t *src = (*env)->GetDirectBufferAddress(env, source);
    uint8_t *out = (*env)->GetDirectBufferAddress(env, dest);
    const uint32_t *linear = (*env)->GetDirectBufferAddress(env, tables);
    if (!src || !out || !linear || src == out) return JNI_FALSE;
    const uint8_t *encoded = (const uint8_t *)(linear + 256);
    const int stride = w * 4;
    for (int y = 0; y < h; y += 2) {
        const uint8_t *a = src + stride * y, *b = a + stride;
        for (int x = 0; x < w; x += 2, a += 8, b += 8, out += 4) {
            for (int c = 0; c < 3; c++) {
                uint32_t sum = linear[a[c]] + linear[a[c+4]] + linear[b[c]] + linear[b[c+4]];
                out[c] = encoded[(sum + 2) >> 2];
            }
            out[3] = 255; // H.264 output is opaque.
        }
    }
    return JNI_TRUE;
}
