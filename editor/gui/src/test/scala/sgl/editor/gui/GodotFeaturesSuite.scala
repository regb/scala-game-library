package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2

/** What makes the toolkit feel like Godot's editor: menus used with the
  * keyboard and by dragging, tabs that overflow, docks moved by their menu,
  * icons, views of text, filters, scrolling sideways, and sizes that follow a
  * fractional scale.
  */
class GodotFeaturesSuite extends AnyFunSuite {

  private final class MenuHarness {
    val d = new GuiDriver
    var picked = Vector.empty[String]
    var titles = Map.empty[String, Box]
    var items = Map.empty[String, Box]
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.menuBar() { bar =>
        bar.menu("Scene") { m =>
          if(m.item("New")) picked :+= "new"
          items += "New" -> gui.lastItem.box
          m.submenu("Recent") { r =>
            if(r.item("one")) picked :+= "one"
            items += "one" -> gui.lastItem.box
            if(r.item("two")) picked :+= "two"
          }
          items += "Recent" -> gui.lastItem.box
          if(m.item("Off", enabled = false)) picked :+= "off"
          if(m.item(Icon.Close, "Quit")) picked :+= "quit"
          items += "Quit" -> gui.lastItem.box
        }
        titles += "Scene" -> gui.lastItem.box
        bar.menu("Edit") { m => if(m.item("Undo")) picked :+= "undo" }
        titles += "Edit" -> gui.lastItem.box
      }
    }
    d.frames(2)(ui)
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
  }

  test("menus with the keyboard: Down skips what is disabled, Enter picks, Right and Left go through submenus and menus") {
    val h = new MenuHarness
    h.d.click(h.titles("Scene"), h.ui)
    h.step()
    h.d.key(Keys.Down) // New
    h.d.key(Keys.Down) // Recent
    h.d.key(Keys.Right) // opens Recent
    h.step(2)
    assert(h.d.painter.hasText("one"))
    h.d.key(Keys.Left) // closes it
    h.step(2)
    assert(!h.d.painter.hasText("one"))
    h.d.key(Keys.Down) // over Off, to Quit
    h.d.key(Keys.Enter)
    h.step(2)
    assert(h.picked == Vector("quit"))
    assert(h.d.gui.popupStack.isEmpty)
    // Right in a menu without a submenu goes to the next menu of the bar.
    h.d.click(h.titles("Scene"), h.ui)
    h.step()
    h.d.key(Keys.Right)
    h.step(3)
    assert(h.d.painter.hasText("Undo"))
    h.d.key(Keys.Down)
    h.d.key(Keys.Enter)
    h.step(2)
    assert(h.picked == Vector("quit", "undo"))
  }

  test("a press on a title dragged to an item and released there picks it") {
    val h = new MenuHarness
    val title = h.titles("Scene")
    h.d.press(title.centerX, title.centerY)
    h.step(2)
    h.d.move(title.centerX, title.bottom + 20f)
    h.step()
    val quit = h.items("Quit")
    h.d.move(quit.centerX, quit.centerY)
    h.step()
    h.d.releaseHere()
    h.step(2)
    assert(h.picked == Vector("quit"))
    assert(h.d.gui.popupStack.isEmpty)
  }

  test("a submenu stays open while the mouse crosses another item on its way to it") {
    val h = new MenuHarness
    h.d.click(h.titles("Scene"), h.ui)
    val recent = h.items("Recent")
    h.d.move(recent.centerX, recent.centerY)
    h.step(3)
    assert(h.d.painter.hasText("one"))
    // Down and right, over Off, towards the submenu.
    h.d.move(recent.right - 10f, recent.centerY + 20f)
    h.step()
    assert(h.d.painter.hasText("one"))
    val one = h.items("one")
    h.d.move(one.centerX, one.centerY)
    h.step()
    h.d.click(one, h.ui)
    assert(h.picked == Vector("one"))
    // Straight down, away from it, another item closes it after a while.
    h.d.click(h.titles("Scene"), h.ui)
    h.d.move(recent.centerX, recent.centerY)
    h.step(3)
    h.d.move(recent.x + 10f, h.items("Quit").centerY)
    h.d.frame(1.0)(h.ui)
    h.d.move(recent.x + 12f, h.items("Quit").centerY)
    h.step(2)
    assert(!h.d.painter.hasText("one"))
  }

  test("a dropdown is used with the keyboard and by a press dragged to an option") {
    val d = new GuiDriver
    var selected = 0
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      selected = gui.dropdown("d", selected, Vector("Mix", "Add", "Sub"))
    }
    d.frame(ui)
    d.click(30f, 13f, ui)
    d.frame(ui)
    d.key(Keys.Down)
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(selected == 1)
    d.frame(1.0)(ui)
    d.press(30f, 13f)
    d.frames(2)(ui)
    // The options are 24 high from 26 + 3.
    d.move(30f, 29f + 2 * 24f + 12f)
    d.frame(ui)
    d.releaseHere()
    d.frames(2)(ui)
    assert(selected == 2)
  }

  test("tabs wider than their bar scroll, list themselves, and keep the selected one in sight") {
    val d = new GuiDriver
    var current = 0
    var bar: TabBar = null
    val names = Vector.tabulate(12)(i => s"scene_number_$i.scene")
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 400f, 300f)) {
      bar = gui.tabBar("tabs", current)(b => names.foreach(n => b.tab(Icon.Scene, n, dirty = false, closable = true)))
      current = bar.selected
    }
    d.frames(3)(ui)
    assert(d.painter.hasText(names(0)))
    // The list, at the right end.
    d.click(400f - 26f * 0.8f / 2f, 14f, ui)
    d.frame(ui)
    assert(d.painter.hasText(names(11)), d.painter.texts.map(_.text).toString + d.gui.popupStack.length)
    val item = d.painter.textAt(names(11)).get
    d.click(item.x + 5f, item.y + 5f, ui)
    d.frames(2)(ui)
    assert(current == 11)
    // In sight: its tab is drawn within the bar.
    val tab = d.painter.textAt(names(11)).get
    assert(tab.x >= 0f && tab.x < 400f)
    // The wheel scrolls back to the start.
    d.move(100f, 14f)
    d.scroll(-5000f)
    d.frames(2)(ui)
    assert(d.painter.textAt(names(0)).exists(_.x < 100f))
  }

  private final class DockHarness {
    val d = new GuiDriver
    val ui = (gui: Gui) => {
      gui.dockSpace("main", Box(0f, 0f, 800f, 600f), DockNode.Godot) { dock =>
        DockNode.panels(DockNode.Godot).foreach(n => dock.panel(n)(gui.label(s"$n panel")))
      }
    }
    d.frames(2)(ui)
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    def layout: DockNode = d.gui.dockLayout("main").get
  }

  test("a dock tab is reordered along its row, and moved to another dock with its menu") {
    val h = new DockHarness
    val scene = h.d.painter.textAt("Scene").get
    val imp = h.d.painter.textAt("Import").get
    h.d.press(imp.x + 5f, 14f)
    h.step()
    h.d.move(scene.x + 3f, 14f)
    h.step(2)
    h.d.releaseHere()
    h.step()
    assert(DockNode.panels(h.layout).take(2) == Vector("Import", "Scene"))
    // The menu of a tab: Move to Left Bottom.
    val tab = h.d.painter.textAt("Import").get
    h.d.click(tab.x + 5f, 14f, h.ui, MouseButtons.Right)
    h.step()
    assert(h.d.painter.hasText("Move to Right"))
    val item = h.d.painter.textAt("Move to Left Bottom").get
    h.d.click(item.x + 5f, item.y + 5f, h.ui)
    h.step()
    assert(Docking.slotOf(h.layout, "Import") == Docking.slotOf(h.layout, "FileSystem"))
    assert(Docking.slotNames(DockNode.Godot).map(_._2) == Vector("Left Top", "Left Bottom", "Bottom", "Right"))
  }

  test("dock tabs too many for their slot scroll and list themselves") {
    val d = new GuiDriver
    val many = Vector.tabulate(8)(i => s"Panel$i")
    var shown = Set.empty[String]
    val ui = (gui: Gui) => {
      shown = Set.empty
      gui.dockSpace("main", Box(0f, 0f, 200f, 300f), DockNode.Slot(many)) { dock =>
        many.foreach(n => if(dock.panel(n)(gui.label(n + " body"))) shown += n)
      }
    }
    d.frames(2)(ui)
    d.click(200f - 14f, 14f, ui)
    d.frame(ui)
    val item = d.painter.texts.filter(_.text == "Panel7").maxBy(_.y)
    d.click(item.x + 5f, item.y + 5f, ui)
    d.frames(2)(ui)
    assert(shown == Set("Panel7"))
  }

  test("icons: in buttons, tool buttons, labels, tree rows, menu items, tabs and alone; text-only calls are unchanged") {
    val d = new GuiDriver
    var clicked = 0
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.horizontal() {
        if(gui.button(Icon.Add, "Add Node")) clicked += 1
        if(gui.toolButton(Icon.Play, "##play")) clicked += 10
        gui.icon(Icon.Node2D)
        gui.label(Icon.Sprite2D, "Sprite2D")
      }
      gui.tree[String]("t", height = 100f) { t =>
        t.row("a", "Player", 0, icon = Icon.CharacterBody2D)
        t.button("v", "Toggle visibility", on = true, icon = Icon.Visible)
      }
    }
    d.frames(2)(ui)
    val text = d.painter.textAt("Add Node").get
    assert(text.x > 16f)
    assert(d.painter.textAt("Player").get.x > 16f + 16f)
    d.click(text.x + 5f, text.y + 5f, ui)
    assert(clicked == 1)
    assert(Icon.all.length > 60)
    assert(Icon.forClass("Sprite2D") eq Icon.Sprite2D)
    assert(Icon.forClass("MyThing2D") eq Icon.Node2D)
    assert(Icon.forClass("VBoxContainer") eq Icon.VBoxContainer)
  }

  test("a tooltip shows on a disabled widget") {
    val d = new GuiDriver
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.button("Delete", enabled = false)
      gui.tooltip("Select a node first")
      gui.textField("f", "x", "", true, false, "Read only")
    }
    d.frame(ui)
    d.move(20f, 13f)
    d.frames(2)(ui)
    d.frame(1.0)(ui)
    d.frame(ui)
    assert(d.painter.hasText("Select a node first"))
    d.move(100f, 43f)
    d.frames(2)(ui)
    d.frame(1.0)(ui)
    d.frame(ui)
    assert(d.painter.hasText("Read only"))
  }

  test("a text view: lines selected with the mouse are copied with Ctrl+C; it follows its end") {
    val d = new GuiDriver
    val lines = scala.collection.mutable.ArrayBuffer("first line", "second line", "third line")
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 400f, 300f)) { gui.textView("out", lines, height = 120f) }
    d.frames(2)(ui)
    val first = d.painter.textAt("first line").get
    val third = d.painter.textAt("third line").get
    // From the middle of "first" to after "third".
    d.press(first.x + TextMetrics.width("fir", 14f) + 1f, first.y + 5f)
    d.frame(ui)
    d.move(third.x + TextMetrics.width("third", 14f) + 1f, third.y + 5f)
    d.frame(ui)
    d.releaseHere()
    d.frame(ui)
    d.ctrl(Keys.C)
    d.frame(ui)
    assert(d.clipboard.text == "st line\nsecond line\nthird")
    d.ctrl(Keys.A)
    d.ctrl(Keys.C)
    d.frame(ui)
    assert(d.clipboard.text == "first line\nsecond line\nthird line")
    // Many more lines: it shows the last one.
    (0 until 50).foreach(i => lines += s"log $i")
    d.frames(2)(ui)
    assert(d.painter.hasText("log 49"))
    assert(!d.painter.hasText("first line"))
  }

  test("a text area: Enter makes lines, Up and Down move by line, a click elsewhere commits once") {
    val d = new GuiDriver
    var text = "ab"
    var commits = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      text = gui.textArea("t", text, live = false)
      if(gui.lastItem.committed) commits += 1
    }
    d.frame(ui)
    d.click(300f, 20f, ui)
    assert(d.gui.isEditingText)
    d.key(Keys.Enter)
    d.typeText("cd")
    d.key(Keys.Up)
    d.key(Keys.Home)
    d.typeText("X")
    d.key(Keys.Down)
    d.key(Keys.End)
    d.typeText("Y")
    d.frame(ui)
    d.click(600f, 500f, ui)
    d.frames(2)(ui)
    assert(text == "Xab\ncdY")
    assert(commits == 1)
    assert(d.painter.hasText("Xab") && d.painter.hasText("cdY"))
  }

  test("a text area wraps long lines to its width") {
    val d = new GuiDriver
    val long = "word " * 40
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 200f, 400f)) { gui.textArea("t", long, height = 300f) }
    d.frames(2)(ui)
    val drawn = d.painter.texts.filter(_.text.startsWith("word"))
    assert(drawn.length > 3)
    assert(drawn.forall(t => TextMetrics.width(t.text.trim, 14f) <= 200f))
  }

  test("filters: matches in one piece first, then in order with gaps; what matched is highlighted") {
    assert(FilterMatch.score("sprite", "Sprite2D") > FilterMatch.score("sprite", "AnimatedSprite2D"))
    assert(FilterMatch.score("as2", "AnimatedSprite2D") >= 0)
    assert(FilterMatch.score("xyz", "Node2D") < 0)
    assert(FilterMatch.filter("cam", Vector("Node", "Camera2D", "Camera3D", "Timer"))(identity) == Vector("Camera2D", "Camera3D"))
    assert(FilterMatch.isMatched("cam", "Camera2D", 2) && !FilterMatch.isMatched("cam", "Camera2D", 3))
    val d = new GuiDriver
    var query = ""
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 400f, 300f)) {
      query = gui.filterField("filter", query)
      gui.labelMatching("Camera2D", query)
    }
    d.frame(ui)
    d.click(100f, 13f, ui)
    d.typeText("cam")
    d.frames(2)(ui)
    assert(query == "cam")
    assert(d.painter.rects.count(_.color == d.gui.theme.colors.accent) >= 3)
  }

  test("a scroll area that scrolls sideways, with Shift and the wheel") {
    val d = new GuiDriver
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 200f, 300f)) {
      gui.scrollArea("s", height = 100f, horizontal = true) {
        gui.label("A label much wider than the area it is in, which scrolls sideways")
      }
    }
    d.frames(2)(ui)
    val x0 = d.painter.textAt("A label much wider than the area it is in, which scrolls sideways").get.x
    d.move(50f, 20f)
    d.down(Keys.LeftShift)
    d.scroll(100f)
    d.frames(2)(ui)
    d.up(Keys.LeftShift)
    val x1 = d.painter.textAt("A label much wider than the area it is in, which scrolls sideways").get.x
    assert(x1 < x0)
  }

  test("a deep tree scrolls sideways") {
    val d = new GuiDriver
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 200f, 300f)) {
      gui.tree[Int]("t", horizontal = true) { t =>
        (0 until 12).foreach(i => t.row(i, s"Level$i", i, hasChildren = i < 11, defaultOpen = true))
      }
    }
    d.frames(3)(ui)
    val x0 = d.painter.textAt("Level11").map(_.x).getOrElse(Float.MaxValue)
    d.move(50f, 50f)
    d.down(Keys.LeftShift)
    d.scroll(300f)
    d.frames(2)(ui)
    d.up(Keys.LeftShift)
    val x1 = d.painter.textAt("Level11").get.x
    assert(x1 < x0)
  }

  test("the wish to wrap the mouse while a number is dragged") {
    val d = new GuiDriver
    var v = 0f
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) { v = gui.floatField("v", v) }
    d.frame(ui)
    assert(!d.gui.wantsMouseWrap)
    d.press(100f, 23f)
    d.frame(ui)
    d.move(150f, 23f)
    d.frame(ui)
    assert(d.gui.wantsMouseWrap)
    d.releaseHere()
    d.frames(2)(ui)
    assert(!d.gui.wantsMouseWrap)
  }

  // Every size of a drawing goes through the scale: at 1.25 and 1.5, what is
  // drawn is what is drawn at 1, scaled. Round corners are left out, their
  // bands following the pixels.
  test("at fractional scales, every rectangle and text is the one of scale 1, scaled") {
    def record(scale: Float): RecordingPainter = {
      val theme = Theme.GodotDark.copy(baseMetrics = ThemeMetrics(cornerRadius = 0f)).withScale(scale)
      val d = new GuiDriver(new Gui(theme, new Clipboard.InMemory), Vec2(1000f * scale, 900f * scale))
      val s = scale
      var on = true
      var t = "text"
      var f = 0.5f
      var v = Vec2(1f, 2f)
      var drop = 1
      val ui = (gui: Gui) => gui.area(Box(10f * s, 10f * s, 400f * s, 860f * s)) {
        gui.menuBar() { bar => bar.menu("Scene")(_ => ()) }
        gui.horizontal() {
          gui.button("Button")
          gui.toggleButton("Toggle", on)
          gui.toolButton("Tool", selected = true)
          gui.separator()
          gui.label("Label")
        }
        on = gui.checkbox("Check", on)
        gui.separator()
        t = gui.textField("t", t)
        f = gui.floatField("f", f, min = 0f, max = 1f, suffix = "px")
        v = gui.vec2Field("v", v)
        f = gui.slider("s", f, 0f, 1f)
        gui.header("Header")
        gui.category("Category", gui.theme.colors.accent)
        drop = gui.dropdown("d", drop, Vector("a", "b"))
        gui.tabBar("tabs", 0) { b => b.tab("one"); b.tab("two", dirty = true) }
        gui.propertyGrid("g") { g => g.property("Prop")(gui.intField("value", 3)) }
        gui.tree[Int]("tree", height = 100f * s) { tr =>
          (0 until 3).foreach { i => tr.row(i, s"row$i", i, hasChildren = i < 2, defaultOpen = true); tr.button("V") }
        }
        gui.scrollArea("sa", height = 60f * s)((0 until 10).foreach(i => gui.withId(i)(gui.label(s"line$i"))))
      }
      d.frames(3)(ui)
      d.painter
    }
    val base = record(1f)
    Seq(1.25f, 1.5f).foreach { s =>
      val p = record(s)
      assert(p.rects.length == base.rects.length, s"scale $s: ${p.rects.length} rectangles, ${base.rects.length} at 1")
      base.rects.zip(p.rects).foreach { (a, b) =>
        val ok = (a.x * s - b.x).abs < 0.05f && (a.y * s - b.y).abs < 0.05f &&
          (a.width * s - b.width).abs < 0.05f && (a.height * s - b.height).abs < 0.05f
        assert(ok, s"scale $s: $b is not $a scaled")
      }
      assert(p.texts.map(_.text) == base.texts.map(_.text), s"scale $s")
      base.texts.zip(p.texts).foreach { (a, b) =>
        assert((a.x * s - b.x).abs < 0.05f && (a.y * s - b.y).abs < 0.05f, s"scale $s: ${b.text} at (${b.x}, ${b.y}), (${a.x}, ${a.y}) at 1")
      }
    }
  }
}
