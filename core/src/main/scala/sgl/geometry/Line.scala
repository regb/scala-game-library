package sgl.geometry

case class Line(xa: Float, ya: Float, xb: Float, yb: Float) {

  def a: Vec2 = Vec2(xa, ya)
  def b: Vec2 = Vec2(xb, yb)

}
