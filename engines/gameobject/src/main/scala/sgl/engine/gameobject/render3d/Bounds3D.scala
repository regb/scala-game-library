package sgl.engine.gameobject.render3d

import sgl.geometry.Vec3


/** Axis-aligned extents in the coordinate space of the measured points. */
final case class Bounds3D(min: Vec3, max: Vec3) {
  def size: Vec3 = max - min
  def center: Vec3 = min * 0.5f + max * 0.5f
  def bottomCenter: Vec3 = Vec3(center.x, min.y, center.z)

  def union(other: Bounds3D): Bounds3D =
    Bounds3D(Bounds3D.minOf(min, other.min), Bounds3D.maxOf(max, other.max))
}

object Bounds3D {
  private def minOf(a: Vec3, b: Vec3): Vec3 =
    Vec3(math.min(a.x, b.x), math.min(a.y, b.y), math.min(a.z, b.z))

  private def maxOf(a: Vec3, b: Vec3): Vec3 =
    Vec3(math.max(a.x, b.x), math.max(a.y, b.y), math.max(a.z, b.z))
}
