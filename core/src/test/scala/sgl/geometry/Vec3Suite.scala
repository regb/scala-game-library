package sgl.geometry

import org.scalatest.funsuite.AnyFunSuite

class Vec3Suite extends AnyFunSuite {

  private val a = Vec3(1, 2, 3)
  private val b = Vec3(4, -5, 6)

  test("length and norm") {
    assert(Vec3(2, 3, 6).length === 7f)
    assert(Vec3(2, 3, 6).norm === 7f)
    assert(Vec3.Zero.length === 0f)
  }

  test("minus a vector is its opposite") {
    assert(-a === Vec3(-1, -2, -3))
    assert(a + -a === Vec3.Zero)
  }

  test("dot is 0 for perpendicular vectors and the squared length with itself") {
    assert(a.dot(b) === 12f)
    assert(a.dot(a) === 14f)
    assert(Vec3.UnitX.dot(Vec3.UnitY) === 0f)
    assert(a.dot(Vec3.Zero) === 0f)
  }

  test("cross follows the right-hand rule") {
    assert(Vec3.UnitX.cross(Vec3.UnitY) === Vec3.UnitZ)
    assert(Vec3.UnitY.cross(Vec3.UnitZ) === Vec3.UnitX)
    assert(Vec3.UnitZ.cross(Vec3.UnitX) === Vec3.UnitY)
    assert(Vec3.UnitY.cross(Vec3.UnitX) === -Vec3.UnitZ)
  }

  test("cross is perpendicular to both vectors, and zero when they are parallel") {
    val c = a.cross(b)
    assert(c === Vec3(27, 6, -13))
    assert(c.dot(a) === 0f)
    assert(c.dot(b) === 0f)
    assert(a.cross(a * 2f) === Vec3.Zero)
    assert(a.cross(Vec3.Zero) === Vec3.Zero)
  }

  test("Mat4.dot and Mat4.cross give the same results") {
    assert(Mat4.dot(a, b) === a.dot(b))
    assert(Mat4.cross(a, b) === a.cross(b))
  }

}
