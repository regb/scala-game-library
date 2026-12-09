package sgl.geometry

/** A box with its sides along the axes, from its corner of least coordinates
  * to its corner of greatest ones.
  */
final case class Box3(min: Vec3, max: Vec3) {
  def size: Vec3 = max - min
  def center: Vec3 = min * 0.5f + max * 0.5f

  /** The smallest box that holds this one and the other. */
  def union(other: Box3): Box3 = Box3(
    Vec3(math.min(min.x, other.min.x), math.min(min.y, other.min.y), math.min(min.z, other.min.z)),
    Vec3(math.max(max.x, other.max.x), math.max(max.y, other.max.y), math.max(max.z, other.max.z))
  )
}
