package sgl.examples.snake
package core

import _root_.sgl._
import _root_.sgl.proxy.{PlatformProxy, ProxiedGameApp, WiredProxyPlatform}

object Wiring {
  def wire(platform: PlatformProxy): ProxiedGameApp = new WiredProxyPlatform(platform) with AbstractApp
}

/** Connects the game to the platform. The rules of the game (Snake.scala) and its frame (SnakeView.scala) are fully
  * verified with Stainless. This trait is verified against their contracts: `drawFrame` accepts any Session, and each
  * Session satisfies its invariant. */
trait AbstractApp extends Application with SnakeView {
  this: CanvasProvider & WindowProvider & SystemProvider =>

  private var session = Session.start
  private val rand = new java.util.Random

  override def create(): Unit = {
    Input.setInputProcessor(new InputProcessor {
      override def keyDown(key: Input.Keys.Key): Boolean = {
        key match {
          case Input.Keys.Up => session = session.turned(Up)
          case Input.Keys.Down => session = session.turned(Down)
          case Input.Keys.Left => session = session.turned(Left)
          case Input.Keys.Right => session = session.turned(Right)
          case _ => ()
        }
        true
      }
    })
  }

  override def frame(dt: Double): Unit =
    session = withFrameCanvas(canvas => drawFrame(canvas, session, (dt * 1e9).toLong, rand.nextInt()))
}
