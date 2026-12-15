package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}

/** QA: popups and menus at the edges, nested, replaced, and what a modal
  * dialog blocks.
  */
class QaGuiPopupSuite extends AnyFunSuite {

  test("a press that closes a menu, released over a button, does not click it") {
    val d = new GuiDriver
    var below = 0
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.menuBar() { bar => bar.menu("File") { m => m.item("Quit") } }
      if(gui.button("Below")) below += 1
    }
    d.frames(2)(ui)
    d.click(20f, 14f, ui)
    d.frame(ui)
    assert(d.gui.popupStack.nonEmpty)
    d.press(700f, 41f)
    d.frame(ui)
    d.releaseHere()
    d.frames(2)(ui)
    assert(d.gui.popupStack.isEmpty)
    assert(below == 0)
  }

  test("nested submenus open on hover, and an item deep inside closes every menu") {
    val d = new GuiDriver
    var picked = ""
    val boxes = scala.collection.mutable.Map.empty[String, Box]
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.menuBar() { bar =>
        bar.menu("File") { m =>
          m.item("New")
          boxes("New") = gui.lastItem.box
          m.submenu("Recent") { r =>
            r.item("one")
            boxes("one") = gui.lastItem.box
            r.submenu("More") { mm =>
              if(mm.item("deep")) picked = "deep"
              boxes("deep") = gui.lastItem.box
            }
          }
        }
      }
    }
    d.frames(2)(ui)
    d.click(20f, 14f, ui)
    d.frame(ui)
    // Items are 24 high, one under the other.
    d.move(boxes("New").centerX, boxes("New").centerY + 24f)
    d.frames(3)(ui)
    assert(boxes.contains("one"))
    d.move(boxes("one").centerX, boxes("one").centerY + 24f)
    d.frames(3)(ui)
    assert(boxes.contains("deep"))
    d.move(boxes("deep").centerX, boxes("deep").centerY)
    d.frames(2)(ui)
    d.click(boxes("deep"), ui)
    assert(picked == "deep")
    d.frame(ui)
    assert(d.gui.popupStack.isEmpty)
  }

  test("opening a second popup from the base closes the first one") {
    val d = new GuiDriver
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.popup("a")(gui.label("in a"))
      gui.popup("b")(gui.label("in b"))
    }
    d.frame(ui)
    d.gui.openPopup("a")
    d.frames(2)(ui)
    assert(d.painter.hasText("in a"))
    d.gui.openPopup("b")
    d.frames(2)(ui)
    assert(d.painter.hasText("in b") && !d.painter.hasText("in a"))
    assert(d.gui.popupStack.length == 1)
  }

  test("the shortcuts of the editor do not run while a modal dialog is open") {
    val d = new GuiDriver
    val save = d.gui.shortcuts.register("save", "Save", KeyChord.parse("Ctrl+S"))
    val delete = d.gui.shortcuts.register("delete", "Delete", KeyChord.parse("Delete"))
    var saved = 0
    var deleted = 0
    val ui = (gui: Gui) => {
      if(gui.shortcuts.pressed(save)) saved += 1
      if(gui.shortcuts.pressed(delete)) deleted += 1
      gui.area(Box(0f, 0f, 800f, 600f)) {
        val _ = gui.messageDialog("confirm", "Delete?", "Delete the node?", "Delete", "Cancel")
      }
    }
    d.frame(ui)
    d.gui.openModal("confirm")
    d.frames(3)(ui)
    d.ctrl(Keys.S)
    d.key(Keys.Delete)
    d.frames(2)(ui)
    assert(d.gui.popupStack.nonEmpty)
    assert(saved == 0 && deleted == 0, s"saved $saved, deleted $deleted under a modal dialog")
  }

  test("a context menu opened at the bottom right corner stays on the screen") {
    val d = new GuiDriver
    val boxes = scala.collection.mutable.ArrayBuffer.empty[Box]
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.label("all")
      boxes.clear()
      gui.contextMenu("ctx", Box(0f, 0f, 800f, 600f)) { m =>
        Seq("Cut", "Copy", "Paste", "Delete Node With A Long Name").foreach { s => m.item(s); boxes += gui.lastItem.box }
      }
    }
    d.frame(ui)
    d.click(798f, 598f, ui, MouseButtons.Right)
    d.frames(2)(ui)
    assert(boxes.length == 4)
    boxes.foreach(b => assert(b.x >= 0f && b.y >= 0f && b.right <= 800f && b.bottom <= 600f, s"$b"))
  }

  test("a submenu that would leave the screen on the right opens on the left") {
    val d = new GuiDriver
    var sub = Box.Empty
    var parent = Box.Empty
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.label("all")
      gui.contextMenu("ctx", Box(0f, 0f, 800f, 600f)) { m =>
        m.item("first")
        parent = gui.lastItem.box
        m.submenu("More") { s => s.item("A rather long item in the submenu"); sub = gui.lastItem.box }
      }
    }
    d.frame(ui)
    d.click(790f, 100f, ui, MouseButtons.Right)
    d.frames(2)(ui)
    // Over the submenu item.
    d.move(parent.centerX, parent.bottom + 12f)
    d.frames(4)(ui)
    assert(sub != Box.Empty)
    assert(sub.right <= 800f && sub.x >= 0f, s"$sub")
    // Beside its menu, not over it.
    assert(sub.right <= parent.x + 1f, s"submenu $sub over its menu $parent")
  }

  test("a dropdown taller than the screen can reach its last option") {
    val d = new GuiDriver
    val options = Vector.tabulate(60)(i => s"opt$i")
    var selected = 0
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      selected = gui.dropdown("d", selected, options)
    }
    d.frame(ui)
    d.click(50f, 13f, ui)
    d.frames(2)(ui)
    // The wheel over the list, as Godot's PopupMenu scrolls.
    d.move(50f, 300f)
    d.scroll(5000f)
    d.frames(2)(ui)
    val last = d.painter.textAt("opt59")
    assert(last.exists(p => p.y >= 0f && p.y + 14f <= 600f), s"opt59 painted at $last")
  }

  test("Escape in a field of a popup cancels the field, not the popup") {
    val d = new GuiDriver
    var text = "x"
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.label("anchor")
      gui.popup("p", minWidth = 200f) { text = gui.textField("f", text) }
    }
    d.frame(ui)
    d.gui.openPopup("p")
    d.frames(2)(ui)
    val field = d.gui.popupStack.head.box
    d.click(field.x + 50f, field.y + 15f, ui)
    assert(d.gui.isEditingText)
    d.key(Keys.Escape)
    d.frames(2)(ui)
    assert(d.gui.popupStack.nonEmpty)
    assert(!d.gui.isEditingText)
  }
}
