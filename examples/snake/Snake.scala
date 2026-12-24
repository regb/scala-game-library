package sgl.examples.snake
package core

import scala.annotation.tailrec

import _root_.sgl.Insets

import stainless.annotation.{extern, ghost => ghostOnly, opaque}
import stainless.covcollection._
import stainless.lang.{decreases, ghost}
import stainless.lang.StaticChecks._

// The rules of the game, without any platform: verified with Stainless, see
// verification/README.md. App.scala connects them to the window, the keyboard
// and the canvas.

/** A square of the grid, or one next to its border. */
final case class Cell(x: Int, y: Int) {
  require(-Cell.Limit <= x && x <= Cell.Limit && -Cell.Limit <= y && y <= Cell.Limit)
}

object Cell {
  final val Limit = 4 * Grid.Max

  /** Whether two cells share a side. */
  def adjacent(a: Cell, b: Cell): Boolean =
    (a.x == b.x && (a.y == b.y + 1 || a.y == b.y - 1)) ||
    (a.y == b.y && (a.x == b.x + 1 || a.x == b.x - 1))
}

sealed abstract class Direction
case object Up extends Direction
case object Down extends Direction
case object Left extends Direction
case object Right extends Direction

/** The size of the playing field, in squares. */
final case class Grid(cols: Int, rows: Int) {
  require(2 <= cols && cols <= Grid.Max && 2 <= rows && rows <= Grid.Max)

  def contains(c: Cell): Boolean = 0 <= c.x && c.x < cols && 0 <= c.y && c.y < rows
}

object Grid {
  final val Max = 1048576
}

/** The grid placed on the screen: `left` and `top` are the pixels of its corner. */
final case class Field(grid: Grid, left: Int, top: Int) {
  require(0 <= left && left <= Field.MaxPixels * 2 && 0 <= top && top <= Field.MaxPixels * 2 &&
    grid.cols <= Field.MaxPixels / Field.SquareSize && grid.rows <= Field.MaxPixels / Field.SquareSize)

  def right: Int = left + grid.cols * Field.SquareSize
  def bottom: Int = top + grid.rows * Field.SquareSize

  /** The left pixel of the square of a cell. */
  def squareLeft(c: Cell): Int = {
    require(grid.contains(c))
    left + c.x * Field.SquareSize
  }.ensuring(x => left <= x && x + Field.SquareSize <= right)

  /** The top pixel of the square of a cell. */
  def squareTop(c: Cell): Int = {
    require(grid.contains(c))
    top + c.y * Field.SquareSize
  }.ensuring(y => top <= y && y + Field.SquareSize <= bottom)

  /** Whether the field is within the safe area of a window. */
  def within(width: Int, height: Int, safeArea: Insets): Boolean = {
    require(0 <= width && width <= Field.MaxPixels && 0 <= height && height <= Field.MaxPixels && Field.isValid(safeArea))
    safeArea.left <= left && right <= width - safeArea.right &&
    safeArea.top <= top && bottom <= height - safeArea.bottom
  }
}

object Field {
  final val SquareSize = 20
  /** The largest window, in pixels: far beyond any screen, and small enough that sums do not overflow. */
  final val MaxPixels = 1048576

  def isValid(insets: Insets): Boolean =
    0 <= insets.left && insets.left <= MaxPixels && 0 <= insets.top && insets.top <= MaxPixels &&
    0 <= insets.right && insets.right <= MaxPixels && 0 <= insets.bottom && insets.bottom <= MaxPixels

  /** How many squares fit in a length, in pixels: as many as possible. */
  @opaque
  def squaresIn(pixels: Int): Int = {
    require(2 * SquareSize <= pixels && pixels <= Field.MaxPixels)
    pixels / SquareSize
  }.ensuring(n =>
    2 <= n && n <= Field.MaxPixels / SquareSize && n * SquareSize <= pixels && pixels - n * SquareSize < SquareSize
  )

  /** Where the first of `squares` squares starts, to center them from `start` to `end`. */
  @opaque
  private def centered(start: Int, end: Int, squares: Int): Int = {
    require(0 <= start && start <= end && end <= Field.MaxPixels)
    require(0 <= squares && squares <= Field.MaxPixels / SquareSize && squares * SquareSize <= end - start)
    start + (end - start - squares * SquareSize) / 2
  }.ensuring(res => start <= res && res + squares * SquareSize <= end)

  /** The largest grid that fits in the safe area, centered, or None if there is
    * no room for 2 by 2 squares (a software keyboard can cover the window). */
  def fit(width: Int, height: Int, safeArea: Insets): Option[Field] = {
    if(width < 0 || width > MaxPixels || height < 0 || height > MaxPixels || !isValid(safeArea)) None
    else {
      val w = width - safeArea.horizontal
      val h = height - safeArea.vertical
      if(w < 2 * SquareSize || h < 2 * SquareSize) None
      else {
        val cols = squaresIn(w)
        val rows = squaresIn(h)
        val left = centered(safeArea.left, width - safeArea.right, cols)
        val top = centered(safeArea.top, height - safeArea.bottom, rows)
        val field = Field(Grid(cols, rows), left, top)
        assert(field.right == left + cols * SquareSize && field.bottom == top + rows * SquareSize)
        assert(field.within(width, height, safeArea))
        Some(field)
      }
    }
  }.ensuring(_ match {
    case Some(field) =>
      0 <= width && width <= Field.MaxPixels && 0 <= height && height <= Field.MaxPixels && isValid(safeArea) &&
      field.within(width, height, safeArea)
    case None => true
  })
}

/** What a step of the game leads to. */
sealed abstract class Outcome
final case class Playing(game: Snake) extends Outcome
case object HitWall extends Outcome
case object HitItself extends Outcome
/** The snake covers the whole grid: there is no room for another apple. */
case object Won extends Outcome

/** A state of the game. The head is the first cell of `body`. */
final case class Snake(grid: Grid, body: List[Cell], apple: Cell) {

  /** What holds in all the states of a game: `Snake.start` establishes it, and
    * `step` and `resized` keep it. */
  def valid: Boolean = Snake.validBody(grid, body) && grid.contains(apple) && !body.contains(apple)

  /** Where the head goes next. The snake cannot turn back on itself: it goes
    * straight on instead. */
  def target(turn: Direction): Cell = {
    require(valid)
    val head = body.head
    val neck = body.tail.head
    val ahead = turn match {
      case Up => Cell(head.x, head.y - 1)
      case Down => Cell(head.x, head.y + 1)
      case Left => Cell(head.x - 1, head.y)
      case Right => Cell(head.x + 1, head.y)
    }
    if(ahead != neck) ahead
    else Cell(head.x + (head.x - neck.x), head.y + (head.y - neck.y))
  }.ensuring(res => Cell.adjacent(res, body.head) && res != body.tail.head)

  /** Moves by one square. `random` is any number, to place the next apple. */
  def step(turn: Direction, random: Int): Outcome = {
    require(valid)
    val next = target(turn)
    if(!grid.contains(next)) HitWall
    else if(body.contains(next)) HitItself
    else if(next == apple) {
      val grown = next :: body
      Snake.placeApple(grid, grown, random) match {
        case Some(newApple) => Playing(Snake(grid, grown, newApple))
        case None => Won
      }
    } else {
      ghost(Snake.initKeeps(grid, body, next))
      Playing(Snake(grid, next :: body.init, apple))
    }
  }.ensuring(_ match {
    case Playing(after) =>
      after.valid && after.grid == grid && after.body.head == target(turn) &&
      after.body.tail == (if(target(turn) == apple) body else body.init) &&
      (target(turn) == apple || after.apple == apple)
    case HitWall => !grid.contains(target(turn))
    case HitItself => body.contains(target(turn))
    case Won => target(turn) == apple && Snake.freeCells(grid, target(turn) :: body).isEmpty
  })

  /** The game after the grid changed size: a new game if the snake does not fit. */
  def resized(newGrid: Grid, random: Int): Snake = {
    require(valid)
    if(!body.forall(c => newGrid.contains(c))) Snake.start(newGrid, random)
    else if(newGrid.contains(apple)) Snake(newGrid, body, apple)
    else Snake.placeApple(newGrid, body, random) match {
      case Some(newApple) => Snake(newGrid, body, newApple)
      case None => Snake.start(newGrid, random)
    }
  }.ensuring(res => res.valid && res.grid == newGrid)
}

object Snake {

  /** A new game: a snake of up to 4 cells in the middle, going right. */
  def start(grid: Grid, random: Int): Snake = {
    val x = grid.cols / 2
    val y = grid.rows / 2
    val tail4 = if(x >= 3) Cell(x - 3, y) :: Nil else Nil
    val tail3 = if(x >= 2) Cell(x - 2, y) :: tail4 else Nil
    val body = Cell(x, y) :: Cell(x - 1, y) :: tail3
    ghost(freeCellsHasAll(grid, body, Cell(x, 0)))
    assert(connected(tail3) && distinct(tail3))
    assert(validBody(grid, body))
    Snake(grid, body, placeApple(grid, body, random).get)
  }.ensuring(res =>
    res.valid && res.grid == grid &&
    res.body.head == Cell(grid.cols / 2, grid.rows / 2) &&
    res.body.tail.head == Cell(grid.cols / 2 - 1, grid.rows / 2)
  )

  /** At least two cells, all in the grid and different, each next to the previous one. */
  def validBody(grid: Grid, body: List[Cell]): Boolean =
    body.nonEmpty && body.tail.nonEmpty && body.forall(c => grid.contains(c)) && distinct(body) && connected(body)

  def distinct(cells: List[Cell]): Boolean = {
    decreases(cells)
    cells match {
      case head :: tail => !tail.contains(head) && distinct(tail)
      case _ => true
    }
  }

  def connected(cells: List[Cell]): Boolean = {
    decreases(cells)
    cells match {
      case first :: (rest @ (second :: _)) => Cell.adjacent(first, second) && connected(rest)
      case _ => true
    }
  }

  /** A cell for the apple, or None if the snake covers the grid. */
  def placeApple(grid: Grid, body: List[Cell], random: Int): Option[Cell] = {
    val free = freeCells(grid, body)
    if(free.isEmpty) None
    else {
      val index = (random & Int.MaxValue) % free.size
      ghost(allFreeAt(grid, body, free, index))
      Some(free(index))
    }
  }.ensuring(_ match {
    case Some(cell) => grid.contains(cell) && !body.contains(cell)
    case None => freeCells(grid, body).isEmpty
  })

  /** The cells of the grid that the snake does not cover. */
  def freeCells(grid: Grid, body: List[Cell]): List[Cell] = {
    freeCellsUpTo(grid, body, grid.cols - 1, grid.rows - 1, Nil)
  }.ensuring(res => allFree(grid, body, res))

  /** `found` and the free cells from the first one, (0, 0), to (x, y), row by row. */
  @tailrec
  private def freeCellsUpTo(grid: Grid, body: List[Cell], x: Int, y: Int, found: List[Cell]): List[Cell] = {
    require(0 <= x && x < grid.cols && 0 <= y && y < grid.rows && allFree(grid, body, found))
    decreases(y, x)
    val cell = Cell(x, y)
    val all = if(body.contains(cell)) found else cell :: found
    if(x > 0) freeCellsUpTo(grid, body, x - 1, y, all)
    else if(y > 0) freeCellsUpTo(grid, body, grid.cols - 1, y - 1, all)
    else all
  }.ensuring(res => allFree(grid, body, res))

  // Specifications and proofs.

  def allFree(grid: Grid, body: List[Cell], cells: List[Cell]): Boolean = {
    decreases(cells)
    cells match {
      case head :: tail => grid.contains(head) && !body.contains(head) && allFree(grid, body, tail)
      case _ => true
    }
  }

  @ghostOnly @opaque
  def allFreeAt(grid: Grid, body: List[Cell], cells: List[Cell], index: Int): Unit = {
    require(allFree(grid, body, cells) && 0 <= index && index < cells.size)
    decreases(index)
    if(index > 0) allFreeAt(grid, body, cells.tail, index - 1)
  }.ensuring(_ => grid.contains(cells(index)) && !body.contains(cells(index)))

  /** `freeCells` misses none: so the snake covers the grid when it is empty. */
  @ghostOnly @opaque
  def freeCellsHasAll(grid: Grid, body: List[Cell], cell: Cell): Unit = {
    require(grid.contains(cell) && !body.contains(cell))
    freeCellsUpToHasAll(grid, body, grid.cols - 1, grid.rows - 1, Nil, cell)
  }.ensuring(_ => freeCells(grid, body).contains(cell))

  @ghostOnly @opaque
  private def freeCellsUpToHasAll(
    grid: Grid, body: List[Cell], x: Int, y: Int, found: List[Cell], cell: Cell
  ): Unit = {
    require(0 <= x && x < grid.cols && 0 <= y && y < grid.rows && allFree(grid, body, found))
    require(grid.contains(cell) && !body.contains(cell))
    require(found.contains(cell) || cell.y < y || (cell.y == y && cell.x <= x))
    decreases(y, x)
    val here = Cell(x, y)
    val all = if(body.contains(here)) found else here :: found
    if(x > 0) freeCellsUpToHasAll(grid, body, x - 1, y, all, cell)
    else if(y > 0) freeCellsUpToHasAll(grid, body, grid.cols - 1, y - 1, all, cell)
  }.ensuring(_ => freeCellsUpTo(grid, body, x, y, found).contains(cell))

  /** Removing the last cell of a snake that does not cover `other`. */
  @ghostOnly @opaque
  def initKeeps(grid: Grid, cells: List[Cell], other: Cell): Unit = {
    require(cells.nonEmpty && cells.forall(c => grid.contains(c)) && distinct(cells) && connected(cells))
    require(!cells.contains(other))
    decreases(cells)
    if(cells.tail.nonEmpty) {
      initKeeps(grid, cells.tail, other)
      initKeeps(grid, cells.tail, cells.head)
    }
  }.ensuring(_ =>
    cells.init.forall(c => grid.contains(c)) && distinct(cells.init) && connected(cells.init) &&
    !cells.init.contains(other) && (cells.tail.isEmpty || cells.init.nonEmpty && cells.init.head == cells.head)
  )
}

/** Turns the time between frames into steps of a fixed duration. The times are in
  * nanoseconds, as integers do not lose time to rounding. */
object Clock {
  final val StepNanos = 83333333L // 12 steps a second

  /** At most this many steps in a frame: after a long pause (the computer slept),
    * the game goes on from where it was instead of catching up. */
  final val MaxSteps = 12

  /** The number of steps to run now, and the time left for the next frame. */
  def advance(pending: Long, elapsed: Long): (Int, Long) = {
    require(0 <= pending && pending < StepNanos)
    if(elapsed <= 0) (0, pending)
    else if(elapsed >= MaxSteps * StepNanos) (MaxSteps, 0L)
    else {
      val total = pending + elapsed
      val steps = total / StepNanos
      if(steps > MaxSteps) (MaxSteps, 0L)
      else (steps.toInt, total - steps * StepNanos)
    }
  }.ensuring(res =>
    0 <= res._1 && res._1 <= MaxSteps && 0 <= res._2 && res._2 < StepNanos &&
    // No time is lost, except by a long pause.
    (elapsed < 0 || elapsed >= (MaxSteps - 1) * StepNanos || res._1 * StepNanos + res._2 == pending + elapsed)
  )
}

/** All the state of the app between two frames. There is no game until there is room for one.
  *
  * The `require` is an invariant: Stainless proves that every Session built in the verified code
  * respects it. So code that is not verified can use any Session that it gets from there. */
final case class Session(game: Option[Snake], direction: Direction, pendingNanos: Long) {
  require(0 <= pendingNanos && pendingNanos < Clock.StepNanos && Session.validGame(game))

  /** The player chose a direction. */
  def turned(newDirection: Direction): Session = Session(game, newDirection, pendingNanos)

  /** Runs the steps due after some time, on the grid of this frame. `random` is any number. */
  def advance(grid: Grid, elapsedNanos: Long, random: Int): Session = {
    val (steps, pending) = Clock.advance(pendingNanos, elapsedNanos)
    val current = game match {
      case Some(snake) if snake.grid == grid => Session(game, direction, pending)
      case Some(snake) => Session(Some(snake.resized(grid, random)), direction, pending)
      case None => Session(Some(Snake.start(grid, random)), Right, pending)
    }
    current.run(steps, random)
  }.ensuring(_.isOn(grid))

  private def run(steps: Int, random: Int): Session = {
    require(0 <= steps && steps <= Clock.MaxSteps)
    decreases(steps)
    game match {
      case Some(snake) if steps > 0 =>
        val next = snake.step(direction, random) match {
          case Playing(after) => Session(Some(after), direction, pendingNanos)
          case end =>
            Session.announce(end)
            Session(Some(Snake.start(snake.grid, random)), Right, pendingNanos)
        }
        next.run(steps - 1, random)
      case _ => this
    }
  }.ensuring(res => (game, res.game) match {
    case (Some(before), Some(after)) => before.grid == after.grid
    case (None, None) => true
    case _ => false
  })

  /** Whether there is a game, on this grid. */
  def isOn(grid: Grid): Boolean = game match {
    case Some(snake) => snake.grid == grid
    case None => false
  }

  /** The game, when it is on this grid. */
  @opaque
  def gameOn(grid: Grid): Snake = {
    require(isOn(grid))
    game.get
  }.ensuring(res => res.valid && res.grid == grid)
}

object Session {
  def start: Session = Session(None, Right, 0L)

  def validGame(game: Option[Snake]): Boolean = game match {
    case Some(snake) => snake.valid
    case None => true
  }

  @extern
  private def announce(end: Outcome): Unit = {
    println(end match {
      case HitWall => "out of bounds"
      case HitItself => "hit itself"
      case _ => "no room left, you won"
    })
    println("game over")
  }
}
