package sgl

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.assets.{AssetFactory, DrawableAsset}
import sgl.util.Loader

class BatchedCanvasProviderSuite extends AnyFunSuite {
  private final class App extends BatchedCanvasProvider with NoFontProvider with WindowProvider with TestSystemProvider {
    final class TestWindow extends AbstractWindow {
      override val width: Int = 200
      override val height: Int = 100
      override val xppi: Float = 160f
      override val yppi: Float = 160f
      override val logicalPpi: Float = 160f
    }
    override type Window = TestWindow
    override val Window: TestWindow = new TestWindow

    object TestGraphics extends BatchedGraphics
    override val Graphics: TestGraphics.type = TestGraphics

    /** What was asked of the backend, in order. */
    val calls = mutable.ArrayBuffer.empty[String]
    /** The position in pixels of each vertex drawn. */
    val vertices = mutable.ArrayBuffer.empty[(Int, Int)]
    private var textures = 0

    private[sgl] override type CanvasTexture = String

    private[sgl] override def loadCanvasImage(asset: DrawableAsset): Loader[CanvasImage] =
      Loader.successful(new CanvasImage("image", 10, 20))
    private[sgl] override def releaseCanvasImage(image: CanvasImage): Unit = {
      flushCanvas()
      calls += s"release ${image.texture}"
    }
    private[sgl] override def newCanvasGlyphs(): GlyphCache[String] = new GlyphCache[String](
      _ => {
        textures += 1
        s"glyphs$textures"
      },
      (_, _, _, _, _, _) => (),
      page => calls += s"release $page",
      1024
    )
    private[sgl] override def canvasTextureSlots: Int = 8
    private[sgl] override def beginCanvas(): Unit = calls += "begin"
    private[sgl] override def endCanvas(): Unit = calls += "end"
    private[sgl] override def drawCanvasBatch(batch: VertexBatch[String]): Unit = {
      batch.values.take(batch.length).grouped(BatchedCanvasProvider.VertexFloats).foreach { vertex =>
        vertices += ((scala.math.round((vertex(0) + 1f) * 100f), scala.math.round((1f - vertex(1)) * 50f)))
      }
      val used = mutable.ArrayBuffer.empty[String]
      val _ = batch.foreachRun((_, texture) => used += texture)((_, count) => calls += s"draw $count${used.map(" " + _).mkString}")
    }
    private[sgl] override def setCanvasClip(clip: Option[ClipRect]): Unit = calls += (clip match {
      case Some(ClipRect(left, top, right, bottom)) => s"clip ${left.toInt} ${top.toInt} ${right.toInt} ${bottom.toInt}"
      case None => "no clip"
    })

    val paint: Graphics.Paint = Graphics.defaultPaint
    val bitmap: Graphics.Bitmap = Graphics.loadImage(AssetFactory.drawable("image.png")).value.get.get
  }

  test("shapes are drawn together, where the transform puts them") {
    val app = new App
    app.withFrameCanvas { canvas =>
      canvas.withSave {
        canvas.translate(50f, 20f)
        canvas.scale(2f, 1f)
        canvas.drawRect(0f, 0f, 10f, 30f, app.paint)
      }
      canvas.drawBitmap(app.bitmap, 5f, 6f)
    }
    assert(app.calls.toSeq == Seq("begin", "draw 12 image", "end"))
    assert(app.vertices.take(6).toSet == Set((50, 20), (70, 20), (70, 50), (50, 50)))
    assert(app.vertices.drop(6).toSet == Set((5, 6), (15, 6), (15, 26), (5, 26)))
  }

  test("what was drawn before a clip changes is drawn with the one before") {
    val app = new App
    app.withFrameCanvas { canvas =>
      canvas.drawRect(0f, 0f, 1f, 1f, app.paint)
      canvas.withSave {
        canvas.clipRect(10f, 10f, 50f, 50f)
        canvas.clipRect(20f, 0f, 100f, 30f)
        canvas.drawRect(0f, 0f, 1f, 1f, app.paint)
      }
      canvas.drawLine(0f, 0f, 1f, 1f, app.paint)
    }
    assert(app.calls.toSeq == Seq("begin", "draw 6", "clip 10 10 60 60", "clip 20 10 60 30", "draw 6", "no clip", "draw 6", "end"))
  }

  test("an image is drawn before it is released, and not after") {
    val app = new App
    app.withFrameCanvas { canvas =>
      canvas.drawBitmap(app.bitmap, 0f, 0f)
      app.bitmap.release()
      app.bitmap.release()
      assertThrows[IllegalStateException](canvas.drawBitmap(app.bitmap, 0f, 0f))
    }
    assert(app.calls.toSeq == Seq("begin", "draw 6 image", "release image", "end"))
  }

  test("text is drawn from pages of glyphs, which are freed at the end") {
    val app = new App
    app.disposeCanvasGlyphs()
    assert(app.calls.isEmpty)
    app.withFrameCanvas { canvas => canvas.drawString("ab", 0f, 20f, app.paint) }
    app.disposeCanvasGlyphs()
    assert(app.calls.toSeq == Seq("begin", "draw 12 glyphs1", "end", "release glyphs1"))
  }

  test("a frame ends when the game fails, and the next one can start") {
    val app = new App
    assertThrows[NoSuchElementException](app.withFrameCanvas(_ => throw new NoSuchElementException))
    app.withFrameCanvas { _ => assertThrows[IllegalStateException](app.withFrameCanvas(_ => ())) }
    assert(app.calls.toSeq == Seq("begin", "end", "begin", "end"))
  }
}
