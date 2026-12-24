package sgl
package awt

import sgl.desktop.JavaSoundAudioProvider
import sgl.util._
import stainless.annotation.contracts.changesStable
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

import java.awt.image.BufferedImage
import java.awt.{Graphics2D, RenderingHints, Rectangle}
import java.awt

trait AWTApp extends AWTCanvasProvider with Java2DFontProvider with AWTInputProvider with JavaSoundAudioProvider
                with AWTWindowProvider with ThreadPoolSchedulerProvider with FrameCaptureProvider {

  this: Application with LoggingProvider with DesktopSystemProvider =>

  val TargetFps: Option[Int] = Some(30)
  StaticChecks.require(TargetFps.forall(fps => fps > 0))

  private var currentFrameCanvas: Option[Graphics.Canvas] = None

  override def withFrameCanvas[A](f: Graphics.Canvas => A): A =
    currentFrameCanvas match {
      case Some(canvas) => f(canvas)
      case None => throw new IllegalStateException("Canvas is only available during a frame")
    }

  /*
   * We use a separate thread to run the game loop as, I believe, the AWT
   * framework needs the main thread to be free to handle the main application
   * loop (which triggers input events and refresh). I might be wrong, so maybe
   * we should consider the option of just looping at the end of the main
   * instead of starting up a thread?
   */

  /** Controls whether the mouse cursor should be hidden. */
  val HideCursor: Boolean = false
  // TODO: we should provide an API to choose a custom cursor image.


  /** Set the anti-aliasing rendering hint (default is disabled).
    *
    * The hint is not guaranteed to be respected by java2d, but
    * the rendering will try to respect it if it can.
    */
  val EnableAntiAliasingHint = false

  /** Set the text anti-aliasing rendering hint (default is enabled).
    *
    * Text is usually expected to be smooth even when shape anti-aliasing is
    * disabled for pixel-art style rendering.
    */
  val EnableTextAntiAliasingHint = true

  /** Set the bilinear interpolation rendering hint (default is disabled).
    *
    * This is particularly useful when scaling up bitmaps, as
    * the default interpolation does not do enough interpolation
    * and the resulting bitmap is very pixely.
    *
    * This seems to cause slowness on some systems (old, no hardware
    * acceleation maybe), so it might sometimes make sense to disable.
    *
    * The hint is not guaranteed to be respected by java2d, but
    * the rendering will try to respect it if it can.
    */
  val EnableBilinearInterpolationHint = false

  @changesStable
  def main(args: Array[String]): Unit = {

    java.lang.System.setProperty("sun.java2d.opengl","True")

    this.gameCanvas = new awt.Canvas(AWTGraphicsConfig)
    this.applicationFrame = new ApplicationFrame(this.gameCanvas)
    this.applicationFrame.addWindowListener(new java.awt.event.WindowAdapter() {
      // The game is asked by its own thread: see the game loop.
      override def windowClosing(windowEvent: java.awt.event.WindowEvent): Unit = closeAsked = true
    })
    
    if(HideCursor) {
      // Transparent 16 x 16 pixel cursor image.
      val cursorImg = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB)
      val blankCursor = awt.Toolkit.getDefaultToolkit().createCustomCursor(cursorImg, new awt.Point(0, 0), "blank cursor")
      this.applicationFrame.getContentPane().setCursor(blankCursor)
    }

    this.gameCanvas.createBufferStrategy(2)
    this.updateWindowSize()

    this.registerInputListeners()
    this.Audio.init()

    try create()
    catch {
      case error: Throwable =>
        try dispose()
        finally {
          Scheduler.shutdown()
          applicationFrame.dispose()
        }
        throw error
    }

    // TODO: pause on minimize window ?

    println("xppi: " + Window.xppi)
    println("yppi: " + Window.yppi)
    println("logical ppi: " + Window.logicalPpi)

    resumeThread()
  }

  private var gameLoop: GameLoop = null
  @volatile private var closeAsked = false

  private def resumeThread(): Unit = {
    gameLoop = new GameLoop
    val t = new Thread(gameLoop)
    Scheduler.resume()
    t.start()
  }
  protected def pauseThread(): Unit = {
    Scheduler.pause()
    if(gameLoop != null) gameLoop.running = false
  }

  private class GameLoop extends Runnable {

    /*
     * Should be careful with milliseconds and nanoseconds. At the game level,
     * delta time for simulation should be at the millisecond step, but internally
     * to the loop for measuring delta, we use System.nanoTime, which returns
     * nanoseconds.
     *
     * Not sure about the performence of measuring nanoseconds. I read a bit of
     * everything online, but I have to think that taking a nanoTime measurement
     * cannot seriously slow down the app. It also seems necessary to compute dt
     * using System.nanoTime, as System.currentTimeMillis might have a huge jump
     * of value due to the local clock getting updated concurrently.
     *
     * It also seems like the granularity of millisecond is just not enough in
     * general, as it can sometime be off by 10ms, so not precise enough for a
     * game loop.
     */

    private implicit val Tag: AWTApp.this.Logger.Tag = Logger.Tag("game-loop")

    private val targetFramePeriod: Option[Long] = TargetFps.map(Application.framePeriodMillis)

    var running = true

    @changesStable
    override def run(): Unit = {

      try {
        var lastTime: Long = java.lang.System.nanoTime

        while(running) {

          // Dispatch all input events.
          processInputEvents()

          if(closeAsked) {
            closeAsked = false
            if(closeRequested()) pauseThread()
          }

          updateWindowSize()

          val frameBeginTime: Long = java.lang.System.nanoTime

          // Not sure why, but it seems like getting the getBufferStrategy on
          // each frame is important, otherwise sometimes the screen stays blank
          // (even though the strategy is not null, and the loop is running
          // forever). Here we get it back from the gameCanvas on each frame, and
          // it seems to work better.
          val strategy = gameCanvas.getBufferStrategy()

          // TODO: probably want to have some ways to extract such monitoring data
          // println("heap used: " + java.lang.Runtime.getRuntime.totalMemory())
          // println("heap max: " + java.lang.Runtime.getRuntime.maxMemory())
          // println("heap free: " + java.lang.Runtime.getRuntime.freeMemory())
          
          // Not too sure why we do these loops, but it seems like the buffers
          // used in the strategy can get lost/restored and if that happens
          // while rendering, we need to perform the rendering again. The tricky
          // bit is that we call gameLoopStep multiple times, but it should work
          // as the first call gets the real dt, then the next call will have
          // a dt of about 0, and it should not simulate anything new in the physics,
          // and instead just re-render.
          var contentsLost = true
          while(contentsLost) {
            var contentsRestored = true
            while(contentsRestored) {
              val displayGraphics = strategy.getDrawGraphics().asInstanceOf[Graphics2D]
              val captureBatch = beginFrameCapture()
              val capturedImage =
                if(captureBatch.requested)
                  Some(new BufferedImage(gameCanvas.getWidth, gameCanvas.getHeight, BufferedImage.TYPE_INT_ARGB))
                else None
              val g = capturedImage.map(_.createGraphics()).getOrElse(displayGraphics)

              try {
                if(EnableAntiAliasingHint)
                  g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
                if(EnableTextAntiAliasingHint) {
                  g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
                  g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
                }
                if(EnableBilinearInterpolationHint) {
                  // There's also the BICUBIC interpolation, but that seems too slow for games on the
                  // few examples I used it, the FPS dropped significantly.
                  g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
                }

                val bounds = new Rectangle(0, 0, gameCanvas.getWidth, gameCanvas.getHeight)
                g.setClip(bounds)

                val canvas: Graphics.Canvas = Graphics.AWTCanvas(g, gameCanvas.getWidth.toFloat, gameCanvas.getHeight.toFloat)

                val newTime = java.lang.System.nanoTime
                // The clock never goes back, and no frame takes thirty years
                StaticChecks.assume(0L <= newTime - lastTime && newTime - lastTime <= 1000000000000000000L)
                val dt = (newTime - lastTime).toDouble / 1000000000.0
                lastTime = newTime

                currentFrameCanvas = Some(canvas)
                try frame(dt)
                finally currentFrameCanvas = None

                capturedImage.foreach(image => displayGraphics.drawImage(image, 0, 0, null))
                completeFrameCapture(captureBatch, capturedFrameFromImage(capturedImage.get))
              } catch {
                case error: Throwable =>
                  failFrameCapture(captureBatch, error)
                  throw error
              } finally {
                if(g ne displayGraphics) g.dispose()
                displayGraphics.dispose()
              }
              contentsRestored = strategy.contentsRestored()
            }

            strategy.show()
            contentsLost = strategy != null && strategy.contentsLost()
          }

          val frameEndTime: Long = java.lang.System.nanoTime
          val frameElapsedTime: Long = frameEndTime - frameBeginTime

          val sleepTime: Long = targetFramePeriod.map(fp => fp - frameElapsedTime/(1000L*1000L)).getOrElse(0)

          if(sleepTime > 0) {
            Thread.sleep(sleepTime)
          } else if(sleepTime < 0) {
            logger.warning(s"negative sleep time. target frame period: $targetFramePeriod, elapsed time: ${frameElapsedTime/(1000*1000)}.")
          }
        }
      } catch {
        case e: Exception => {
          println("A fatal error happened")
          e.printStackTrace()
        }
      }

      try pause()
      catch { case error: Exception => logger.warning("Error while pausing application during shutdown: " + error.getMessage) }
      try dispose()
      catch { case error: Exception => logger.warning("Error while disposing application during shutdown: " + error.getMessage) }
      Scheduler.shutdown()
      System.exit()
    }
  }

  private def capturedFrameFromImage(image: BufferedImage): CapturedFrame = {
    val argb = image.getRGB(0, 0, image.getWidth, image.getHeight, null, 0, image.getWidth)
    // Four bytes for each pixel have to fit in an array
    StaticChecks.assume(argb.length <= 500000000)
    val rgba = new Array[Byte](argb.length * CapturedFrame.BytesPerPixel)
    var pixel = 0
    var offset = 0
    (while(pixel < argb.length) {
      val color = argb(pixel)
      rgba(offset) = ((color >>> 16) & 0xff).toByte
      rgba(offset + 1) = ((color >>> 8) & 0xff).toByte
      rgba(offset + 2) = (color & 0xff).toByte
      rgba(offset + 3) = ((color >>> 24) & 0xff).toByte
      pixel += 1
      offset += CapturedFrame.BytesPerPixel
    }).invariant(0 <= pixel && pixel <= argb.length && offset == pixel * CapturedFrame.BytesPerPixel)
    new CapturedFrame(image.getWidth, image.getHeight, rgba)
  }

}
