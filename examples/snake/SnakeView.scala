package sgl.examples.snake
package core

import _root_.sgl._

import stainless.covcollection._
import stainless.lang.decreases
import stainless.lang.StaticChecks._

/** Draws the game. Verified with Stainless, against the contracts of the providers. */
trait SnakeView {
  this: CanvasProvider & WindowProvider & SystemProvider =>

  import Graphics._

  /** Runs and draws a whole frame, and returns the state for the next one. It has no precondition. */
  def drawFrame(canvas: Canvas, session: Session, elapsedNanos: Long, random: Int): Session = {
    renderBackground(canvas)
    currentField match {
      case Some(field) =>
        val next = session.advance(field.grid, elapsedNanos, random)
        renderGame(canvas, field, next.gameOn(field.grid))
        next
      case None =>
        renderNoRoom(canvas)
        session
    }
  }

  /** The grid on the safe area, or None when there is no room to play. */
  private def currentField: Option[Field] = Field.fit(Window.width, Window.height, Window.safeArea)

  private def drawSquare(canvas: Canvas, field: Field, cell: Cell, color: Color): Unit = {
    require(field.grid.contains(cell))
    val size = Field.SquareSize.toFloat
    canvas.drawRect(
      field.squareLeft(cell).toFloat, field.squareTop(cell).toFloat, size, size, defaultPaint.withColor(color)
    )
  }

  private def drawSquares(canvas: Canvas, field: Field, cells: List[Cell], color: Color): Unit = {
    require(cells.forall(c => field.grid.contains(c)))
    decreases(cells)
    cells match {
      case cell :: rest =>
        drawSquare(canvas, field, cell, color)
        drawSquares(canvas, field, rest, color)
      case _ => ()
    }
  }

  private def renderGame(canvas: Canvas, field: Field, game: Snake): Unit = {
    require(game.valid && game.grid == field.grid)
    drawSquare(canvas, field, game.apple, Color.Red)
    drawSquare(canvas, field, game.body.head, Color.Green)
    drawSquares(canvas, field, game.body.tail, Color.Blue)
  }

  private def renderBackground(canvas: Canvas): Unit = {
    // Background across the complete window, including unsafe regions.
    canvas.drawRect(0f, 0f, Window.width.toFloat, Window.height.toFloat, defaultPaint.withColor(Color.Black))

    // Distinct playfield background confined to the safe area.
    canvas.drawRect(
      Window.safeArea.left.toFloat,
      Window.safeArea.top.toFloat,
      (Window.width - Window.safeArea.horizontal).toFloat,
      (Window.height - Window.safeArea.vertical).toFloat,
      defaultPaint.withColor(Color.rgb(16, 48, 24))
    )
  }

  private def renderNoRoom(canvas: Canvas): Unit = {
    // The window may be empty, for instance when it is minimized
    if(Window.width > 0) {
      val layout = canvas.renderText("No safe area to play in", Window.width, defaultPaint.withColor(Color.White))
      canvas.drawText(layout, (Window.width - layout.width) / 2f, (Window.height - layout.height) / 2f)
    }
  }
}
