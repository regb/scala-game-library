package sgl.engine.gameobject.render3d

import sgl.geometry.{Mat4, Vec3}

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

  // Measure referenced vertices, not accessor min/max or the corners of a
  // local AABB. Rotating a part's AABB can overstate its model-space extents.
  private[render3d] def fromMesh(mesh: MeshData, world: Mat4, label: String): Bounds3D = {
    val m = world.values
    val v = mesh.vertices
    var min = Vec3(Float.PositiveInfinity, Float.PositiveInfinity, Float.PositiveInfinity)
    var max = Vec3(Float.NegativeInfinity, Float.NegativeInfinity, Float.NegativeInfinity)
    // Scan the vertices once even when many faces share the same vertex.
    val used = new Array[Boolean](v.length / 8)
    mesh.indices.foreach(i => used(i & 0xffff) = true)
    for(i <- used.indices if used(i)) {
      val j = i * 8
      val x = v(j)
      val y = v(j + 1)
      val z = v(j + 2)
      val p = Vec3(
        m(12) + m(0) * x + m(4) * y + m(8) * z,
        m(13) + m(1) * x + m(5) * y + m(9) * z,
        m(14) + m(2) * x + m(6) * y + m(10) * z
      )
      if(!finite(p)) throw new GlbException(s"$label: non-finite transformed vertex")
      min = minOf(min, p)
      max = maxOf(max, p)
    }
    Bounds3D(min, max)
  }

  private[render3d] def finite(v: Vec3): Boolean = v.x.isFinite && v.y.isFinite && v.z.isFinite
}
