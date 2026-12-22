package sgl.examples.snake.core

import org.scalatest.funsuite.AnyFunSuite
import sgl.Insets

/** The rules run here on Scala's collections, while Stainless verifies them on its own:
  * plays games to check that what it proves holds with these too. */
class SnakeSuite extends AnyFunSuite {
  private val directions = Vector(Up, Down, Left, Right)

  test("random games stay valid, on all the small grids") {
    val rand = new scala.util.Random(42)
    var ends = Set.empty[Outcome]
    for(cols <- 2 to 9; rows <- 2 to 9; _ <- 1 to 40) {
      var game = Snake.start(Grid(cols, rows), rand.nextInt())
      assert(game.valid)
      var playing = true
      var steps = 0
      while(playing && steps < 500) {
        steps += 1
        // Mostly a turn that does not end the game, to play longer.
        val safe = directions.filter { d =>
          val to = game.target(d)
          game.grid.contains(to) && !game.body.contains(to)
        }
        val turn = if(safe.isEmpty) Up else safe(rand.nextInt(safe.size))
        val target = game.target(turn)
        game.step(turn, rand.nextInt()) match {
          case Playing(next) =>
            assert(next.valid && next.body.head == target)
            assert(next.body.size == game.body.size + (if(target == game.apple) 1 else 0))
            game = next
          case Won =>
            assert(game.body.size + 1 == cols * rows)
            ends += Won
            playing = false
          case end =>
            ends += end
            playing = false
        }
      }
      val resized = game.resized(Grid(2 + rand.nextInt(8), 2 + rand.nextInt(8)), rand.nextInt())
      assert(resized.valid)
    }
    assert(ends == Set(HitWall, HitItself, Won))
  }

  test("the field is in the safe area") {
    assert(Field.fit(600, 600, Insets.Zero) == Some(Field(Grid(30, 30), 0, 0)))
    assert(Field.fit(600, 600, Insets(30, 50, 30, 55)) == Some(Field(Grid(27, 24), 30, 57)))
    assert(Field.fit(600, 60, Insets(0, 30, 0, 0)) == None)
  }

  test("a large grid does not overflow the stack") {
    assert(Snake.freeCells(Grid(400, 400), Cell(0, 0) :: Nil).size == 400 * 400 - 1)
  }

  test("the clock keeps the time between frames, and skips long pauses") {
    val (steps, pending) = Clock.advance(1000L, 100000000L)
    assert(steps == 1 && pending == 100001000L - Clock.StepNanos)
    assert(Clock.advance(1000L, 3600L * 1000000000L) == (12, 0L))
    assert(Clock.advance(1000L, Long.MaxValue) == (12, 0L))
  }
}
