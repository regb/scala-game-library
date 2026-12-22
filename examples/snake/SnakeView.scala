package sgl.examples.snake
package core

import _root_.sgl._

import stainless.covcollection._
import stainless.lang.decreases
import stainless.lang.StaticChecks._

/** Draws the game. Verified with Stainless, against the contracts of the providers in
  * verification/spec/Providers.scala. */
trait SnakeView extends CanvasProvider with WindowProvider with SystemProvider {
  import Graphics._

  /** The grid on the safe area, or None when there is no room to play. */
  def currentField: Option[Field] = Field.fit(Window.width, Window.height, Window.safeArea)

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

  def renderGame(canvas: Canvas, field: Field, game: Snake): Unit = {
    require(game.valid && game.grid == field.grid)
    drawSquare(canvas, field, game.apple, Color.Red)
    drawSquare(canvas, field, game.body.head, Color.Green)
    drawSquares(canvas, field, game.body.tail, Color.Blue)
  }

  def renderBackground(canvas: Canvas): Unit = {
    // Background across the complete window, including unsafe regions.
    canvas.drawRect(0f, 0f, Window.width.toFloat, Window.height.toFloat, defaultPaint.withColor(Color.Black))

    // Distinct playfield background confined to the safe area.
    val safeArea = Window.safeArea
    canvas.drawRect(
      safeArea.left.toFloat,
      safeArea.top.toFloat,
      (Window.width - safeArea.horizontal).toFloat,
      (Window.height - safeArea.vertical).toFloat,
      defaultPaint.withColor(Color.rgb(16, 48, 24))
    )
  }

  def renderNoRoom(canvas: Canvas): Unit = {
    val layout = canvas.renderText("No safe area to play in", Window.width, defaultPaint.withColor(Color.White))
    canvas.drawText(layout, (Window.width - layout.width) / 2f, (Window.height - layout.height) / 2f)
  }
}
