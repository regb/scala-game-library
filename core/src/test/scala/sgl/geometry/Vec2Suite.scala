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
