package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys

/** QA: shortcuts, identifiers that collide, the timing of input, scroll areas
  * and a scaled theme.
  */
class QaGuiCoreSuite extends AnyFunSuite {
  private val Area = Box(10f, 10f, 300f, 400f)

  private final class Keys0 {
    val d = new GuiDriver
    val save = d.gui.shortcuts.register("save", "Save", KeyChord.parse("Ctrl+S"))
    val undo = d.gui.shortcuts.register("undo", "Undo", whileEditingText = false, repeat = true, KeyChord.parse("Ctrl+Z"))
    val play = d.gui.shortcuts.register("play", "Play", whileEditingText = true, repeat = false, KeyChord.parse("F5"))
    val del = d.gui.shortcuts.register("delete", "Delete", KeyChord.parse("Delete"))
    val counts = scala.collection.mutable.Map.empty[String, Int].withDefaultValue(0)
    var text = "abc"
    val ui = (gui: Gui) => {
      // A press at a time: a slow frame can see several of a repeating key.
      Seq(save, undo, play, del).foreach(c => while(gui.shortcuts.pressed(c)) counts(c.name) += 1)
      gui.area(Area) { text = gui.textField("t", text) }
    }
    d.frame(ui)
  }

  test("a chord with extra modifiers is not the chord; the right Ctrl is Ctrl") {
    val k = new Keys0
    import k.d
    d.down(Keys.LeftControl); d.down(Keys.LeftShift); d.key(Keys.S); d.up(Keys.LeftShift); d.up(Keys.LeftControl)
    d.down(Keys.LeftControl); d.down(Keys.LeftAlt); d.key(Keys.S); d.up(Keys.LeftAlt); d.up(Keys.LeftControl)
    d.key(Keys.S)
    d.frame(k.ui)
    assert(k.counts("save") == 0)
    d.down(Keys.RightControl); d.key(Keys.S); d.up(Keys.RightControl)
    d.frame(k.ui)
    assert(k.counts("save") == 1)
  }

  test("key repeats run only the commands that repeat") {
    val k = new Keys0
    import k.d
    d.down(Keys.LeftControl)
    d.gui.input(GuiEvent.Key(Keys.Z, pressed = true))
    d.gui.input(GuiEvent.Key(Keys.Z, pressed = true, echo = true))
    d.gui.input(GuiEvent.Key(Keys.Z, pressed = true, echo = true))
    d.gui.input(GuiEvent.Key(Keys.S, pressed = true))
    d.gui.input(GuiEvent.Key(Keys.S, pressed = true, echo = true))
    d.up(Keys.LeftControl)
    d.frame(k.ui)
    d.frame(k.ui)
    assert(k.counts("undo") == 3)
    assert(k.counts("save") == 1)
  }

  test("a press and its repeats in one frame run a repeating command once each") {
    val k = new Keys0
    import k.d
    d.down(Keys.LeftControl)
    d.gui.input(GuiEvent.Key(Keys.Z, pressed = true))
    d.gui.input(GuiEvent.Key(Keys.Z, pressed = true, echo = true))
    d.gui.input(GuiEvent.Key(Keys.Z, pressed = true, echo = true))
    d.up(Keys.LeftControl)
    d.frames(2)(k.ui)
    assert(k.counts("undo") == 3, s"undo ran ${k.counts("undo")} times")
  }

  test("while a field is typed in: Ctrl+Z and Delete go to the field (Ctrl+Z undoes the Delete), F5 runs") {
    val k = new Keys0
    import k.d
    d.click(307f, 23f, k.ui)
    d.key(Keys.Left)
    d.key(Keys.Delete)
    d.ctrl(Keys.Z)
    d.key(Keys.F5)
    d.frames(2)(k.ui)
    assert(k.text == "abc")
    assert(k.counts("delete") == 0 && k.counts("undo") == 0 && k.counts("play") == 1)
  }

  test("documents: the same chord registered for two commands runs the first one only, silently") {
    val d = new GuiDriver
    val a = d.gui.shortcuts.register("a", "A", KeyChord.parse("Ctrl+D"))
    val b = d.gui.shortcuts.register("b", "B", KeyChord.parse("Ctrl+D"))
    var ra = 0; var rb = 0
    d.ctrl(Keys.D)
    d.frame { gui => if(gui.shortcuts.pressed(a)) ra += 1; if(gui.shortcuts.pressed(b)) rb += 1 }
    assert(ra == 1 && rb == 0)
    assert(d.gui.shortcuts.commandFor(KeyChord(Keys.D, ctrl = true)).contains(a))
  }

  test("the window losing focus releases the modifiers: S after it is not Ctrl+S") {
    val k = new Keys0
    import k.d
    d.down(Keys.LeftControl)
    d.frame(k.ui)
    d.gui.input(GuiEvent.FocusLost)
    d.key(Keys.S)
    d.frames(2)(k.ui)
    assert(k.counts("save") == 0)
  }

  // ---------------------------------------------------------------------------
  // Identifiers

  test("documents: two buttons of the same label clicked within one frame: the second one works") {
    val d = new GuiDriver
    var clicks = Vector.empty[Int]
    val ui = (gui: Gui) => gui.area(Area) {
      if(gui.button("OK")) clicks :+= 1
      if(gui.button("OK")) clicks :+= 2
    }
    d.frame(ui)
    d.click(100f, 53f, ui)
    assert(clicks == Vector(2))
  }

  test("two buttons of the same label: the second one is clicked by a press and a release in different frames, and the collision is reported once") {
    val d = new GuiDriver
    var reports = Vector.empty[String]
    d.gui.diagnostics = message => reports :+= message
    var clicks = Vector.empty[Int]
    val ui = (gui: Gui) => gui.area(Area) {
      if(gui.button("OK")) clicks :+= 1
      if(gui.button("OK")) clicks :+= 2
    }
    d.frame(ui)
    d.press(100f, 53f)
    d.frame(ui)
    d.releaseHere()
    d.frames(2)(ui)
    assert(clicks == Vector(2), s"clicks: $clicks")
    assert(reports.length == 1 && reports.head.contains("'OK'"), reports.toString)
    // The second one is outlined in the overlay, in the error color.
    assert(d.painter.rects.exists(r => r.color == d.gui.theme.colors.error))
  }

  test("two fields of the same label: typing in the second does not show in the first") {
    val d = new GuiDriver
    var a = "first"
    var b = "second"
    val ui = (gui: Gui) => gui.area(Area) {
      a = gui.textField("name", a)
      b = gui.textField("name", b)
    }
    d.frame(ui)
    d.click(307f, 53f, ui)
    d.typeText("!")
    d.frames(2)(ui)
    assert(a == "first" && b == "second!", s"a=$a b=$b")
  }

  // ---------------------------------------------------------------------------
  // Timing

  test("two whole clicks given before one frame are two clicks, and a double click") {
    val d = new GuiDriver
    var clicks = 0
    var doubles = 0
    val ui = (gui: Gui) => gui.area(Area) {
      if(gui.button("B")) clicks += 1
      if(gui.lastItem.clicked && d.gui.clickCount(0) >= 2) doubles += 1
    }
    d.frame(ui)
    d.press(50f, 23f); d.releaseHere(); d.press(50f, 23f); d.releaseHere()
    d.frames(3)(ui)
    assert(clicks == 2)
    assert(doubles == 1)
  }

  test("a press and a release in the same frame toggle a checkbox and select a tree row") {
    val d = new GuiDriver
    var on = false
    var view: TreeView[String] = null
    val ui = (gui: Gui) => gui.area(Area) {
      on = gui.checkbox("c", on)
      view = gui.tree[String]("t", height = 200f) { t => t.row("a", "a", 0); t.row("b", "b", 0) }
    }
    d.frame(ui)
    d.press(20f, 23f); d.releaseHere()
    d.frame(ui)
    assert(on)
    // Row b: the tree starts at 40, rows 24 high.
    d.press(80f, 40f + 24f + 12f); d.releaseHere()
    d.frames(2)(ui)
    assert(view.selection == Vector("b"))
  }

  test("the window losing focus during a number drag ends it with one commit") {
    val d = new GuiDriver
    var v = 0f
    var commits = 0
    val ui = (gui: Gui) => gui.area(Area) {
      v = gui.floatField("v", v, step = 1f)
      if(gui.lastItem.committed) commits += 1
    }
    d.frame(ui)
    d.press(100f, 23f)
    d.frame(ui)
    // Out of the window, to the left.
    d.move(-200f, 23f)
    d.frame(ui)
    assert(v < 0f)
    d.gui.input(GuiEvent.FocusLost)
    d.frames(3)(ui)
    assert(commits == 1)
    assert(!d.gui.isMouseDown(sgl.Input.MouseButtons.Left))
  }

  // ---------------------------------------------------------------------------
  // Scroll areas

  test("content that shrinks while scrolled shows from its top in the very next frame") {
    val d = new GuiDriver
    var n = 100
    val ui = (gui: Gui) => gui.area(Area) {
      gui.scrollArea("s", height = 200f) { (0 until n).foreach(i => gui.withId(i)(gui.label(s"L$i"))) }
    }
    d.frame(ui)
    d.move(100f, 100f)
    d.scroll(100000f)
    d.frames(2)(ui)
    assert(d.painter.hasText("L99"))
    n = 2
    d.frame(ui)
    assert(d.painter.hasText("L0"), "a frame with nothing in the area")
  }

  test("an inner scroll area at its end lets the wheel scroll the outer one, as in Godot") {
    val d = new GuiDriver
    var innerBox = Box.Empty
    val ui = (gui: Gui) => gui.area(Area) {
      gui.scrollArea("outer", height = 300f) {
        gui.scrollArea("inner", height = 100f) { (0 until 10).foreach(i => gui.withId(i)(gui.label(s"in$i"))) }
        innerBox = gui.lastItem.box
        (0 until 40).foreach(i => gui.withId(i)(gui.label(s"out$i")))
      }
    }
    d.frame(ui)
    d.move(innerBox.centerX, innerBox.centerY)
    d.scroll(10000f)
    d.frames(2)(ui)
    assert(!d.painter.hasText("in0"))
    val out0 = d.painter.textAt("out0").map(_.y)
    d.scroll(200f)
    d.frames(2)(ui)
    assert(d.painter.textAt("out0").map(_.y) != out0, "the outer area did not move")
  }

  // ---------------------------------------------------------------------------
  // A theme scaled for a dense screen

  test("at a scale of 2, widgets are twice as big and the mouse hits what is drawn") {
    val d = new GuiDriver(new Gui(Theme.GodotDark.withScale(2f), new Clipboard.InMemory))
    var boxB = Box.Empty
    var text = "ab"
    var view: TreeView[String] = null
    var clicked = 0
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      if(gui.button("Go")) clicked += 1
      boxB = gui.lastItem.box
      text = gui.textField("t", text)
      view = gui.tree[String]("tree", height = 300f) { t => (0 until 5).foreach(i => t.row(s"r$i", s"r$i", 0)) }
    }
    d.frame(ui)
    assert(boxB.height == 52f)
    d.click(boxB.centerX, boxB.centerY, ui)
    assert(clicked == 1)
    // The field: 52 high from 60. A click at its right end puts the caret at the end.
    d.click(790f, 86f, ui)
    d.typeText("c")
    d.frame(ui)
    assert(text == "abc")
    val painted = d.painter.textAt("abc").get
    assert(painted.y > 60f && painted.y < 112f)
    // Rows 48 high from 120: the fourth row.
    d.click(200f, 120f + 3 * 48f + 24f, ui)
    assert(view.selection == Vector("r3"))
  }
}
