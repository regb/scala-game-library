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
}
