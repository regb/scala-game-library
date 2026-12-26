package sgl.engine.gameobject.metal

import scalanative.unsafe._

/** The Objective-C part of the renderer: see sgl_render.h for what each does. */
@extern
private[metal] object MetalRenderBridge {
  def sgl_render_start(): CInt = extern
  def sgl_render_stop(): Unit = extern
  def sgl_render_clear(red: CFloat, green: CFloat, blue: CFloat, alpha: CFloat): Unit = extern

  def sgl_render_shapes_2d_begin(): Unit = extern
  def sgl_render_placement(placement: Ptr[CFloat]): Unit = extern
  def sgl_render_create_shapes(vertices: Ptr[CFloat], length: CInt): Ptr[Byte] = extern
  def sgl_render_shapes(shapes: Ptr[Byte]): Unit = extern
  def sgl_render_glow_begin(): CInt = extern
  def sgl_render_glow_end(threshold: CFloat, intensity: CFloat): Unit = extern

  def sgl_render_create_mesh(vertices: Ptr[CFloat], length: CInt, indices: Ptr[Byte], count: CInt, indexSize: CInt): Ptr[Byte] = extern
  def sgl_render_create_shadow_map(resolution: CInt): CInt = extern
  def sgl_render_delete_shadow_map(): Unit = extern
  def sgl_render_shadows_begin(light: Ptr[CFloat]): Unit = extern
  def sgl_render_shadow(mesh: Ptr[Byte], model: Ptr[CFloat]): Unit = extern
  def sgl_render_cutout_shadow(mesh: Ptr[Byte], texture: Ptr[Byte], material: Ptr[CFloat], model: Ptr[CFloat]): Unit = extern
  def sgl_render_meshes_begin(scene: Ptr[CFloat], shadows: CInt): Unit = extern
  def sgl_render_mesh(mesh: Ptr[Byte], texture: Ptr[Byte], drawing: Ptr[CFloat]): Unit = extern
  def sgl_render_shapes_3d_begin(viewAndFog: Ptr[CFloat]): Unit = extern
}
