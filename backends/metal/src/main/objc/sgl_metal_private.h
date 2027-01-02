// What the files that draw with Metal share, which is in sgl_metal.m.
#ifndef SGL_METAL_PRIVATE_H
#define SGL_METAL_PRIVATE_H

#import <Foundation/Foundation.h>
#import <Metal/Metal.h>

#include "sgl_metal.h"

// Textures that a draw can mix.
enum { SGL_TEXTURE_SLOTS = 8 };

// What frames, and what is drawn to then draw them, are made of.
static const MTLPixelFormat SGLFramePixels = MTLPixelFormatBGRA8Unorm;
static const MTLPixelFormat SGLDepthPixels = MTLPixelFormatDepth32Float;

@interface SGLTexture : NSObject
@property(nonatomic, strong) id<MTLTexture> texture;
@property(nonatomic, strong) id<MTLSamplerState> sampler;
@end

// For the shaders of shapes: SLOTS are the arguments of a fragment function that
// has the textures, and TEXEL reads the one of a slot into texel.
#define SGL_SLOTS_SHADER                                                                                 \
  @"#define SLOT(n) texture2d<float> t##n [[texture(n)]], sampler s##n [[sampler(n)]]\n"                 \
   "#define SLOTS SLOT(0), SLOT(1), SLOT(2), SLOT(3), SLOT(4), SLOT(5), SLOT(6), SLOT(7)\n"              \
   "#define SAMPLE(n, uv) case n + 1: texel = t##n.sample(s##n, uv, level(0)); break;\n"                 \
   "#define TEXEL(slot, uv) switch(slot) { SAMPLE(0, uv) SAMPLE(1, uv) SAMPLE(2, uv) SAMPLE(3, uv) \\\n" \
   "    SAMPLE(4, uv) SAMPLE(5, uv) SAMPLE(6, uv) SAMPLE(7, uv) }\n"

extern id<MTLDevice> sglDevice;
// Of the frame being drawn, nil outside one.
extern id<MTLCommandBuffer> sglCommands;
// What it is drawn to in the end.
extern id<MTLTexture> sglTarget;
// Of the pass being drawn, nil between two.
extern id<MTLRenderCommandEncoder> sglEncoder;
extern BOOL sglHasDepth;

// Sets what sgl_metal_error() says.
void SGLFail(NSString *what, NSError *error);

// These return nil when they fail, for the reason given to SGLFail().
id<MTLLibrary> SGLNewLibrary(NSString *source);
// Its label is what it is said to be for.
id<MTLRenderPipelineState> SGLNewPipeline(MTLRenderPipelineDescriptor *pipeline);
id<MTLTexture> SGLNewTexture(MTLPixelFormat format, int width, int height, BOOL mipmaps, MTLTextureUsage usage);

// Starts a pass, instead of the one being drawn. Its slots have no textures.
void SGLStartPass(MTLRenderPassDescriptor *pass);

// Has the pass being drawn be the one of the screen, with a depth buffer if it
// needs one. The first of a frame clears it. Others go on over what was drawn,
// with a depth buffer that is cleared. Returns NO when there is no frame.
BOOL SGLStartScreen(BOOL depth);
// Has the screen cleared to that color, whatever was drawn to it.
void SGLClearScreen(MTLClearColor color);

// Draws the vertices of a buffer, or with nil the ones of the last
// sgl_metal_vertices().
void SGLSetVertices(id<MTLBuffer> vertices);

#endif
