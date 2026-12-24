package sgl.geometry

import org.scalatest.funsuite.AnyFunSuite

class Vec2Suite extends AnyFunSuite {

  test("--> is the vector from one point to another") {
    assert((Vec2(1, 2) --> Vec2(4, 6)) === Vec2(3, 4))
  }

  test("withX and withY replace one coordinate") {
    assert(Vec2(1, 2).withX(5) === Vec2(5, 2))
    assert(Vec2(1, 2).withY(5) === Vec2(1, 5))
  }

  test("a point plus a vector is a point, and points are values") {
    val corners = Rect(0, 0, 10, 20).vertices
    assert(corners.contains(Vec2(10, 20)))
    assert(Rect(0, 0, 10, 20).center + Vec2(1, 1) === Vec2(6, 11))
  }

  test("length and dot, and their older names") {
    assert(Vec2(3, 4).length === 5f)
    assert(Vec2(3, 4).norm === 5f)
    assert(Vec2.Zero.length === 0f)
    assert(Vec2.UnitX + Vec2.UnitY === Vec2.One && Vec2.UnitX.dot(Vec2.UnitY) === 0f)

    assert(Vec2(1, 2).dot(Vec2(3, -4)) === -5f)
    assert(Vec2(1, 2).dotProduct(Vec2(3, -4)) === -5f)
    assert(Vec2(1, 2) * Vec2(3, -4) === -5f)
    assert(Vec2(1, 2).dot(Vec2(-2, 1)) === 0f)
    assert(Vec2(1, 2).dot(Vec2.Zero) === 0f)
  }

  test("normalized has length 1, and a zero vector stays zero") {
    assert(Vec2(3, 4).normalized === Vec2(0.6f, 0.8f))
    assert(Vec2(0, -2).normalized === Vec2(0, -1))
    assert(Vec2.Zero.normalized === Vec2.Zero)
  }

  test("Zero is the origin") {
    assert(Vec2.Zero === Vec2(0, 0))
    assert(Vec2.Zero.isZero)
  }

  test("the deprecated Point alias still compiles as Vec2") {
    @annotation.nowarn("cat=deprecation")
    val p: Point = Point(1, 2)
    val v: Vec2 = p
    assert(v === Vec2(1, 2))
    @annotation.nowarn("cat=deprecation")
    val matched = p match { case Point(x, y) => x + y }
    assert(matched === 3f)
  }

}
