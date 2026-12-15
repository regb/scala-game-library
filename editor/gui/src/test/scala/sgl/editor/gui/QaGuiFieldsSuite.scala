package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys

/** QA: edge cases of text fields and number fields, and of the `edited` /
  * `committed` statuses that the editor's undo steps are made from.
  */
class QaGuiFieldsSuite extends AnyFunSuite {

  private final class TextHarness(initial: String, live: Boolean = true) {
    val d = new GuiDriver
    var text = initial
    var committed = 0
    var edited = 0
    var show = true
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      if(show) {
        text = gui.textField("t", text, live = live)
        if(gui.lastItem.committed) committed += 1
        if(gui.lastItem.edited) edited += 1
      }
    }
    d.frame(ui)
    def focusAtEnd(): Unit = { val _ = d.click(307f, 23f, ui) }
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    // A press on nothing: under the field, out of every widget.
    def clickNothing(): Unit = { val _ = d.click(600f, 500f, ui) }
  }

  test("Ctrl+A then typing replaces everything; a selection made with Shift is replaced by a paste") {
    val h = new TextHarness("hello world")
    h.focusAtEnd()
    h.d.ctrl(Keys.A)
    h.d.typeText("X")
    h.step()
    assert(h.text == "X")
    h.d.clipboard.text = "YZ"
    h.d.shift(Keys.Left)
    h.d.ctrl(Keys.V)
    h.step()
    assert(h.text == "YZ")
  }

  test("the caret stops at both ends; Backspace at the start and Delete at the end do nothing") {
    val h = new TextHarness("abc")
    h.focusAtEnd()
    h.d.key(Keys.Right)
    h.d.key(Keys.Delete)
    h.d.typeText("!")
    h.step()
    assert(h.text == "abc!")
    h.d.key(Keys.Home)
    h.d.key(Keys.Left)
    h.d.key(Keys.Backspace)
    h.d.typeText("<")
    h.step()
    assert(h.text == "<abc!")
  }

  test("Ctrl+arrows stop at punctuation, as Godot's LineEdit") {
    val h = new TextHarness("foo.bar  baz")
    h.focusAtEnd()
    h.d.ctrl(Keys.Left)
    h.d.ctrl(Keys.Left)
    h.d.typeText("|")
    h.step()
    assert(h.text == "foo.|bar  baz")
    h.d.key(Keys.Home)
    h.d.ctrl(Keys.Right)
    h.d.typeText("#")
    h.step()
    assert(h.text == "foo#.|bar  baz")
  }

  test("a paste of several lines makes one line; an empty paste changes nothing") {
    val h = new TextHarness("")
    h.focusAtEnd()
    h.d.clipboard.text = "one\ntwo\r\nthree\tfour"
    h.d.ctrl(Keys.V)
    h.step()
    assert(!h.text.exists(_ < ' '))
    assert(h.text.contains("one") && h.text.contains("four"))
    val before = h.text
    h.d.clipboard.text = ""
    h.d.ctrl(Keys.V)
    h.step()
    assert(h.text == before)
  }

  test("a huge paste: the field still runs in a few milliseconds a frame") {
    val h = new TextHarness("")
    h.focusAtEnd()
    h.d.clipboard.text = "a" * 200000
    h.d.ctrl(Keys.V)
    h.step()
    assert(h.text.length == 200000)
    h.step(5)
    val t0 = System.nanoTime()
    h.step(20)
    val perFrame = (System.nanoTime() - t0) / 20 / 1e6
    info(f"frame with a focused field of 200,000 characters: $perFrame%.2f ms")
    // Only what is in sight is recorded, typed in or not.
    assert(h.d.painter.texts.map(_.text.length).max < 200)
    h.clickNothing()
    h.step()
    assert(h.d.painter.texts.map(_.text.length).max < 200)
    assert(perFrame < 100.0)
  }

  test("Ctrl+X without a selection leaves the clipboard and the text alone") {
    val h = new TextHarness("abc")
    h.d.clipboard.text = "keep"
    h.focusAtEnd()
    h.d.ctrl(Keys.X)
    h.step()
    assert(h.d.clipboard.text == "keep")
    assert(h.text == "abc")
  }

  test("Escape restores the text of a live field, and nothing is committed then or later") {
    val h = new TextHarness("hello")
    h.focusAtEnd()
    h.d.typeText("XYZ")
    h.step()
    assert(h.text == "helloXYZ")
    h.d.key(Keys.Escape)
    h.step()
    assert(h.text == "hello")
    h.clickNothing()
    h.step(3)
    assert(h.committed == 0)
  }

  test("losing the keyboard to a press on nothing commits once, and only once") {
    val h = new TextHarness("hello", live = false)
    h.focusAtEnd()
    h.d.typeText("!")
    h.step()
    assert(h.text == "hello")
    h.clickNothing()
    h.step(5)
    assert(h.text == "hello!")
    assert(h.committed == 1)
  }

  test("two fields: moving the keyboard from one to the other commits each once, in either order") {
    val d = new GuiDriver
    var a = "a"
    var b = "b"
    var ca = 0
    var cb = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      a = gui.textField("a", a, live = false)
      if(gui.lastItem.committed) ca += 1
      b = gui.textField("b", b, live = false)
      if(gui.lastItem.committed) cb += 1
    }
    d.frame(ui)
    d.click(307f, 23f, ui) // a
    d.typeText("1")
    d.frame(ui)
    d.click(307f, 53f, ui) // b, drawn after a
    d.typeText("2")
    d.frame(ui)
    d.click(307f, 23f, ui) // a, drawn before b
    d.frames(3)(ui)
    assert(a == "a1" && b == "b2")
    assert(ca == 1 && cb == 1)
    assert(d.gui.isEditingText)
  }

  test("a field that is not drawn for a frame while typed in cancels the edit: no commit, the keyboard is lost") {
    val h = new TextHarness("hello", live = false)
    h.focusAtEnd()
    h.d.typeText("!")
    h.step()
    h.show = false
    h.step()
    h.show = true
    h.step(3)
    assert(h.text == "hello")
    assert(h.committed == 0)
    assert(!h.d.gui.isEditingText)
  }

  test("an edit started on one value is not committed onto another value given while typing (an inspector switching nodes)") {
    val d = new GuiDriver
    // The inspector shows the name of the selected node in a field "value".
    val names = scala.collection.mutable.Map("A" -> "Alpha", "B" -> "Beta")
    var selected = "A"
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      val v = gui.textField("value", names(selected), live = false)
      if(gui.lastItem.committed) names(selected) = v
    }
    d.frame(ui)
    d.click(307f, 23f, ui)
    d.typeText("X")
    d.frame(ui)
    // The selection changes (from the scene dock) while the field is typed in.
    selected = "B"
    d.frame(ui)
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(names("B") != "AlphaX", s"B was renamed to what was typed for A: $names")
    assert(names == scala.collection.mutable.Map("A" -> "Alpha", "B" -> "Beta"))
  }

  test("a live field whose caller keeps its own value still takes what is typed, until Enter") {
    val d = new GuiDriver
    var model = "abc"
    var shown = ""
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      shown = gui.textField("t", model)
      if(gui.lastItem.committed) model = shown
    }
    d.frame(ui)
    d.click(307f, 23f, ui)
    d.typeText("de")
    d.frame(ui)
    assert(shown == "abcde" && model == "abc")
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(model == "abcde")
  }

  test("Backspace and the arrows treat a surrogate pair as one character") {
    val emoji = "😀"
    val h = new TextHarness("")
    h.focusAtEnd()
    h.d.typeText("x" + emoji + "y")
    h.d.key(Keys.Left)
    h.d.key(Keys.Left)
    h.d.typeText("|")
    h.step()
    assert(h.text == "x|" + emoji + "y")
    h.d.key(Keys.End)
    h.d.key(Keys.Backspace)
    h.d.key(Keys.Backspace)
    h.step()
    assert(h.text == "x|")
  }

  test("Enter on a text that did not change submits it but commits nothing, so no empty undo step is made") {
    var submitted = 0
    val h = new TextHarness("same", live = false)
    val d = h.d
    val ui = (gui: Gui) => { h.ui(gui); if(gui.lastItem.submitted) submitted += 1 }
    d.click(307f, 23f, ui)
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(h.committed == 0 && h.edited == 0)
    assert(submitted == 1)
    assert(!h.d.gui.isEditingText)
    // Typed back to what it was: nothing either (a second later: not a double click).
    d.frame(1.0)(ui)
    d.click(307f, 23f, ui)
    d.typeText("x")
    d.key(Keys.Backspace)
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(h.committed == 0)
  }

  test("undo and redo inside a field: typing is one step, Ctrl+Z, Ctrl+Shift+Z and Ctrl+Y") {
    val h = new TextHarness("ab")
    h.focusAtEnd()
    h.d.typeText("c")
    h.d.typeText("d")
    h.d.key(Keys.Backspace)
    h.step()
    assert(h.text == "abc")
    h.d.ctrl(Keys.Z)
    h.step()
    assert(h.text == "abcd")
    h.d.ctrl(Keys.Z)
    h.step()
    assert(h.text == "ab")
    h.d.down(Keys.LeftControl); h.d.down(Keys.LeftShift); h.d.key(Keys.Z); h.d.up(Keys.LeftShift); h.d.up(Keys.LeftControl)
    h.step()
    assert(h.text == "abcd")
    h.d.ctrl(Keys.Y)
    h.step()
    assert(h.text == "abc")
    // Escape gives back the text the edit started with, after all that.
    h.d.key(Keys.Escape)
    h.step()
    assert(h.text == "ab")
  }

  test("Ctrl+Z in a field is the field's, even with a command bound to it that works while typing") {
    val h = new TextHarness("ab")
    val undo = h.d.gui.shortcuts.register("undo", "Undo", whileEditingText = true, repeat = true, KeyChord.parse("Ctrl+Z"))
    var undos = 0
    val ui = (gui: Gui) => { while(gui.shortcuts.pressed(undo)) undos += 1; h.ui(gui) }
    h.d.click(307f, 23f, ui)
    h.d.typeText("c")
    h.d.frame(ui)
    h.d.ctrl(Keys.Z)
    h.d.frames(2)(ui)
    assert(h.text == "ab" && undos == 0)
    h.clickNothing()
    h.d.ctrl(Keys.Z)
    h.d.frames(2)(ui)
    assert(undos == 1)
  }

  // ---------------------------------------------------------------------------
  // Number fields

  private final class NumberHarness(initial: Float, step: Float = 1f, min: Float = Float.NegativeInfinity, max: Float = Float.PositiveInfinity) {
    val d = new GuiDriver
    var value = initial
    var committed = 0
    var edited = 0
    var activated = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      value = gui.floatField("v", value, step = step, min = min, max = max)
      if(gui.lastItem.committed) committed += 1
      if(gui.lastItem.edited) edited += 1
      if(gui.lastItem.activated) activated += 1
      gui.button("other")
    }
    d.frame(ui)
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    def typeIn(text: String): Unit = {
      d.click(100f, 23f, ui)
      d.typeText(text)
      d.key(Keys.Enter)
      step(2)
    }
  }

  test("a drag over many frames commits exactly once, on the release; edited only on frames that change it") {
    val h = new NumberHarness(0f)
    h.d.press(100f, 23f)
    h.step()
    h.d.move(110f, 23f)
    h.step()
    h.d.move(130f, 23f)
    h.step()
    h.d.move(130f, 23f)
    h.step()
    h.d.move(140f, 23f)
    h.step()
    h.d.releaseHere()
    h.step(4)
    assert(h.value != 0f)
    assert(h.committed == 1)
    assert(h.edited == 3)
    assert(h.activated == 1)
  }

  test("a drag that ends where it started commits nothing") {
    val h = new NumberHarness(5f)
    h.d.press(100f, 23f)
    h.step()
    h.d.move(140f, 23f)
    h.step()
    h.d.move(100f - 4f, 23f)
    h.step()
    h.d.move(104f, 23f)
    h.step()
    h.d.releaseHere()
    h.step(3)
    assert(h.value == 5f)
    assert(h.committed == 0)
  }

  test("drag, then click and type: one commit each; Enter on an unchanged value commits nothing") {
    val h = new NumberHarness(0f)
    h.d.press(100f, 23f)
    h.step()
    h.d.move(120f, 23f)
    h.step()
    h.d.releaseHere()
    h.step()
    assert(h.committed == 1)
    h.typeIn("7")
    assert(h.value == 7f)
    assert(h.committed == 2)
    h.typeIn("7")
    assert(h.committed == 2)
  }

  test("typing then a press elsewhere, or Tab, commits once") {
    val h = new NumberHarness(1f)
    h.d.click(100f, 23f, h.ui)
    h.d.typeText("3")
    h.step()
    h.d.click(100f, 53f, h.ui) // the button
    h.step(3)
    assert(h.value == 3f && h.committed == 1)
    h.d.click(100f, 23f, h.ui)
    h.d.typeText("4")
    h.d.key(Keys.Tab)
    h.step(3)
    assert(h.value == 4f && h.committed == 2)
  }

  test("typed values are rounded to the step and kept in the bounds; signs are read") {
    val h = new NumberHarness(0f, step = 0.5f, min = -2f, max = 10f)
    h.typeIn("1.3")
    assert(h.value == 1.5f)
    h.typeIn("-7")
    assert(h.value == -2f)
    h.typeIn("+4")
    assert(h.value == 4f)
    h.typeIn("1e1")
    assert(h.value == 10f)
    h.typeIn("--")
    assert(h.value == 10f)
  }

  test("a step of 0.25 keeps values on quarters, and shows them so") {
    val h = new NumberHarness(0f, step = 0.25f)
    h.typeIn("1.3")
    assert(h.value == 1.25f, s"typed 1.3 with a step of 0.25, got ${h.value}")
    h.step()
    assert(h.d.painter.hasText("1.25"))
  }

  test("a field given NaN shows it and can be typed back to a number") {
    val h = new NumberHarness(Float.NaN)
    h.step()
    assert(h.d.painter.hasText("nan"))
    h.typeIn("5")
    assert(h.value == 5f)
  }

  test("a large typed value is kept, not cut to Long.MaxValue times the step, and shown with an exponent") {
    val h = new NumberHarness(0f, step = 0.001f)
    h.typeIn("1e20")
    assert(h.value == 1e20f, s"typed 1e20, got ${h.value}")
    h.step()
    assert(h.d.painter.hasText("1e20"))
  }

  test("expressions are typed as in Godot's inspector; one that cannot be read changes nothing") {
    val h = new NumberHarness(0f, step = 0.001f)
    h.typeIn("2*3+1")
    assert(h.value == 7f)
    h.typeIn("10/4")
    assert(h.value == 2.5f)
    h.typeIn("-(1+2)*2")
    assert(h.value == -6f)
    h.typeIn("pi")
    assert((h.value - 3.142f).abs < 1e-4f)
    h.typeIn("sqrt(16) + 2e1")
    assert(h.value == 24f)
    h.typeIn("2*(3")
    assert(h.value == 24f)
    h.typeIn("1/0")
    assert(h.value == 24f)
    assert(NumberExpression.evaluate("3 % 2") == 1.0)
    assert(NumberExpression.evaluate("--2") == 2.0)
    assert(NumberExpression.evaluate("max(1, 4) - min(2, 3)") == 2.0)
    assert(NumberExpression.evaluate("foo").isNaN && NumberExpression.evaluate("").isNaN)
  }

  test("a typed value out of the range of a Double becomes infinite or is refused") {
    val h = new NumberHarness(3f, step = 0.001f)
    h.typeIn("1e999")
    assert(h.value == 3f || h.value.isPosInfinity, s"typed 1e999, got ${h.value}")
  }

  private final class IntHarness(initial: Int) {
    val d = new GuiDriver
    var value = initial
    var committed = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      value = gui.intField("n", value)
      if(gui.lastItem.committed) committed += 1
    }
    d.frame(ui)
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    def typeIn(text: String): Unit = {
      d.click(100f, 23f, ui)
      d.typeText(text)
      d.key(Keys.Enter)
      step(2)
    }
  }

  test("an Int field typed past Int.MaxValue keeps Int.MaxValue instead of wrapping around") {
    val h = new IntHarness(0)
    h.typeIn("3000000000")
    assert(h.value == Int.MaxValue, s"typed 3000000000, got ${h.value}")
    h.typeIn("-3000000000")
    assert(h.value == Int.MinValue, s"typed -3000000000, got ${h.value}")
  }

  test("an Int field dragged past Int.MaxValue stops there instead of wrapping to a negative") {
    val h = new IntHarness(Int.MaxValue - 10)
    h.d.press(100f, 23f)
    h.step()
    h.d.move(200f, 23f)
    h.step()
    h.d.releaseHere()
    h.step()
    assert(h.value >= Int.MaxValue - 10, s"dragged 96 steps up from Int.MaxValue - 10, got ${h.value}")
  }

  test("a Vec2 field dragged on x changes x only, and commits once") {
    val d = new GuiDriver
    var v = sgl.geometry.Vec2(1f, 2f)
    var committed = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      v = gui.vec2Field("p", v, step = 1f)
      if(gui.lastItem.committed) committed += 1
    }
    d.frame(ui)
    d.press(60f, 23f)
    d.frame(ui)
    d.move(90f, 23f)
    d.frame(ui)
    d.releaseHere()
    d.frames(3)(ui)
    assert(v.x != 1f && v.y == 2f)
    assert(committed == 1)
  }
}
