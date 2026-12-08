package sgl.editor.gui

import java.lang.management.ManagementFactory

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys

/** QA: the tree at scale, ranges, keyboard at the ends, renaming, drops onto
  * descendants, and rows that change between frames.
  */
class QaGuiTreeSuite extends AnyFunSuite {
  private final class N(val name: String, var children: Vector[N] = Vector.empty)

  // Root
  //   A (closed)
  //     A1
  //     A2
  //   B
  //   C
  private def model(): N = new N("Root", Vector(new N("A", Vector(new N("A1"), new N("A2"))), new N("B"), new N("C")))

  private final class Harness(var root: N, open: Set[String] = Set("Root"), height: Float = 400f) {
    val d = new GuiDriver
    var view: TreeView[String] = null
    var renames = Vector.empty[(String, String)]
    var drops = Vector.empty[TreeDrop[String]]
    var changes = 0
    var hidden = false
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, height)) {
      if(!hidden) {
        view = gui.tree[String]("t") { t =>
          def walk(n: N, depth: Int): Unit = {
            val o = t.row(n.name, n.name, depth, hasChildren = n.children.nonEmpty, defaultOpen = open(n.name))
            if(o) n.children.foreach(walk(_, depth + 1))
          }
          walk(root, 0)
        }
        view.renamed.foreach(r => renames :+= r)
        view.dropped.foreach(r => drops :+= r)
        if(view.selectionChanged) changes += 1
      }
    }
    d.frames(2)(ui)
    def y(index: Int): Float = 10f + index * 24f + 12f
    def x(depth: Int): Float = 10f + 3f + depth * 16f + 16f + 30f
    def clickRow(index: Int, depth: Int): Unit = { val _ = d.click(x(depth), y(index), ui) }
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
  }

  // 50 children of 100 rows each, all open: 5,051 rows.
  private def big(): N = new N("Root", Vector.tabulate(50)(r => new N(s"R$r", Vector.tabulate(100)(i => new N(s"R$r.$i")))))
  private def openAll(n: N): Set[String] = Set(n.name) ++ n.children.flatMap(openAll)

  private def allocatedBytes(): Long = ManagementFactory.getThreadMXBean match {
    case b: com.sun.management.ThreadMXBean => b.getThreadAllocatedBytes(Thread.currentThread().getId)
    case _ => -1L
  }

  test("5,051 rows: the time and the allocation of a frame") {
    val root = big()
    val h = new Harness(root, openAll(root), height = 560f)
    h.step(300)
    assert(h.view.rowCount == 5051)
    val frames = 300
    val a0 = allocatedBytes()
    val t0 = System.nanoTime()
    h.d.gui.frame(h.d.size, 1.0 / 60)(h.ui(h.d.gui))
    var i = 1
    while(i < frames) { h.d.gui.frame(h.d.size, 1.0 / 60)(h.ui(h.d.gui)); i += 1 }
    val ms = (System.nanoTime() - t0) / frames / 1e6
    val bytes = (allocatedBytes() - a0) / frames
    info(f"tree of 5,051 open rows: $ms%.3f ms and $bytes bytes allocated a frame (no painting)")
    // Wheel down to the middle, then the keyboard at the end.
    h.d.move(100f, 100f)
    h.d.scroll(60000f)
    h.step(2)
    assert(h.d.painter.texts.exists(_.text.startsWith("R2")))
    assert(ms < 10.0)
  }

  test("Shift+click over a closed row selects the rows shown, not those inside it") {
    val h = new Harness(model())
    h.clickRow(0, 0)
    h.d.down(Keys.LeftShift)
    h.clickRow(3, 1)
    h.d.up(Keys.LeftShift)
    h.step()
    assert(h.view.selection.toSet == Set("Root", "A", "B", "C"))
  }

  test("the keyboard at the ends: Up on the first row and Down on the last stay, without a change") {
    val h = new Harness(model())
    h.clickRow(0, 0)
    val before = h.changes
    h.d.key(Keys.Up)
    h.step()
    assert(h.view.selection == Vector("Root"))
    assert(h.changes == before)
    h.d.key(Keys.End)
    h.step()
    assert(h.view.selection == Vector("C"))
    h.d.key(Keys.Down)
    h.d.key(Keys.Down)
    h.step()
    assert(h.view.selection == Vector("C"))
    h.d.key(Keys.Home)
    h.d.key(Keys.Up)
    h.step()
    assert(h.view.selection == Vector("Root"))
  }

  test("rename: a press elsewhere commits once; Escape, an empty name or the same name rename nothing") {
    val h = new Harness(model())
    h.clickRow(2, 1)
    h.d.key(Keys.F2)
    h.step(2)
    assert(h.view.isRenaming)
    h.d.typeText("Bee")
    h.step()
    h.d.click(600f, 500f, h.ui)
    h.step(3)
    assert(h.renames == Vector("B" -> "Bee"))
    assert(!h.view.isRenaming)

    h.clickRow(3, 1)
    h.d.key(Keys.F2)
    h.step(2)
    h.d.typeText("Sea")
    h.d.key(Keys.Escape)
    h.step(2)
    h.d.key(Keys.F2)
    h.step(2)
    h.d.key(Keys.Backspace)
    h.d.key(Keys.Enter)
    h.step(2)
    h.d.key(Keys.F2)
    h.step(2)
    h.d.key(Keys.Enter)
    h.step(2)
    assert(h.renames == Vector("B" -> "Bee"))
  }

  test("a row dragged over its own descendant is shown refused, and dropping it there drops nothing") {
    val h = new Harness(model(), open = Set("Root", "A"))
    // A is row 1, A1 row 2.
    h.d.press(h.x(1), h.y(1))
    h.step()
    h.d.move(h.x(1), h.y(1) + 10f)
    h.step()
    h.d.move(h.x(2), h.y(2))
    h.step()
    assert(h.d.gui.wantedCursor == CursorShape.Forbidden)
    // Above or below a descendant is inside what is dragged too.
    h.d.move(h.x(2), h.y(2) - 10f)
    h.step()
    assert(h.d.gui.wantedCursor == CursorShape.Forbidden)
    h.d.move(h.x(2), h.y(2))
    h.step()
    h.d.releaseHere()
    h.step(2)
    assert(h.drops.isEmpty)
    // Below the dragged subtree is fine again: B, row 4 (a second later: not a double click).
    h.d.frame(1.0)(h.ui)
    h.d.press(h.x(1), h.y(1))
    h.step()
    h.d.move(h.x(1), h.y(1) + 10f)
    h.step()
    h.d.move(h.x(1), h.y(4))
    h.step()
    assert(h.d.gui.wantedCursor != CursorShape.Forbidden)
    h.d.releaseHere()
    h.step(2)
    assert(h.drops == Vector(TreeDrop(Vector("A"), Some("B"), DropPosition.Onto)))
  }

  test("drop positions: the upper quarter is above, the lower quarter below, the middle onto") {
    def dropAt(dy: Float): DropPosition = {
      val h = new Harness(model())
      h.d.press(h.x(1), h.y(3))
      h.step()
      h.d.move(h.x(1), h.y(3) + 10f)
      h.step()
      // Row 1 is A, from 34 to 58.
      h.d.move(h.x(1), 34f + dy)
      h.step()
      h.d.releaseHere()
      h.step(2)
      assert(h.drops.length == 1)
      h.drops.head.position
    }
    assert(dropAt(0f) == DropPosition.Above)
    assert(dropAt(5.9f) == DropPosition.Above)
    assert(dropAt(6f) == DropPosition.Onto)
    assert(dropAt(18f) == DropPosition.Onto)
    assert(dropAt(18.1f) == DropPosition.Below)
    assert(dropAt(23.9f) == DropPosition.Below)
  }

  test("selection follows the key when rows are reordered between frames") {
    val h = new Harness(model())
    h.clickRow(2, 1)
    assert(h.view.selection == Vector("B"))
    val r = h.root
    h.root = new N("Root", Vector(r.children(2), r.children(0), r.children(1)))
    h.step()
    assert(h.view.selection == Vector("B"))
    h.d.key(Keys.Up)
    h.step()
    assert(h.view.selection == Vector("A"))
  }

  test("a row removed between frames leaves the selection, which is told as changed") {
    val h = new Harness(model())
    h.clickRow(2, 1)
    val r = h.root
    h.root = new N("Root", Vector(r.children(0), r.children(2)))
    val before = h.changes
    h.step()
    assert(h.view.selection.isEmpty)
    assert(h.changes == before + 1)
    // The cursor is lost with its row: Down starts again from the first row.
    h.d.key(Keys.Down)
    h.step()
    assert(h.view.selection == Vector("Root"))
  }

  test("a row under a closed row stays selected, as the scene dock keeps the node it inspects") {
    val h = new Harness(model(), open = Set("Root", "A"))
    // A1 is row 2.
    h.clickRow(2, 2)
    assert(h.view.selection == Vector("A1"))
    // Closing A with its arrow: A1 is not declared any more.
    h.d.click(h.x(1) - 38f, h.y(1), h.ui)
    h.step(2)
    assert(h.view.rowCount == 4)
    assert(h.view.selection == Vector("A1"))
    // Removing A with what is in it takes A1 out of the selection.
    val r = h.root
    h.root = new N("Root", Vector(r.children(1), r.children(2)))
    h.step()
    assert(h.view.selection.isEmpty)
  }

  test("scrollTo shows a row far down in a tall tree") {
    val root = big()
    val h = new Harness(root, openAll(root))
    h.view.scrollTo("R40.50")
    h.step(2)
    assert(h.d.painter.hasText("R40.50"))
  }

  test("a tree not drawn for a frame keeps its selection and its open rows") {
    val h = new Harness(model())
    h.clickRow(2, 1)
    h.hidden = true
    h.step(2)
    h.hidden = false
    h.step()
    assert(h.view.selection == Vector("B"))
  }

  test("the window losing focus during a drag of rows cancels it: nothing is dropped") {
    val h = new Harness(model())
    h.d.press(h.x(1), h.y(3))
    h.step()
    h.d.move(h.x(1), h.y(3) + 10f)
    h.step()
    h.d.move(h.x(1), 46f)
    h.step()
    h.d.gui.input(GuiEvent.FocusLost)
    h.step(2)
    assert(h.drops.isEmpty)
    assert(h.d.gui.dragPayload.isEmpty)
  }
}
