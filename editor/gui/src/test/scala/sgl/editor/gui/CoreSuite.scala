package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2

/** Layout, identifiers, buttons, focus, scrolling and shortcuts. */
class CoreSuite extends AnyFunSuite {
  private val Area = Box(10f, 10f, 300f, 400f)
  // In the area, each widget a line of controls, 4 pixels apart.
  private def line(i: Int): Box = Box(10f, 10f + i * 30f, 300f, 26f)

  test("a column lays widgets one under the other, each the whole width") {
    val d = new GuiDriver
    var boxes = Vector.empty[Box]
    d.frame { gui =>
      gui.area(Area) {
        gui.label("A"); boxes :+= gui.lastItem.box
        gui.button("B"); boxes :+= gui.lastItem.box
        gui.row(Size.Px(100f), Size.Flex()) {
          gui.button("C"); boxes :+= gui.lastItem.box
          gui.button("D"); boxes :+= gui.lastItem.box
        }
        gui.horizontal() {
          gui.toolButton("E"); boxes :+= gui.lastItem.box
          gui.toolButton("F"); boxes :+= gui.lastItem.box
        }
        gui.label("G"); boxes :+= gui.lastItem.box
      }
    }
    assert(boxes(0) == line(0))
    assert(boxes(1) == line(1))
    assert(boxes(2) == Box(10f, 70f, 100f, 26f))
    assert(boxes(3) == Box(114f, 70f, 196f, 26f))
    assert(boxes(4).y == 100f && boxes(4).x == 10f && boxes(4).width < 50f)
    assert(boxes(5).x == boxes(4).right + 4f)
    assert(boxes(6) == line(4))
  }

  test("a button is clicked by a press and a release on it, not by a release alone") {
    val d = new GuiDriver
    var clicks = 0
    val ui = (gui: Gui) => gui.area(Area) { if(gui.button("Save")) clicks += 1 }
    d.frame(ui)
    d.click(line(0), ui)
    assert(clicks == 1)
    // Pressed elsewhere and released on it.
    d.press(400f, 400f)
    d.frame(ui)
    d.release(50f, 20f)
    d.frames(2)(ui)
    assert(clicks == 1)
    // Pressed on it, released elsewhere.
    d.press(50f, 20f)
    d.frame(ui)
    d.release(400f, 400f)
    d.frames(2)(ui)
    assert(clicks == 1)
  }

  test("a press and its release in one frame click; a move after a press waits for the next frame") {
    val d = new GuiDriver
    var clicks = 0
    val ui = (gui: Gui) => gui.area(Area) { if(gui.button("Save")) clicks += 1 }
    d.press(50f, 20f)
    d.releaseHere()
    d.move(400f, 400f)
    d.frame(ui)
    assert(clicks == 1)
    assert(d.gui.mousePosition == Vec2(50f, 20f))
    d.frame(ui)
    assert(d.gui.mousePosition == Vec2(400f, 400f))
  }

  test("labels are identified by their text, in the identifiers of withId; '##' hides what follows") {
    val d = new GuiDriver
    var ids = Vector.empty[Long]
    d.frame { gui =>
      gui.area(Area) {
        gui.button("Remove"); ids :+= gui.lastItem.id
        gui.withId(1)(gui.button("Remove")); ids :+= gui.lastItem.id
        gui.withId(2)(gui.button("Remove")); ids :+= gui.lastItem.id
        gui.button("Remove##other"); ids :+= gui.lastItem.id
      }
    }
    assert(ids.distinct.length == 4)
    assert(d.painter.texts.count(_.text == "Remove") == 4)
    assert(!d.painter.hasText("Remove##other"))
  }

  test("state stays with its widget when widgets before it come and go") {
    val d = new GuiDriver
    var showFirst = true
    var text = "abc"
    val ui = (gui: Gui) => gui.area(Area) {
      if(showFirst) gui.button("First")
      text = gui.textField("name", text)
    }
    d.frame(ui)
    d.click(line(1), ui)
    assert(d.gui.isEditingText)
    showFirst = false
    d.frame(ui)
    // The field moved up a line and still has the keyboard and its edit.
    d.key(Keys.End)
    d.typeText("d")
    d.frame(ui)
    assert(d.gui.isEditingText)
    assert(text == "abcd")
    assert(d.gui.lastItem.box == line(0))
  }

  test("Tab moves the keyboard through the widgets that take it, and back with Shift") {
    val d = new GuiDriver
    var a = "a"; var b = "b"; var n = 1
    var ids = Vector.empty[Long]
    val ui = (gui: Gui) => gui.area(Area) {
      ids = Vector.empty
      a = gui.textField("a", a); ids :+= gui.lastItem.id
      gui.label("not focusable")
      b = gui.textField("b", b); ids :+= gui.lastItem.id
      n = gui.intField("n", n); ids :+= gui.lastItem.id
    }
    d.frame(ui)
    d.key(Keys.Tab)
    d.frames(2)(ui)
    assert(d.gui.isFocused(ids(0)))
    d.key(Keys.Tab)
    d.frames(2)(ui)
    assert(d.gui.isFocused(ids(1)))
    // A field reached with Tab has its text selected: typing replaces it.
    d.typeText("x")
    d.frame(ui)
    assert(b == "x")
    d.key(Keys.Tab)
    d.frames(2)(ui)
    // The number field is typed in once it has the keyboard.
    assert(d.gui.isEditingText)
    d.typeText("42")
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(n == 42)
    d.shift(Keys.Tab)
    d.frames(2)(ui)
    assert(!d.gui.isFocused(ids(0)))
  }

  test("a press on nothing takes the keyboard away, and the field keeps what was typed") {
    val d = new GuiDriver
    var text = ""
    var committed = false
    val ui = (gui: Gui) => gui.area(Area) {
      text = gui.textField("name", text, live = false)
      if(gui.lastItem.committed) committed = true
    }
    d.frame(ui)
    d.click(line(0), ui)
    d.typeText("hello")
    d.frame(ui)
    assert(text == "")
    d.click(500f, 500f, ui)
    assert(!d.gui.wantsKeyboard)
    assert(text == "hello")
    assert(committed)
  }

  test("a scroll area scrolls with the wheel and its bar, and clips what is out of sight") {
    val d = new GuiDriver
    var clicked = Vector.empty[Int]
    val ui = (gui: Gui) => gui.area(Area) {
      gui.scrollArea("list", height = 100f) {
        (0 until 50).foreach(i => if(gui.withId(i)(gui.button(s"Item $i"))) clicked :+= i)
      }
      gui.label("after")
    }
    d.frames(2)(ui)
    assert(d.painter.hasText("Item 0"))
    assert(!d.painter.hasText("Item 10"))
    // What is out of sight cannot be clicked: item 7 would be at 220.
    d.click(100f, 225f, ui)
    assert(clicked.isEmpty)
    assert(d.painter.textAt("after").exists(_.y < 130f))
    d.move(100f, 50f)
    d.scroll(300f)
    d.frames(2)(ui)
    assert(!d.painter.hasText("Item 0"))
    assert(d.painter.hasText("Item 10"))
    // The bar: dragging its thumb to the bottom shows the last items.
    val bar = 310f - 5f
    d.press(bar, 15f)
    d.frame(ui)
    d.move(bar, 300f)
    d.frame(ui)
    d.releaseHere()
    d.frames(2)(ui)
    assert(d.painter.hasText("Item 49"))
    d.click(100f, 100f, ui)
    assert(clicked == Vector(49))
  }

  test("an inner scroll area takes the wheel before the outer one") {
    val d = new GuiDriver
    val ui = (gui: Gui) => gui.area(Area) {
      gui.scrollArea("outer", height = 200f) {
        gui.scrollArea("inner", height = 100f) {
          (0 until 30).foreach(i => gui.withId(i)(gui.label(s"Inner $i")))
        }
        (0 until 30).foreach(i => gui.withId(i)(gui.label(s"Outer $i")))
      }
    }
    d.frames(2)(ui)
    d.move(100f, 50f)
    d.scroll(200f)
    d.frames(2)(ui)
    assert(!d.painter.hasText("Inner 0"))
    assert(d.painter.hasText("Outer 0"))
  }

  test("shortcuts trigger their commands, except while a text field has the keyboard") {
    val d = new GuiDriver
    val save = d.gui.shortcuts.register("save", "Save", KeyChord.parse("Ctrl+S"))
    val redo = d.gui.shortcuts.register("redo", "Redo", KeyChord.parse("Ctrl+Shift+Z"))
    val undo = d.gui.shortcuts.register("undo", "Undo", KeyChord.parse("Ctrl+Z"))
    val play = d.gui.shortcuts.register("play", "Play", whileEditingText = true, repeat = false, KeyChord(Keys.F5))
    var saved = 0; var undone = 0; var redone = 0; var played = 0
    var text = ""
    val ui = (gui: Gui) => {
      if(gui.shortcuts.pressed(save)) saved += 1
      if(gui.shortcuts.pressed(undo)) undone += 1
      if(gui.shortcuts.pressed(redo)) redone += 1
      if(gui.shortcuts.pressed(play)) played += 1
      gui.area(Area) { text = gui.textField("t", text) }
    }
    d.ctrl(Keys.S)
    d.frame(ui)
    assert(saved == 1)
    d.down(Keys.LeftControl); d.down(Keys.LeftShift); d.key(Keys.Z); d.up(Keys.LeftShift); d.up(Keys.LeftControl)
    d.frame(ui)
    assert(redone == 1 && undone == 0)
    d.ctrl(Keys.Z)
    d.frame(ui)
    assert(undone == 1)
    // In a text field, Ctrl+S is not a shortcut, F5 is.
    d.click(line(0), ui)
    d.ctrl(Keys.S)
    d.key(Keys.F5)
    d.frame(ui)
    assert(saved == 1 && played == 1)
    assert(KeyChord.parse("Ctrl+Shift+Z").label == "Ctrl+Shift+Z")
    assert(redo.shortcutLabel == "Ctrl+Shift+Z")
    assert(d.gui.shortcuts.commandFor(KeyChord(Keys.S, ctrl = true)).contains(save))
  }

  test("a command triggered after it was checked in a frame is seen in the next one, then dropped") {
    val d = new GuiDriver
    val save = d.gui.shortcuts.register("save", "Save", KeyChord.parse("Ctrl+S"))
    var seen = 0
    d.frame { gui => if(gui.shortcuts.pressed(save)) seen += 1; gui.shortcuts.trigger(save) }
    d.frame { gui => if(gui.shortcuts.pressed(save)) seen += 1 }
    assert(seen == 1)
    d.frame { gui => gui.shortcuts.trigger(save) }
    d.frame(_ => ())
    d.frame(_ => ())
    d.frame { gui => if(gui.shortcuts.pressed(save)) seen += 1 }
    assert(seen == 1)
  }

  test("a double click is two presses close in time and place") {
    val d = new GuiDriver
    var doubles = 0
    val ui = (gui: Gui) => gui.area(Area) {
      gui.button("B")
      if(gui.lastItem.clicked && gui.clickCount(0) >= 2) doubles += 1
    }
    d.frame(ui)
    d.click(line(0), ui)
    d.click(line(0), ui)
    assert(doubles == 1)
    // Too slow.
    d.press(line(0).centerX, line(0).centerY); d.releaseHere()
    d.frame(1.0)(ui)
    d.frame(1.0)(ui)
    d.press(line(0).centerX, line(0).centerY); d.releaseHere()
    d.frame(ui)
    assert(doubles == 1)
  }

  test("checkbox, toggle button, slider") {
    val d = new GuiDriver
    var on = false; var toggled = false; var value = 0f
    val ui = (gui: Gui) => gui.area(Area) {
      on = gui.checkbox("Visible", on)
      toggled = gui.toggleButton("Grid", toggled)
      value = gui.slider("Zoom", value, 0f, 10f)
    }
    d.frame(ui)
    d.click(line(0), ui)
    d.click(line(1), ui)
    assert(on && toggled)
    d.press(line(2).right - 2f, line(2).centerY)
    d.releaseHere()
    d.frame(ui)
    assert(value > 9.5f)
  }

  test("the cursor asked for follows what is under the mouse") {
    val d = new GuiDriver
    var text = ""; var n = 0
    val ui = (gui: Gui) => gui.area(Area) { text = gui.textField("t", text); n = gui.intField("n", n) }
    d.move(50f, 20f)
    d.frame(ui)
    assert(d.gui.wantedCursor == CursorShape.Text)
    d.move(50f, 50f)
    d.frame(ui)
    assert(d.gui.wantedCursor == CursorShape.ResizeHorizontal)
    d.move(500f, 500f)
    d.frame(ui)
    assert(d.gui.wantedCursor == CursorShape.Arrow)
  }

  test("a viewport receives the events inside it, relative to it, and holds the mouse while pressed") {
    val d = new GuiDriver
    var area: ViewportArea = null
    var received = Vector.empty[GuiEvent]
    val ui = (gui: Gui) => gui.area(Box(100f, 100f, 200f, 100f)) {
      area = gui.viewport("view", height = 100f)
      received ++= area.events
    }
    d.frame(ui)
    d.move(150f, 150f)
    d.frame(ui)
    assert(area.hovered && area.mouse == Vec2(50f, 50f))
    d.press(150f, 150f, MouseButtons.Right)
    d.frame(ui)
    d.move(500f, 500f)
    d.frame(ui)
    d.release(500f, 500f, MouseButtons.Right)
    d.frame(ui)
    d.key(Keys.A)
    d.frame(ui)
    assert(received.contains(GuiEvent.MouseButton(MouseButtons.Right, pressed = true, Vec2(50f, 50f))))
    assert(received.exists { case GuiEvent.MouseMotion(p, _) => p == Vec2(400f, 400f); case _ => false })
    assert(received.contains(GuiEvent.MouseButton(MouseButtons.Right, pressed = false, Vec2(400f, 400f))))
    assert(received.contains(GuiEvent.Key(Keys.A, pressed = true)))
    assert(area.bounds == Box(100f, 100f, 200f, 100f))
  }

  test("a viewport that captures keys gets them while focused; only commands that work while typing run") {
    val d = new GuiDriver
    val delete = d.gui.shortcuts.register("node.delete", "Delete", KeyChord.parse("Delete"))
    val run = d.gui.shortcuts.register("game.run", "Run", whileEditingText = true, repeat = false, KeyChord.parse("F5"))
    var received = Vector.empty[GuiEvent]
    var deletes = 0
    var runs = 0
    var capture = true
    val ui = (gui: Gui) => gui.area(Box(100f, 100f, 200f, 100f)) {
      if(gui.shortcuts.pressed(delete)) deletes += 1
      if(gui.shortcuts.pressed(run)) runs += 1
      received ++= gui.viewport("game", height = 100f, captureKeys = capture).events
    }
    d.frame(ui)
    d.key(Keys.Delete)
    d.frame(ui)
    assert(deletes == 1 && !d.gui.isCapturingKeys, "not focused: the command runs")
    d.click(150f, 150f, ui)
    assert(d.gui.isCapturingKeys)
    d.key(Keys.Delete)
    d.key(Keys.F5)
    d.frames(2)(ui)
    assert(deletes == 1, "focused: Delete is the game's")
    assert(received.contains(GuiEvent.Key(Keys.Delete, pressed = true)))
    assert(runs == 1, "a command that works while typing still runs")
    // Not drawn as capturing any more: the commands are back.
    capture = false
    d.frame(ui)
    d.key(Keys.Delete)
    d.frames(2)(ui)
    assert(deletes == 2)
  }

  test("where the mouse was pressed last, even if a widget took the press") {
    val d = new GuiDriver
    var pressed = false
    val ui = (gui: Gui) => gui.area(Area) {
      val _ = gui.button("B")
      pressed ||= gui.wasMousePressed(MouseButtons.Left)
    }
    d.frame(ui)
    d.click(line(0), ui)
    assert(pressed)
    assert(d.gui.pressPosition(MouseButtons.Left) == Vec2(line(0).centerX, line(0).centerY))
  }

  test("a theme scaled for a dense screen scales every size") {
    val d = new GuiDriver
    d.gui.theme = Theme.GodotDark.withScale(2f)
    var box = Box.Empty
    d.frame(gui => gui.area(Area) { gui.button("B"); box = gui.lastItem.box })
    assert(box.height == 52f)
    assert(d.gui.theme.metrics.fontSize == 28f)
  }

  test("paints the base, then popups, then the tooltip") {
    val d = new GuiDriver
    val ui = (gui: Gui) => gui.area(Area) {
      if(gui.button("Open")) gui.openPopup("p")
      gui.tooltip("A tooltip")
      gui.popup("p") { gui.label("In the popup") }
      gui.label("After")
    }
    d.frame(ui)
    d.click(line(0), ui)
    d.frames(2)(ui)
    val texts = d.painter.texts.map(_.text)
    assert(texts.indexOf("After") < texts.indexOf("In the popup"))
    d.move(line(1).centerX, line(1).centerY)
    d.frame(ui)
    d.move(line(0).centerX, line(0).centerY)
    d.frame(0.1)(ui)
    d.frame(1.0)(ui)
    d.frame(ui)
    val again = d.painter.texts.map(_.text)
    assert(again.last == "A tooltip")
  }
}
