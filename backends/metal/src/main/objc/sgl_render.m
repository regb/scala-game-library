#import <Foundation/Foundation.h>
#import <Metal/Metal.h>

#include "sgl_metal_private.h"
#include "sgl_render.h"

@interface SGLMesh : NSObject
@property(nonatomic, strong) id<MTLBuffer> vertices;
@property(nonatomic, strong) id<MTLBuffer> indices;
@property(nonatomic, assign) NSUInteger indexCount;
@property(nonatomic, assign) MTLIndexType indexType;
@end
@implementation SGLMesh
@end

// The same as what OpenGLRenderer draws with, in the language of Metal.
static NSString *const kShaders =
    @"#include <metal_stdlib>\n"
     "using namespace metal;\n"
    SGL_SLOTS_SHADER

     // Depths of OpenGL are from -w to w.
     "float4 projected(float4 p) { return float4(p.xy, (p.z + p.w) * 0.5, p.w); }\n"

     // Shapes.

     "struct Shape2D { packed_float2 position; packed_float4 color; packed_float2 uv; float slot; };\n"
     "struct Shape3D { packed_float3 position; packed_float4 color; packed_float2 uv; float slot; };\n"
     "struct Placement { float4 place; float4 color; };\n"
     // The color of the fog with how much of it a unit of distance adds, and the
     // position of the camera with where it starts.
     "struct Fog { float4 color; float4 start; float4 unused[2]; };\n"
     "struct View { float4x4 matrix; Fog fog; };\n"
     "struct ShapePixel {\n"
     "  float4 position [[position]];\n"
     "  float4 color;\n"
     "  float2 uv;\n"
     "  float slot [[flat]];\n"
     "  float3 world;\n"
     "};\n"
     "float fog_at(constant Fog &fog, float3 world) {\n"
     "  return saturate((distance(world, fog.start.xyz) - fog.start.w) * fog.color.w);\n"
     "}\n"
     "vertex ShapePixel shape_2d_vertex(uint id [[vertex_id]], const device Shape2D *shapes [[buffer(0)]],\n"
     "    constant Placement &placement [[buffer(1)]]) {\n"
     "  Shape2D v = shapes[id];\n"
     "  float4 position = float4(float2(v.position) * placement.place.xy + placement.place.zw, 0, 1);\n"
     "  return { position, float4(v.color) * placement.color, v.uv, v.slot, float3(0) };\n"
     "}\n"
     "vertex ShapePixel shape_3d_vertex(uint id [[vertex_id]], const device Shape3D *shapes [[buffer(0)]],\n"
     "    constant View &view [[buffer(1)]]) {\n"
     "  Shape3D v = shapes[id];\n"
     "  return { projected(view.matrix * float4(v.position, 1)), v.color, v.uv, v.slot, v.position };\n"
     "}\n"
     // Colors come out multiplied by their alpha. Shapes that are added to what
     // is behind them have none left.
     "#define SHAPE_COLOR \\\n"
     "  int slot = int(in.slot + 0.5); \\\n"
     "  float covers = slot >= 16 ? 0 : 1; \\\n"
     "  if(slot >= 16) slot -= 16; \\\n"
     "  float4 texel = float4(1); \\\n"
     "  TEXEL(slot, in.uv) \\\n"
     "  float4 color = texel * in.color;\n"
     "fragment float4 shape_2d_fragment(ShapePixel in [[stage_in]], SLOTS) {\n"
     "  SHAPE_COLOR\n"
     "  return float4(color.rgb * color.a, color.a * covers);\n"
     "}\n"
     "fragment float4 shape_3d_fragment(ShapePixel in [[stage_in]], SLOTS, constant View &view [[buffer(1)]]) {\n"
     "  SHAPE_COLOR\n"
     "  float fog = fog_at(view.fog, in.world);\n"
     // The ones that are added fade away instead.
     "  color = float4(mix(color.rgb, view.fog.color.rgb, fog * covers), color.a * (1 - fog * (1 - covers)));\n"
     "  return float4(color.rgb * color.a, color.a * covers);\n"
     "}\n"

     // The glow. Textures that are drawn have their first row at the top.

     "struct GlowPixel { float4 position [[position]]; float2 uv; };\n"
     "constexpr sampler smooth(filter::linear, address::clamp_to_edge);\n"
     "vertex GlowPixel glow_vertex(uint id [[vertex_id]]) {\n"
     "  float2 at = float2(id == 1 ? 3 : -1, id == 2 ? 3 : -1);\n"
     "  return { float4(at, 0, 1), float2(at.x, -at.y) * 0.5 + 0.5 };\n"
     "}\n"
     "float3 excess(texture2d<float> scene, float2 uv, float threshold) {\n"
     "  float3 c = scene.sample(smooth, uv).rgb;\n"
     "  float most = max3(c.r, c.g, c.b);\n"
     "  return c * max(0.0, most - threshold) / max(most, 0.001);\n"
     "}\n"
     "fragment float4 bright_fragment(GlowPixel in [[stage_in]], texture2d<float> scene [[texture(0)]],\n"
     "    constant float4 &values [[buffer(0)]]) {\n"
     "  float2 o = values.xy;\n"
     "  float3 sum = excess(scene, in.uv + o, values.z) + excess(scene, in.uv - o, values.z)\n"
     "      + excess(scene, in.uv + float2(o.x, -o.y), values.z) + excess(scene, in.uv + float2(-o.x, o.y), values.z);\n"
     "  return float4(sum * 0.25, 1);\n"
     "}\n"
     "fragment float4 blur_fragment(GlowPixel in [[stage_in]], texture2d<float> image [[texture(0)]],\n"
     "    constant float4 &values [[buffer(0)]]) {\n"
     "  float2 o = values.xy;\n"
     "  float3 c = image.sample(smooth, in.uv).rgb * 0.227;\n"
     "  c += (image.sample(smooth, in.uv + o * 1.385).rgb + image.sample(smooth, in.uv - o * 1.385).rgb) * 0.316;\n"
     "  c += (image.sample(smooth, in.uv + o * 3.231).rgb + image.sample(smooth, in.uv - o * 3.231).rgb) * 0.0703;\n"
     "  return float4(c, 1);\n"
     "}\n"
     "fragment float4 join_fragment(GlowPixel in [[stage_in]], texture2d<float> scene [[texture(0)]],\n"
     "    texture2d<float> glow [[texture(1)]], constant float4 &values [[buffer(0)]]) {\n"
     "  return float4(scene.sample(smooth, in.uv).rgb + glow.sample(smooth, in.uv).rgb * values.x, 1);\n"
     "}\n"

     // Meshes.

     "struct MeshVertex { packed_float3 position; packed_float3 normal; packed_float2 uv; };\n"
     // Where the image is in the texture, as an offset and a scale; the bounds
     // its coordinates are clamped to; the linear base color with its alpha; then
     // the alpha below which nothing is drawn, and 1 for an image that repeats.
     "struct Material { float4 region; float4 bounds; float4 tint; float4 options; };\n"
     "struct Drawing { float4x4 mvp; float4x4 model; Material material; float emissive; };\n"
     // The ambient color; the direction toward the sun; its color with the bias
     // of the depths of its shadows, negative without any. Then, for each light
     // that has a place, its position with its range, 0 when there is none, and
     // its color. Then how the sun sees the world.
     "struct Scene {\n"
     "  float4 ambient, sun_direction, sun_color, unused;\n"
     "  float4 point_positions[4];\n"
     "  float4 point_colors[4];\n"
     "  float4x4 sun_view;\n"
     "  Fog fog;\n"
     "  float lit;\n"
     "};\n"
     "struct MeshPixel { float4 position [[position]]; float3 normal; float2 uv; float3 world; float3 shadow; };\n"
     "vertex MeshPixel mesh_vertex(uint id [[vertex_id]], const device MeshVertex *vertices [[buffer(0)]],\n"
     "    constant Drawing &drawing [[buffer(1)]], constant Scene &scene [[buffer(2)]]) {\n"
     "  MeshVertex v = vertices[id];\n"
     "  float4 position = float4(v.position, 1);\n"
     "  float4 world = drawing.model * position;\n"
     // The inverse of the transposed matrix, but for the scale.
     "  float3 a = drawing.model[0].xyz, b = drawing.model[1].xyz, c = drawing.model[2].xyz;\n"
     "  float3x3 normals = float3x3(cross(b, c), cross(c, a), cross(a, b));\n"
     "  float turned = dot(a, normals[0]) < 0 ? -1 : 1;\n"
     "  return {\n"
     "    projected(drawing.mvp * position), normalize(normals * float3(v.normal) * turned), v.uv, world.xyz,\n"
     "    (scene.sun_view * world).xyz\n"
     "  };\n"
     "}\n"
     "float3 to_linear(float3 c) {\n"
     "  return mix(c / 12.92, pow((c + 0.055) / 1.055, float3(2.4)), step(float3(0.04045), c));\n"
     "}\n"
     "float3 to_srgb(float3 c) {\n"
     "  return mix(12.92 * c, 1.055 * pow(c, float3(1 / 2.4)) - 0.055, step(float3(0.0031308), c));\n"
     "}\n"
     "float4 material_texel(constant Material &material, float2 at, texture2d<float> image, sampler reading) {\n"
     "  float2 uv = material.region.xy + at * material.region.zw;\n"
     "  if(material.options.y == 0) uv = clamp(uv, material.bounds.xy, material.bounds.zw);\n"
     "  return image.sample(reading, uv);\n"
     "}\n"
     "bool cut_out(constant Material &material, float4 texel) {\n"
     "  return texel.a * material.tint.w < material.options.x;\n"
     "}\n"
     // How much of the sun reaches a surface whose normal makes `facing` with the
     // direction toward it.
     "float sun_visibility(constant Scene &scene, float3 shadow, float facing, depth2d<float> shadow_map) {\n"
     "  constexpr sampler nearest(filter::nearest, address::clamp_to_edge);\n"
     "  float bias = scene.sun_color.w;\n"
     "  if(bias < 0) return 1;\n"
     "  float3 uvz = shadow * 0.5 + 0.5;\n"
     // Outside of the shadow cube, nothing is shadowed.
     "  if(any(uvz < 0) || any(uvz > 1)) return 1;\n"
     "  uvz.y = 1 - uvz.y;\n"
     "  float2 texel = 1 / float2(shadow_map.get_width(), shadow_map.get_height());\n"
     // Across a texel of the map, a surface at an angle to the sun goes deeper by
     // the tangent of the angle, in texels of depth, since the map is a cube. The
     // samples reach a texel and a half away. The slope is limited to the one of
     // about 84 degrees.
     "  float slope = min(sqrt(max(0.0, 1 - facing * facing)) / facing, 10.0);\n"
     "  float depth = uvz.z - bias - 1.5 * slope * texel.x;\n"
     "  float visible = 0;\n"
     "  for(int y = -1; y <= 1; ++y)\n"
     "    for(int x = -1; x <= 1; ++x)\n"
     "      visible += step(depth, shadow_map.sample(nearest, uvz.xy + texel * float2(x, y), level(0)));\n"
     "  return visible / 9;\n"
     "}\n"
     "float3 scene_light(constant Scene &scene, MeshPixel in, float3 normal, depth2d<float> shadow_map) {\n"
     "  float3 light = scene.ambient.rgb;\n"
     "  float facing = dot(normal, scene.sun_direction.xyz);\n"
     "  if(facing > 0) light += scene.sun_color.rgb * facing * sun_visibility(scene, in.shadow, facing, shadow_map);\n"
     "  for(int i = 0; i < 4; ++i) {\n"
     "    float range = scene.point_positions[i].w;\n"
     "    if(range <= 0) break;\n"
     "    float3 to_light = scene.point_positions[i].xyz - in.world;\n"
     "    float away = length(to_light);\n"
     "    if(away >= range) continue;\n"
     "    float fade = 1 - away / range;\n"
     "    float lambert = max(dot(normal, to_light / max(away, 0.00001)), 0.0);\n"
     "    light += scene.point_colors[i].rgb * (lambert * fade * fade);\n"
     "  }\n"
     "  return light;\n"
     "}\n"
     "fragment float4 mesh_fragment(MeshPixel in [[stage_in]], constant Drawing &drawing [[buffer(1)]],\n"
     "    constant Scene &scene [[buffer(2)]], texture2d<float> image [[texture(0)]], sampler reading [[sampler(0)]],\n"
     "    depth2d<float> shadow_map [[texture(8)]]) {\n"
     "  float4 texel = material_texel(drawing.material, in.uv, image, reading);\n"
     "  if(cut_out(drawing.material, texel)) discard_fragment();\n"
     "  float3 normal = normalize(in.normal);\n"
     "  float3 color = texel.rgb;\n"
     "  float3 tint = drawing.material.tint.rgb;\n"
     "  if(scene.lit > 0) {\n"
     "    float3 light = max(float3(drawing.emissive), scene_light(scene, in, normal, shadow_map));\n"
     "    color = to_srgb(to_linear(color) * tint * light);\n"
     "  } else {\n"
     "    float diffuse = max(dot(normal, normalize(float3(-0.5, 0.4, 1))), 0.0);\n"
     "    float light = max(drawing.emissive, 0.18 + diffuse * 0.9);\n"
     // A white base color leaves the image as it is.
     "    if(any(tint != 1)) color = to_srgb(to_linear(color) * tint);\n"
     "    color *= light;\n"
     "  }\n"
     // Over the color as it is shown, so that all of the fog is its color.
     "  return float4(mix(color, scene.fog.color.rgb, fog_at(scene.fog, in.world)), 1);\n"
     "}\n"

     // Shadows, which are depths alone.

     "struct ShadowPixel { float4 position [[position]]; float2 uv; };\n"
     "vertex ShadowPixel shadow_vertex(uint id [[vertex_id]], const device MeshVertex *vertices [[buffer(0)]],\n"
     "    constant float4x4 &model [[buffer(1)]], constant float4x4 &sun_view [[buffer(2)]]) {\n"
     "  MeshVertex v = vertices[id];\n"
     "  return { projected(sun_view * (model * float4(v.position, 1))), v.uv };\n"
     "}\n"
     "fragment void cutout_shadow_fragment(ShadowPixel in [[stage_in]], constant Material &material [[buffer(1)]],\n"
     "    texture2d<float> image [[texture(0)]], sampler reading [[sampler(0)]]) {\n"
     "  if(cut_out(material, material_texel(material, in.uv, image, reading))) discard_fragment();\n"
     "}\n";

// The sizes that the glow is drawn at are a part of the one of the screen.
enum { GLOW_DIVISOR = 4, GLOW_BLURS = 2 };

// What is drawn on the screen is for a pass without a depth buffer, and for one
// with it.
static id<MTLRenderPipelineState> gShapes2D[2];
static id<MTLRenderPipelineState> gJoin[2];
static id<MTLRenderPipelineState> gBright;
static id<MTLRenderPipelineState> gBlur;
static id<MTLRenderPipelineState> gShapes3D;
static id<MTLRenderPipelineState> gMesh;
static id<MTLRenderPipelineState> gShadow;
static id<MTLRenderPipelineState> gCutoutShadow;

// What is drawn over everything, what hides what is behind it, and what is
// hidden but hides nothing.
static id<MTLDepthStencilState> gOver;
static id<MTLDepthStencilState> gHiding;
static id<MTLDepthStencilState> gHidden;

static MTLClearColor gBackground;
static BOOL gGlowing;
// The world, then what glows, twice, to blur it from one to the other.
static id<MTLTexture> gGlow[3];

static id<MTLTexture> gShadowMap;
// For the shader when there are no shadows. It does not read it.
static id<MTLTexture> gNoShadowMap;

static id<MTLDepthStencilState> SGLNewDepth(MTLCompareFunction compare, BOOL write) {
  MTLDepthStencilDescriptor *descriptor = [MTLDepthStencilDescriptor new];
  descriptor.depthCompareFunction = compare;
  descriptor.depthWriteEnabled = write;
  return [sglDevice newDepthStencilStateWithDescriptor:descriptor];
}

int sgl_render_start(void) {
  @autoreleasepool {
    id<MTLLibrary> library = SGLNewLibrary(kShaders);
    if(library == nil) return 0;
    id<MTLRenderPipelineState> (^pipeline)(NSString *, NSString *, NSString *, BOOL, BOOL, BOOL) =
        ^(NSString *label, NSString *vertex, NSString *fragment, BOOL color, BOOL blended, BOOL depth) {
          MTLRenderPipelineDescriptor *descriptor = [MTLRenderPipelineDescriptor new];
          descriptor.label = label;
          descriptor.vertexFunction = [library newFunctionWithName:vertex];
          if(fragment != nil) descriptor.fragmentFunction = [library newFunctionWithName:fragment];
          if(depth) descriptor.depthAttachmentPixelFormat = SGLDepthPixels;
          MTLRenderPipelineColorAttachmentDescriptor *attachment = descriptor.colorAttachments[0];
          if(color) attachment.pixelFormat = SGLFramePixels;
          attachment.blendingEnabled = blended;
          attachment.sourceRGBBlendFactor = MTLBlendFactorOne;
          attachment.sourceAlphaBlendFactor = MTLBlendFactorOne;
          attachment.destinationRGBBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
          attachment.destinationAlphaBlendFactor = MTLBlendFactorOneMinusSourceAlpha;
          return SGLNewPipeline(descriptor);
        };
    for(int depth = 0; depth < 2; depth++) {
      gShapes2D[depth] = pipeline(@"shapes in 2D", @"shape_2d_vertex", @"shape_2d_fragment", YES, YES, depth);
      gJoin[depth] = pipeline(@"the glow", @"glow_vertex", @"join_fragment", YES, NO, depth);
      if(gShapes2D[depth] == nil || gJoin[depth] == nil) return 0;
    }
    gBright = pipeline(@"what glows", @"glow_vertex", @"bright_fragment", YES, NO, NO);
    gBlur = pipeline(@"the blur", @"glow_vertex", @"blur_fragment", YES, NO, NO);
    gShapes3D = pipeline(@"shapes in 3D", @"shape_3d_vertex", @"shape_3d_fragment", YES, YES, YES);
    gMesh = pipeline(@"meshes", @"mesh_vertex", @"mesh_fragment", YES, NO, YES);
    gShadow = pipeline(@"shadows", @"shadow_vertex", nil, NO, NO, YES);
    gCutoutShadow = pipeline(@"shadows of cutouts", @"shadow_vertex", @"cutout_shadow_fragment", NO, NO, YES);
    if(gBright == nil || gBlur == nil || gShapes3D == nil || gMesh == nil || gShadow == nil || gCutoutShadow == nil) return 0;

    gOver = SGLNewDepth(MTLCompareFunctionAlways, NO);
    gHiding = SGLNewDepth(MTLCompareFunctionLess, YES);
    gHidden = SGLNewDepth(MTLCompareFunctionLess, NO);
    gNoShadowMap = SGLNewTexture(SGLDepthPixels, 1, 1, NO, MTLTextureUsageRenderTarget | MTLTextureUsageShaderRead);
    gGlowing = NO;
    return gNoShadowMap != nil;
  }
}

void sgl_render_stop(void) {
  @autoreleasepool {
    for(int depth = 0; depth < 2; depth++) gShapes2D[depth] = gJoin[depth] = nil;
    gBright = gBlur = gShapes3D = gMesh = gShadow = gCutoutShadow = nil;
    gOver = gHiding = gHidden = nil;
    for(int i = 0; i < 3; i++) gGlow[i] = nil;
    gShadowMap = gNoShadowMap = nil;
  }
}

void sgl_render_clear(float red, float green, float blue, float alpha) {
  @autoreleasepool {
    gBackground = MTLClearColorMake(red, green, blue, alpha);
    SGLClearScreen(gBackground);
  }
}

void sgl_render_shapes_2d_begin(void) {
  @autoreleasepool {
    if(!gGlowing && !SGLStartScreen(NO)) return;
    static const float unchanged[8] = {1, 1, 0, 0, 1, 1, 1, 1};
    [sglEncoder setRenderPipelineState:gShapes2D[sglHasDepth]];
    [sglEncoder setDepthStencilState:gOver];
    sgl_render_placement(unchanged);
  }
}

void sgl_render_placement(const float *placement) { [sglEncoder setVertexBytes:placement length:8 * sizeof(float) atIndex:1]; }

static id<MTLBuffer> SGLNewBuffer(const void *data, NSUInteger length) {
  // There are no empty buffers.
  id<MTLBuffer> buffer = [sglDevice newBufferWithLength:MAX(length, (NSUInteger)1) options:MTLResourceStorageModeShared];
  if(buffer == nil) SGLFail(@"There is no memory for a buffer", nil);
  else if(length > 0) memcpy(buffer.contents, data, length);
  return buffer;
}

void *sgl_render_create_shapes(const float *vertices, int length) {
  @autoreleasepool {
    id<MTLBuffer> buffer = SGLNewBuffer(vertices, (NSUInteger)length * sizeof(float));
    return buffer == nil ? NULL : (void *)CFBridgingRetain(buffer);
  }
}

void sgl_render_shapes(void *shapes) {
  @autoreleasepool {
    SGLSetVertices((__bridge id<MTLBuffer>)shapes);
  }
}

static MTLRenderPassDescriptor *SGLColorPass(id<MTLTexture> texture, MTLLoadAction load) {
  MTLRenderPassDescriptor *pass = [MTLRenderPassDescriptor renderPassDescriptor];
  pass.colorAttachments[0].texture = texture;
  pass.colorAttachments[0].loadAction = load;
  pass.colorAttachments[0].storeAction = MTLStoreActionStore;
  pass.colorAttachments[0].clearColor = gBackground;
  return pass;
}

int sgl_render_glow_begin(void) {
  @autoreleasepool {
    if(sglCommands == nil) return 1;
    int width = (int)sglTarget.width;
    int height = (int)sglTarget.height;
    if((int)gGlow[0].width != width || (int)gGlow[0].height != height) {
      MTLTextureUsage usage = MTLTextureUsageRenderTarget | MTLTextureUsageShaderRead;
      gGlow[0] = SGLNewTexture(SGLFramePixels, width, height, NO, usage);
      for(int i = 1; i < 3; i++) gGlow[i] = SGLNewTexture(SGLFramePixels, MAX(1, width / GLOW_DIVISOR), MAX(1, height / GLOW_DIVISOR), NO, usage);
      if(gGlow[0] == nil || gGlow[1] == nil || gGlow[2] == nil) {
        gGlow[0] = nil;
        return 0;
      }
    }
    SGLStartPass(SGLColorPass(gGlow[0], MTLLoadActionClear));
    gGlowing = YES;
    return 1;
  }
}

// Covers the pass that was started with a texture.
static void SGLDrawGlow(id<MTLRenderPipelineState> pipeline, id<MTLTexture> from, float a, float b, float c) {
  float values[4] = {a, b, c, 0};
  [sglEncoder setRenderPipelineState:pipeline];
  [sglEncoder setFragmentTexture:from atIndex:0];
  [sglEncoder setFragmentBytes:values length:sizeof(values) atIndex:0];
  [sglEncoder drawPrimitives:MTLPrimitiveTypeTriangle vertexStart:0 vertexCount:3];
}

void sgl_render_glow_end(float threshold, float intensity) {
  @autoreleasepool {
    if(!gGlowing) return;
    gGlowing = NO;
    if(sglCommands == nil) return;
    SGLStartPass(SGLColorPass(gGlow[1], MTLLoadActionDontCare));
    SGLDrawGlow(gBright, gGlow[0], 1.0f / gGlow[0].width, 1.0f / gGlow[0].height, threshold);
    for(int i = 1; i <= GLOW_BLURS; i++) {
      SGLStartPass(SGLColorPass(gGlow[2], MTLLoadActionDontCare));
      SGLDrawGlow(gBlur, gGlow[1], (float)i / gGlow[1].width, 0, 0);
      SGLStartPass(SGLColorPass(gGlow[1], MTLLoadActionDontCare));
      SGLDrawGlow(gBlur, gGlow[2], 0, (float)i / gGlow[1].height, 0);
    }
    if(!SGLStartScreen(NO)) return;
    [sglEncoder setDepthStencilState:gOver];
    [sglEncoder setFragmentTexture:gGlow[1] atIndex:1];
    SGLDrawGlow(gJoin[sglHasDepth], gGlow[0], intensity, 0, 0);
  }
}

void *sgl_render_create_mesh(const float *vertices, int length, const void *indices, int count, int index_size) {
  @autoreleasepool {
    SGLMesh *mesh = [SGLMesh new];
    mesh.vertices = SGLNewBuffer(vertices, (NSUInteger)length * sizeof(float));
    mesh.indices = SGLNewBuffer(indices, (NSUInteger)count * (NSUInteger)index_size);
    mesh.indexCount = (NSUInteger)count;
    mesh.indexType = index_size == 4 ? MTLIndexTypeUInt32 : MTLIndexTypeUInt16;
    return mesh.vertices == nil || mesh.indices == nil ? NULL : (void *)CFBridgingRetain(mesh);
  }
}

static void SGLDrawMesh(void *handle) {
  SGLMesh *mesh = (__bridge SGLMesh *)handle;
  if(mesh.indexCount == 0) return;
  SGLSetVertices(mesh.vertices);
  [sglEncoder drawIndexedPrimitives:MTLPrimitiveTypeTriangle
                         indexCount:mesh.indexCount
                          indexType:mesh.indexType
                        indexBuffer:mesh.indices
                  indexBufferOffset:0];
}

int sgl_render_create_shadow_map(int resolution) {
  @autoreleasepool {
    gShadowMap = SGLNewTexture(SGLDepthPixels, resolution, resolution, NO, MTLTextureUsageRenderTarget | MTLTextureUsageShaderRead);
    return gShadowMap != nil;
  }
}

void sgl_render_delete_shadow_map(void) {
  @autoreleasepool {
    gShadowMap = nil;
  }
}

void sgl_render_shadows_begin(const float *light) {
  @autoreleasepool {
    if(sglCommands == nil || gShadowMap == nil) return;
    MTLRenderPassDescriptor *pass = [MTLRenderPassDescriptor renderPassDescriptor];
    pass.depthAttachment.texture = gShadowMap;
    pass.depthAttachment.loadAction = MTLLoadActionClear;
    pass.depthAttachment.storeAction = MTLStoreActionStore;
    pass.depthAttachment.clearDepth = 1;
    SGLStartPass(pass);
    [sglEncoder setDepthStencilState:gHiding];
    [sglEncoder setVertexBytes:light length:16 * sizeof(float) atIndex:2];
  }
}

void sgl_render_shadow(void *mesh, const float *model) {
  @autoreleasepool {
    [sglEncoder setRenderPipelineState:gShadow];
    [sglEncoder setVertexBytes:model length:16 * sizeof(float) atIndex:1];
    SGLDrawMesh(mesh);
  }
}

void sgl_render_cutout_shadow(void *mesh, void *texture, const float *material, const float *model) {
  @autoreleasepool {
    [sglEncoder setRenderPipelineState:gCutoutShadow];
    [sglEncoder setVertexBytes:model length:16 * sizeof(float) atIndex:1];
    [sglEncoder setFragmentBytes:material length:16 * sizeof(float) atIndex:1];
    sgl_metal_texture(1, texture);
    SGLDrawMesh(mesh);
  }
}

void sgl_render_meshes_begin(const float *scene, int shadows) {
  @autoreleasepool {
    if(!SGLStartScreen(YES)) return;
    [sglEncoder setRenderPipelineState:gMesh];
    [sglEncoder setDepthStencilState:gHiding];
    [sglEncoder setVertexBytes:scene length:84 * sizeof(float) atIndex:2];
    [sglEncoder setFragmentBytes:scene length:84 * sizeof(float) atIndex:2];
    [sglEncoder setFragmentTexture:shadows && gShadowMap != nil ? gShadowMap : gNoShadowMap atIndex:SGL_TEXTURE_SLOTS];
  }
}

void sgl_render_mesh(void *mesh, void *texture, const float *drawing) {
  @autoreleasepool {
    [sglEncoder setVertexBytes:drawing length:52 * sizeof(float) atIndex:1];
    [sglEncoder setFragmentBytes:drawing length:52 * sizeof(float) atIndex:1];
    sgl_metal_texture(1, texture);
    SGLDrawMesh(mesh);
  }
}

void sgl_render_shapes_3d_begin(const float *view_and_fog) {
  @autoreleasepool {
    if(!SGLStartScreen(YES)) return;
    [sglEncoder setRenderPipelineState:gShapes3D];
    [sglEncoder setDepthStencilState:gHidden];
    [sglEncoder setVertexBytes:view_and_fog length:32 * sizeof(float) atIndex:1];
    [sglEncoder setFragmentBytes:view_and_fog length:32 * sizeof(float) atIndex:1];
  }
}
