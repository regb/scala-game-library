package sgl.engine.scenetree

import sgl.geometry.Vec2

/** An axis-aligned rectangle, Godot's `Rect2`: its top left corner and its
  * size. A negative size is allowed, as in Godot; [[abs]] makes it positive.
  */
final case class Rect2(position: Vec2, size: Vec2) {
  def x: Float = position.x
  def y: Float = position.y
  def width: Float = size.x
  def height: Float = size.y

  /** The bottom right corner. */
  def end: Vec2 = position + size

  def center: Vec2 = position + size * 0.5f

  def area: Float = size.x * size.y

  /** Whether a point is inside, edges of the top and left included. */
  def hasPoint(point: Vec2): Boolean =
    point.x >= position.x && point.y >= position.y && point.x < position.x + size.x && point.y < position.y + size.y

  def intersects(other: Rect2): Boolean =
    position.x < other.end.x && other.position.x < end.x && position.y < other.end.y && other.position.y < end.y

  def encloses(other: Rect2): Boolean =
    other.position.x >= position.x && other.position.y >= position.y && other.end.x <= end.x && other.end.y <= end.y

  /** The smallest rectangle that contains both. */
  def merge(other: Rect2): Rect2 = {
    val p = position.pmin(other.position)
    Rect2(p, end.pmax(other.end) - p)
  }

  /** Larger by `by` on every side. */
  def grow(by: Float): Rect2 = Rect2(position - Vec2(by, by), size + Vec2(2 * by, 2 * by))

  /** The same rectangle with a positive size. */
  def abs: Rect2 = Rect2(position.pmin(end), Vec2(math.abs(size.x), math.abs(size.y)))
}

object Rect2 {
  val Zero: Rect2 = Rect2(Vec2(0, 0), Vec2(0, 0))

  def apply(x: Float, y: Float, width: Float, height: Float): Rect2 = Rect2(Vec2(x, y), Vec2(width, height))

  /** Written `[x, y, width, height]`. */
  given PropertyCodec[Rect2] = PropertyCodec.simple[Rect2](PropertyKind.Custom("Rect2"))(r =>
    Json.arr(PropertyCodec.floatJson(r.x), PropertyCodec.floatJson(r.y), PropertyCodec.floatJson(r.width), PropertyCodec.floatJson(r.height)))(
    { case Json.Arr(Vector(Json.Num(x), Json.Num(y), Json.Num(w), Json.Num(h))) => Rect2(x.toFloat, y.toFloat, w.toFloat, h.toFloat) },
    "an array of four numbers [x, y, width, height]"
  )
}

/** Small helpers on points, Godot's `Geometry2D` and some of `Vector2`. */
object Geometry2D {

  /** Each component multiplied, Godot's `Vector2 * Vector2`. (`*` between two
    * `Vec2` is the dot product in SGL.)
    */
  def mul(a: Vec2, b: Vec2): Vec2 = Vec2(a.x * b.x, a.y * b.y)

  /** Each component divided. */
  def div(a: Vec2, b: Vec2): Vec2 = Vec2(a.x / b.x, a.y / b.y)

  /** The triangles of a simple polygon, as indices into `points` three by
    * three, Godot's `triangulate_polygon`. Empty if it has fewer than three
    * points or is not simple. Works for both windings.
    */
  def triangulatePolygon(points: IndexedSeq[Vec2]): Vector[Int] = {
    val n = points.size
    if(n < 3) return Vector.empty
    var area = 0f
    var i = 0
    while(i < n) {
      val a = points(i)
      val b = points((i + 1) % n)
      area += a.x * b.y - b.x * a.y
      i += 1
    }
    if(area == 0f) return Vector.empty
    val ccw = area > 0f
    val remaining = scala.collection.mutable.ArrayBuffer.from(0 until n)
    val out = Vector.newBuilder[Int]

    def cross(o: Vec2, a: Vec2, b: Vec2): Float = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
    def convex(a: Vec2, b: Vec2, c: Vec2): Boolean = if(ccw) cross(a, b, c) > 0f else cross(a, b, c) < 0f
    def inside(p: Vec2, a: Vec2, b: Vec2, c: Vec2): Boolean = {
      val d1 = cross(a, b, p)
      val d2 = cross(b, c, p)
      val d3 = cross(c, a, p)
      val hasNeg = d1 < 0 || d2 < 0 || d3 < 0
      val hasPos = d1 > 0 || d2 > 0 || d3 > 0
      !(hasNeg && hasPos)
    }

    var guard = 0
    while(remaining.size > 3) {
      val m = remaining.size
      var found = false
      var k = 0
      while(k < m && !found) {
        val ia = remaining((k + m - 1) % m)
        val ib = remaining(k)
        val ic = remaining((k + 1) % m)
        val a = points(ia)
        val b = points(ib)
        val c = points(ic)
        if(convex(a, b, c)) {
          var ear = true
          var j = 0
          while(j < m && ear) {
            val ip = remaining(j)
            if(ip != ia && ip != ib && ip != ic && inside(points(ip), a, b, c)) ear = false
            j += 1
          }
          if(ear) {
            out += ia
            out += ib
            out += ic
            remaining.remove(k)
            found = true
          }
        }
        k += 1
      }
      guard += 1
      if(!found || guard > n * n) return Vector.empty
    }
    out += remaining(0)
    out += remaining(1)
    out += remaining(2)
    out.result()
  }
}
