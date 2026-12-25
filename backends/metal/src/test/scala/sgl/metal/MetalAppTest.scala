package sgl
package metal

import _root_.sgl.assets.AssetFactory
import _root_.sgl.util.Loader

import scala.util.{Failure, Success, Try}
import scalanative.unsafe._

/** Draws frames without a window, and looks at their pixels. */
object MetalAppTest extends MetalAppBase with Application with WindowProvider with SystemLogProvider {
  import Graphics.{Bitmap, Canvas, Color}

  final class TestWindow extends AbstractWindow {
    var width = 40
    var height = 30
    override def logicalPpi: Float = 160f
    override def xppi: Float = 160f
    override def yppi: Float = 160f
  }
  override type Window = TestWindow
  override val Window = new TestWindow

  // The folder that Bazel runs a test in.
  override protected val MetalAssetsRoot: String = "."

  private val Assets = "backends/metal/src/test/assets/"
  // A tone of 0.2 seconds.
  private val Beep = AssetFactory.audio(Assets + "beep.wav")

  private var drawing: () => Unit = () => ()
  override def frame(dt: Double): Unit = drawing()

  /** The pixels of a frame that is drawn like that. */
  private def draw(body: Canvas => Unit): CapturedFrame = {
    drawing = () => withFrameCanvas(body)
    val captured = captureNextFrame()
    renderFrame(0.0)
    captured.value.get.get
  }

  private var failures = 0

  private def test(name: String)(body: => Unit): Unit = Try(body) match {
    case Success(_) => println("ok: " + name)
    case Failure(error) =>
      failures += 1
      println("FAILED: " + name)
      error.printStackTrace()
  }

  private def check(condition: Boolean, message: => String): Unit = if(!condition) throw new AssertionError(message)

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = y * frame.rowStride + x * 4
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  private def checkPixel(frame: CapturedFrame, x: Int, y: Int, expected: (Int, Int, Int)): Unit = {
    val actual = pixel(frame, x, y)
    // Devices round what they blend differently.
    val near = actual.productIterator.zip(expected.productIterator).forall {
      case (a: Int, b: Int) => scala.math.abs(a - b) <= 1
      case _ => false
    }
    check(near, s"The pixel at $x, $y is $actual instead of $expected")
  }

  private def checkFails[E](result: Try[?])(implicit expected: scala.reflect.ClassTag[E]): Unit = result match {
    case Failure(expected(_)) => ()
    case other => check(false, s"$other instead of ${expected.runtimeClass.getName}")
  }

  private def loaded[A](loader: Loader[A]): A = loader.value.get.get
  private def loadPixels(): Bitmap = loaded(Graphics.loadImage(AssetFactory.drawable(Assets + "pixels.png")))
  private def paint(color: Color) = Graphics.defaultPaint.withColor(color)

  private val Black = (0, 0, 0)
  private val Red = (255, 0, 0)
  private val Green = (0, 255, 0)
  private val Blue = (0, 0, 255)

  def main(args: Array[String]): Unit = {
    startMetal()
    MetalBridge.sgl_metal_resize(Window.width, Window.height)
    try {
      canvasTests()
      bitmapTests()
      textTests()
      frameTests()
      audioTests()
      inputTests()
      timeTests()
      logger.info("The log takes accents: é")(Logger.Tag("test"))
    } finally stopMetal()
    if(failures > 0) {
      println(s"$failures failed")
      sys.exit(1)
    }
  }

  private def canvasTests(): Unit = {
    test("a rectangle covers its pixels, on black") {
      val frame = draw(_.drawRect(2, 3, 10, 5, paint(Color.Red)))
      checkPixel(frame, 2, 3, Red)
      checkPixel(frame, 11, 7, Red)
      checkPixel(frame, 1, 3, Black)
      checkPixel(frame, 2, 2, Black)
      checkPixel(frame, 12, 7, Black)
      checkPixel(frame, 11, 8, Black)
      check(frame.rgba.indices.forall(i => i % 4 != 3 || frame.rgba(i) == -1), "The frame is not opaque")
    }

    test("colors are blended with what is behind, in the order they are drawn") {
      val frame = draw { canvas =>
        canvas.drawRect(0, 0, 20, 20, paint(Color.rgb(0, 0, 200)))
        canvas.drawRect(0, 0, 20, 20, paint(Color.rgba(255, 0, 0, 128)))
      }
      checkPixel(frame, 5, 5, (128, 0, 100))
    }

    test("shapes are transformed, until the end of withSave") {
      val frame = draw { canvas =>
        canvas.withSave {
          canvas.translate(20, 10)
          canvas.scale(2, 2)
          canvas.rotate(scala.math.Pi.toFloat / 2)
          // To the right and then down, once turned: down, and to the left.
          canvas.drawRect(0, 0, 5, 2, paint(Color.Red))
        }
        canvas.drawRect(0, 0, 1, 1, paint(Color.Green))
      }
      checkPixel(frame, 19, 10, Red)
      checkPixel(frame, 16, 19, Red)
      checkPixel(frame, 20, 10, Black)
      checkPixel(frame, 15, 10, Black)
      checkPixel(frame, 19, 20, Black)
      checkPixel(frame, 0, 0, Green)
      checkPixel(frame, 1, 0, Black)
    }

    test("clips are intersected, and undone at the end of withSave") {
      val frame = draw { canvas =>
        canvas.withSave {
          canvas.clipRect(5, 5, 20, 20)
          canvas.withSave {
            canvas.clipRect(0, 0, 10, 10)
            canvas.drawRect(0, 0, 40, 30, paint(Color.Red))
          }
          canvas.drawRect(12, 0, 2, 30, paint(Color.Green))
        }
        canvas.withSave {
          canvas.clipRect(-10, -10, 5, 5)
          canvas.drawRect(-10, -10, 100, 100, paint(Color.Blue))
        }
        canvas.drawRect(39, 29, 1, 1, paint(Color.Blue))
      }
      checkPixel(frame, 5, 5, Red)
      checkPixel(frame, 9, 9, Red)
      checkPixel(frame, 4, 5, Black)
      checkPixel(frame, 10, 9, Black)
      checkPixel(frame, 12, 5, Green)
      checkPixel(frame, 12, 24, Green)
      checkPixel(frame, 12, 4, Black)
      checkPixel(frame, 12, 25, Black)
      checkPixel(frame, 0, 0, Black)
      checkPixel(frame, 39, 29, Blue)
      // The next frame has none.
      checkPixel(draw(_.drawRect(0, 0, 40, 30, paint(Color.Red))), 0, 0, Red)
    }

    test("an oval and a line") {
      val frame = draw { canvas =>
        canvas.drawOval(10, 10, 12, 8, paint(Color.Red))
        canvas.drawLine(20, 20.5f, 30, 20.5f, paint(Color.Green))
      }
      checkPixel(frame, 10, 10, Red)
      checkPixel(frame, 5, 10, Red)
      checkPixel(frame, 5, 6, Black)
      checkPixel(frame, 10, 14, Black)
      checkPixel(frame, 25, 20, Green)
      checkPixel(frame, 25, 21, Black)
    }

    test("more vertices than a buffer has at first, in several draws") {
      val frame = draw { canvas =>
        for(i <- 0 until 30000) canvas.drawRect((i % 40).toFloat, (i / 40 % 30).toFloat, 1, 1, paint(Color.Red))
        canvas.withSave {
          canvas.clipRect(0, 0, 40, 15)
          for(i <- 0 until 30000) canvas.drawRect((i % 40).toFloat, (i / 40 % 30).toFloat, 1, 1, paint(Color.Blue))
        }
      }
      for(x <- 0 until 40; y <- 0 until 30) checkPixel(frame, x, y, if(y < 15) Blue else Red)
    }
  }

  private def bitmapTests(): Unit = {
    test("a bitmap keeps its pixels when it is enlarged, and the colors of transparent ones") {
      val bitmap = loadPixels()
      check(bitmap.width == 4 && bitmap.height == 2, s"It is ${bitmap.width} by ${bitmap.height}")
      val frame = draw(_.drawBitmap(bitmap, 0, 0, 40, 20, 0, 0, 4, 2, 1f))
      checkPixel(frame, 0, 0, Red)
      checkPixel(frame, 9, 9, Red)
      checkPixel(frame, 10, 0, Green)
      checkPixel(frame, 20, 0, Blue)
      checkPixel(frame, 30, 0, (64, 32, 0))
      checkPixel(frame, 0, 10, (255, 255, 255))
      checkPixel(frame, 20, 10, Black)
      checkPixel(frame, 39, 19, (10, 20, 30))
      bitmap.release()
    }

    test("a part of a bitmap, half transparent") {
      val bitmap = loadPixels()
      val frame = draw(_.drawBitmap(bitmap, 4, 4, 2, 2, 1, 0, 1, 1, 0.5f))
      checkPixel(frame, 4, 4, (0, 128, 0))
      checkPixel(frame, 5, 5, (0, 128, 0))
      checkPixel(frame, 6, 4, Black)
      bitmap.release()
    }

    test("more bitmaps than a draw can have") {
      val bitmaps = Vector.fill(20)(loadPixels())
      val frame = draw { canvas =>
        for((bitmap, i) <- bitmaps.zipWithIndex) canvas.drawBitmap(bitmap, i.toFloat, 0, 1, 1, i % 3, 0, 1, 1, 1f)
      }
      for(i <- bitmaps.indices) checkPixel(frame, i, 0, Vector(Red, Green, Blue)(i % 3))
      bitmaps.foreach(_.release())
    }

    test("a bitmap that is released in a frame is still drawn in it, and cannot be again") {
      val bitmap = loadPixels()
      val frame = draw { canvas =>
        canvas.drawBitmap(bitmap, 0, 0, 1, 1, 0, 0, 1, 1, 1f)
        bitmap.release()
        bitmap.release()
      }
      checkPixel(frame, 0, 0, Red)
      checkFails[IllegalStateException](Try(draw(_.drawBitmap(bitmap, 0, 0, 1, 1, 0, 0, 1, 1, 1f))))
    }

    test("images that cannot be loaded") {
      checkFails[ResourceNotFoundException](Graphics.loadImage(AssetFactory.drawable(Assets + "missing.png")).value.get)
      checkFails[ResourceFormatUnsupportedException](Graphics.loadImage(AssetFactory.drawable(Assets + "broken.png")).value.get)
    }
  }

  private def textTests(): Unit = {
    // Where there is something else than black.
    def box(frame: CapturedFrame): (Int, Int, Int, Int) = {
      val drawn = for(y <- 0 until frame.height; x <- 0 until frame.width; if pixel(frame, x, y) != Black) yield (x, y)
      check(drawn.nonEmpty, "There is no text")
      (drawn.map(_._1).min, drawn.map(_._2).min, drawn.map(_._1).max, drawn.map(_._2).max)
    }

    def textWidth(text: String, paint: Graphics.Paint): Int = {
      var width = 0
      draw(canvas => width = canvas.renderText(text, 1000, paint).width)
      width
    }

    test("text is on its baseline, as wide as it is measured") {
      for(font <- Vector(Graphics.Font.Default, loaded(Graphics.Font.load(AssetFactory.font("third_party/fonts/audiowide/Audiowide-Regular.ttf"))))) {
        val text = paint(Color.White).withFont(font.withSize(20))
        val (left, top, right, bottom) = box(draw(_.drawString("HI", 4, 25, text)))
        val width = textWidth("HI", text)
        check(left >= 4 && left <= 8, s"It starts at $left")
        check(top >= 8 && top <= 12, s"Its top is at $top")
        check(bottom == 24 || bottom == 25, s"Its bottom is at $bottom")
        check(right > 4 + width / 2 && right <= 4 + width + 1, s"It ends at $right, and is $width wide")
      }
    }

    test("text is drawn in the color of the paint, on both sides of its center") {
      val (left, _, right, _) = box(draw(_.drawString("O", 20, 25, paint(Color.Red).withFont(Graphics.Font.Default.withSize(20)).withAlignment(Graphics.Alignments.Center))))
      check(scala.math.abs(left + right - 39) <= 2, s"It is from $left to $right")
      val frame = draw(_.drawRect(0, 0, 1, 1, paint(Color.Red)))
      checkPixel(frame, 0, 0, Red)
    }

    test("fonts that cannot be loaded") {
      checkFails[ResourceNotFoundException](Graphics.Font.load(AssetFactory.font(Assets + "missing.ttf")).value.get)
      checkFails[Exception](Graphics.Font.load(AssetFactory.font(Assets + "broken.png")).value.get)
    }
  }

  private def frameTests(): Unit = {
    test("a frame has the size of the window") {
      val before = (Window.width, Window.height)
      Window.width = 65
      Window.height = 7
      MetalBridge.sgl_metal_resize(Window.width, Window.height)
      val frame = draw(_.drawRect(64, 6, 1, 1, paint(Color.Red)))
      check(frame.width == 65 && frame.height == 7, s"It is ${frame.width} by ${frame.height}")
      checkPixel(frame, 64, 6, Red)
      checkPixel(frame, 63, 6, Black)
      Window.width = before._1
      Window.height = before._2
      MetalBridge.sgl_metal_resize(Window.width, Window.height)
    }

    test("nothing is drawn outside a frame, and a game can draw several canvases in one") {
      withFrameCanvas(_.drawRect(0, 0, 40, 30, paint(Color.Red)))
      drawing = () => {
        withFrameCanvas(_.drawRect(0, 0, 1, 1, paint(Color.Red)))
        withFrameCanvas(_.drawRect(1, 0, 1, 1, paint(Color.Green)))
      }
      val captured = captureNextFrame()
      renderFrame(0.0)
      val frame = captured.value.get.get
      checkPixel(frame, 0, 0, Red)
      checkPixel(frame, 1, 0, Green)
      checkPixel(frame, 2, 0, Black)
    }

    test("an error in a frame reaches the captures") {
      drawing = () => throw new NoSuchElementException("From the game")
      val captured = captureNextFrame()
      checkFails[NoSuchElementException](Try(renderFrame(0.0)))
      checkFails[NoSuchElementException](captured.value.get)
    }

    test("frames that are not captured") {
      drawing = () => withFrameCanvas(_.drawRect(0, 0, 1, 1, paint(Color.Red)))
      for(_ <- 0 until 10) renderFrame(0.0)
      checkPixel(draw(_.drawRect(0, 0, 1, 1, paint(Color.Green))), 0, 0, Green)
    }
  }

  private def audioTests(): Unit = {
    test("audio that cannot be loaded") {
      checkFails[ResourceNotFoundException](Audio.loadSound(AssetFactory.audio(Assets + "missing.wav")).value.get)
      checkFails[ResourceFormatUnsupportedException](Audio.loadSound(AssetFactory.audio(Assets + "broken.png")).value.get)
      checkFails[ResourceFormatUnsupportedException](Audio.loadMusic(AssetFactory.audio(Assets + "broken.png")).value.get)
    }

    test("another file is tried when the first cannot be read") {
      loaded(Audio.loadSound(AssetFactory.audio(Assets + "broken.png"), Beep)).dispose()
      loaded(Audio.loadMusic(AssetFactory.audio(Assets + "missing.wav"), Beep)).dispose()
    }

    test("sounds are played, paused, looped and stopped") {
      val original = loaded(Audio.loadSound(Beep))
      val sound = original.withConfig(0, 2f)
      original.dispose()
      sound.play(0f) match {
        // Such as a machine that runs tests.
        case None => println("There is nothing to play sounds on")
        case Some(once) =>
          check(sound.isPlaying(once), "It does not play")
          sound.pause(once)
          Thread.sleep(500)
          check(sound.isPlaying(once), "A paused sound is over")
          sound.resume(once)
          check(waitUntil(!sound.isPlaying(once)), "A sound does not end")
          sound.resume(once)
          check(!sound.isPlaying(once), "A sound that is over is resumed")

          val interrupted = sound.play(0f).get
          val paused = sound.play(0f).get
          sound.pause(paused)
          Audio.suspend()
          Thread.sleep(500)
          Audio.update()
          check(sound.isPlaying(interrupted), "A sound is over while the audio is suspended")
          Audio.restore()
          check(waitUntil(!sound.isPlaying(interrupted)), "A sound does not go on once the audio is back")
          check(sound.isPlaying(paused), "A paused sound goes on once the audio is back")
          sound.stop(paused)

          val looped = sound.looped(-1)
          val loop = looped.play(0f).get
          Thread.sleep(500)
          check(looped.isPlaying(loop), "A loop ends")
          looped.endLoop(loop)
          check(waitUntil(!looped.isPlaying(loop)), "A loop does not end")
          val stopped = looped.play(0f).get
          looped.stop(stopped)
          check(!looped.isPlaying(stopped), "It is not stopped")
          looped.dispose()
      }
      sound.dispose()
      check(sound.play(0f).isEmpty, "A disposed sound is played")
    }
  }

  private def timeTests(): Unit = {
    test("the offset from UTC is the one of the time zone, daylight saving included") {
      // 2026-01-15 and 2026-07-15, 12:00 UTC.
      for((zone, winter, summer) <- Vector(("Europe/Zurich", 1, 2), ("America/Los_Angeles", -8, -7))) {
        MetalText.withCString(zone)(name => scalanative.posix.stdlib.setenv(c"TZ", name, 1))
        scalanative.posix.time.tzset()
        for((at, hours) <- Vector(1768478400000L -> winter, 1784116800000L -> summer)) {
          val offset = System.utcOffsetMillis(at)
          check(offset == hours * 3600000L, s"$offset in $zone at $at")
        }
      }
    }
  }

  private def inputTests(): Unit = {
    import Input.Keys

    test("keys are the letters that they type, wherever they are") {
      check(MetalInput.key(0, 'a') == Some(Keys.A), "The key of A on an American keyboard")
      check(MetalInput.key(0, 'q') == Some(Keys.Q), "The same key on a French one")
      check(MetalInput.key(18, '&') == Some(Keys.Num1), "The key of 1 on a French keyboard")
      check(MetalInput.key(0, 'φ') == Some(Keys.A), "A key of a Greek keyboard")
      check(MetalInput.key(83, '1') == Some(Keys.Num1), "The 1 of the keypad")
      check(MetalInput.key(123, 0xF702) == Some(Keys.Left), "An arrow")
      check(MetalInput.key(41, ';') == None, "A key that SGL does not have")
    }

    test("what is pressed is released once, when the window loses the focus or before") {
      val events = scala.collection.mutable.ArrayBuffer.empty[String]
      Input.setInputProcessor(new InputProcessor {
        private def add(event: String): Boolean = { events += event; true }
        override def keyDown(key: Keys.Key): Boolean = add(s"down $key")
        override def keyUp(key: Keys.Key): Boolean = add(s"up $key")
        override def keyRepeated(key: Keys.Key): Boolean = add(s"repeated $key")
        override def mouseDown(x: Int, y: Int, button: Input.MouseButtons.MouseButton): Boolean = add(s"down $button $x $y")
        override def mouseUp(x: Int, y: Int, button: Input.MouseButtons.MouseButton): Boolean = add(s"up $button $x $y")
      })
      val input = new MetalInput
      def send(kind: Int, a: Int, b: Int, c: Int): Unit = check(input.handle(kind, a, b, c, 0f, 0f), "An unknown event")

      send(MetalInput.KeyDown, 0, 'a', 0)
      send(MetalInput.KeyRepeated, 0, 'a', 0)
      send(MetalInput.KeyUp, 0, 'a', 0)
      send(MetalInput.KeyDown, 49, ' ', 0)
      send(MetalInput.MouseDown, 3, 4, 1)
      send(MetalInput.MouseMoved, 5, 6, 0)
      input.releaseAll()
      send(MetalInput.KeyUp, 49, ' ', 0)
      send(MetalInput.MouseUp, 7, 8, 1)
      input.releaseAll()
      Input.clearInputProcessor()

      val expected = Vector("down A", "repeated A", "up A", "down Space", "down Right 3 4", "up Right 5 6", "up Space")
      check(events.toVector == expected, s"The events are $events")
    }
  }

  private def waitUntil(condition: => Boolean): Boolean = {
    val end = java.lang.System.nanoTime + 10L * 1000 * 1000 * 1000
    while(!condition && java.lang.System.nanoTime < end) {
      Audio.update()
      Thread.sleep(20)
    }
    condition
  }
}
