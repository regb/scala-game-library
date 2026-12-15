package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

/** QA: docks at the limits: splitters, tiny windows, emptied slots, and
  * layouts restored from what was saved.
  */
class QaGuiDockSuite extends AnyFunSuite {
  import DockNode._

  private val Names = Seq("Scene", "Import", "FileSystem", "Main", "Output", "Debugger", "Inspector", "Node", "History")

  private final class Harness(size: sgl.geometry.Vec2 = sgl.geometry.Vec2(800f, 600f)) {
    val d = new GuiDriver(size = size)
    var boxes = Map.empty[String, Box]
    val ui = (gui: Gui) => {
      boxes = Map.empty
      gui.dockSpace("main", Box(0f, 0f, size.x, size.y), DockNode.Godot) { dock =>
        Names.foreach(n => dock.panel(n) { boxes += n -> gui.remaining; gui.label(s"$n panel") })
      }
    }
    d.frames(2)(ui)
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    def drag(fx: Float, fy: Float, tx: Float, ty: Float): Unit = {
      d.press(fx, fy); step()
      d.move(fx + 12f, fy); step()
      d.move(tx, ty); step()
      d.releaseHere(); step(2)
    }
  }

  test("a splitter dragged past the window keeps both sides at least two rows wide") {
    val h = new Harness
    // The first splitter: (800 - 6) * 0.2 = 158.8.
    h.drag(161f, 300f, -500f, 300f)
    assert(h.boxes("Scene").width >= 52f, h.boxes("Scene").toString)
    h.drag(h.boxes("Scene").right + 3f, 300f, 5000f, 300f)
    val right = h.boxes("Inspector")
    assert(right.right <= 800f + 0.01f)
    assert(h.boxes("Main").width >= 0f && right.width >= 0f)
  }

  test("tiny windows: nothing throws, and no panel has a negative size or leaves the window") {
    Seq((0f, 0f), (1f, 1f), (30f, 20f), (100f, 40f)).foreach { (w, hgt) =>
      val h = new Harness(sgl.geometry.Vec2(w, hgt))
      h.step(2)
      h.boxes.foreach { (name, b) =>
        assert(b.width >= 0f && b.height >= 0f, s"$name $b in $w x $hgt")
        // A panel squeezed to nothing may sit past the edge; one that shows may not.
        if(!b.isEmpty) assert(b.x >= 0f && b.y >= 0f && b.right <= w + 0.01f && b.bottom <= hgt + 0.01f, s"$name $b in $w x $hgt")
      }
    }
  }

  test("documents: a slot emptied by moving its last panel out gives its room away and takes no panel again") {
    val h = new Harness
    val fs = h.d.painter.textAt("FileSystem").get
    val scene = h.d.painter.textAt("Scene").get
    h.drag(fs.x + 5f, fs.y + 5f, scene.x + 60f, scene.y + 60f)
    val layout = h.d.gui.dockLayout("main").get
    assert(!DockNode.panels(layout).isEmpty)
    assert(DockNode.panels(layout).count(_ == "FileSystem") == 1)
    // The Scene slot takes the whole height of the column now.
    h.step()
    val sceneBox = h.boxes.get("Scene").orElse(h.boxes.get("FileSystem")).get
    assert(sceneBox.bottom > 590f)
    // Where FileSystem was, nothing takes a dropped tab any more.
    val tab = h.d.painter.textAt("Import").get
    h.drag(tab.x + 5f, tab.y + 5f, 60f, 500f)
    assert(DockNode.panels(h.d.gui.dockLayout("main").get) == DockNode.panels(layout))
  }

  test("a layout read and restored gives the same boxes, also in a new Gui") {
    val h = new Harness
    h.drag(161f, 300f, 250f, 300f)
    val saved = h.d.gui.dockLayout("main").get
    val before = h.boxes
    val h2 = new Harness
    h2.d.gui.setDockLayout("main", saved)
    h2.step(2)
    assert(h2.boxes == before)
    assert(h2.d.gui.dockLayout("main").contains(saved))
  }

  test("a panel missing from a restored layout can still be shown") {
    val h = new Harness
    // Saved by an older version, without History.
    val old = Row(0.2f, Slot(Vector("Scene", "FileSystem")),
      Row(0.75f, Slot(Vector("Main"), tabs = false), Slot(Vector("Inspector", "Node"))))
    h.d.gui.setDockLayout("main", old)
    h.step(2)
    var shown = false
    h.d.frame { gui =>
      gui.dockSpace("main", Box(0f, 0f, 800f, 600f), DockNode.Godot) { dock =>
        dock.show("History")
      }
    }
    h.d.frame { gui =>
      gui.dockSpace("main", Box(0f, 0f, 800f, 600f), DockNode.Godot) { dock =>
        shown = dock.panel("History")(gui.label("History panel"))
      }
    }
    assert(shown, "History is in no slot: it can never be shown again")
  }

  test("documents: an unknown panel in a restored layout shows an empty tab") {
    val h = new Harness
    h.d.gui.setDockLayout("main", Row(0.5f, Slot(Vector("Ghost", "Scene")), Slot(Vector("Inspector"))))
    h.step(2)
    assert(h.d.painter.hasText("Ghost"))
    assert(!h.boxes.contains("Scene"))
  }

  test("ratios out of 0..1 in a restored layout are clamped, keeping every panel and splitter in the window") {
    Seq(1.5f, -0.5f, Float.NaN).foreach { r =>
      val h = new Harness
      h.d.gui.setDockLayout("main", Row(r, Slot(Vector("Scene")), Slot(Vector("Inspector"))))
      h.step(2)
      val s = h.boxes("Scene")
      val i = h.boxes("Inspector")
      assert(s.right <= 800.01f && i.right <= 800.01f && s.x >= 0f && i.x >= 0f, s"ratio $r: Scene $s, Inspector $i")
      assert(s.width >= 52f && i.width >= 52f, s"ratio $r: Scene $s, Inspector $i")
    }
  }
}
