package sgl.geometry

/** A half-line in 3D, from `origin` along a finite, nonzero `direction`.
  *
  * Hits are given as the parameter `t` of the point `at(t)`. They are
  * distances from the origin when the direction has unit length.
  */
final case class Ray3(origin: Vec3, direction: Vec3) {
  def at(t: Float): Vec3 = origin + direction * t

  /** This ray taken to another space by the matrix of a transform. The
    * direction is scaled with it, so a hit is at the same `t` on both rays:
    * with the inverse of an object's `globalMatrix`, the `t` of a hit in the
    * space of the object is also the one in the world. An object with a
    * scale of 0 has no inverse: `Mat4.inverse` throws for it.
    */
  def transformed(matrix: Mat4): Ray3 = {
    val m = matrix.values
    def row(i: Int, v: Vec3): Float = m(i) * v.x + m(4 + i) * v.y + m(8 + i) * v.z
    def turned(v: Vec3): Vec3 = Vec3(row(0, v), row(1, v), row(2, v))
    Ray3(turned(origin) + Vec3(m(12), m(13), m(14)), turned(direction))
  }

  /** Where the ray meets the plane through `point` with a nonzero `normal`,
    * which need not have unit length, or None if it never does. A ray along
    * the plane has no single hit, even within it.
    */
  def intersectPlane(point: Vec3, normal: Vec3): Option[Float] = {
    val denominator = Mat4.dot(direction, normal)
    if(denominator == 0f) None
    else {
      val t = Mat4.dot(point - origin, normal) / denominator
      Option.when(t.isFinite && t >= 0f)(t)
    }
  }

  /** Where the ray first enters the box, or None if it misses it. A ray that
    * starts inside or on the box hits it at 0. Touching an edge or a corner is
    * a hit. The box must not be inverted: `min` is at most `max` on each axis.
    */
  def intersectAabb(box: Box3): Option[Float] = {
    val Box3(min, max) = box
    require(min.x <= max.x && min.y <= max.y && min.z <= max.z, s"A box from $min to $max is inverted")
    var enter = 0f
    var exit = Float.PositiveInfinity

    // On each axis, the ray is between the two sides of the box for an
    // interval of t. It is in the box where the three intervals overlap.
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
