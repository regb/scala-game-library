package sgl
package html5

import sgl.util._

import org.scalajs.dom
import dom.html
import stainless.annotation.contracts.changesStable
import stainless.lang.StaticChecks

import scala.scalajs.js.annotation.JSExport

trait Html5OpenGLApp extends Html5WindowProvider with Html5OpenGLProvider with Html5FontProvider with Html5SystemProvider with Html5InputProvider with SingleThreadSchedulerProvider with Html5FrameCapture {
  this: Application with LoggingProvider =>

  val TargetFps: Option[Int] = None
  StaticChecks.require(TargetFps.forall(fps => fps > 0))
  /** How the canvas is laid out on the page, as in the HTML5 canvas backend. */
  val theme: themes.Theme

  var htmlCanvas: html.Canvas = null
  private var loopRunning = false
  private var applicationDisposed = false
  private var fallbackInterval: Option[Int] = None
  private var resizeListener: scala.scalajs.js.Function1[dom.Event, Unit] = null

  @JSExport
  @changesStable
  def run(canvas: html.Canvas): Unit = {
    if(loopRunning || applicationDisposed) throw new IllegalStateException("HTML5 application can only be run once")
    loopRunning = true
    htmlCanvas = canvas
    webglCanvas = canvas
    theme.init(canvas)
    themes.CanvasLayout.prepare(canvas, theme)

    dom.window.addEventListener("beforeunload", (_: dom.Event) => stop())
    registerInputListeners()

    initOpenGL(canvas.width, canvas.height)
    create()
    resize(canvas.width, canvas.height)

    resizeListener = (_: dom.Event) => {
      val (oldWidth, oldHeight) = (canvas.width, canvas.height)
      theme.onResize(canvas)
      themes.CanvasLayout.prepare(canvas, theme)
      if(canvas.width != oldWidth || canvas.height != oldHeight) {
        resizeOpenGL(canvas.width, canvas.height)
        resize(canvas.width, canvas.height)
      }
    }
    dom.window.addEventListener("resize", resizeListener)

    def runScheduler(): Unit = {
      if(!loopRunning) return
      if(Scheduler.run(5L)) {
        val _ = dom.window.setTimeout(() => runScheduler(), 20L)
      } else {
        val _ = dom.window.setTimeout(() => runScheduler(), 0)
      }
    }
    val _ = dom.window.setTimeout(() => runScheduler(), 50L)

    val requestAnimationFrameSupported = !scala.scalajs.js.isUndefined(scala.scalajs.js.Dynamic.global.requestAnimationFrame)
    val targetFramePeriod = TargetFps.map(Application.framePeriodMillis)

    var lastTime: Option[Double] = None
    StaticChecks.require(lastTime.forall(time => 0.0 <= time && time <= 1.0e16))
    def frameCode(now: Double): Unit = {
      if(!loopRunning) return
      // Trusted: browsers give a time in milliseconds
      StaticChecks.assume(0.0 <= now && now <= 1.0e16)
      // The clock of the computer, which the fallback reads, may be set back.
      val elapsedMillis = scala.math.max(0.0, now - lastTime.getOrElse(now))
      val shouldRender = !requestAnimationFrameSupported || lastTime.isEmpty || targetFramePeriod.forall(period => elapsedMillis >= period.toDouble)
      if(shouldRender) {
        lastTime = Some(now)
        val captureBatch = beginFrameCapture()
        try {
          html5BeforeFrame()
          frame((elapsedMillis min 1000.0) / 1000.0)
          completeFrameCapture(captureBatch, captureWebGLFrame(webgl, htmlCanvas.width, htmlCanvas.height))
        } catch {
          case error: Throwable =>
            failFrameCapture(captureBatch, error)
            throw error
        }
      }
      if(requestAnimationFrameSupported && loopRunning) {
        val _ = dom.window.requestAnimationFrame(t => frameCode(t))
      }
    }

    if(requestAnimationFrameSupported) {
      val _ = dom.window.requestAnimationFrame(t => frameCode(t))
    } else {
      fallbackInterval = Some(dom.window.setInterval(() => frameCode(scala.scalajs.js.Date.now()), targetFramePeriod.map(_.toDouble).getOrElse(1000d / 30d)))
    }
  }

  @JSExport
  @changesStable
  def stop(): Unit = {
    if(applicationDisposed) return
    loopRunning = false
    applicationDisposed = true
    fallbackInterval.foreach(dom.window.clearInterval)
    fallbackInterval = None
    if(resizeListener != null) dom.window.removeEventListener("resize", resizeListener)
    resizeListener = null
    disposeHtml5Input()
    try pause()
    finally {
      try dispose()
      finally disposeHtml5Resources()
    }
  }

  override protected def Html5GlobalKeyboardTarget: dom.EventTarget = dom.window
  override protected def Html5ReleaseMouseOnLeave: Boolean = true
  override protected def onHtml5WindowBlur(): Unit = pause()
  override protected def onHtml5WindowFocus(): Unit = resume()
}
