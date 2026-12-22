package sgl.engine.gameobject

import org.scalatest.funsuite.AnyFunSuite
import sgl.geometry.Vec2

class Painter2DShapesSuite extends AnyFunSuite {

  /** Adds up the area painted, and keeps the polygons. */
  private class AreaPainter extends FakePainter2D {
    var area = 0.0
    var polygons = Vector.empty[Seq[Vec2]]
    def points: Vector[Vec2] = polygons.flatten
    private def polygon(corners: Vec2*): Unit = {
      polygons :+= corners
      area += (corners.zip(corners.tail :+ corners.head).map { case (a, b) => a.x * b.y - b.x * a.y }.sum / 2.0).abs
    }
    override def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit = polygon(a, b, c)
    override def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit = polygon(a, b, c, d)
    override def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit =
      polygon(Vec2(x, y), Vec2(x + width, y), Vec2(x + width, y + height), Vec2(x, y + height))
  }

  private def painted(draw: AreaPainter => Unit): AreaPainter = {
    val painter = new AreaPainter
    draw(painter)
    painter
  }

  test("the outline of a rectangle stays inside of it") {
    val outline = painted(_.rectOutline(10f, 20f, 30f, 40f, 2f, Color.White))
    assert(outline.area === 30.0 * 40.0 - 26.0 * 36.0)
    assert(outline.points.forall(p => p.x >= 10f && p.x <= 40f && p.y >= 20f && p.y <= 60f))
  }

  test("an outline takes the negative sizes that a rectangle does") {
    val outline = painted(_.rectOutline(40f, 60f, -30f, -40f, 2f, Color.White))
    assert(outline.area === 30.0 * 40.0 - 26.0 * 36.0)
    assert(outline.points.forall(p => p.x >= 10f && p.x <= 40f && p.y >= 20f && p.y <= 60f))
  }

  test("an outline or a ring without a hole is filled once") {
    assert(painted(_.rectOutline(0f, 0f, 10f, 4f, 2f, Color.White)).area === 40.0)
    assert(painted(_.rectOutline(0f, 0f, 10f, 4f, 50f, Color.White)).area === 40.0)
    val circle = painted(_.circle(0f, 0f, 10f, Color.White))
    assert(painted(_.ring(0f, 0f, 10f, 10f, Color.White)).polygons === circle.polygons)
    assert(painted(_.ring(0f, 0f, 10f, 30f, Color.White)).polygons === circle.polygons)
  }

  test("a circle and an ellipse have about their area, around their center") {
    val circle = painted(_.circle(50f, 60f, 10f, Color.White, segments = 128))
    assert(math.abs(circle.area - math.Pi * 100) < 1.0)
    assert(circle.points.forall(p => (p - Vec2(50f, 60f)).length <= 10.001f))
    assert(math.abs(painted(_.ellipse(0f, 0f, 10f, 5f, Color.White, segments = 128)).area - math.Pi * 50) < 1.0)
  }

  test("a ring is between its radius and its radius less its thickness") {
    val ring = painted(_.ring(0f, 0f, 10f, 3f, Color.White, segments = 128))
    assert(math.abs(ring.area - math.Pi * (100 - 49)) < 1.0)
    // The points are within rounding of one of the two circles.
    assert(ring.points.forall(p => (p.length - 10f).abs < 0.001f || (p.length - 7f).abs < 0.001f))
  }

  test("neighbors share their points, and the last one those of the first") {
    val circle = painted(_.circle(0.1f, 0.7f, 3.3f, Color.White, segments = 7)).polygons
    val ring = painted(_.ring(0.1f, 0.7f, 3.3f, 0.9f, Color.White, segments = 7)).polygons
    assert(circle.size === 7 && ring.size === 7)
    for(i <- 0 until 7) {
      val next = (i + 1) % 7
      assert(circle(i)(2) === circle(next)(1))
      assert(ring(i)(1) === ring(next)(0) && ring(i)(2) === ring(next)(3))
    }
  }

  test("there are at least 3 segments") {
    for(segments <- Seq(-1, 0, 2, 3)) {
      assert(painted(_.circle(0f, 0f, 1f, Color.White, segments)).polygons.size === 3)
      assert(painted(_.ring(0f, 0f, 1f, 0.5f, Color.White, segments)).polygons.size === 3)
    }
  }

  test("shapes without a size or a thickness paint nothing") {
    for(size <- Seq(0f, -1f)) {
      assert(painted(_.circle(5f, 5f, size, Color.White)).area === 0.0)
      assert(painted(_.ellipse(5f, 5f, size, 3f, Color.White)).area === 0.0)
      assert(painted(_.ellipse(5f, 5f, 3f, size, Color.White)).area === 0.0)
      assert(painted(_.ring(5f, 5f, size, 1f, Color.White)).area === 0.0)
      assert(painted(_.ring(5f, 5f, 3f, size, Color.White)).area === 0.0)
      assert(painted(_.rectOutline(5f, 5f, 3f, 3f, size, Color.White)).area === 0.0)
    }
    assert(painted(_.rectOutline(5f, 5f, 0f, 3f, 1f, Color.White)).area === 0.0)
  }
}
