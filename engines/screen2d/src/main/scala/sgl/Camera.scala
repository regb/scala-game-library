package sgl

import sgl.geometry.Vec2

class Camera {
  var x: Int = 0
  var y: Int = 0

  def coordinates: Vec2 = Vec2(x.toFloat, y.toFloat)

  def cameraToWorld(p: Vec2): Vec2 = Vec2(p.x + x, p.y + y)
  def worldToCamera(p: Vec2): Vec2 = Vec2(p.x - x, p.y - y)

  override def toString: String = s"Camera(x=$x, y=$y)"
}
