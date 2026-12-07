package sgl.editor.gui

import scala.collection.mutable

import sgl.Input.Keys

/** What a [[Gui.promptDialog]] gives back in a frame. */
sealed trait PromptResult
object PromptResult {
  /** It is not open. */
  case object Closed extends PromptResult
  /** It is open, waiting for the user. */
  case object Waiting extends PromptResult
  /** OK or Enter: the text typed. It is closed. */
  final case class Accepted(text: String) extends PromptResult
  /** Cancel or Escape. It is closed. */
  case object Cancelled extends PromptResult
}

/** The items of a menu: given to the body of [[MenuBar.menu]],
  * [[Gui.popupMenu]], [[Gui.contextMenu]] and [[Menu.submenu]].
  */
final class Menu private[gui] (gui: Gui) {
  /** An item. Returns whether it was clicked, which closes the menu.
    *
    * @param shortcut the text of its key chord, shown right of it.
    * @param checked `Some(true)` for a check mark, `Some(false)` for the room
    *   of one.
    */
  def item(label: String, shortcut: String = "", enabled: Boolean = true, checked: Option[Boolean] = None): Boolean =
    gui.menuItem(label, shortcut, enabled, checked)

  /** The item of a command, with its chord. A click triggers the command, as
    * its chord would, and returns true.
    */
  def item(command: Command): Boolean = item(command, enabled = true, checked = None)

  def item(command: Command, enabled: Boolean, checked: Option[Boolean]): Boolean = {
    val clicked = gui.withId(command.name)(gui.menuItem(command.label, command.shortcutLabel, enabled, checked))
    if(clicked) gui.shortcuts.trigger(command)
    clicked
  }

  /** An item with a check mark. Returns the new state. */
  def check(label: String, checked: Boolean, enabled: Boolean = true): Boolean =
    if(gui.menuItem(label, "", enabled, Some(checked))) !checked else checked

  def separator(): Unit = gui.menuSeparator()

  /** An item that opens a menu next to it when the mouse is over it. */
  def submenu(label: String, enabled: Boolean = true)(body: Menu => Unit): Unit = gui.submenu(label, enabled)(body)
}

/** The menus of a [[Gui.menuBar]]. */
final class MenuBar private[gui] (gui: Gui) {
  private[gui] var barId = 0L

  /** A menu title. Its menu opens on a press, or when the mouse comes over
    * it while another menu of the bar is open.
    */
  def menu(title: String, enabled: Boolean = true)(body: Menu => Unit): Unit = gui.barMenu(this, title, enabled)(body)
}

/** Popups, menus, dropdowns and modal dialogs.
  *
  * A popup is opened by name ([[openPopup]]) or by its widget, and drawn by
  * a call that declares it every frame, wherever is convenient: it shows over
  * everything, and takes the mouse before what is under it. A popup that is
  * not declared in a frame closes. A press outside of every popup closes them
  * and does nothing else; Escape closes the top one.
  */
trait Popups { this: Gui =>
  import GuiCore._

  private[gui] val menu = new Menu(this)
  private val bar = new MenuBar(this)
  private val prompts = mutable.HashMap.empty[Long, PromptState]

  private final class PromptState(var text: String)

  private def m = theme.metrics
  private def c = theme.colors

  /** Opens the popup of that name, over the one the code is in, if any. It
    * shows from the next frame, under the last widget, where [[popup]]
    * declares it.
    */
  def openPopup(label: String): Unit = { val _ = openPopupId(idOf(label), modal = false) }

  def isPopupOpen(label: String): Boolean = popupIndex(idOf(label)) >= 0

  /** Closes the popup that the code runs in, and those over it. */
  def closePopup(): Unit = if(popupDepth > 0) closePopupsFrom(popupDepth - 1)

  def closeAllPopups(): Unit = closePopupsFrom(0)

  /** Declares a popup opened by [[openPopup]], under the widget it was opened
    * from. `body` lays out its content in a column. Returns whether it is open.
    */
  def popup(label: String, minWidth: Float = 0f)(body: => Unit): Boolean = {
    val id = idOf(label)
    val at = popupIndex(id)
    if(at < 0) false
    else {
      val p = popupStack(at)
      inPopup(id, p.anchor.x, p.anchor.bottom, minWidth * theme.scale, m.padding)(body)
    }
  }

  // ---------------------------------------------------------------------------
  // Menus

  /** A bar of menus across the layout, Godot's "Scene Project Debug ...".
    *
    * {{{
    * gui.menuBar() { bar =>
    *   bar.menu("Scene") { m =>
    *     m.item(newScene)
    *     m.submenu("Open Recent") { r => recent.foreach(f => if(r.item(f)) open(f)) }
    *     m.separator()
    *     if(m.item("Quit", "Ctrl+Q")) quit()
    *   }
    * }
    * }}}
    */
  def menuBar(height: Float = 0f)(body: MenuBar => Unit): Unit = {
    val h = if(height > 0f) height else m.menuBarHeight
    val box = nextBox(remaining.width, h)
    val id = idOf("##menubar")
    item.reset(id, box)
    drawRect(box, c.background)
    bar.barId = id
    pushId(id)
    pushLayout(Layout.Horizontal, box.x + m.padding / 2f, box.y, box.width - m.padding, h).lineHeight = h
    try body(bar)
    finally {
      val _ = popLayout()
      popId()
    }
  }

  private[gui] def barMenu(owner: MenuBar, title: String, enabled: Boolean)(body: Menu => Unit): Unit = {
    val text = shown(title)
    val id = idOf(title)
    val popupId = hashLong(id, 0x6d)
    val box = nextBox(TextMetrics.width(text, m.fontSize) + 2 * m.padding * 1.5f, 0f)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val open = popupIndex(popupId) >= 0
    // Another menu of this bar is open: the mouse going over this one opens it.
    val barOpen = popupStack.nonEmpty && popupStack(0).ownerId == owner.barId
    if(enabled && !open && ((bits & Pressed) != 0 || ((bits & Hovered) != 0 && barOpen && popupDepth == 0))) {
      val p = openPopupId(popupId, modal = false)
      p.ownerId = owner.barId
      p.menuRoot = 0
    }
    val isOpen = popupIndex(popupId) >= 0
    if(isOpen) drawRect(box, c.buttonHover)
    else if((bits & Hovered) != 0) drawRect(box, c.hover)
    drawTextCentered(box, text, if(enabled) c.text else c.textDisabled)
    if(isOpen) {
      val _ = inPopup(popupId, box.x, box.bottom, m.rowHeight * 6, m.padding / 2f) {
        layout.spacing = 0f
        body(menu)
      }
    }
  }

  /** Declares a menu opened by [[openPopup]], where the mouse was then: the
    * menu of a right click on a row of a tree, for example.
    */
  def popupMenu(label: String)(body: Menu => Unit): Boolean = popupMenuId(idOf(label))(body)

  private def popupMenuId(id: Long)(body: Menu => Unit): Boolean = {
    val at = popupIndex(id)
    if(at < 0) false
    else {
      val p = popupStack(at)
      p.menuRoot = at
      inPopup(id, p.openX, p.openY, m.rowHeight * 6, m.padding / 2f) {
        layout.spacing = 0f
        body(menu)
      }
    }
  }

  /** A menu that a right click in `area` opens where the mouse is, by default
    * on the last widget. Returns whether it is open.
    */
  def contextMenu(label: String, area: Box = null)(body: Menu => Unit): Boolean = {
    val id = idOf(label)
    val box = if(area == null) item.box else area
    if(buttonPressed(1) && !pressTaken && mouseIn(box)) {
      pressTaken = true
      val _ = openPopupId(id, modal = false)
    }
    popupMenuId(id)(body)
  }

  private[gui] def menuItem(label: String, shortcut: String, enabled: Boolean, checked: Option[Boolean], submenu: Boolean = false): Boolean = {
    val text = shown(label)
    val id = idOf(label)
    val gutter = m.checkboxSize + m.padding
    val shortcutWidth = if(shortcut.isEmpty) 0f else TextMetrics.width(shortcut, m.fontSize) + m.padding * 6
    val natural = gutter + TextMetrics.width(text, m.fontSize) + shortcutWidth + (if(submenu) m.indent else 0f) + m.padding * 2
    val box = nextBox(natural, m.menuItemHeight)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val hovered = (bits & Hovered) != 0
    // Going over another item closes a submenu open from this menu.
    if(hovered && !submenu && popupStack.length > popupDepth && (mouseDeltaX != 0f || mouseDeltaY != 0f))
      closePopupsFrom(popupDepth)
    val clicked = enabled && !submenu && (bits & Clicked) != 0
    if(hovered || (submenu && enabled && popupIndex(hashLong(id, 0x5b)) >= 0)) drawRect(box, c.selection)
    checked.foreach { on =>
      val tick = Box(box.x + m.padding, box.y + (box.height - m.checkboxSize) / 2f, m.checkboxSize, m.checkboxSize)
      if(on) drawCheck(tick.inset(2f), if(enabled) c.text else c.textDisabled)
    }
    val color = if(enabled) c.text else c.textDisabled
    drawTextIn(box, text, color, m.padding + gutter)
    if(shortcut.nonEmpty) drawTextIn(box, shortcut, c.textDim, box.width - m.padding - TextMetrics.width(shortcut, m.fontSize))
    if(submenu) drawArrow(box.right - m.padding - m.indent / 3f, box.centerY, m.fontSize * 0.5f, open = false, color)
    if(clicked) closeMenus()
    clicked
  }

  // Closes the menu the code is in, with the menus it was opened from.
  private def closeMenus(): Unit =
    if(popupDepth > 0) closePopupsFrom(popupStack(popupDepth - 1).menuRoot.min(popupDepth - 1))

  private[gui] def menuSeparator(): Unit = {
    val box = nextBox(0f, m.spacing * 2 + 1f)
    drawRect(box.x + m.padding, box.centerY, box.width - 2 * m.padding, m.lineWidth, c.separator)
  }

  private[gui] def submenu(label: String, enabled: Boolean)(body: Menu => Unit): Unit = {
    val _ = menuItem(label, "", enabled, None, submenu = true)
    val box = item.box
    val subId = hashLong(item.id, 0x5b)
    if(enabled && (item.hovered || item.clicked) && popupIndex(subId) < 0) {
      val root = if(popupDepth > 0) popupStack(popupDepth - 1).menuRoot else 0
      val p = openPopupId(subId, modal = false)
      p.menuRoot = root
    }
    val at = popupIndex(subId)
    if(at >= 0) {
      val p = popupStack(at)
      val x = if(box.right + p.measuredWidth > screenWidth) box.x - p.measuredWidth else box.right
      val _ = inPopup(subId, x, box.y - m.padding / 2f, m.rowHeight * 6, m.padding / 2f) {
        layout.spacing = 0f
        body(menu)
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Dropdown

  /** A button that shows the selected option and opens the list of all of
    * them, Godot's `OptionButton`. Returns the index selected.
    */
  def dropdown(label: String, selected: Int, options: collection.IndexedSeq[String], enabled: Boolean = true): Int = {
    val id = idOf(label)
    val popupId = hashLong(id, 0x64)
    val current = if(selected >= 0 && selected < options.length) options(selected) else ""
    val box = nextBox(TextMetrics.width(current, m.fontSize) + m.padding * 3 + m.indent, 0f)
    if(enabled) focusable(id)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    if(enabled && ((bits & Pressed) != 0 || keyActivated(id))) {
      val _ = openPopupId(popupId, modal = false)
    }
    val open = popupIndex(popupId) >= 0
    drawRect(box, if(!enabled) c.buttonPressed else if(open || (bits & Hovered) != 0) c.buttonHover else c.button)
    if(focusedId == id && focusByKeyboard) drawFrame(box, c.accent)
    clipped(box.withoutRight(m.indent + m.padding)) {
      drawTextIn(box, current, if(enabled) c.text else c.textDisabled, m.padding)
    }
    drawArrow(box.right - m.padding - m.indent / 3f, box.centerY, m.fontSize * 0.5f, open = true, c.textDim)
    var result = selected
    if(open) {
      val _ = inPopup(popupId, box.x, box.bottom, box.width, m.padding / 2f) {
        layout.spacing = 0f
        var i = 0
        while(i < options.length) {
          if(withId(i)(menuItem(options(i), "", enabled = true, Some(i == selected)))) result = i
          i += 1
        }
      }
    }
    item.reset(id, box)
    item._edited = result != selected
    item._committed = result != selected
    result
  }

  // ---------------------------------------------------------------------------
  // Modal dialogs

  /** Opens a modal dialog: it shows from the next frame, over a dimmed
    * screen, and nothing under it can be used until it closes.
    */
  def openModal(label: String): Unit = { val _ = openPopupId(idOf(label), modal = true) }

  /** Declares a modal dialog opened by [[openModal]], in the middle of the
    * screen, with a title. `body` lays out its content; [[closePopup]] closes
    * it. Returns whether it is open.
    */
  def modal(label: String, title: String, width: Float = 420f)(body: => Unit): Boolean = {
    val id = idOf(label)
    val at = popupIndex(id)
    if(at < 0) false
    else {
      val p = popupStack(at)
      val w = width * theme.scale
      val x = (screenWidth - w) / 2f
      val y = ((screenHeight - p.measuredHeight) / 3f).max(0f)
      inPopup(id, x, y, w, 0f) {
        layout.spacing = 0f
        val titleBox = nextBox(w, m.rowHeight)
        drawRect(titleBox, c.panelDark)
        drawTextIn(titleBox, title, c.text, m.padding * 2, bold = true)
        padded(m.padding * 2) {
          layout.spacing = m.spacing * 2
          body
        }
      }
    }
  }

  /** A modal dialog with a message and buttons. Returns the index of the
    * button clicked in this frame, which closes it, or -1. Enter clicks the
    * first button, Escape the last.
    */
  def messageDialog(label: String, title: String, message: String, buttons: String*): Int = {
    var result = -1
    val _ = modal(label, title) {
      paragraph(message)
      row(buttons.map(_ => Size.Flex())*) {
        var i = 0
        while(i < buttons.length) {
          if(withId(i)(button(buttons(i)))) result = i
          i += 1
        }
      }
      if(result < 0 && buttons.nonEmpty) {
        if(keyPressed(Keys.Enter, repeat = false) || keyPressed(Keys.NumpadEnter, repeat = false)) result = 0
        else if(keyPressed(Keys.Escape, repeat = false)) result = buttons.length - 1
      }
      if(result >= 0) closePopup()
    }
    result
  }

  /** Opens a [[promptDialog]] with a text to start from, all selected. */
  def openPrompt(label: String, initial: String): Unit = {
    val id = idOf(label)
    prompts(id) = new PromptState(initial)
    val _ = openPopupId(id, modal = true)
    setFocus(hashString(id, "##prompt"), byKeyboard = true)
  }

  /** A modal dialog asking for a line of text, with OK and Cancel. */
  def promptDialog(label: String, title: String, message: String = "", ok: String = "OK", cancel: String = "Cancel"): PromptResult = {
    val id = idOf(label)
    var result: PromptResult = PromptResult.Closed
    val open = modal(label, title) {
      result = PromptResult.Waiting
      val st = prompts.getOrElseUpdate(id, new PromptState(""))
      if(message.nonEmpty) paragraph(message)
      val fieldId = hashString(id, "##prompt")
      st.text = editText(fieldId, nextBox(m.rowHeight * 10, 0f), st.text, "", live = true, selectAllOnFocus = true)
      if(textEnded == TextEnded.Submitted) result = PromptResult.Accepted(st.text)
      else if(textEnded == TextEnded.Cancelled) result = PromptResult.Cancelled
      row(Size.Flex(), Size.Flex()) {
        if(button(ok)) result = PromptResult.Accepted(st.text)
        if(button(cancel)) result = PromptResult.Cancelled
      }
      if(result == PromptResult.Waiting && keyPressed(Keys.Escape, repeat = false)) result = PromptResult.Cancelled
      result match {
        case PromptResult.Accepted(_) | PromptResult.Cancelled =>
          closePopup()
          prompts.remove(id)
        case _ => ()
      }
    }
    if(!open) PromptResult.Closed else result
  }
}
