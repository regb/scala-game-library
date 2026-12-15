package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

/** Docks: slots of tabbed panels, splitters, and a layout that is data. */
class DockSuite extends AnyFunSuite {
  import DockNode._

  private val Initial: DockNode = Row(0.5f, Slot(Vector("Scene", "Import")), Column(0.5f, Slot(Vector("Inspector")), Slot(Vector("Output"))))

  private final class Harness {
    val d = new GuiDriver
    var boxes = Map.empty[String, Box]
    val ui = (gui: Gui) => {
      boxes = Map.empty
      gui.dockSpace("main", Box(0f, 0f, 406f, 306f), Initial) { dock =>
        Seq("Scene", "Import", "Inspector", "Output").foreach { name =>
          dock.panel(name) {
            boxes += name -> gui.remaining
            gui.label(s"$name panel")
          }
        }
      }
    }
    d.frames(2)(ui)
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
  }

  test("panels show in their slots, under tabs, when their tab is selected") {
    val h = new Harness
    // 406 wide, a splitter of 6: 200 on each side.
    assert(h.boxes("Scene") == Box(0f, 28f, 200f, 278f))
    assert(!h.boxes.contains("Import"))
    assert(h.boxes("Inspector") == Box(206f, 28f, 200f, 122f))
    assert(h.boxes("Output") == Box(206f, 184f, 200f, 122f))
    assert(h.d.painter.hasText("Scene panel"))
    val tab = h.d.painter.textAt("Import").get
    h.d.click(tab.x + 5f, 14f, h.ui)
    assert(h.boxes.contains("Import") && !h.boxes.contains("Scene"))
    assert(h.d.gui.dockLayout("main").contains(Row(0.5f, Slot(Vector("Scene", "Import"), 1), Column(0.5f, Slot(Vector("Inspector")), Slot(Vector("Output"))))))
  }

  test("splitters are dragged, and the layout keeps their ratio") {
    val h = new Harness
    h.d.press(203f, 100f)
    h.step()
    h.d.move(103f, 100f)
    h.step()
    h.d.releaseHere()
    h.step()
    assert(h.boxes("Scene").width == 100f)
    assert(h.boxes("Inspector").x == 106f)
    h.d.gui.dockLayout("main").get match {
      case Row(ratio, _, _) => assert((ratio - 0.25f).abs < 0.001f)
      case other => fail(s"Not a row: $other")
    }
    assert(h.d.gui.wantedCursor == CursorShape.Arrow || h.d.gui.wantedCursor == CursorShape.ResizeHorizontal)
  }

  test("a tab dragged onto another slot moves its panel there") {
    val h = new Harness
    val tab = h.d.painter.textAt("Import").get
    h.d.press(tab.x + 5f, 14f)
    h.step()
    h.d.move(tab.x + 30f, 40f)
    h.step()
    h.d.move(300f, 250f)
    h.step()
    h.d.releaseHere()
    h.step(2)
    assert(h.boxes.contains("Import"))
    assert(h.boxes("Import").x == 206f && h.boxes("Import").y > 150f)
    assert(DockNode.panels(h.d.gui.dockLayout("main").get) == Vector("Scene", "Inspector", "Output", "Import"))
  }

  test("a slot without panels takes no room") {
    val d = new GuiDriver
    var box = Box.Empty
    d.gui.setDockLayout("main", Row(0.3f, Slot(Vector.empty), Slot(Vector("Only"), tabs = false)))
    d.frame { gui =>
      gui.dockSpace("main", Box(0f, 0f, 400f, 300f)) { dock => dock.panel("Only") { box = gui.remaining } }
    }
    assert(box == Box(0f, 0f, 400f, 300f))
  }

  test("the layout of Godot has its docks") {
    assert(DockNode.panels(DockNode.Godot).toSet == Set("Scene", "Import", "FileSystem", "Main", "Output", "Debugger", "Inspector", "Node", "History"))
  }
}
