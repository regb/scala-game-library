package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys
import sgl.geometry.Vec2
import sgl.render.Color

/** Text fields, number fields, and the other fields of an inspector. */
class FieldsSuite extends AnyFunSuite {
  private val Area = Box(10f, 10f, 300f, 400f)
  private def line(i: Int): Box = Box(10f, 10f + i * 30f, 300f, 26f)

  private final class TextHarness(initial: String, live: Boolean = true, width: Float = 300f) {
    val d = new GuiDriver
    var text = initial
    var committed = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, width, 400f)) {
      text = gui.textField("t", text, live = live)
      if(gui.lastItem.committed) committed += 1
    }
    d.frame(ui)

    /** Gives the field the keyboard with the caret at the end. */
    def focusAtEnd(): Unit = d.click(10f + width - 3f, 23f, ui)
    def step(): Unit = { val _ = d.frame(ui) }
  }

  test("a click puts the caret where it is; typing inserts there") {
    val h = new TextHarness("hello")
    h.focusAtEnd()
    h.d.typeText("!")
    h.step()
    assert(h.text == "hello!")
    h.d.click(14f, 23f, h.ui)
    h.d.typeText("<")
    h.step()
    assert(h.text == "<hello!")
  }

  test("arrows, Home and End move the caret; Ctrl moves by words") {
    val h = new TextHarness("one two three")
    h.focusAtEnd()
    h.d.ctrl(Keys.Left)
    h.d.typeText("_")
    h.step()
    assert(h.text == "one two _three")
    h.d.key(Keys.Home)
    h.d.key(Keys.Right)
    h.d.typeText("-")
    h.step()
    assert(h.text == "o-ne two _three")
    h.d.key(Keys.End)
    h.d.key(Keys.Left)
    h.d.typeText("+")
    h.step()
    assert(h.text == "o-ne two _thre+e")
  }

  test("Shift with the arrows selects; typing replaces the selection") {
    val h = new TextHarness("hello world")
    h.focusAtEnd()
    h.d.shift(Keys.Left)
    h.d.shift(Keys.Left)
    h.d.typeText("X")
    h.step()
    assert(h.text == "hello worX")
    h.d.down(Keys.LeftShift)
    h.d.key(Keys.Home)
    h.d.up(Keys.LeftShift)
    h.d.key(Keys.Delete)
    h.step()
    assert(h.text == "")
  }

  test("Backspace and Delete, by characters and with Ctrl by words") {
    val h = new TextHarness("alpha beta gamma")
    h.focusAtEnd()
    h.d.key(Keys.Backspace)
    h.step()
    assert(h.text == "alpha beta gamm")
    h.d.down(Keys.LeftControl); h.d.key(Keys.Backspace); h.d.up(Keys.LeftControl)
    h.step()
    assert(h.text == "alpha beta ")
    h.d.key(Keys.Home)
    h.d.key(Keys.Delete)
    h.step()
    assert(h.text == "lpha beta ")
    h.d.down(Keys.LeftControl); h.d.key(Keys.Delete); h.d.up(Keys.LeftControl)
    h.step()
    assert(h.text == " beta ")
  }

  test("Ctrl+A, Ctrl+C, Ctrl+X and Ctrl+V go through the clipboard") {
    val h = new TextHarness("copy me")
    h.focusAtEnd()
    h.d.ctrl(Keys.A)
    h.d.ctrl(Keys.C)
    h.step()
    assert(h.d.clipboard.text == "copy me")
    h.d.ctrl(Keys.X)
    h.step()
    assert(h.text == "")
    h.d.clipboard.text = "pasted\ntext"
    h.d.ctrl(Keys.V)
    h.d.ctrl(Keys.V)
    h.step()
    assert(h.text == "pasted textpasted text")
    // Ctrl with a letter types nothing.
    h.d.down(Keys.LeftControl); h.d.typeText("q"); h.d.up(Keys.LeftControl)
    h.step()
    assert(h.text == "pasted textpasted text")
  }

  test("dragging the mouse selects; a double click selects a word") {
    val h = new TextHarness("drag to select")
    h.d.press(14f, 23f)
    h.step()
    h.d.move(300f, 23f)
    h.step()
    h.d.releaseHere()
    h.step()
    h.d.typeText("all")
    h.step()
    assert(h.text == "all")

    val w = new TextHarness("pick this word")
    w.focusAtEnd()
    val x = 16f + TextMetrics.width("pick th", 14f)
    w.d.click(x, 23f, w.ui)
    w.d.click(x, 23f, w.ui)
    w.d.typeText("that")
    w.step()
    assert(w.text == "pick that word")
  }

  test("Enter commits what was typed; a field that is not live returns it only then") {
    val h = new TextHarness("name", live = false)
    h.focusAtEnd()
    h.d.typeText("d")
    h.step()
    assert(h.text == "name" && h.committed == 0)
    h.d.key(Keys.Enter)
    h.step()
    assert(h.text == "named" && h.committed == 1)
    assert(!h.d.gui.wantsKeyboard)
  }

  test("Escape cancels: the text is what it was when the edit started") {
    val live = new TextHarness("before")
    live.focusAtEnd()
    live.d.typeText(" after")
    live.step()
    assert(live.text == "before after")
    live.d.key(Keys.Escape)
    live.step()
    assert(live.text == "before" && live.committed == 0)

    val held = new TextHarness("before", live = false)
    held.focusAtEnd()
    held.d.typeText(" after")
    held.d.key(Keys.Escape)
    held.step()
    held.step()
    assert(held.text == "before" && held.committed == 0)
  }

  test("a text wider than the field scrolls to keep the caret in sight") {
    val h = new TextHarness("a rather long text that does not fit in the field", width = 100f)
    h.focusAtEnd()
    h.d.key(Keys.End)
    h.step()
    // Only what is in sight is drawn: the end of the text, then its start.
    val painted = h.d.painter.texts.find(t => t.text.length > 4 && h.text.endsWith(t.text)).get
    assert(painted.text.length < h.text.length)
    h.d.key(Keys.Home)
    h.step()
    val start = h.d.painter.texts.find(t => t.text.length > 4 && h.text.startsWith(t.text)).get
    assert(start.x == 16f)
  }

  test("a number field is dragged sideways, by its step, between its bounds") {
    val d = new GuiDriver
    var value = 1f
    var edited = 0
    var committed = 0
    val ui = (gui: Gui) => gui.area(Area) {
      value = gui.floatField("speed", value, step = 0.1f, max = 8f)
      if(gui.lastItem.edited) edited += 1
      if(gui.lastItem.committed) committed += 1
    }
    d.frame(ui)
    d.press(100f, 23f)
    d.frame(ui)
    d.move(124f, 23f)
    d.frame(ui)
    // 20 pixels after the 4 that start a drag, at 0.1 for each.
    assert(value == 3f)
    assert(edited == 1 && committed == 0)
    d.move(1000f, 23f)
    d.frame(ui)
    assert(value == 8f)
    d.releaseHere()
    d.frame(ui)
    assert(committed == 1)
    assert(d.painter.hasText("8"))
  }

  test("a click on a number field without a drag types it in; Escape cancels") {
    val d = new GuiDriver
    var value = 1.5f
    var count = 3
    val ui = (gui: Gui) => gui.area(Area) {
      value = gui.floatField("v", value, step = 0.01f)
      count = gui.intField("n", count, min = 0, max = 10)
    }
    d.frame(ui)
    assert(d.painter.hasText("1.5"))
    d.click(line(0), ui)
    assert(d.gui.isEditingText)
    d.typeText("2.346")
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(value == 2.35f)
    assert(!d.gui.isEditingText)
    d.click(line(1), ui)
    d.typeText("99")
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(count == 10)
    d.click(line(1), ui)
    d.typeText("abc")
    d.key(Keys.Escape)
    d.frames(2)(ui)
    assert(count == 10)
    // Dragged, an Int changes by one for each pixel.
    d.press(100f, 53f)
    d.frame(ui)
    d.move(90f, 53f)
    d.frame(ui)
    d.releaseHere()
    d.frame(ui)
    assert(count == 4)
  }

  test("numbers are shown rounded to their step, without zeros at the end") {
    val gui = new Gui
    assert(gui.formatNumber(1.5, 3) == "1.5")
    assert(gui.formatNumber(2.0, 3) == "2")
    assert(gui.formatNumber(-0.25, 2) == "-0.25")
    assert(gui.formatNumber(0.001, 3) == "0.001")
    assert(gui.formatNumber(-0.0004, 3) == "0")
    assert(gui.formatNumber(12.0, 0) == "12")
  }

  test("a Vec2 field edits x and y apart") {
    val d = new GuiDriver
    var v = Vec2(1f, 2f)
    val ui = (gui: Gui) => gui.area(Area) { v = gui.vec2Field("position", v, step = 1f, dragSpeed = 1f) }
    d.frame(ui)
    assert(d.painter.hasText("x") && d.painter.hasText("y"))
    // The y half starts after the middle.
    d.press(250f, 23f)
    d.frame(ui)
    d.move(260f, 23f)
    d.frame(ui)
    d.releaseHere()
    d.frame(ui)
    assert(v == Vec2(1f, 8f))
  }

  test("a dropdown opens its options under it, and a click picks one") {
    val d = new GuiDriver
    var selected = 0
    val options = Vector("Linear", "Nearest", "Cubic")
    val ui = (gui: Gui) => gui.area(Area) {
      selected = gui.dropdown("filter", selected, options)
      val _ = gui.button("Below")
    }
    d.frame(ui)
    d.click(line(0), ui)
    assert(d.gui.popupStack.nonEmpty)
    d.frame(ui)
    assert(d.painter.hasText("Nearest"))
    // Options are 24 pixels high from 3 under the field.
    d.click(100f, 36f + 3f + 24f + 12f, ui)
    assert(selected == 1)
    assert(d.gui.popupStack.isEmpty)
  }

  test("a color swatch opens a picker; the square picks saturation and value") {
    val d = new GuiDriver
    var color = Color(1f, 0f, 0f)
    val ui = (gui: Gui) => gui.area(Area) { color = gui.colorField("modulate", color) }
    d.frame(ui)
    d.click(line(0), ui)
    d.frame(ui)
    assert(d.painter.gradients >= 8)
    assert(d.painter.hasText("R") && d.painter.hasText("255"))
    // The square is at the top left of the popup, under the swatch.
    val square = Box(10f + 6f, 36f + 6f, 182f, 182f)
    d.click(square.x + 1f, square.bottom - 1f, ui)
    assert(color.red < 0.05f && color.green < 0.05f && color.blue < 0.05f)
    d.click(square.right - 1f, square.y + 1f, ui)
    assert(color.red > 0.95f && color.green < 0.05f)
  }

  test("colors go to and from HSV and hexadecimal") {
    val (h, s, v) = Hsv.fromColor(Color(0f, 1f, 0f))
    assert((h - 1f / 3f).abs < 1e-4f && s == 1f && v == 1f)
    val back = Hsv.toColor(h, s, v)
    assert(back.red.abs < 1e-5f && back.green == 1f && back.blue.abs < 1e-5f)
    assert(Hsv.toHex(Color(1f, 0.5f, 0f, 1f), alpha = true) == "#ff8000ff")
    assert(Hsv.fromHex("#ff8000").map(c => (c.red, c.blue)) == Some((1f, 0f)))
    assert(Hsv.fromHex("nope").isEmpty)
  }

  test("tabs select on a click, ask to close with their cross, and move when dragged") {
    val d = new GuiDriver
    var tabs = Vector("One", "Two", "Three")
    var selected = 0
    var closed = -1
    val ui = (gui: Gui) => gui.area(Area) {
      val bar = gui.tabBar("scenes", selected) { b =>
        tabs.zipWithIndex.foreach((t, i) => b.tab(t, dirty = i == 1))
      }
      selected = bar.selected
      if(bar.closeRequested >= 0) closed = bar.closeRequested
      bar.moved.foreach { (from, to) =>
        val t = tabs(from)
        tabs = tabs.patch(from, Nil, 1).patch(to, Seq(t), 0)
      }
    }
    d.frame(ui)
    assert(d.painter.hasText("Two(*)"))
    val two = d.painter.textAt("Two(*)").get
    d.click(two.x + 5f, 24f, ui)
    assert(selected == 1)
    // The cross of the selected tab, at its right end.
    val m = d.gui.theme.metrics
    val tabRight = two.x - m.padding * 1.5f + TextMetrics.width("Two(*)", m.fontSize) + m.padding * 3 + m.tabHeight * 0.5f + m.padding
    d.click(tabRight - m.padding - m.tabHeight * 0.25f, 24f, ui)
    assert(closed == 1)
    // Dragged over the first one, it moves there and stays selected.
    d.press(two.x + 5f, 24f)
    d.frame(ui)
    d.move(14f, 24f)
    d.frame(ui)
    d.releaseHere()
    d.frame(ui)
    assert(tabs == Vector("Two", "One", "Three"))
    assert(selected == 0)
  }

  test("a property grid puts labels left and editors right, with a split that is dragged") {
    val d = new GuiDriver
    var speed = 1f
    var editorBox = Box.Empty
    var labelBox: Option[Box] = None
    val ui = (gui: Gui) => gui.area(Area) {
      gui.propertyGrid("inspector") { g =>
        g.property("Speed", tooltip = "How fast") {
          speed = gui.floatField("value", speed)
          editorBox = gui.lastItem.box
        }
        g.property("Name") { gui.label("player") }
      }
    }
    d.frame(ui)
    assert(editorBox == Box(10f + 126f + 8f, 10f, 300f - 126f - 8f - 4f, 26f))
    labelBox = d.painter.textAt("Speed").map(t => Box(t.x, t.y, 1f, 1f))
    assert(labelBox.exists(_.x < 20f))
    assert(d.painter.textAt("player").exists(_.y > 36f))
    // The split, dragged from the gap.
    d.press(140f, 20f)
    d.frame(ui)
    d.move(200f, 20f)
    d.frame(ui)
    d.releaseHere()
    d.frame(ui)
    assert(editorBox.x > 190f && editorBox.x < 210f)
    // The tooltip of a label, once the mouse rests on it.
    d.move(30f, 20f)
    d.frame(ui)
    d.frame(1.0)(ui)
    d.frame(ui)
    assert(d.painter.hasText("How fast"))
  }

  test("a section header opens and closes what is under it") {
    val d = new GuiDriver
    var shown = false
    val ui = (gui: Gui) => gui.area(Area) {
      shown = gui.header("Transform")
      if(shown) gui.label("inside")
    }
    d.frame(ui)
    assert(shown && d.painter.hasText("inside"))
    d.click(line(0), ui)
    assert(!shown)
  }
}
