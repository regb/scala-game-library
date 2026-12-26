#import <Accelerate/Accelerate.h>
#import <CoreGraphics/CoreGraphics.h>
#import <Foundation/Foundation.h>
#import <ImageIO/ImageIO.h>
#import <Metal/Metal.h>
#import <QuartzCore/CAMetalLayer.h>

#include "sgl_metal.h"

// Frames that can be waiting for the GPU at once.
enum { FRAMES_IN_FLIGHT = 3, TEXTURE_SLOTS = 8, VERTEX_FLOATS = 9 };

static const MTLPixelFormat kFramePixels = MTLPixelFormatBGRA8Unorm;

@interface SGLTexture : NSObject
@property(nonatomic, strong) id<MTLTexture> texture;
@property(nonatomic, assign) BOOL linear;
@end
@implementation SGLTexture
@end

static NSString *const kShaders =
    @"#include <metal_stdlib>\n"
     "using namespace metal;\n"
     "struct Vertex { packed_float2 position; packed_float2 uv; packed_float4 color; float slot; };\n"
     "struct Pixel { float4 position [[position]]; float2 uv; float4 color; float slot [[flat]]; };\n"
     "vertex Pixel canvas_vertex(uint id [[vertex_id]], const device Vertex *vertices [[buffer(0)]]) {\n"
     "  Vertex v = vertices[id];\n"
     "  return { float4(float2(v.position), 0, 1), v.uv, v.color, v.slot };\n"
     "}\n"
     "#define SLOT(n) texture2d<float> t##n [[texture(n)]], sampler s##n [[sampler(n)]]\n"
     "#define SAMPLE(n) case n + 1: texel = t##n.sample(s##n, in.uv, level(0)); break;\n"
     "fragment float4 canvas_fragment(Pixel in [[stage_in]],\n"
     "    SLOT(0), SLOT(1), SLOT(2), SLOT(3), SLOT(4), SLOT(5), SLOT(6), SLOT(7)) {\n"
     "  float4 texel = float4(1);\n"
     "  switch(int(in.slot + 0.5)) {\n"
     "    SAMPLE(0) SAMPLE(1) SAMPLE(2) SAMPLE(3) SAMPLE(4) SAMPLE(5) SAMPLE(6) SAMPLE(7)\n"
     "  }\n"
     "  return texel * in.color;\n"
     "}\n";

static char *gError;

static id<MTLDevice> gDevice;
static id<MTLCommandQueue> gQueue;
static id<MTLRenderPipelineState> gCanvasPipeline;
static id<MTLSamplerState> gNearest;
static id<MTLSamplerState> gLinear;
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
static id<MTLCommandBuffer> gCommands;
static id<MTLRenderCommandEncoder> gEncoder;
static id<CAMetalDrawable> gDrawable;
static id<MTLTexture> gTarget;
static NSUInteger gVerticesUsed;
static BOOL gClippedAway;

static void SGLFail(NSString *what, NSError *error) {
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

static id<MTLSamplerState> SGLSampler(MTLSamplerMinMagFilter filter) {
  MTLSamplerDescriptor *descriptor = [MTLSamplerDescriptor new];
  descriptor.minFilter = filter;
  descriptor.magFilter = filter;
  return [gDevice newSamplerStateWithDescriptor:descriptor];
}

static id<MTLTexture> SGLNewTexture(MTLPixelFormat format, int width, int height, MTLTextureUsage usage) {
  int largest = sgl_metal_max_texture_size();
  if(width <= 0 || height <= 0 || width > largest || height > largest) {
    SGLFail([NSString stringWithFormat:@"A texture cannot be %d by %d pixels", width, height], nil);
    return nil;
  }
  MTLTextureDescriptor *descriptor = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:format
                                                                                        width:(NSUInteger)width
                                                                                       height:(NSUInteger)height
                                                                                    mipmapped:NO];
  descriptor.usage = usage;
  if(usage & MTLTextureUsageRenderTarget) descriptor.storageMode = MTLStorageModePrivate;
  id<MTLTexture> texture = [gDevice newTextureWithDescriptor:descriptor];
  if(texture == nil) SGLFail(@"There is no memory for a texture", nil);
  return texture;
}

int sgl_metal_start(void) {
  @autoreleasepool {
    gDevice = MTLCreateSystemDefaultDevice();
    if(gDevice == nil) {
      SGLFail(@"There is no Metal device", nil);
      return 0;
    }
    gQueue = [gDevice newCommandQueue];

    NSError *error = nil;
    id<MTLLibrary> library = [gDevice newLibraryWithSource:kShaders options:nil error:&error];
    if(library == nil) {
      SGLFail(@"The shaders did not compile", error);
      return 0;
    }
    MTLRenderPipelineDescriptor *pipeline = [MTLRenderPipelineDescriptor new];
    pipeline.vertexFunction = [library newFunctionWithName:@"canvas_vertex"];
    pipeline.fragmentFunction = [library newFunctionWithName:@"canvas_fragment"];
    MTLRenderPipelineColorAttachmentDescriptor *color = pipeline.colorAttachments[0];
    color.pixelFormat = kFramePixels;
    color.blendingEnabled = YES;
    color.sourceRGBBlendFactor = MTLBlendFactorSourceAlpha;
    color.destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
    color.sourceAlphaBlendFactor = MTLBlendFactorOne;
    color.destinationAlphaBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
    gCanvasPipeline = [gDevice newRenderPipelineStateWithDescriptor:pipeline error:&error];
    if(gCanvasPipeline == nil) {
      SGLFail(@"The canvas pipeline was refused", error);
      return 0;
    }

    gNearest = SGLSampler(MTLSamplerMinMagFilterNearest);
    gLinear = SGLSampler(MTLSamplerMinMagFilterLinear);
    gNoTexture = SGLNewTexture(MTLPixelFormatRGBA8Unorm, 1, 1, MTLTextureUsageShaderRead);
    gFramesLeft = dispatch_semaphore_create(FRAMES_IN_FLIGHT);
    return gNoTexture != nil;
  }
}

void sgl_metal_stop(void) {
  @autoreleasepool {
    if(gCommands != nil) sgl_metal_end_frame(NULL, 0);
    // A semaphore has to be back to its first value to be freed.
    if(gFramesLeft != nil) {
      for(int i = 0; i < FRAMES_IN_FLIGHT; i++) dispatch_semaphore_wait(gFramesLeft, DISPATCH_TIME_FOREVER);
      for(int i = 0; i < FRAMES_IN_FLIGHT; i++) dispatch_semaphore_signal(gFramesLeft);
    }
    for(int i = 0; i < FRAMES_IN_FLIGHT; i++) gVertices[i] = nil;
    gFramesLeft = nil;
    gOffscreen = nil;
    gLayer = nil;
    gNoTexture = nil;
    gNearest = nil;
    gLinear = nil;
    gCanvasPipeline = nil;
    gQueue = nil;
    gDevice = nil;
  }
}

void sgl_metal_set_layer(void *layer) {
  @autoreleasepool {
    gLayer = (__bridge CAMetalLayer *)layer;
    gLayer.device = gDevice;
    gLayer.pixelFormat = kFramePixels;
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
    gTarget = gDrawable.texture;
  }
  if(gTarget == nil) {
    if((int)gOffscreen.width != gWidth || (int)gOffscreen.height != gHeight)
      gOffscreen = SGLNewTexture(kFramePixels, gWidth, gHeight, MTLTextureUsageRenderTarget);
    gTarget = gOffscreen;
  } else {
    gOffscreen = nil;
  }
  return gTarget != nil;
}

int sgl_metal_begin_frame(int readable) {
  @autoreleasepool {
    if(gDevice == nil || gCommands != nil) return 0;
    if(!SGLFindTarget(readable != 0)) return 0;
    dispatch_semaphore_wait(gFramesLeft, DISPATCH_TIME_FOREVER);
    gFrame = (gFrame + 1) % FRAMES_IN_FLIGHT;
    gVerticesUsed = 0;
    gClippedAway = NO;
    gCommands = [gQueue commandBuffer];

    MTLRenderPassDescriptor *pass = [MTLRenderPassDescriptor renderPassDescriptor];
    pass.colorAttachments[0].texture = gTarget;
    pass.colorAttachments[0].loadAction = MTLLoadActionClear;
    pass.colorAttachments[0].storeAction = MTLStoreActionStore;
    pass.colorAttachments[0].clearColor = MTLClearColorMake(0, 0, 0, 1);
    gEncoder = [gCommands renderCommandEncoderWithDescriptor:pass];
    [gEncoder setRenderPipelineState:gCanvasPipeline];
    for(NSUInteger slot = 0; slot < TEXTURE_SLOTS; slot++) {
      [gEncoder setFragmentTexture:gNoTexture atIndex:slot];
      [gEncoder setFragmentSamplerState:gNearest atIndex:slot];
    }
    return 1;
  }
}

int sgl_metal_end_frame(uint8_t *rgba, int length) {
  @autoreleasepool {
    if(gCommands == nil) return 0;
    [gEncoder endEncoding];

    NSUInteger width = gTarget.width;
    NSUInteger height = gTarget.height;
    // Rows of a buffer that a texture is copied to are aligned on every device.
    NSUInteger rowBytes = (width * 4 + 255) / 256 * 256;
    id<MTLBuffer> pixels = nil;
    if(rgba != NULL && (NSUInteger)length == width * height * 4) {
      pixels = [gDevice newBufferWithLength:rowBytes * height options:MTLResourceStorageModeShared];
      id<MTLBlitCommandEncoder> blit = [gCommands blitCommandEncoder];
      [blit copyFromTexture:gTarget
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
    [gCommands addCompletedHandler:^(id<MTLCommandBuffer> commands) {
      if(commands.error != nil) NSLog(@"SGL: a frame failed on the GPU: %@", commands.error);
      dispatch_semaphore_signal(framesLeft);
    }];
    if(gDrawable != nil) [gCommands presentDrawable:gDrawable];
    [gCommands commit];

    int done = rgba == NULL;
    if(rgba != NULL && pixels == nil) SGLFail(@"The size of the frame changed", nil);
    if(pixels != nil) {
      [gCommands waitUntilCompleted];
      if(gCommands.error != nil) {
        SGLFail(@"The frame could not be read", gCommands.error);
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
    gEncoder = nil;
    gCommands = nil;
    gDrawable = nil;
    gTarget = nil;
    return done;
  }
}

int sgl_metal_max_texture_size(void) {
  @autoreleasepool {
    return [gDevice supportsFamily:MTLGPUFamilyApple3] || [gDevice supportsFamily:MTLGPUFamilyMac2] ? 16384 : 8192;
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

void *sgl_metal_create_texture(int width, int height, const uint8_t *rgba, int linear) {
  @autoreleasepool {
    SGLTexture *result = [SGLTexture new];
    result.texture = SGLNewTexture(MTLPixelFormatRGBA8Unorm, width, height, MTLTextureUsageShaderRead);
    result.linear = linear != 0;
    if(result.texture == nil) return NULL;
    void *handle = (void *)CFBridgingRetain(result);
    if(rgba != NULL) {
      sgl_metal_update_texture(handle, 0, 0, width, height, rgba);
    } else {
      uint8_t *transparent = calloc((size_t)width * (size_t)height, 4);
      sgl_metal_update_texture(handle, 0, 0, width, height, transparent);
      free(transparent);
    }
    return handle;
  }
}

void *sgl_metal_load_texture(const uint8_t *file, int length, int linear, int *size) {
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

    SGLTexture *result = [SGLTexture new];
    result.linear = linear != 0;
    result.texture = SGLNewTexture(MTLPixelFormatRGBA8Unorm, (int)pixels.width, (int)pixels.height, MTLTextureUsageShaderRead);
    [result.texture replaceRegion:MTLRegionMake2D(0, 0, pixels.width, pixels.height)
                      mipmapLevel:0
                        withBytes:pixels.data
                      bytesPerRow:pixels.rowBytes];
    free(pixels.data);
    if(result.texture == nil) return NULL;
    size[0] = (int)pixels.width;
    size[1] = (int)pixels.height;
    return (void *)CFBridgingRetain(result);
  }
}

void sgl_metal_delete_texture(void *texture) {
  if(texture != NULL) CFRelease(texture);
}

void sgl_metal_canvas_vertices(const float *vertices, int length) {
  @autoreleasepool {
    if(gEncoder == nil || length <= 0) return;
    NSUInteger bytes = (NSUInteger)length * sizeof(float);
    // An offset is a multiple of 256 on every device.
    NSUInteger offset = (gVerticesUsed + 255) / 256 * 256;
    if(offset + bytes > gVertices[gFrame].length) {
      // What was drawn already keeps the buffer it is in.
      NSUInteger capacity = MAX(MAX(gVertices[gFrame].length * 2, bytes), (NSUInteger)256 * 1024);
      gVertices[gFrame] = [gDevice newBufferWithLength:capacity options:MTLResourceStorageModeShared];
      offset = 0;
    }
    memcpy((uint8_t *)gVertices[gFrame].contents + offset, vertices, bytes);
    gVerticesUsed = offset + bytes;
    [gEncoder setVertexBuffer:gVertices[gFrame] offset:offset atIndex:0];
  }
}

void sgl_metal_canvas_texture(int slot, void *handle) {
  @autoreleasepool {
    if(gEncoder == nil || handle == NULL || slot < 1 || slot > TEXTURE_SLOTS) return;
    SGLTexture *texture = (__bridge SGLTexture *)handle;
    [gEncoder setFragmentTexture:texture.texture atIndex:(NSUInteger)slot - 1];
    [gEncoder setFragmentSamplerState:texture.linear ? gLinear : gNearest atIndex:(NSUInteger)slot - 1];
  }
}

void sgl_metal_canvas_draw(int first, int count) {
  @autoreleasepool {
    if(gEncoder == nil || gClippedAway || count <= 0) return;
    [gEncoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:(NSUInteger)first vertexCount:(NSUInteger)count];
  }
}

void sgl_metal_canvas_clip(int left, int top, int right, int bottom) {
  @autoreleasepool {
    if(gEncoder == nil) return;
    NSUInteger x0 = (NSUInteger)MAX(0, left);
    NSUInteger y0 = (NSUInteger)MAX(0, top);
    NSUInteger x1 = MIN((NSUInteger)MAX(0, right), gTarget.width);
    NSUInteger y1 = MIN((NSUInteger)MAX(0, bottom), gTarget.height);
    // Metal has no empty scissor rectangle.
    gClippedAway = x1 <= x0 || y1 <= y0;
    if(!gClippedAway) [gEncoder setScissorRect:(MTLScissorRect){x0, y0, x1 - x0, y1 - y0}];
  }
}
