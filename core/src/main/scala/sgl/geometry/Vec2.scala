package sgl.geometry

/** A 2D vector, also used for positions: a point is the vector from the
  * origin to it.
  *
  * Vec2 is immutable, and its operations return a new Vec2. Short-lived
  * Vec2 are cheap on the JVM, Android, and the browser. Code that must not
  * allocate in a frame should keep the coordinates in Float fields instead.
  */
final case class Vec2(x: Float, y: Float) {

  def +(m: Vec2): Vec2 = Vec2(x+m.x, y+m.y)
  def -(m: Vec2): Vec2 = Vec2(x-m.x, y-m.y)

  def *(s: Float): Vec2 = Vec2(x*s, y*s)
  
  def unary_- : Vec2 = Vec2(-x, -y)

  def length: Float = scala.math.sqrt(x*x + y*y).toFloat
  /** Same as `length`. */
  def norm: Float = length

  def normal: Vec2 = Vec2(-y, x)

  /** The vector of length 1 in the same direction, and `Zero` for a zero vector. */
  def normalized: Vec2 = {
    val n = this.length
    if(n == 0f) Vec2.Zero else Vec2(x/n, y/n)
  }

  /** Linear interpolation: this when `t` is 0, `to` when it is 1. */
  def lerp(to: Vec2, t: Float): Vec2 = this * (1f - t) + to * t

  /** Moves towards `target` by at most `maxStep`, without passing it. */
  def moveTowards(target: Vec2, maxStep: Float): Vec2 = {
    val delta = target - this
    val distance = delta.norm
    if(distance <= maxStep) target else this + delta * (maxStep / distance)
  }

  def isZero: Boolean = x == 0 && y == 0
  def nonZero: Boolean = !isZero

  def pmax(that: Vec2): Vec2 = Vec2(x max that.x, y max that.y)
  def pmin(that: Vec2): Vec2 = Vec2(x min that.x, y min that.y)

  def dot(that: Vec2): Float = this.x*that.x + this.y*that.y
  /** Same as `dot`. */
  def dotProduct(that: Vec2): Float = this.dot(that)
  /** Same as `dot`. */
  def *(that: Vec2): Float = this.dot(that)

  //clockwise as the standard mathematical interpetation (with y pointing up),
  //so might be reversed in the game engine world
  def clockwisePerpendicular: Vec2 = Vec2(-y, x)

  /** The vector from this point to that point. */
  def -->(that: Vec2): Vec2 = that - this

  def withX(nx: Float): Vec2 = Vec2(nx, y)
  def withY(ny: Float): Vec2 = Vec2(x, ny)
}

object Vec2 {
  val Zero: Vec2 = Vec2(0f, 0f)
  val One: Vec2 = Vec2(1f, 1f)
  val UnitX: Vec2 = Vec2(1f, 0f)
  val UnitY: Vec2 = Vec2(0f, 1f)
}
