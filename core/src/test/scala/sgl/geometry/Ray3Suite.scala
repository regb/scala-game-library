package sgl.geometry

import org.scalatest.funsuite.AnyFunSuite

class Ray3Suite extends AnyFunSuite {
  private val unit = Box3(Vec3.Zero, Vec3.One)

  test("plane intersections use the ray parameter and work from both sides") {
    val fromAbove = Ray3(Vec3(1f, 6f, 2f), Vec3(0f, -2f, 0f))
    val t = fromAbove.intersectPlane(Vec3(0f, 2f, 0f), Vec3(0f, 5f, 0f))
    assert(t.contains(2f))
    assert(fromAbove.at(t.get) == Vec3(1f, 2f, 2f))
    assert(Ray3(Vec3.Zero, Vec3.UnitY).intersectPlane(Vec3(0f, 2f, 0f), Vec3.UnitY).contains(2f))
    assert(Ray3(Vec3.Zero, Vec3.UnitY).intersectPlane(Vec3.Zero, Vec3.UnitY).contains(0f))
    assert(Ray3(Vec3.UnitY, Vec3.UnitY).intersectPlane(Vec3.Zero, Vec3.UnitY).isEmpty)
  }

  test("parallel and coplanar rays have no plane hit") {
    assert(Ray3(Vec3.UnitY, Vec3.UnitX).intersectPlane(Vec3.Zero, Vec3.UnitY).isEmpty)
    assert(Ray3(Vec3.Zero, Vec3.UnitX).intersectPlane(Vec3.Zero, Vec3.UnitY).isEmpty)
  }

  test("box intersections handle signed directions, parallel axes and misses") {
    assert(Ray3(Vec3(-2f, 0.5f, 0.5f), Vec3.UnitX).intersectAabb(unit).contains(2f))
    assert(Ray3(Vec3(2f, 0.5f, 0.5f), Vec3(-2f, 0f, 0f)).intersectAabb(unit).contains(0.5f))
    assert(Ray3(Vec3(2f, 0.5f, 0.5f), Vec3.UnitX).intersectAabb(unit).isEmpty)
    assert(Ray3(Vec3(-2f, 1.5f, 0.5f), Vec3.UnitX).intersectAabb(unit).isEmpty)
  }

  test("a ray that starts inside or on a box hits it at 0") {
    assert(Ray3(Vec3(0.5f, 0.5f, 0.5f), Vec3.UnitZ).intersectAabb(unit).contains(0f))
    assert(Ray3(Vec3(0.5f, 0.5f, 0.5f), Vec3(0f, 0f, -1f)).intersectAabb(unit).contains(0f))
    assert(Ray3(Vec3.Zero, Vec3(-1f, 0f, 0f)).intersectAabb(unit).contains(0f))
  }

  test("touching a corner counts but missing it does not") {
    val origin = Vec3(-1f, 0f, 0.5f)
    assert(Ray3(origin, Vec3(1f, 1f, 0f)).intersectAabb(unit).contains(1f))
    assert(Ray3(origin, Vec3(1f, 1.01f, 0f)).intersectAabb(unit).isEmpty)
  }

  test("an inverted box is an error") {
    intercept[IllegalArgumentException] {
      Ray3(Vec3.Zero, Vec3.UnitX).intersectAabb(Box3(Vec3.One, Vec3.Zero))
    }
  }

  test("a transformed ray has its hits at the same t") {
    // A box of 2 by 4 by 2, turned by 90 degrees around Z and moved: it is 4 wide and 2 high in the world.
    val placed = Mat4.trs(Vec3(5f, 1f, 0f), Quaternion.rotationZ((scala.math.Pi / 2).toFloat), Vec3(2f, 4f, 2f))
    val box = Box3(Vec3.One * -0.5f, Vec3.One * 0.5f)
    def hit(ray: Ray3) = ray.transformed(placed.inverse).intersectAabb(box)
    assert(hit(Ray3(Vec3(0f, 1f, 0f), Vec3.UnitX)).exists(t => scala.math.abs(t - 3f) < 1e-5f))
    assert(hit(Ray3(Vec3(0f, 2.5f, 0f), Vec3.UnitX)).isEmpty)
    assert(Ray3(Vec3.One, Vec3.UnitX).transformed(Mat4.Identity) == Ray3(Vec3.One, Vec3.UnitX))
  }
}
