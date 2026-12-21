// GL and Metal share a BGRA IOSurface. Metal writes 420v surfaces from VT's
// pool, so the only bytes mapped by the application are compressed H.264.
#define GL_SILENCE_DEPRECATION
#import <Foundation/Foundation.h>
#import <Metal/Metal.h>
#import <OpenGL/gl3.h>
#import <OpenGL/CGLIOSurface.h>
#import <OpenGL/OpenGL.h>
#import <VideoToolbox/VideoToolbox.h>
#include <jni.h>

// Each thread owns a 2x2 luma block and the corresponding chroma pair.
// The Java blit has already flipped rows. Inputs are display-encoded RGB.
static NSString *const shader =
    @"#include <metal_stdlib>\n"
    "using namespace metal;\n"
    "kernel void nv12(texture2d<float, access::read> src [[texture(0)]],\n"
    "                 texture2d<float, access::write> y [[texture(1)]],\n"
    "                 texture2d<float, access::write> uv [[texture(2)]],\n"
    "                 uint2 p [[thread_position_in_grid]]) {\n"
    "    if (p.x >= uv.get_width() || p.y >= uv.get_height()) return;\n"
    "    float2 sum = 0.0f;\n"
    "    for (uint i = 0; i < 4; ++i) {\n"
    "        uint2 q = p * 2u + uint2(i & 1u, i >> 1u);\n"
    "        float3 rgb = src.read(q).rgb;\n"
    "        float luma = dot(rgb, float3(0.2126f, 0.7152f, 0.0722f));\n"
    "        y.write(float4((16.0f + 219.0f * luma) / 255.0f), q);\n"
    "        sum += (rgb.br - luma) / float2(1.8556f, 1.5748f);\n"
    "    }\n"
    "    uv.write(float4((128.0f + 56.0f * sum) / 255.0f, 0.0f, 1.0f), p);\n"
    "}\n";

static void fail(JNIEnv *env, NSString *message) {
    if ((*env)->ExceptionCheck(env)) return;
    jclass io = (*env)->FindClass(env, "java/io/IOException");
    if (io) (*env)->ThrowNew(env, io, message.UTF8String);
}

static NSString *failure(NSString *operation, int status) {
    return [NSString stringWithFormat:@"%@ failed (%d)", operation, status];
}

// VT delivers length-prefixed NALs, potentially split over several memory
// blocks. Emit all parameter sets before the first access unit.
static NSString *appendSample(NSMutableData *output, CMSampleBufferRef sample, BOOL first) {
    static const uint8_t prefix[] = {0, 0, 0, 1};
    CMFormatDescriptionRef format = CMSampleBufferGetFormatDescription(sample);
    CMBlockBufferRef block = CMSampleBufferGetDataBuffer(sample);
    if (!format || !block || CMSampleBufferGetNumSamples(sample) != 1)
        return @"Invalid VideoToolbox sample";
    size_t count = 0;
    int bytes = 0;
    OSStatus status = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
        format, 0, NULL, NULL, &count, &bytes);
    if (status || bytes < 1 || bytes > 4 || count < 2)
        return failure(@"H.264 parameter sets", status);
    if (first) {
        for (size_t i = 0; i < count; ++i) {
            const uint8_t *data = NULL;
            size_t length = 0;
            status = CMVideoFormatDescriptionGetH264ParameterSetAtIndex(
                format, i, &data, &length, NULL, NULL);
            if (status || !length) return failure(@"H.264 parameter set", status);
            [output appendBytes:prefix length:sizeof(prefix)];
            [output appendBytes:data length:length];
        }
    }
    size_t total = CMBlockBufferGetDataLength(block);
    if (!total) return @"Empty VideoToolbox frame";
    for (size_t offset = 0; offset < total;) {
        uint8_t header[4];
        if (total - offset < (size_t)bytes ||
            CMBlockBufferCopyDataBytes(block, offset, bytes, header))
            return @"Truncated H.264 NAL header";
        offset += bytes;
        size_t length = 0;
        for (int i = 0; i < bytes; ++i) length = (length << 8) | header[i];
        if (!length || length > total - offset) return @"Invalid H.264 NAL length";
        [output appendBytes:prefix length:sizeof(prefix)];
        size_t start = output.length;
        [output increaseLengthBy:length];
        status = CMBlockBufferCopyDataBytes(block, offset, length, (uint8_t *)output.mutableBytes + start);
        if (status) return failure(@"Copy compressed H.264 NAL", status);
        offset += length;
    }
    return nil;
}

@interface DirectorMetalEncoder : NSObject {
@public
    int width, height, fps;
    GLuint texture;
    CVPixelBufferRef source;
    CVMetalTextureCacheRef cache;
    CVMetalTextureRef input;
    id<MTLCommandQueue> queue;
    id<MTLComputePipelineState> pipeline;
    VTCompressionSessionRef session;
    BOOL acquired, finished;
    int64_t submitted;
    // The following fields are shared with VT's output callback.
    NSMutableData *packets;
    NSString *error;
    int64_t received;
}
- (NSString *)prepare;
- (NSString *)encode:(int)index;
- (jbyteArray)drain:(JNIEnv *)env;
- (void)close;
@end

static void compressed(void *opaque, void *frame, OSStatus status,
                       VTEncodeInfoFlags flags, CMSampleBufferRef sample) {
    (void)frame;
    @autoreleasepool {
        DirectorMetalEncoder *encoder = (__bridge DirectorMetalEncoder *)opaque;
        @synchronized (encoder) {
            if (encoder->error) return;
            @try {
                if (status) encoder->error = failure(@"VideoToolbox callback", status);
                else if (!sample || (flags & kVTEncodeInfo_FrameDropped))
                    encoder->error = @"VideoToolbox dropped a frame";
                else {
                    encoder->error = appendSample(encoder->packets, sample, encoder->received == 0);
                    ++encoder->received;
                }
            } @catch (NSException *exception) {
                encoder->error = exception.description;
            }
        }
    }
}

@implementation DirectorMetalEncoder

- (NSString *)prepare {
    CGLContextObj gl = CGLGetCurrentContext();
    if (!gl) return @"Metal capture requires a current CGL context";
    id<MTLDevice> device = MTLCreateSystemDefaultDevice();
    queue = [device newCommandQueue];
    if (!queue) return @"No usable Metal device";
    NSError *detail = nil;
    id<MTLLibrary> library = [device newLibraryWithSource:shader options:nil error:&detail];
    id<MTLFunction> kernel = [library newFunctionWithName:@"nv12"];
    if (kernel) pipeline = [device newComputePipelineStateWithFunction:kernel error:&detail];
    if (!pipeline) return detail.localizedDescription ?: @"Could not compile Metal NV12 kernel";
    NSDictionary *usage = @{(__bridge id)kCVMetalTextureUsage:
                               @(MTLTextureUsageShaderRead | MTLTextureUsageShaderWrite)};
    OSStatus status = CVMetalTextureCacheCreate(NULL, NULL, device, (__bridge CFDictionaryRef)usage, &cache);
    if (status) return failure(@"Metal texture cache", status);
    NSDictionary *attributes = @{
        (__bridge id)kCVPixelBufferIOSurfacePropertiesKey: @{},
        (__bridge id)kCVPixelBufferOpenGLCompatibilityKey: @YES,
        (__bridge id)kCVPixelBufferIOSurfaceOpenGLFBOCompatibilityKey: @YES,
        (__bridge id)kCVPixelBufferMetalCompatibilityKey: @YES
    };
    status = CVPixelBufferCreate(NULL, width, height, kCVPixelFormatType_32BGRA,
                                 (__bridge CFDictionaryRef)attributes, &source);
    if (status || !CVPixelBufferGetIOSurface(source)) return failure(@"BGRA IOSurface", status);
    status = CVMetalTextureCacheCreateTextureFromImage(NULL, cache, source, NULL,
        MTLPixelFormatBGRA8Unorm, width, height, 0, &input);
    if (status || !CVMetalTextureGetTexture(input)) return failure(@"Metal BGRA texture", status);
    GLint previous;
    glGetIntegerv(GL_TEXTURE_BINDING_RECTANGLE, &previous);
    glGenTextures(1, &texture);
    if (!texture) return @"Cannot allocate GL rectangle texture";
    glBindTexture(GL_TEXTURE_RECTANGLE, texture);
    status = CGLTexImageIOSurface2D(gl, GL_TEXTURE_RECTANGLE, GL_RGBA8, width, height,
        GL_BGRA, GL_UNSIGNED_INT_8_8_8_8_REV, CVPixelBufferGetIOSurface(source), 0);
    glBindTexture(GL_TEXTURE_RECTANGLE, previous);
    if (status) return failure(@"CGLTexImageIOSurface2D", status);

    packets = [NSMutableData data];
    NSDictionary *spec = @{(__bridge id)kVTVideoEncoderSpecification_RequireHardwareAcceleratedVideoEncoder: @YES};
    NSDictionary *pixels = @{
        (__bridge id)kCVPixelBufferPixelFormatTypeKey: @(kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange),
        (__bridge id)kCVPixelBufferWidthKey: @(width),
        (__bridge id)kCVPixelBufferHeightKey: @(height),
        (__bridge id)kCVPixelBufferIOSurfacePropertiesKey: @{},
        (__bridge id)kCVPixelBufferMetalCompatibilityKey: @YES
    };
    status = VTCompressionSessionCreate(NULL, width, height, kCMVideoCodecType_H264,
        (__bridge CFDictionaryRef)spec, (__bridge CFDictionaryRef)pixels, NULL,
        compressed, (__bridge void *)self, &session);
    if (status) return failure(@"Hardware H.264 session", status);
    NSDictionary *settings = @{
        (__bridge id)kVTCompressionPropertyKey_ProfileLevel: (__bridge id)kVTProfileLevel_H264_High_AutoLevel,
        (__bridge id)kVTCompressionPropertyKey_AllowFrameReordering: @NO,
        (__bridge id)kVTCompressionPropertyKey_ExpectedFrameRate: @(fps),
        (__bridge id)kVTCompressionPropertyKey_AverageBitRate: @(MAX(1000000LL, (int64_t)width * height * fps / 4)),
        (__bridge id)kVTCompressionPropertyKey_ColorPrimaries: (__bridge id)kCVImageBufferColorPrimaries_ITU_R_709_2,
        (__bridge id)kVTCompressionPropertyKey_TransferFunction: (__bridge id)kCVImageBufferTransferFunction_ITU_R_709_2,
        (__bridge id)kVTCompressionPropertyKey_YCbCrMatrix: (__bridge id)kCVImageBufferYCbCrMatrix_ITU_R_709_2
    };
    status = VTSessionSetProperties(session, (__bridge CFDictionaryRef)settings);
    if (status) return failure(@"Configure H.264", status);
    status = VTCompressionSessionPrepareToEncodeFrames(session);
    if (status) return failure(@"Prepare H.264", status);
    if (!VTCompressionSessionGetPixelBufferPool(session)) return @"Missing VideoToolbox pixel buffer pool";
    return nil;
}

- (NSString *)encode:(int)index {
    CVPixelBufferRef image = NULL;
    CVMetalTextureRef luma = NULL, chroma = NULL;
    @try {
        OSStatus status = CVPixelBufferPoolCreatePixelBuffer(NULL,
            VTCompressionSessionGetPixelBufferPool(session), &image);
        if (status) return failure(@"Allocate VideoToolbox frame", status);
        if (CVPixelBufferGetPixelFormatType(image) != kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange ||
            !CVPixelBufferGetIOSurface(image)) return @"VideoToolbox requires an NV12 IOSurface";
        status = CVMetalTextureCacheCreateTextureFromImage(NULL, cache, image, NULL,
            MTLPixelFormatR8Unorm, width, height, 0, &luma);
        if (status) return failure(@"Metal Y plane", status);
        status = CVMetalTextureCacheCreateTextureFromImage(NULL, cache, image, NULL,
            MTLPixelFormatRG8Unorm, width / 2, height / 2, 1, &chroma);
        if (status) return failure(@"Metal UV plane", status);
        if (!CVMetalTextureGetTexture(luma) || !CVMetalTextureGetTexture(chroma))
            return @"Could not bind NV12 planes to Metal";
        id<MTLCommandBuffer> command = [queue commandBuffer];
        id<MTLComputeCommandEncoder> compute = [command computeCommandEncoder];
        if (!compute) return @"Cannot allocate Metal command encoder";
        [compute setComputePipelineState:pipeline];
        [compute setTexture:CVMetalTextureGetTexture(input) atIndex:0];
        [compute setTexture:CVMetalTextureGetTexture(luma) atIndex:1];
        [compute setTexture:CVMetalTextureGetTexture(chroma) atIndex:2];
        [compute dispatchThreadgroups:MTLSizeMake((width + 15) / 16, (height + 15) / 16, 1)
                threadsPerThreadgroup:MTLSizeMake(8, 8, 1)];
        [compute endEncoding];
        [command commit];
        // The GL input can be reused on return. VT retains the output surface
        // until its asynchronous encoder has finished consuming that frame.
        [command waitUntilCompleted];
        if (command.status != MTLCommandBufferStatusCompleted)
            return command.error.localizedDescription ?: @"Metal NV12 conversion failed";
        VTEncodeInfoFlags flags = 0;
        status = VTCompressionSessionEncodeFrame(session, image, CMTimeMake(index, fps),
            CMTimeMake(1, fps), NULL, NULL, &flags);
        if (status) return failure(@"Encode H.264", status);
        if (flags & kVTEncodeInfo_FrameDropped) return @"VideoToolbox dropped a frame";
        ++submitted;
        return nil;
    } @finally {
        if (chroma) CFRelease(chroma);
        if (luma) CFRelease(luma);
        if (image) CFRelease(image);
    }
}

- (jbyteArray)drain:(JNIEnv *)env {
    @synchronized (self) {
        if (error) fail(env, error);
        else if (finished && received != submitted) fail(env, @"Incomplete VideoToolbox output");
        else if (packets.length > INT32_MAX) fail(env, @"H.264 output exceeds Java array limit");
        else {
            jsize size = (jsize)packets.length;
            jbyteArray result = (*env)->NewByteArray(env, size);
            if (result && size) (*env)->SetByteArrayRegion(env, result, 0, size, packets.bytes);
            packets.length = 0;
            return result;
        }
        return NULL;
    }
}

- (void)close {
    // Keep self alive through invalidation. Do not hold the callback lock
    // while VT waits for its outstanding work, including on cancellation.
    if (session) {
        VTCompressionSessionInvalidate(session);
        CFRelease(session);
        session = NULL;
    }
    if (texture) glDeleteTextures(1, &texture);
    if (input) CFRelease(input);
    if (cache) CFRelease(cache);
    if (source) CFRelease(source);
}
@end

// All JNI entry points run on the GL owner thread. Opaque keys also make
// repeated destroys harmless without dereferencing a stale native pointer.
static NSMutableDictionary<NSNumber *, DirectorMetalEncoder *> *encoders;
static jlong nextHandle;

static DirectorMetalEncoder *lookup(jlong handle) {
    @synchronized ([DirectorMetalEncoder class]) {
        return encoders[@(handle)];
    }
}

JNIEXPORT jlong JNICALL Java_director_capture_MetalBridge_open(
    JNIEnv *env, jclass type, jint width, jint height, jint fps) {
    (void)type;
    @autoreleasepool {
        DirectorMetalEncoder *encoder = nil;
        @try {
            if (width <= 0 || height <= 0 || (width & 1) || (height & 1) ||
                width > 16384 || height > 16384 || fps <= 0) {
                fail(env, @"Metal H.264 requires positive even dimensions and a positive frame rate");
                return 0;
            }
            encoder = [DirectorMetalEncoder new];
            encoder->width = width;
            encoder->height = height;
            encoder->fps = fps;
            NSString *problem = [encoder prepare];
            if (!problem) {
                @synchronized ([DirectorMetalEncoder class]) {
                    if (!encoders) encoders = [NSMutableDictionary dictionary];
                    encoders[@(++nextHandle)] = encoder;
                    return nextHandle;
                }
            }
            fail(env, problem);
        } @catch (NSException *exception) {
            fail(env, exception.description);
        }
        [encoder close];
        return 0;
    }
}

JNIEXPORT jint JNICALL Java_director_capture_MetalBridge_begin(JNIEnv *env, jclass type, jlong handle) {
    (void)type;
    @autoreleasepool {
        @try {
            DirectorMetalEncoder *encoder = lookup(handle);
            if (!encoder || encoder->acquired || encoder->finished)
                fail(env, @"Metal encoder is not ready for a new frame");
            else {
                encoder->acquired = YES;
                return (jint)encoder->texture;
            }
        } @catch (NSException *exception) {
            fail(env, exception.description);
        }
        return 0;
    }
}

JNIEXPORT jbyteArray JNICALL Java_director_capture_MetalBridge_submit(
    JNIEnv *env, jclass type, jlong handle, jint index) {
    (void)type;
    @autoreleasepool {
        @try {
            DirectorMetalEncoder *encoder = lookup(handle);
            if (!encoder || !encoder->acquired || index != encoder->submitted)
                fail(env, @"Invalid Metal frame sequence");
            else {
                encoder->acquired = NO;
                NSString *problem = [encoder encode:index];
                if (!problem) return [encoder drain:env];
                fail(env, problem);
            }
        } @catch (NSException *exception) {
            fail(env, exception.description);
        }
        return NULL;
    }
}

JNIEXPORT jbyteArray JNICALL Java_director_capture_MetalBridge_finish(JNIEnv *env, jclass type, jlong handle) {
    (void)type;
    @autoreleasepool {
        @try {
            DirectorMetalEncoder *encoder = lookup(handle);
            if (!encoder || encoder->finished || encoder->acquired)
                fail(env, @"Cannot finish Metal encoder in this state");
            else {
                encoder->finished = YES;
                OSStatus status = VTCompressionSessionCompleteFrames(encoder->session, kCMTimeInvalid);
                if (!status) return [encoder drain:env];
                fail(env, failure(@"Flush H.264 encoder", status));
            }
        } @catch (NSException *exception) {
            fail(env, exception.description);
        }
        return NULL;
    }
}

JNIEXPORT void JNICALL Java_director_capture_MetalBridge_destroy(JNIEnv *env, jclass type, jlong handle) {
    (void)type;
    @autoreleasepool {
        @try {
            DirectorMetalEncoder *encoder;
            @synchronized ([DirectorMetalEncoder class]) {
                encoder = encoders[@(handle)];
                [encoders removeObjectForKey:@(handle)];
            }
            [encoder close];
        } @catch (NSException *exception) {
            fail(env, exception.description);
        }
    }
}
