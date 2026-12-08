package sgl.geometry

/** A half-line in 3D. Give it a finite, nonzero direction. Hit parameters are
  * world distances from the origin only if the direction has unit length.
  */
final case class Ray3(origin: Vec3, direction: Vec3) {
  def at(t: Float): Vec3 = origin + direction * t

  /** The forward hit parameter for a plane through `point` with a nonzero
    * `normal`. The normal need not be normalized. A parallel ray has no
    * unique hit, even if it lies in the plane.
    */
  def intersectPlane(point: Vec3, normal: Vec3): Option[Float] = {
    val denominator = Mat4.dot(direction, normal)
    if(denominator == 0f) None
    else {
      val t = Mat4.dot(point - origin, normal) / denominator
      Option.when(t.isFinite && t >= 0f)(t)
    }
  }

  /** The first forward hit parameter for an axis-aligned box bounded by
    * `min` and `max`, in that order on each axis. Returns 0 if the origin
    * is inside or on the box. Touching an edge or corner counts as a hit.
    */
  def intersectAabb(min: Vec3, max: Vec3): Option[Float] = {
    require(min.x <= max.x && min.y <= max.y && min.z <= max.z, "Box min must not exceed max")
    var enter = 0f
    var exit = Float.PositiveInfinity

    // Each axis gives an interval during which the ray is inside its slab.
    def clip(o: Float, d: Float, low: Float, high: Float): Boolean = {
      if(d == 0f) o >= low && o <= high
      else {
        val a = (low - o) / d
        val b = (high - o) / d
        enter = scala.math.max(enter, scala.math.min(a, b))
        exit = scala.math.min(exit, scala.math.max(a, b))
        enter <= exit
      }
    }

    Option.when(
      clip(origin.x, direction.x, min.x, max.x) &&
      clip(origin.y, direction.y, min.y, max.y) &&
      clip(origin.z, direction.z, min.z, max.z) &&
      enter.isFinite
    )(enter)
  }
}
