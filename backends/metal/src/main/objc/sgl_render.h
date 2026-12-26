// What the renderer of the GameObject engine calls from Scala, in
// MetalRenderBridge.scala.
//
// As in sgl_metal.h, everything is to be called from the main thread, and an
// object that is returned is deleted with sgl_metal_delete(). What draws does
// nothing outside a frame. A matrix is 16 floats, a column after the other, that
// have depths from -1 to 1, as in OpenGL.
#ifndef SGL_RENDER_H
#define SGL_RENDER_H

#include <stdint.h>

// Prepares what the renderer needs, once Metal has started. Returns 0 when it
// cannot, and sgl_metal_error() says why.
int sgl_render_start(void);
void sgl_render_stop(void);

// Has the screen cleared to a color, whatever was drawn in the frame.
void sgl_render_clear(float red, float green, float blue, float alpha);

// Shapes in 2D: their vertices have the position from -1 to 1, the color, the
// position in the texture and the slot, 9 floats. The slot is 0 for none, and 16
// more for shapes that are added to what is behind them.

// Begins drawing them, with the functions for shapes of sgl_metal.h.
void sgl_render_shapes_2d_begin(void);
// Where they are drawn, by a scale and an offset, and a color that theirs is
// multiplied by: 8 floats.
void sgl_render_placement(const float *placement);
// Shapes that are kept. NULL if it fails.
void *sgl_render_create_shapes(const float *vertices, int length);
// Draws those next, or with NULL the ones of the last sgl_metal_vertices().
void sgl_render_shapes(void *shapes);

// Shapes in 2D that are drawn between these glow. Returns 0 if it fails.
int sgl_render_glow_begin(void);
// Has what is brighter than the threshold glow, and draws everything to the screen.
void sgl_render_glow_end(float threshold, float intensity);

// Meshes, whose vertices are the position, the normal and the position in the
// texture, 8 floats.

// Indices are of 2 or 4 bytes. NULL if it fails.
void *sgl_render_create_mesh(const float *vertices, int length, const void *indices, int count, int index_size);

// Makes the shadow map, of that many pixels on each side. Returns 0 if it cannot.
int sgl_render_create_shadow_map(int resolution);
void sgl_render_delete_shadow_map(void);
// Begins drawing shadows, as seen with the matrix of the light.
void sgl_render_shadows_begin(const float *light);
void sgl_render_shadow(void *mesh, const float *model);
// The shadow of a mesh that is not drawn where its image is transparent. The
// material is the 16 floats of ImageView.
void sgl_render_cutout_shadow(void *mesh, void *texture, const float *material, const float *model);

// Begins drawing meshes on the screen. The scene is 84 floats, which are the
// ones of the Scene of the shaders.
void sgl_render_meshes_begin(const float *scene, int shadows);
// The mesh is 52 floats, which are the ones of the Drawing of the shaders.
void sgl_render_mesh(void *mesh, void *texture, const float *drawing);

// Begins drawing shapes in 3D, whose vertices have a position in the world, and
// then what the ones in 2D have, 10 floats. They are given the matrix of the
// view and the fog.
void sgl_render_shapes_3d_begin(const float *view_and_fog);

#endif
