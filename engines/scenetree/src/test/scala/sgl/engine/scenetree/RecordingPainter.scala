package sgl.engine.scenetree

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.{Baked2D, Color, Effect2D, Painter2D, Texture2D => GpuTexture}

/** A painter that writes down what it is asked to paint, for tests. */
final class RecordingPainter(size: Vec2 = Vec2(100, 100)) extends Painter2D {
  import RecordingPainter._

  val calls: mutable.ArrayBuffer[Call] = mutable.ArrayBuffer.empty

  override def camera: Vec2 = Vec2(0, 0)
  override def viewport: Vec2 = size
  override def screenSize: Vec2 = size

  override def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit = calls += Triangle(a, b, c, color)
  override def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit = calls += Quad(Vector(a, b, c, d), color)
  override def image(t: GpuTexture, a: Vec2, b: Vec2, c: Vec2, d: Vec2, u0: Float, v0: Float, u1: Float, v1: Float, color: Color): Unit =
    calls += Image(t, Vector(a, b, c, d), (u0, v0, u1, v1), color)
  override def clip(position: Vec2, size: Vec2)(body: => Unit): Unit = {
    calls += Clip(position, size)
    body
  }
  override def text(value: String, position: Vec2, size: Float, color: Color, bold: Boolean): Unit =
    calls += Text(value, position, size, color)
  override def sprite(t: GpuTexture, x: Float, y: Float, width: Float, height: Float, rotation: Float, color: Color,
      u0: Float, v0: Float, u1: Float, v1: Float): Unit = calls += Other("sprite")
  override def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit =
    calls += Rect(Rect2(x, y, width, height), color)
  override def shaded(t: GpuTexture, x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
      u0: Float, v0: Float, u1: Float, v1: Float): Unit = calls += Other("shaded")
  override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit =
    calls += Line(Vec2(x0, y0), Vec2(x1, y1), thickness, color)
  override def additive(draw: => Unit): Unit = draw
  override def effect(effect: Effect2D, a: Float, b: Float, c: Float, d: Float)(draw: => Unit): Unit = draw
  override def baked(baked: Baked2D, x: Float, y: Float, scale: Float, tint: Color): Unit = calls += Other("baked")

  def rects: Vector[Rect] = calls.collect { case r: Rect => r }.toVector
  def images: Vector[Image] = calls.collect { case i: Image => i }.toVector
  def texts: Vector[Text] = calls.collect { case t: Text => t }.toVector
}

object RecordingPainter {
  sealed trait Call
  final case class Triangle(a: Vec2, b: Vec2, c: Vec2, color: Color) extends Call
  final case class Quad(points: Vector[Vec2], color: Color) extends Call
  final case class Image(texture: GpuTexture, points: Vector[Vec2], uv: (Float, Float, Float, Float), color: Color) extends Call
  final case class Clip(position: Vec2, size: Vec2) extends Call
  final case class Text(value: String, position: Vec2, size: Float, color: Color) extends Call
  final case class Rect(rect: Rect2, color: Color) extends Call
  final case class Line(from: Vec2, to: Vec2, thickness: Float, color: Color) extends Call
  final case class Other(name: String) extends Call

  def close(a: Vec2, b: Vec2): Boolean = math.abs(a.x - b.x) < 1e-3f && math.abs(a.y - b.y) < 1e-3f
}
