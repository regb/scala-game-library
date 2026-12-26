#import <Accelerate/Accelerate.h>
#import <CoreGraphics/CoreGraphics.h>
#import <Foundation/Foundation.h>
#import <ImageIO/ImageIO.h>
#import <Metal/Metal.h>
#import <QuartzCore/CAMetalLayer.h>

#include "sgl_metal_private.h"

// Frames that can be waiting for the GPU at once.
enum { FRAMES_IN_FLIGHT = 3 };

@implementation SGLTexture
@end

static NSString *const kCanvasShaders =
    @"#include <metal_stdlib>\n"
     "using namespace metal;\n"
    SGL_SLOTS_SHADER
     "struct Vertex { packed_float2 position; packed_float2 uv; packed_float4 color; float slot; };\n"
     "struct Pixel { float4 position [[position]]; float2 uv; float4 color; float slot [[flat]]; };\n"
     "vertex Pixel canvas_vertex(uint id [[vertex_id]], const device Vertex *vertices [[buffer(0)]]) {\n"
     "  Vertex v = vertices[id];\n"
     "  return { float4(float2(v.position), 0, 1), v.uv, v.color, v.slot };\n"
     "}\n"
     "fragment float4 canvas_fragment(Pixel in [[stage_in]], SLOTS) {\n"
     "  float4 texel = float4(1);\n"
     "  TEXEL(int(in.slot + 0.5), in.uv)\n"
     "  return texel * in.color;\n"
     "}\n";

static char *gError;

id<MTLDevice> sglDevice;
static id<MTLCommandQueue> gQueue;
// For a pass without a depth buffer, and for one with it.
static id<MTLRenderPipelineState> gCanvasPipelines[2];
// By the flags of the textures that they are for.
static id<MTLSamplerState> gSamplers[SGL_TEXTURE_KINDS];
// For the slots that a draw does not use.
static id<MTLTexture> gNoTexture;

static CAMetalLayer *gLayer;
static BOOL gVisible = YES;
static int gWidth = 1;
static int gHeight = 1;
// What is drawn to when it is not to the screen.
static id<MTLTexture> gOffscreen;

// The vertices of each of the frames in flight.
static id<MTLBuffer> gVertices[FRAMES_IN_FLIGHT];
static dispatch_semaphore_t gFramesLeft;
static int gFrame;

// The frame being drawn.
id<MTLCommandBuffer> sglCommands;
id<MTLRenderCommandEncoder> sglEncoder;
static id<CAMetalDrawable> gDrawable;
id<MTLTexture> sglTarget;
static NSUInteger gVerticesUsed;
static NSUInteger gVerticesOffset;
// What the first pass of the screen clears it to.
static MTLClearColor gClearColor;
static BOOL gScreenDrawn;
static id<MTLTexture> gDepth;

// The pass being drawn.
static NSUInteger gPassWidth;
static NSUInteger gPassHeight;
static BOOL gOnScreen;
BOOL sglHasDepth;
static BOOL gClippedAway;

void SGLFail(NSString *what, NSError *error) {
  NSString *text = error == nil ? what : [NSString stringWithFormat:@"%@: %@", what, error.localizedDescription];
  free(gError);
  gError = strdup(text.UTF8String);
}

void sgl_log(const char *line) {
  @autoreleasepool {
    // %s would not be read as UTF-8.
    NSLog(@"%@", @(line));
  }
}

const char *sgl_metal_error(void) { return gError == NULL ? "" : gError; }

id<MTLLibrary> SGLNewLibrary(NSString *source) {
  NSError *error = nil;
  id<MTLLibrary> library = [sglDevice newLibraryWithSource:source options:nil error:&error];
  if(library == nil) SGLFail(@"The shaders did not compile", error);
  return library;
}

id<MTLRenderPipelineState> SGLNewPipeline(MTLRenderPipelineDescriptor *pipeline) {
  NSError *error = nil;
  id<MTLRenderPipelineState> state = [sglDevice newRenderPipelineStateWithDescriptor:pipeline error:&error];
  if(state == nil) SGLFail([NSString stringWithFormat:@"The pipeline of %@ was refused", pipeline.label], error);
  return state;
}

static id<MTLSamplerState> SGLNewSampler(int flags) {
  MTLSamplerDescriptor *descriptor = [MTLSamplerDescriptor new];
  MTLSamplerMinMagFilter filter = flags & SGL_LINEAR ? MTLSamplerMinMagFilterLinear : MTLSamplerMinMagFilterNearest;
  MTLSamplerAddressMode address = flags & SGL_REPEAT ? MTLSamplerAddressModeRepeat : MTLSamplerAddressModeClampToEdge;
  descriptor.minFilter = filter;
  descriptor.magFilter = filter;
  descriptor.mipFilter = flags & SGL_MIPMAPS ? MTLSamplerMipFilterLinear : MTLSamplerMipFilterNotMipmapped;
  descriptor.sAddressMode = address;
  descriptor.tAddressMode = address;
  return [sglDevice newSamplerStateWithDescriptor:descriptor];
}

id<MTLTexture> SGLNewTexture(MTLPixelFormat format, int width, int height, BOOL mipmaps, MTLTextureUsage usage) {
  int largest = sgl_metal_max_texture_size();
  if(width <= 0 || height <= 0 || width > largest || height > largest) {
    SGLFail([NSString stringWithFormat:@"A texture cannot be %d by %d pixels", width, height], nil);
    return nil;
  }
  MTLTextureDescriptor *descriptor = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:format
                                                                                        width:(NSUInteger)width
                                                                                       height:(NSUInteger)height
                                                                                    mipmapped:mipmaps];
  descriptor.usage = usage;
  if(usage & MTLTextureUsageRenderTarget) descriptor.storageMode = MTLStorageModePrivate;
  id<MTLTexture> texture = [sglDevice newTextureWithDescriptor:descriptor];
  if(texture == nil) SGLFail(@"There is no memory for a texture", nil);
  return texture;
}

int sgl_metal_start(void) {
  @autoreleasepool {
    sglDevice = MTLCreateSystemDefaultDevice();
    if(sglDevice == nil) {
      SGLFail(@"There is no Metal device", nil);
      return 0;
    }
    gQueue = [sglDevice newCommandQueue];

    id<MTLLibrary> library = SGLNewLibrary(kCanvasShaders);
    if(library == nil) return 0;
    MTLRenderPipelineDescriptor *pipeline = [MTLRenderPipelineDescriptor new];
    pipeline.label = @"the canvas";
    pipeline.vertexFunction = [library newFunctionWithName:@"canvas_vertex"];
    pipeline.fragmentFunction = [library newFunctionWithName:@"canvas_fragment"];
    MTLRenderPipelineColorAttachmentDescriptor *color = pipeline.colorAttachments[0];
    color.pixelFormat = SGLFramePixels;
    color.blendingEnabled = YES;
    color.sourceRGBBlendFactor = MTLBlendFactorSourceAlpha;
    color.destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
    color.sourceAlphaBlendFactor = MTLBlendFactorOne;
    color.destinationAlphaBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
    for(int depth = 0; depth < 2; depth++) {
      pipeline.depthAttachmentPixelFormat = depth ? SGLDepthPixels : MTLPixelFormatInvalid;
      gCanvasPipelines[depth] = SGLNewPipeline(pipeline);
      if(gCanvasPipelines[depth] == nil) return 0;
    }

    for(int flags = 0; flags < SGL_TEXTURE_KINDS; flags++) gSamplers[flags] = SGLNewSampler(flags);
    gNoTexture = SGLNewTexture(MTLPixelFormatRGBA8Unorm, 1, 1, NO, MTLTextureUsageShaderRead);
    gFramesLeft = dispatch_semaphore_create(FRAMES_IN_FLIGHT);
    return gNoTexture != nil;
  }
}

void sgl_metal_stop(void) {
  @autoreleasepool {
    if(sglCommands != nil) sgl_metal_end_frame(NULL, 0);
    // A semaphore has to be back to its first value to be freed.
    if(gFramesLeft != nil) {
      for(int i = 0; i < FRAMES_IN_FLIGHT; i++) dispatch_semaphore_wait(gFramesLeft, DISPATCH_TIME_FOREVER);
      for(int i = 0; i < FRAMES_IN_FLIGHT; i++) dispatch_semaphore_signal(gFramesLeft);
    }
    for(int i = 0; i < FRAMES_IN_FLIGHT; i++) gVertices[i] = nil;
    gFramesLeft = nil;
    gOffscreen = nil;
    gDepth = nil;
    gLayer = nil;
    gNoTexture = nil;
    for(int flags = 0; flags < SGL_TEXTURE_KINDS; flags++) gSamplers[flags] = nil;
    for(int depth = 0; depth < 2; depth++) gCanvasPipelines[depth] = nil;
    gQueue = nil;
    sglDevice = nil;
  }
}

void sgl_metal_set_layer(void *layer) {
  @autoreleasepool {
    gLayer = (__bridge CAMetalLayer *)layer;
    gLayer.device = sglDevice;
    gLayer.pixelFormat = SGLFramePixels;
    gLayer.opaque = YES;
    CGColorSpaceRef sRGB = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    gLayer.colorspace = sRGB;
    CGColorSpaceRelease(sRGB);
    gLayer.drawableSize = CGSizeMake(gWidth, gHeight);
  }
}

void sgl_metal_set_visible(int visible) { gVisible = visible != 0; }

void sgl_metal_resize(int width, int height) {
  @autoreleasepool {
    gWidth = MAX(1, width);
    gHeight = MAX(1, height);
    gLayer.drawableSize = CGSizeMake(gWidth, gHeight);
  }
}

static BOOL SGLFindTarget(BOOL readable) {
  if(gLayer != nil && gVisible) {
    gLayer.framebufferOnly = !readable;
    gDrawable = [gLayer nextDrawable];
    sglTarget = gDrawable.texture;
  }
  if(sglTarget == nil) {
    if((int)gOffscreen.width != gWidth || (int)gOffscreen.height != gHeight)
      gOffscreen = SGLNewTexture(SGLFramePixels, gWidth, gHeight, NO, MTLTextureUsageRenderTarget);
    sglTarget = gOffscreen;
  } else {
    gOffscreen = nil;
  }
  return sglTarget != nil;
}

int sgl_metal_begin_frame(int readable) {
  @autoreleasepool {
    if(sglDevice == nil || sglCommands != nil) return 0;
    if(!SGLFindTarget(readable != 0)) return 0;
    dispatch_semaphore_wait(gFramesLeft, DISPATCH_TIME_FOREVER);
    gFrame = (gFrame + 1) % FRAMES_IN_FLIGHT;
    gVerticesUsed = 0;
    gClearColor = MTLClearColorMake(0, 0, 0, 1);
    gScreenDrawn = NO;
    sglCommands = [gQueue commandBuffer];
    return 1;
  }
}

static void SGLEndPass(void) {
  [sglEncoder endEncoding];
  sglEncoder = nil;
  gOnScreen = NO;
}

void SGLStartPass(MTLRenderPassDescriptor *pass) {
  SGLEndPass();
  id<MTLTexture> texture = pass.colorAttachments[0].texture ?: pass.depthAttachment.texture;
  gPassWidth = texture.width;
  gPassHeight = texture.height;
  sglHasDepth = pass.depthAttachment.texture != nil;
  gClippedAway = NO;
  sglEncoder = [sglCommands renderCommandEncoderWithDescriptor:pass];
  for(NSUInteger slot = 0; slot < SGL_TEXTURE_SLOTS; slot++) {
    [sglEncoder setFragmentTexture:gNoTexture atIndex:slot];
    [sglEncoder setFragmentSamplerState:gSamplers[0] atIndex:slot];
  }
}

BOOL SGLStartScreen(BOOL depth) {
  if(sglCommands == nil) return NO;
  if(sglEncoder != nil && gOnScreen && (sglHasDepth || !depth)) return YES;

  MTLRenderPassDescriptor *pass = [MTLRenderPassDescriptor renderPassDescriptor];
  pass.colorAttachments[0].texture = sglTarget;
  pass.colorAttachments[0].loadAction = gScreenDrawn ? MTLLoadActionLoad : MTLLoadActionClear;
  pass.colorAttachments[0].storeAction = MTLStoreActionStore;
  pass.colorAttachments[0].clearColor = gClearColor;
  if(depth) {
    if(gDepth.width != sglTarget.width || gDepth.height != sglTarget.height)
      gDepth = SGLNewTexture(SGLDepthPixels, (int)sglTarget.width, (int)sglTarget.height, NO, MTLTextureUsageRenderTarget);
    if(gDepth == nil) return NO;
    pass.depthAttachment.texture = gDepth;
    pass.depthAttachment.loadAction = MTLLoadActionClear;
    pass.depthAttachment.storeAction = MTLStoreActionDontCare;
    pass.depthAttachment.clearDepth = 1;
  }
  SGLStartPass(pass);
  gOnScreen = YES;
  gScreenDrawn = YES;
  return YES;
}

void SGLClearScreen(MTLClearColor color) {
  if(gOnScreen) SGLEndPass();
  gClearColor = color;
  gScreenDrawn = NO;
}

int sgl_metal_end_frame(uint8_t *rgba, int length) {
  @autoreleasepool {
    if(sglCommands == nil) return 0;
    // Nothing may have been drawn.
    if(!gScreenDrawn) SGLStartScreen(NO);
    SGLEndPass();

    NSUInteger width = sglTarget.width;
    NSUInteger height = sglTarget.height;
    // Rows of a buffer that a texture is copied to are aligned on every device.
    NSUInteger rowBytes = (width * 4 + 255) / 256 * 256;
    id<MTLBuffer> pixels = nil;
    if(rgba != NULL && (NSUInteger)length == width * height * 4) {
      pixels = [sglDevice newBufferWithLength:rowBytes * height options:MTLResourceStorageModeShared];
      id<MTLBlitCommandEncoder> blit = [sglCommands blitCommandEncoder];
      [blit copyFromTexture:sglTarget
                       sourceSlice:0
                       sourceLevel:0
                      sourceOrigin:MTLOriginMake(0, 0, 0)
                        sourceSize:MTLSizeMake(width, height, 1)
                          toBuffer:pixels
                 destinationOffset:0
            destinationBytesPerRow:rowBytes
          destinationBytesPerImage:rowBytes * height];
      [blit endEncoding];
    }

    dispatch_semaphore_t framesLeft = gFramesLeft;
    [sglCommands addCompletedHandler:^(id<MTLCommandBuffer> commands) {
      if(commands.error != nil) NSLog(@"SGL: a frame failed on the GPU: %@", commands.error);
      dispatch_semaphore_signal(framesLeft);
    }];
    if(gDrawable != nil) [sglCommands presentDrawable:gDrawable];
    [sglCommands commit];

    int done = rgba == NULL;
    if(rgba != NULL && pixels == nil) SGLFail(@"The size of the frame changed", nil);
    if(pixels != nil) {
      [sglCommands waitUntilCompleted];
      if(sglCommands.error != nil) {
        SGLFail(@"The frame could not be read", sglCommands.error);
      } else {
        const uint8_t *bgra = pixels.contents;
        for(NSUInteger y = 0; y < height; y++) {
          for(NSUInteger x = 0; x < width; x++) {
            const uint8_t *source = bgra + y * rowBytes + x * 4;
            uint8_t *destination = rgba + (y * width + x) * 4;
            destination[0] = source[2];
            destination[1] = source[1];
            destination[2] = source[0];
            destination[3] = source[3];
          }
        }
        done = 1;
      }
    }
    sglCommands = nil;
    gDrawable = nil;
    sglTarget = nil;
    return done;
  }
}

int sgl_metal_max_texture_size(void) {
  @autoreleasepool {
    return [sglDevice supportsFamily:MTLGPUFamilyApple3] || [sglDevice supportsFamily:MTLGPUFamilyMac2] ? 16384 : 8192;
  }
}

void sgl_metal_update_texture(void *handle, int x, int y, int width, int height, const uint8_t *rgba) {
  @autoreleasepool {
    if(handle == NULL) return;
    [((__bridge SGLTexture *)handle).texture replaceRegion:MTLRegionMake2D((NSUInteger)x, (NSUInteger)y, (NSUInteger)width, (NSUInteger)height)
                                               mipmapLevel:0
                                                 withBytes:rgba
                                               bytesPerRow:(NSUInteger)width * 4];
  }
}

static SGLTexture *SGLNewImage(int width, int height, const void *rgba, NSUInteger rowBytes, int flags) {
  BOOL mipmaps = (flags & SGL_MIPMAPS) != 0 && (width > 1 || height > 1);
  SGLTexture *result = [SGLTexture new];
  result.texture = SGLNewTexture(MTLPixelFormatRGBA8Unorm, width, height, mipmaps, MTLTextureUsageShaderRead);
  result.sampler = gSamplers[flags & (SGL_TEXTURE_KINDS - 1)];
  if(result.texture == nil) return nil;
  [result.texture replaceRegion:MTLRegionMake2D(0, 0, (NSUInteger)width, (NSUInteger)height)
                    mipmapLevel:0
                      withBytes:rgba
                    bytesPerRow:rowBytes];
  if(mipmaps) {
    // Before the frame being drawn, which is not committed yet.
    id<MTLCommandBuffer> commands = [gQueue commandBuffer];
    id<MTLBlitCommandEncoder> blit = [commands blitCommandEncoder];
    [blit generateMipmapsForTexture:result.texture];
    [blit endEncoding];
    [commands commit];
  }
  return result;
}

void *sgl_metal_create_texture(int width, int height, const uint8_t *rgba, int flags) {
  @autoreleasepool {
    uint8_t *transparent = rgba == NULL ? calloc((size_t)MAX(1, width) * (size_t)MAX(1, height), 4) : NULL;
    SGLTexture *result = SGLNewImage(width, height, rgba == NULL ? transparent : rgba, (NSUInteger)MAX(1, width) * 4, flags);
    free(transparent);
    return result == nil ? NULL : (void *)CFBridgingRetain(result);
  }
}

void *sgl_metal_load_texture(const uint8_t *file, int length, int flags, int *size) {
  @autoreleasepool {
    NSData *data = [NSData dataWithBytes:file length:(NSUInteger)length];
    CGImageSourceRef source = CGImageSourceCreateWithData((__bridge CFDataRef)data, NULL);
    CGImageRef image = source == NULL ? NULL : CGImageSourceCreateImageAtIndex(source, 0, NULL);
    if(source != NULL) CFRelease(source);
    if(image == NULL) {
      SGLFail(@"The image could not be read", nil);
      return NULL;
    }
    // Colors are not multiplied by alpha, which a CGContext would do, and lose
    // the ones of pixels that are almost transparent.
    CGColorSpaceRef sRGB = CGColorSpaceCreateWithName(kCGColorSpaceSRGB);
    vImage_CGImageFormat format = {
        .bitsPerComponent = 8,
        .bitsPerPixel = 32,
        .colorSpace = sRGB,
        .bitmapInfo = (CGBitmapInfo)kCGImageAlphaLast,
    };
    vImage_Buffer pixels = {0};
    vImage_Error error = vImageBuffer_InitWithCGImage(&pixels, &format, NULL, image, kvImageNoFlags);
    CGColorSpaceRelease(sRGB);
    CGImageRelease(image);
    if(error != kvImageNoError) {
      SGLFail([NSString stringWithFormat:@"The image could not be converted: error %zd", error], nil);
      return NULL;
    }

    SGLTexture *result = SGLNewImage((int)pixels.width, (int)pixels.height, pixels.data, pixels.rowBytes, flags);
    free(pixels.data);
    if(result == nil) return NULL;
    size[0] = (int)pixels.width;
    size[1] = (int)pixels.height;
    return (void *)CFBridgingRetain(result);
  }
}

void sgl_metal_delete(void *object) {
  if(object != NULL) CFRelease(object);
}

void sgl_metal_canvas_begin(void) {
  @autoreleasepool {
    if(SGLStartScreen(NO)) [sglEncoder setRenderPipelineState:gCanvasPipelines[sglHasDepth]];
  }
}

void sgl_metal_vertices(const float *vertices, int length) {
  @autoreleasepool {
    if(sglEncoder == nil || length <= 0) return;
    NSUInteger bytes = (NSUInteger)length * sizeof(float);
    // An offset is a multiple of 256 on every device.
    NSUInteger offset = (gVerticesUsed + 255) / 256 * 256;
    if(offset + bytes > gVertices[gFrame].length) {
      // What was drawn already keeps the buffer it is in.
      NSUInteger capacity = MAX(MAX(gVertices[gFrame].length * 2, bytes), (NSUInteger)256 * 1024);
      gVertices[gFrame] = [sglDevice newBufferWithLength:capacity options:MTLResourceStorageModeShared];
      offset = 0;
    }
    memcpy((uint8_t *)gVertices[gFrame].contents + offset, vertices, bytes);
    gVerticesOffset = offset;
    gVerticesUsed = offset + bytes;
    SGLSetVertices(nil);
  }
}

void SGLSetVertices(id<MTLBuffer> vertices) {
  if(vertices != nil) [sglEncoder setVertexBuffer:vertices offset:0 atIndex:0];
  else [sglEncoder setVertexBuffer:gVertices[gFrame] offset:gVerticesOffset atIndex:0];
}

void sgl_metal_texture(int slot, void *handle) {
  @autoreleasepool {
    if(sglEncoder == nil || handle == NULL || slot < 1 || slot > SGL_TEXTURE_SLOTS) return;
    SGLTexture *texture = (__bridge SGLTexture *)handle;
    [sglEncoder setFragmentTexture:texture.texture atIndex:(NSUInteger)slot - 1];
    [sglEncoder setFragmentSamplerState:texture.sampler atIndex:(NSUInteger)slot - 1];
  }
}

void sgl_metal_draw(int first, int count) {
  @autoreleasepool {
    if(sglEncoder == nil || gClippedAway || count <= 0) return;
    [sglEncoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:(NSUInteger)first vertexCount:(NSUInteger)count];
  }
}

void sgl_metal_clip(int left, int top, int right, int bottom) {
  @autoreleasepool {
    if(sglEncoder == nil) return;
    NSUInteger x0 = (NSUInteger)MAX(0, left);
    NSUInteger y0 = (NSUInteger)MAX(0, top);
    NSUInteger x1 = MIN((NSUInteger)MAX(0, right), gPassWidth);
    NSUInteger y1 = MIN((NSUInteger)MAX(0, bottom), gPassHeight);
    // Metal has no empty scissor rectangle.
    gClippedAway = x1 <= x0 || y1 <= y0;
    if(!gClippedAway) [sglEncoder setScissorRect:(MTLScissorRect){x0, y0, x1 - x0, y1 - y0}];
  }
}
