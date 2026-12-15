package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}

/** The tree: rows, opening, selection, keyboard, renaming, drag and drop. */
class TreeSuite extends AnyFunSuite {
  private final class Node(val name: String, var children: Vector[Node] = Vector.empty)

  // Root
  //   A
  //     A1
  //     A2
  //   B
  //   C
  private def model(): Node = new Node("Root", Vector(
    new Node("A", Vector(new Node("A1"), new Node("A2"))),
    new Node("B"),
    new Node("C")))

  private final class Harness(root: Node, multiSelect: Boolean = true, rename: Boolean = true) {
    val d = new GuiDriver
    var view: TreeView[String] = null
    var events = Vector.empty[Any]
    var buttonClicks = Vector.empty[String]
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      view = gui.tree[String]("scene", multiSelect = multiSelect, renameOnDoubleClick = rename) { t =>
        def walk(n: Node, depth: Int): Unit = {
          val open = t.row(n.name, n.name, depth, hasChildren = n.children.nonEmpty, defaultOpen = depth == 0)
          if(t.button("V")) buttonClicks :+= n.name
          if(open) n.children.foreach(walk(_, depth + 1))
        }
        walk(root, 0)
      }
      view.activated.foreach(k => events :+= ("activated", k))
      view.renamed.foreach(r => events :+= ("renamed", r))
      view.dropped.foreach(r => events :+= r)
      view.contextRequested.foreach(k => events :+= ("context", k))
      view.toggled.foreach(k => events :+= ("toggled", k))
    }
    d.frames(2)(ui)

    /** The middle of the label of the row at `index`, from the top. */
    def rowPoint(index: Int, depth: Int): (Float, Float) = (10f + 3f + depth * 16f + 16f + 30f, 10f + index * 24f + 12f)
    def clickRow(index: Int, depth: Int): Unit = { val (x, y) = rowPoint(index, depth); d.click(x, y, ui) }
    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    def shown: Vector[String] = d.painter.texts.map(_.text).filter(t => t != "V").toVector
  }

  test("roots open by default show their children; the arrow opens and closes a row") {
    val h = new Harness(model())
    assert(h.shown == Vector("Root", "A", "B", "C"))
    // The arrow of A, at depth 1.
    h.d.click(10f + 3f + 16f + 8f, 10f + 24f + 12f, h.ui)
    assert(h.shown == Vector("Root", "A", "A1", "A2", "B", "C"))
    assert(h.events.contains(("toggled", "A")))
    assert(h.view.isOpen("A"))
    h.d.click(10f + 3f + 8f, 10f + 12f, h.ui)
    assert(h.shown == Vector("Root"))
  }

  test("a click selects a row, Ctrl+click adds one, Shift+click selects a range") {
    val h = new Harness(model())
    h.clickRow(1, 1)
    assert(h.view.selection == Vector("A"))
    assert(h.view.selectionChanged || h.view.selection.nonEmpty)
    h.d.down(Keys.LeftControl)
    h.clickRow(3, 1)
    h.d.up(Keys.LeftControl)
    h.step()
    assert(h.view.selection.toSet == Set("A", "C"))
    h.clickRow(2, 1)
    assert(h.view.selection == Vector("B"))
    h.d.down(Keys.LeftShift)
    h.clickRow(0, 0)
    h.d.up(Keys.LeftShift)
    h.step()
    assert(h.view.selection.toSet == Set("Root", "A", "B"))
  }

  test("without multiple selection, Ctrl+click selects one row") {
    val h = new Harness(model(), multiSelect = false)
    h.clickRow(1, 1)
    h.d.down(Keys.LeftControl)
    h.clickRow(2, 1)
    h.d.up(Keys.LeftControl)
    h.step()
    assert(h.view.selection == Vector("B"))
  }

  test("arrows move the selection; Right opens or goes to the first child, Left closes or goes to the parent") {
    val h = new Harness(model())
    h.clickRow(0, 0)
    h.d.key(Keys.Down)
    h.step(2)
    assert(h.view.selection == Vector("A"))
    h.d.key(Keys.Right)
    h.step(2)
    assert(h.view.isOpen("A"))
    h.d.key(Keys.Right)
    h.step(2)
    assert(h.view.selection == Vector("A1"))
    h.d.key(Keys.Down)
    h.d.key(Keys.Down)
    h.step(2)
    assert(h.view.selection == Vector("B"))
    h.d.key(Keys.Up)
    h.step(2)
    assert(h.view.selection == Vector("A2"))
    h.d.key(Keys.Left)
    h.step(2)
    assert(h.view.selection == Vector("A"))
    h.d.key(Keys.Left)
    h.step(2)
    assert(!h.view.isOpen("A"))
    h.d.shift(Keys.Down)
    h.step(2)
    assert(h.view.selection.toSet == Set("A", "B"))
    h.d.key(Keys.End)
    h.d.key(Keys.Enter)
    h.step(2)
    assert(h.view.selection == Vector("C"))
    assert(h.events.contains(("activated", "C")))
  }

  test("F2 renames the selected row in place; Enter commits, Escape cancels") {
    val h = new Harness(model())
    h.clickRow(2, 1)
    h.d.key(Keys.F2)
    h.step(2)
    assert(h.view.isRenaming)
    assert(h.d.gui.isEditingText)
    h.d.typeText("Player")
    h.d.key(Keys.Enter)
    h.step(2)
    assert(h.events.contains(("renamed", ("B", "Player"))))
    assert(!h.view.isRenaming)

    // The tree has the keyboard again.
    h.d.key(Keys.F2)
    h.step(2)
    assert(h.view.isRenaming)
    h.d.typeText("Nope")
    h.d.key(Keys.Escape)
    h.step(2)
    assert(!h.view.isRenaming)
    assert(!h.events.exists { case ("renamed", ("B", "Nope")) => true; case _ => false })
  }

  test("a double click activates a row and renames it, where the tree allows") {
    val h = new Harness(model())
    h.clickRow(3, 1)
    h.clickRow(3, 1)
    assert(h.events.contains(("activated", "C")))
    h.step()
    assert(h.view.isRenaming)
    // A click elsewhere keeps what was typed.
    h.d.typeText("Coin")
    h.step()
    h.clickRow(1, 1)
    h.step()
    assert(h.events.contains(("renamed", ("C", "Coin"))))

    val files = new Harness(model(), rename = false)
    files.clickRow(3, 1)
    files.clickRow(3, 1)
    files.step()
    assert(files.events.contains(("activated", "C")))
    assert(!files.view.isRenaming)
  }

  test("rows are dragged onto, above and below other rows") {
    def dragTo(fromIndex: Int, toY: Float): Vector[Any] = {
      val h = new Harness(model())
      val (x, y) = h.rowPoint(fromIndex, 1)
      h.d.press(x, y)
      h.step()
      h.d.move(x, y + 10f)
      h.step()
      assert(h.d.gui.dragPayload.nonEmpty)
      h.d.move(x, toY)
      h.step()
      h.d.releaseHere()
      h.step(2)
      h.events
    }
    // C (row 3) onto the middle of A (row 1, from 34 to 58).
    assert(dragTo(3, 46f).contains(TreeDrop(Vector("C"), Some("A"), DropPosition.Onto)))
    assert(dragTo(3, 36f).contains(TreeDrop(Vector("C"), Some("A"), DropPosition.Above)))
    assert(dragTo(3, 56f).contains(TreeDrop(Vector("C"), Some("A"), DropPosition.Below)))
    // Under the last row: no target.
    assert(dragTo(1, 300f).contains(TreeDrop(Vector("A"), None, DropPosition.Onto)))
    // Onto itself: nothing.
    assert(!dragTo(2, 70f).exists(_.isInstanceOf[TreeDrop[?]]))
  }

  test("a drag of a selected row drags all the selection, in the order shown") {
    val h = new Harness(model())
    h.clickRow(3, 1)
    h.d.down(Keys.LeftControl)
    h.clickRow(2, 1)
    h.d.up(Keys.LeftControl)
    h.step()
    val (x, y) = h.rowPoint(3, 1)
    h.d.press(x, y)
    h.step()
    h.d.move(x, 22f)
    h.step()
    h.d.move(x, 20f)
    h.step()
    h.d.releaseHere()
    h.step(2)
    assert(h.events.contains(TreeDrop(Vector("B", "C"), Some("Root"), DropPosition.Onto)))
  }

  test("a button of a row is clicked without selecting the row") {
    val h = new Harness(model())
    // The first button is at the right end of the row.
    h.d.click(310f - 3f - 12f, 10f + 24f * 2 + 12f, h.ui)
    assert(h.buttonClicks == Vector("B"))
    assert(h.view.selection.isEmpty)
  }

  test("a right click selects the row and asks for a context menu") {
    val h = new Harness(model())
    val (x, y) = h.rowPoint(2, 1)
    h.d.click(x, y, h.ui, MouseButtons.Right)
    assert(h.events.contains(("context", "B")))
    assert(h.view.selection == Vector("B"))
  }

  test("thousands of rows: only those in sight are drawn, and the wheel scrolls") {
    val d = new GuiDriver
    var view: TreeView[Int] = null
    var declared = 0
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 300f, 400f)) {
      declared = 0
      view = gui.tree[Int]("big") { t =>
        var i = 0
        while(i < 5000) {
          declared += 1
          val open = t.row(i, s"Node $i", if(i % 10 == 0) 0 else 1, hasChildren = i % 10 == 0, defaultOpen = true)
          if(i % 10 == 0 && !open) i += 9
          i += 1
        }
      }
    }
    d.frames(2)(ui)
    assert(declared == 5000)
    val drawn = d.painter.texts.count(_.text.startsWith("Node"))
    assert(drawn >= 16 && drawn <= 18)
    assert(view.rowCount == 5000)
    d.move(100f, 100f)
    d.scroll(24f * 100f)
    d.frames(2)(ui)
    assert(d.painter.hasText("Node 100"))
    assert(!d.painter.hasText("Node 0"))
    view.scrollTo(4999)
    d.frames(2)(ui)
    assert(d.painter.hasText("Node 4999"))
    // Closing rows makes fewer of them.
    view.setOpen(4990, false)
    d.frames(2)(ui)
    assert(view.rowCount == 4991)
  }

  test("something dragged from another tree is dropped on the rows") {
    val d = new GuiDriver
    var drops = Vector.empty[TreePayloadDrop[String]]
    val ui = (gui: Gui) => gui.area(Box(10f, 10f, 600f, 400f)) {
      gui.row(Size.Flex(), Size.Flex()) {
        gui.tree[String]("files", height = 300f) { t => t.row("icon.png", "icon.png", 0); t.row("level.scene", "level.scene", 0) }
        val scene = gui.tree[String]("scene", height = 300f) { t => t.row("Root", "Root", 0); t.row("Player", "Player", 0) }
        drops ++= scene.payloadDropped
      }
    }
    d.frames(2)(ui)
    d.press(60f, 22f)
    d.frame(ui)
    d.move(60f, 40f)
    d.frame(ui)
    // Onto Player, in the right half.
    d.move(400f, 46f)
    d.frame(ui)
    d.releaseHere()
    d.frames(2)(ui)
    assert(drops.length == 1)
    assert(drops.head.target.contains("Player"))
    assert(drops.head.position == DropPosition.Onto)
    assert(drops.head.payload match { case TreeRows(_, keys) => keys == Vector("icon.png"); case _ => false })
  }
}
