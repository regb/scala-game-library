package sgl

/** Geometry for 2D and 3D games.
  *
  * 2D vectors (which are also points), shapes, and collisions live next to 3D primitives such
  * as Vec3, Quaternion, and Mat4. The package is not called math, which would
  * hide scala.math in every file that imports sgl._
  */
package object geometry {

  @deprecated("Point is now Vec2, which is also used for positions.", "0.1")
  type Point = Vec2
  @deprecated("Point is now Vec2, which is also used for positions.", "0.1")
  val Point: Vec2.type = Vec2

}
