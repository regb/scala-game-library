package sgl.examples.gameobject.headlesscontrol

import org.scalatest.funsuite.AnyFunSuite
import sgl.{Application, CanvasProvider, CapturedFrame, DesktopSystemProvider, FontFace, Java2DFontProvider, OpenGLCanvasProvider, WindowProvider}
import sgl.awt.{AWTCanvasProvider, AWTWindowProvider}
import sgl.assets.AssetFactory
import sgl.engine.gameobject._
import sgl.engine.gameobject.render2d.{Render2D, Text2D}
import sgl.geometry.Vec2
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.{Loader, NoLoggingProvider}

/** Text in a font loaded from a file, drawn by the font renderer of the JVM.
  *
  * The file is Noto Sans, which is also the font built into SGL: the same text
  * in both has to come out the same, within what antialiasing changes.
  */
class LoadedFontSuite extends AnyFunSuite {
  private val Line = "Hamburgefonstiv 0123, Éé!"
  private val Noto = AssetFactory.font("third_party/fonts/noto-sans/NotoSans-Regular.ttf")
  private val Width = 640
  private val Height = 240

  /** Assets are files of the repository here. */
  private trait Files extends DesktopSystemProvider {
    override protected[sgl] def openDesktopResource(resourceName: String): java.io.InputStream = {
      val file = new java.io.File(resourceName)
      if(file.isFile) new java.io.FileInputStream(file) else null
    }
  }

  private def await[A](loader: Loader[A]): A = {
    val deadline = System.nanoTime + 10000000000L
    while(!loader.isLoaded && System.nanoTime < deadline) Thread.sleep(5)
    loader.value.getOrElse(fail("The font did not load in time")).get
  }

  test("the engine draws a loaded font where and as large as its measures say") {
    var loaded: Option[FontFace] = None
    trait Game extends OpenGLGameObjectApp {
      override def configure(builder: GameBuilder): Unit =
        builder
          .setGlobal(ClearColor(0f, 0f, 0f, 1f))
          .addSystem(Stage.Render, GameSystem("text") {
            summon[GameContext].global[Render2D].screen() { painter =>
              loaded.foreach(font => painter.text(Line, Vec2(10f, 10f), 40f, Color.White, font))
              painter.text(Line, Vec2(10f, 130f), 40f)
            }
          })
    }
    object app extends HeadlessOpenGLApp with Game with Files with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (Width, Height)
    }

    app.start()
    try {
      val font = await(app.loadFontFace(Noto))
      assert(math.abs(Text2D.width(Line, 40f, font) - Text2D.width(Line, 40f)) < 0.05f)
      assert(math.abs(Text2D.lineHeight(40f, font) - Text2D.lineHeight(40f)) < 0.05f)
      loaded = Some(font)
      val frame = capture(app)
      sameText(frame)

      // Once closed, its glyphs leave the GPU and it cannot be drawn.
      loaded = None
      font.close()
      app.step(1.0 / 60.0)
      assert(font.isClosed)
    } finally app.stop()
  }

  test("a character the font lacks is taken from a fallback, on the same line") {
    // The built-in font has no euro sign: it comes from the file, last, where
    // the characters before it left the pen.
    val mixed = "Hamburg 12 €"
    var fonts: Option[(FontFace, FontFace)] = None
    trait Game extends OpenGLGameObjectApp {
      override def configure(builder: GameBuilder): Unit =
        builder
          .setGlobal(ClearColor(0f, 0f, 0f, 1f))
          .addSystem(Stage.Render, GameSystem("text") {
            summon[GameContext].global[Render2D].screen() { painter =>
              fonts.foreach { case (withFallback, file) =>
                painter.text(mixed, Vec2(10f, 10f), 40f, Color.White, withFallback)
                painter.text(mixed, Vec2(10f, 130f), 40f, Color.White, file)
              }
            }
          })
    }
    object app extends HeadlessOpenGLApp with Game with Files with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (Width, Height)
    }

    app.start()
    try {
      val file = await(app.loadFontFace(Noto))
      val withFallback = FontFace.default().withFallbacks(file)
      assert(!FontFace.default().has('€'.toInt) && withFallback.has('€'.toInt))
      assert(math.abs(Text2D.width(mixed, 40f, withFallback) - Text2D.width(mixed, 40f, file)) < 0.05f)
      assert(math.abs(Text2D.width(mixed, 40f, withFallback) - Text2D.width(mixed, 40f)) > 1f, "not as with the character that stands for a missing one")
      fonts = Some((withFallback, file))
      sameText(capture(app), Text2D.width(mixed, 40f, withFallback))
    } finally app.stop()
  }

  test("the OpenGL Canvas draws a loaded font where and as large as its measures say") {
    trait Game extends Application {
      this: CanvasProvider with WindowProvider =>
      var font: Option[Graphics.Font] = None
      override def frame(dt: Double): Unit = withFrameCanvas { canvas =>
        canvas.drawRect(0f, 0f, Width.toFloat, Height.toFloat, Graphics.defaultPaint.withColor(Graphics.Color.Black))
        val white = Graphics.defaultPaint.withColor(Graphics.Color.White)
        val builtIn = white.withFont(Graphics.Font.Default.withSize(40))
        val ascent = FontFace.default().ascent(40f)
        font.foreach(f => canvas.drawString(Line, 10f, 10f + ascent, white.withFont(f.withSize(40))))
        canvas.drawString(Line, 10f, 130f + ascent, builtIn)
      }
    }
    object app extends HeadlessOpenGLApp with OpenGLCanvasProvider with Game with Files with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (Width, Height)
    }

    app.start()
    try {
      app.font = Some(await(app.Graphics.Font.load(Noto)))
      sameText(capture(app))
    } finally app.stop()
  }

  test("the AWT Canvas measures a loaded font from its file, and Java2D draws it as wide") {
    // Pairs that a font kerns, which would make the text narrower than its measures.
    val kerned = "AVATAR Toy Wave, Éé!"
    object provider extends AWTCanvasProvider
        with AWTWindowProvider
        with Files
        with Java2DFontProvider
        with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (Width, Height)
      override def withFrameCanvas[A](f: Graphics.Canvas => A): A =
        throw new UnsupportedOperationException("The test supplies its own AWT canvas")
    }
    provider.gameCanvas = new java.awt.Canvas()
    provider.gameCanvas.setSize(Width, Height)
    import provider.Graphics

    val font = await(Graphics.Font.load(Noto)).withSize(40)
    val face = font.face.getOrElse(fail("A loaded font has the measures of its file"))
    val file = await(provider.loadFontFace(Noto))
    assert(face.width(kerned, 40f) == file.width(kerned, 40f))

    val image = new java.awt.image.BufferedImage(Width, Height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
      graphics.setRenderingHint(java.awt.RenderingHints.KEY_TEXT_ANTIALIASING, java.awt.RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
      val canvas = Graphics.AWTCanvas(graphics, Width.toFloat, Height.toFloat)
      val white = Graphics.defaultPaint.withColor(Graphics.Color.White).withFont(font)
      canvas.drawRect(0f, 0f, Width.toFloat, Height.toFloat, Graphics.defaultPaint.withColor(Graphics.Color.Black))
      val ascent = face.ascent(40f)
      // The whole line at once, then each character where the measures put it.
      canvas.drawString(kerned, 10f, 10f + ascent, white)
      for(index <- kerned.indices)
        canvas.drawString(kerned.substring(index, index + 1), 10f + face.width(kerned.take(index), 40f), 130f + ascent, white)

      val layout = canvas.renderText(kerned + " " + kerned, 500, white)
      assert(layout.lines == Vector(kerned, kerned))
      assert(layout.width == math.ceil(face.width(kerned, 40f)).toInt)
      assert(layout.lineHeight == math.ceil(face.lineHeight(40f)).toInt)
      assert(layout.ascent == math.ceil(face.ascent(40f)).toInt)
    } finally graphics.dispose()

    val argb = image.getRGB(0, 0, Width, Height, null, 0, Width)
    val rgba = new Array[Byte](argb.length * CapturedFrame.BytesPerPixel)
    for(pixel <- argb.indices) {
      rgba(pixel * 4) = ((argb(pixel) >>> 16) & 0xff).toByte
      rgba(pixel * 4 + 1) = ((argb(pixel) >>> 8) & 0xff).toByte
      rgba(pixel * 4 + 2) = (argb(pixel) & 0xff).toByte
      rgba(pixel * 4 + 3) = -1
    }
    sameText(new CapturedFrame(Width, Height, rgba), face.width(kerned, 40f))
  }

  test("a file that is not a font fails to load, and nothing is used in its place") {
    object app extends HeadlessOpenGLApp with OpenGLCanvasProvider with Application with Files with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (16, 16)
      override def frame(dt: Double): Unit = ()
    }
    app.start()
    try {
      def failure(path: String): Throwable = {
        val loader = app.Graphics.Font.load(AssetFactory.font(path))
        val deadline = System.nanoTime + 10000000000L
        while(!loader.isLoaded && System.nanoTime < deadline) Thread.sleep(5)
        loader.value.getOrElse(fail("Loading did not end")).failed.get
      }
      assert(failure("third_party/fonts/noto-sans/LICENSE").getMessage.contains("Not a TrueType"))
      failure("third_party/fonts/noto-sans/Missing.ttf")
    } finally app.stop()
  }

  private def capture(app: HeadlessOpenGLApp): CapturedFrame = {
    app.step(1.0 / 60.0)
    val capture = app.captureNextFrame()
    app.step(1.0 / 60.0)
    capture.value.flatMap(_.toOption).getOrElse(throw new IllegalStateException("Frame capture did not complete"))
  }

  /** The same text is in the top half of the frame and in the bottom half, in two fonts. */
  private def sameText(frame: CapturedFrame, width: Float = Text2D.width(Line, 40f)): Unit = {
    val top = ink(frame, 0, Height / 2)
    val bottom = ink(frame, Height / 2, Height)
    assert(math.abs(top.left - bottom.left) <= 1, s"$top $bottom")
    assert(math.abs(top.right - bottom.right) <= 1, s"$top $bottom")
    assert(math.abs(top.top - (bottom.top - Height / 2)) <= 1, s"$top $bottom")
    assert(math.abs(top.bottom - (bottom.bottom - Height / 2)) <= 1, s"$top $bottom")
    // As much ink, within a tenth.
    assert(math.abs(top.amount - bottom.amount) < bottom.amount / 10, s"$top $bottom")
    assert(top.right <= 10f + width + 1f)
  }

  private final case class Ink(left: Int, top: Int, right: Int, bottom: Int, amount: Long)

  private def ink(frame: CapturedFrame, from: Int, until: Int): Ink = {
    var left = frame.width
    var top = frame.height
    var right = -1
    var bottom = -1
    var amount = 0L
    for(y <- from until until; x <- 0 until frame.width) {
      val value = frame.rgba((y * frame.width + x) * CapturedFrame.BytesPerPixel) & 0xff
      amount += value
      if(value > 64) {
        left = math.min(left, x)
        top = math.min(top, y)
        right = math.max(right, x)
        bottom = math.max(bottom, y)
      }
    }
    assert(right >= left, "Expected text in this half of the frame")
    Ink(left, top, right, bottom, amount)
  }
}
