package sgl.editor.gui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}

/** Menus, popups, dialogs, and how they take the mouse first. */
class PopupSuite extends AnyFunSuite {

  private final class MenuHarness {
    val d = new GuiDriver
    val save = d.gui.shortcuts.register("save", "Save Scene", KeyChord.parse("Ctrl+S"))
    var picked = Vector.empty[String]
    var grid = false
    var belowClicks = 0
    var titles = Map.empty[String, Box]
    val ui = (gui: Gui) => {
      gui.area(Box(0f, 0f, 800f, 600f)) {
        gui.menuBar() { bar =>
          bar.menu("Scene") { m =>
            if(m.item(save)) picked :+= "save"
            if(m.item("Close", "Ctrl+W")) picked :+= "close"
            m.separator()
            m.submenu("Recent") { r =>
              if(r.item("level1.scene")) picked :+= "level1"
              if(r.item("level2.scene")) picked :+= "level2"
            }
            if(m.item("Disabled", enabled = false)) picked :+= "disabled"
          }
          titles += "Scene" -> gui.lastItem.box
          bar.menu("View") { m =>
            grid = m.check("Grid", grid)
          }
          titles += "View" -> gui.lastItem.box
        }
        if(gui.button("Below")) belowClicks += 1
      }
    }
    d.frames(2)(ui)

    def step(n: Int = 1): Unit = { val _ = d.frames(n)(ui) }
    def openScene(): Unit = { d.click(titles("Scene"), ui); step() }
    // Items of the menu: 24 pixels high from 3 under the bar.
    def itemY(i: Int): Float = 28f + 3f + i * 24f + 12f
  }

  test("a menu opens on its title, an item is clicked, the menu closes") {
    val h = new MenuHarness
    h.openScene()
    assert(h.d.painter.hasText("Save Scene"))
    assert(h.d.painter.hasText("Ctrl+S"))
    assert(h.d.painter.hasText("Ctrl+W"))
    h.d.click(60f, h.itemY(1), h.ui)
    assert(h.picked == Vector("close"))
    h.step()
    assert(!h.d.painter.hasText("Save Scene"))
  }

  test("the item of a command triggers the command") {
    val h = new MenuHarness
    h.openScene()
    h.d.click(60f, h.itemY(0), h.ui)
    assert(h.picked == Vector("save"))
    assert(h.d.gui.shortcuts.pressed(h.save))
  }

  test("a disabled item cannot be clicked; a check item toggles") {
    val h = new MenuHarness
    h.openScene()
    // Close, separator (9 pixels), Recent, Disabled.
    h.d.click(60f, 28f + 3f + 24f * 3 + 9f + 12f, h.ui)
    assert(h.picked.isEmpty)
    h.d.key(Keys.Escape)
    h.step(2)
    h.d.click(h.titles("View"), h.ui)
    h.step()
    h.d.click(h.titles("View").x + 30f, h.itemY(0), h.ui)
    assert(h.grid)
  }

  test("going over another title while a menu is open opens that one") {
    val h = new MenuHarness
    h.openScene()
    h.d.move(h.titles("View").centerX, h.titles("View").centerY)
    h.step(3)
    assert(h.d.painter.hasText("Grid"))
    assert(!h.d.painter.hasText("Save Scene"))
  }

  test("a submenu opens when the mouse is over its item, and its items are clicked") {
    val h = new MenuHarness
    h.openScene()
    val recentY = 28f + 3f + 24f * 2 + 9f + 12f
    h.d.move(60f, recentY)
    h.step(3)
    assert(h.d.painter.hasText("level2.scene"))
    val level2 = h.d.painter.textAt("level2.scene").get
    h.d.move(level2.x + 10f, recentY)
    h.step()
    h.d.click(level2.x + 10f, level2.y + 6f, h.ui)
    assert(h.picked == Vector("level2"))
    h.step()
    assert(h.d.gui.popupStack.isEmpty)
  }

  test("a press outside of an open menu closes it and does nothing else") {
    val h = new MenuHarness
    h.openScene()
    // The button under the bar, out of the menu, which is 200 wide at least.
    h.d.click(700f, 28f + 13f, h.ui)
    assert(h.belowClicks == 0)
    assert(h.d.gui.popupStack.isEmpty)
    h.d.click(700f, 28f + 13f, h.ui)
    assert(h.belowClicks == 1)
  }

  test("a popup over a button takes the press") {
    val h = new MenuHarness
    h.openScene()
    // The button is under the menu there.
    h.d.click(40f, 28f + 13f, h.ui)
    assert(h.belowClicks == 0)
  }

  test("Escape closes the popup on top") {
    val h = new MenuHarness
    h.openScene()
    h.d.key(Keys.Escape)
    h.step(2)
    assert(h.d.gui.popupStack.isEmpty)
  }

  test("a right click opens a context menu where the mouse is") {
    val d = new GuiDriver
    var picked = ""
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.label("Right click me")
      gui.contextMenu("ctx") { m =>
        if(m.item("Copy")) picked = "copy"
        if(m.item("Paste")) picked = "paste"
      }
    }
    d.frame(ui)
    d.click(20f, 13f, ui, MouseButtons.Right)
    d.frame(ui)
    val copy = d.painter.textAt("Copy").get
    assert(copy.x > 20f && copy.y > 13f)
    d.click(copy.x + 5f, copy.y + 24f + 5f, ui)
    assert(picked == "paste")
  }

  test("a modal dialog blocks what is under it, and returns the button clicked") {
    val d = new GuiDriver
    var below = 0
    var answer = -2
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      if(gui.button("Under")) below += 1
      val r = gui.messageDialog("confirm", "Unsaved changes", "Save before closing?", "Save", "Discard", "Cancel")
      if(r >= 0) answer = r
    }
    d.frame(ui)
    d.gui.openModal("confirm")
    d.frames(3)(ui)
    assert(d.painter.hasText("Unsaved changes"))
    d.click(400f, 13f, ui)
    assert(below == 0)
    assert(d.gui.popupStack.nonEmpty)
    val discard = d.painter.textAt("Discard").get
    d.click(discard.x + 5f, discard.y + 5f, ui)
    assert(answer == 1)
    assert(d.gui.popupStack.isEmpty)
    d.click(400f, 13f, ui)
    assert(below == 1)
    // Enter is the first button, Escape the last.
    d.gui.openModal("confirm")
    d.frames(3)(ui)
    d.key(Keys.Escape)
    d.frames(2)(ui)
    assert(answer == 2)
  }

  test("a modal dialog takes the keyboard from what had it under it") {
    val d = new GuiDriver
    var text = "field"
    var answer = -1
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      text = gui.textField("name", text)
      val r = gui.messageDialog("about", "About", "A toolkit.", "OK", "Cancel")
      if(r >= 0) answer = r
    }
    d.frame(ui)
    d.click(400f, 13f, ui)
    assert(d.gui.isEditingText)
    d.gui.openModal("about")
    d.frames(3)(ui)
    assert(!d.gui.isEditingText)
    d.typeText("typed")
    d.key(Keys.Tab)
    d.key(Keys.Escape)
    d.frames(2)(ui)
    assert(text == "field")
    assert(answer == 1)
  }

  test("a prompt asks for a text") {
    val d = new GuiDriver
    var result: PromptResult = PromptResult.Closed
    val ui = (gui: Gui) => gui.area(Box(0f, 0f, 800f, 600f)) {
      gui.promptDialog("rename", "Rename Node", "New name:") match {
        case PromptResult.Waiting | PromptResult.Closed => ()
        case other => result = other
      }
    }
    d.frame(ui)
    d.gui.openPrompt("rename", "Player")
    d.frames(3)(ui)
    assert(d.gui.isEditingText)
    d.typeText("Enemy")
    d.key(Keys.Enter)
    d.frames(2)(ui)
    assert(result == PromptResult.Accepted("Enemy"))
    assert(d.gui.popupStack.isEmpty)

    d.gui.openPrompt("rename", "Player")
    d.frames(3)(ui)
    d.key(Keys.Escape)
    d.frames(2)(ui)
    assert(result == PromptResult.Cancelled)
  }
}
