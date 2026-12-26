package sgl.headless.opengl

import java.io.{ByteArrayInputStream, ByteArrayOutputStream, InputStream}
import java.util.concurrent.{CountDownLatch, Executors, TimeUnit}
import javax.imageio.ImageIO
import scala.concurrent.ExecutionContext

import org.scalatest.funsuite.AnyFunSuite
import sgl.{Application, CapturedFrame, DesktopSystemProvider, Input, InputProcessor}
import sgl.assets.TextureFilter
import sgl.util.{Loader, NoLoggingProvider}

class HeadlessOpenGLAppSuite extends AnyFunSuite {
  test("surfaceless EGL accepts input and captures frames with llvmpipe") {
    var keyDownEvents = 0
    var keyUpEvents = 0

    object app extends HeadlessOpenGLApp
        with Application
        with DesktopSystemProvider
        with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (8, 6)

      override def create(): Unit = Input.setInputProcessor(new InputProcessor {
        override def keyDown(key: Input.Keys.Key): Boolean = {
          keyDownEvents += 1
          false
        }

        override def keyUp(key: Input.Keys.Key): Boolean = {
          keyUpEvents += 1
          false
        }
      })

      override def frame(dt: Double): Unit = {
        OpenGL.viewport(0, 0, Window.width, Window.height)
        if(Input.isKeyPressed(Input.Keys.Right)) OpenGL.clearColor(0.25f, 0.5f, 0.75f, 1.0f)
        else OpenGL.clearColor(0.75f, 0.5f, 0.25f, 1.0f)
        OpenGL.clear(OpenGL.ColorBufferBit)
      }

      override def dispose(): Unit = Input.clearInputProcessor()
    }

    app.start()
    try {
      assert(app.rendererName.toLowerCase.contains("llvmpipe"), s"Expected llvmpipe, got ${app.rendererName}")

      val pressedFrame = app.captureNextFrame()
      val controllerThread = new Thread(() => app.Controller.keyDown(Input.Keys.Right))
      controllerThread.start()
      controllerThread.join()
      app.step(1.0 / 60.0)

      assert(keyDownEvents == 1)
      assertEveryPixel(pressedFrame.value.get.get, red = 64, green = 128, blue = 191, alpha = 255)

      val releasedFrame = app.captureNextFrame()
      app.Controller.keyUp(Input.Keys.Right)
      app.step(1.0 / 60.0)

      assert(keyUpEvents == 1)
      assertEveryPixel(releasedFrame.value.get.get, red = 191, green = 128, blue = 64, alpha = 255)
    } finally app.stop()
  }

  test("a controller types text, and repeats the keys that are down") {
    var seen = Vector.empty[String]
    object app extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (8, 6)
      override def create(): Unit = Input.setInputProcessor(new InputProcessor {
        override def keyDown(key: Input.Keys.Key): Boolean = { seen :+= s"down $key"; true }
        override def keyRepeated(key: Input.Keys.Key): Boolean = { seen :+= s"repeated $key"; true }
        override def textInput(text: String): Boolean = { seen :+= s"typed $text"; true }
      })
      override def frame(dt: Double): Unit = ()
      override def dispose(): Unit = Input.clearInputProcessor()
    }
    app.start()
    try {
      app.Controller.keyRepeated(Input.Keys.Backspace)
      app.Controller.keyDown(Input.Keys.Backspace)
      app.Controller.keyRepeated(Input.Keys.Backspace)
      app.Controller.textInput("é")
      app.step(1.0 / 60.0)
      assert(seen == Vector("down Backspace", "repeated Backspace", "typed é"))
    } finally app.stop()
  }

  test("the clipboard of a window that is not shown is its own") {
    object app extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (8, 6)
      override def create(): Unit = ()
      override def frame(dt: Double): Unit = ()
      override def dispose(): Unit = ()
    }
    assert(app.Window.pasteText().value.exists(_.isFailure))
    app.Window.copyText("Hi é")
    assert(app.Window.pasteText().value.exists(_.toOption.contains("Hi é")))
    assert(!app.Window.canFullscreen)
  }

  test("closing during startup drains queued texture uploads and rejects late workers") {
    val bytes = new ByteArrayOutputStream
    assert(ImageIO.write(new java.awt.image.BufferedImage(2, 3, java.awt.image.BufferedImage.TYPE_INT_ARGB), "png", bytes))
    val png = bytes.toByteArray

    for(_ <- 0 until 3) {
      val workers = Executors.newFixedThreadPool(5)
      val owner = Thread.currentThread()
      val submitDuringDispose = new CountDownLatch(1)
      val queued = new CountDownLatch(4)
      val finishAfterStop = new CountDownLatch(1)
      val rejected = new CountDownLatch(1)
      val errors = new java.util.concurrent.ConcurrentLinkedQueue[Throwable]
      var uploaded = 0

      object app extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
        override val frameDimension: (Int, Int) = (8, 6)
        override implicit val executionContext: ExecutionContext = ExecutionContext.fromExecutor(workers, error => { val _ = errors.add(error) })
        var late: Loader[OpenGL.TextureImage] = _

        override protected[sgl] def openDesktopResource(name: String): InputStream = {
          if(name == "late.png") assert(finishAfterStop.await(10, TimeUnit.SECONDS))
          new ByteArrayInputStream(png)
        }

        override def runOnOpenGLThread(task: => Unit): Unit = {
          if(Thread.currentThread() eq owner) super.runOnOpenGLThread(task)
          else {
            assert(submitDuringDispose.await(10, TimeUnit.SECONDS))
            super.runOnOpenGLThread(task)
            queued.countDown()
          }
        }

        private def resource(name: String) = OpenGL.loadTexture2DResource(name, TextureFilter.Nearest, generateMipmaps = false)

        override def create(): Unit = {
          val loads = Vector(resource("first.png"), resource("shared.png"),
            resource("second.png"), resource("shared.png"))
          loads.foreach(_.onLoad { result => runOnOpenGLThread {
            val image = result.get
            assert((image.width, image.height) == (2, 3))
            OpenGL.deleteTexture(image.texture)
            uploaded += 1
          }})
          late = resource("late.png")
          late.onLoad(_ => rejected.countDown())
        }
        override def frame(dt: Double): Unit = ()
        override def dispose(): Unit = {
          submitDuringDispose.countDown()
          assert(queued.await(10, TimeUnit.SECONDS))
        }
      }

      try {
        app.start()
        app.stop()
        finishAfterStop.countDown()
        assert(rejected.await(10, TimeUnit.SECONDS))
      } finally {
        finishAfterStop.countDown()
        workers.shutdown()
        assert(workers.awaitTermination(10, TimeUnit.SECONDS))
      }
      assert(uploaded == 4)
      assert(app.late.value.exists(_.failed.toOption.exists(_.getMessage.contains("context is not running"))))
      assert(errors.isEmpty, errors.toString)
      intercept[IllegalStateException](app.runOnOpenGLThread(fail("the context is closed")))
    }
  }

  private def assertEveryPixel(frame: CapturedFrame, red: Int, green: Int, blue: Int, alpha: Int): Unit = {
    var offset = 0
    while(offset < frame.rgba.length) {
      assert((frame.rgba(offset) & 0xff) == red)
      assert((frame.rgba(offset + 1) & 0xff) == green)
      assert((frame.rgba(offset + 2) & 0xff) == blue)
      assert((frame.rgba(offset + 3) & 0xff) == alpha)
      offset += CapturedFrame.BytesPerPixel
    }
  }

  // A game with its own `frame` gets what its traits do on the game thread,
  // such as applying what was loaded on another thread, without asking.
  test("a step gives the app its turn on the game thread before the frame") {
    var seen = Vector.empty[String]
    object app extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (8, 6)
      override def create(): Unit = ()
      override def beforeFrame(): Unit = { super.beforeFrame(); seen :+= "before" }
      override def frame(dt: Double): Unit = seen :+= "frame"
      override def dispose(): Unit = ()
    }
    app.start()
    try {
      app.step(1.0 / 60.0)
      app.step(1.0 / 60.0)
      assert(seen == Vector("before", "frame", "before", "frame"))
    } finally app.stop()
  }
}
