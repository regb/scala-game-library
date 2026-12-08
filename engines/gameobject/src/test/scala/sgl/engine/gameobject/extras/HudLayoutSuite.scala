package sgl.engine.gameobject.extras

import org.scalatest.funsuite.AnyFunSuite
import sgl.engine.gameobject.render2d.Text2D
import sgl.geometry.Vec2

final class HudLayoutSuite extends AnyFunSuite {
  test("a reserved notice may touch HUD boxes but may not overlap them") {
    val panel = UiBox(80f, 0f, 20f, 100f)
    val notice = UiBox(0f, 80f, 80f, 20f)
    val layout = HudLayout(Vector(panel), Some(notice))
    assert(!notice.overlaps(panel))
    assert(layout.overPanel(Vec2(80f, 80f)))
    assert(!layout.overPanel(Vec2(79f, 80f)))
    assert(!UiBox(85f, 10f, 0f, 10f).overlaps(panel))
    intercept[IllegalArgumentException] {
      HudLayout(Vector(panel), Some(notice.copy(width = 81f)))
    }
  }

  test("panel input is removed while board input remains") {
    val board = Vec2(10f, 20f)
    val panel = Vec2(82f, 30f)
    val input = new UiInput(Seq(board, panel, panel), Some(panel), Seq(panel -> 3f, board -> 2f))
    HudLayout(Vector(UiBox(80f, 0f, 20f, 100f))).blockPanels(input)
    assert(input.remainingTaps == Vector(board))
    assert(input.remainingHover.isEmpty)
    assert(input.remainingScrolls == Vector(board -> 2f))
  }

  test("a text box wraps with font metrics and counts only whole lines") {
    val ui = new Ui(new UiInput(Nil))
    val size = 16f
    val line = Text2D.lineHeight(size)
    val width = Text2D.width("One two", size) + 1f
    val box = UiBox(0f, 0f, width, 2.5f * line)
    assert(ui.textBox("One two three", UiBox(0f, 0f, width, 4f * line), size) == 2f * line)
    assert(ui.textBox("One two\nThree\nFour", box, size) == 2f * line)
    assert(ui.textBox("Too short", box.copy(height = line / 2f), size) == 0f)
    assert(ui.textBox("Too narrow", box.copy(width = 0f), size) == 0f)
  }
}
