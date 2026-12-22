package sgl.examples.snake
package core

import _root_.sgl._
import _root_.sgl.proxy.{PlatformProxy, ProxiedGameApp, WiredProxyPlatform}

object Wiring {
  def wire(platform: PlatformProxy): ProxiedGameApp = new WiredProxyPlatform(platform) with AbstractApp
}

trait AbstractApp extends Application with SnakeView {

  import Graphics._

  // The rules (Snake.scala) and the drawing (SnakeView.scala) are verified with Stainless.
  // This trait is not: it must respect the `require`s of what it calls there.

  private var game: Option[Snake] = None
  private var userDirection: Direction = Right
  private var pendingNanos = 0L
  private val rand = new java.util.Random

  override def create(): Unit = {
    Input.setInputProcessor(new InputProcessor {
      override def keyDown(key: Input.Keys.Key): Boolean = {
        key match {
          case Input.Keys.Up => userDirection = Up
          case Input.Keys.Down => userDirection = Down
          case Input.Keys.Left => userDirection = Left
          case Input.Keys.Right => userDirection = Right
          case _ => ()
        }
        true
      }
    })
  }

  private def newGame(grid: Grid): Snake = {
    userDirection = Right
    Snake.start(grid, rand.nextInt())
  }

  /** The game on this grid, which changes when the window is resized. */
  private def gameOn(grid: Grid): Snake = game match {
    case Some(current) if current.grid == grid => current
    case Some(current) => current.resized(grid, rand.nextInt())
    case None => newGame(grid)
  }

  private def step(current: Snake): Snake = {
    def gameOver(reason: String): Snake = {
      println(reason)
      println("game over")
      newGame(current.grid)
    }
    current.step(userDirection, rand.nextInt()) match {
      case Playing(next) => next
      case HitWall => gameOver("out of bounds")
      case HitItself => gameOver("hit itself")
      case Won => gameOver("no room left, you won")
    }
  }

  private def update(field: Field, dt: Double): Unit = {
    val (steps, pending) = Clock.advance(pendingNanos, (dt * 1e9).toLong)
    pendingNanos = pending
    var current = gameOn(field.grid)
    for(_ <- 0 until steps) current = step(current)
    game = Some(current)
  }

  private def render(field: Option[Field])(canvas: Canvas): Unit = {
    renderBackground(canvas)
    (field, game) match {
      case (Some(field), Some(game)) => renderGame(canvas, field, game)
      case _ => renderNoRoom(canvas)
    }
  }

  override def frame(dt: Double): Unit = {
    // Read once, so that the update and the drawing see the same grid.
    val field = currentField
    field.foreach(update(_, dt))
    withFrameCanvas(render(field))
  }
}
