package sgl.engine.gameobject.render3d

import sgl.geometry.{Mat4, Vec2, Vec3}

/** A point in viewport pixels, with depth 0 at the near plane and 1 at the
  * far plane. Depth is the non-linear depth used by the renderer.
  */
final case class ViewportPoint(position: Vec2, depth: Float)

private[gameobject] object CameraViewport {
  def validSize(size: Vec2): Boolean =
    size.x.isFinite && size.y.isFinite && size.x > 0f && size.y > 0f

  /** Setting clipSides to false keeps offscreen anchors for drawings that
    * might extend back into the viewport. The near and far planes still clip.
    */
  def project(
      viewProjection: Mat4,
      viewportSize: Vec2,
      point: Vec3,
      clipSides: Boolean = true
  ): Option[ViewportPoint] = {
    if(!validSize(viewportSize)) return None
    val matrix = viewProjection.values
    val w = transformComponent(matrix, point, 1f, 3)
    val clip = transformXYZ(matrix, point, 1f)
    if(w.isFinite && w > 0f && scala.math.abs(clip.z) <= w &&
        (!clipSides || (scala.math.abs(clip.x) <= w && scala.math.abs(clip.y) <= w))) {
      val x = ((1f + clip.x / w) * 0.5f) * viewportSize.x
      val y = ((1f - clip.y / w) * 0.5f) * viewportSize.y
      Option.when(x.isFinite && y.isFinite)(ViewportPoint(Vec2(x, y), (1f + clip.z / w) * 0.5f))
    } else None
  }

  private[render3d] def transformXYZ(matrix: Array[Float], point: Vec3, w: Float): Vec3 =
    Vec3(
      transformComponent(matrix, point, w, 0),
      transformComponent(matrix, point, w, 1),
      transformComponent(matrix, point, w, 2),
    )

  private[render3d] def transformComponent(matrix: Array[Float], point: Vec3, w: Float, row: Int): Float =
    matrix(row) * point.x + matrix(4 + row) * point.y + matrix(8 + row) * point.z + matrix(12 + row) * w
}
