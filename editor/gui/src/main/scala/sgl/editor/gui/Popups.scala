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

  /** An item with an icon left of its label. */
  def item(icon: Icon, label: String): Boolean = gui.menuItem(label, "", enabled = true, None, icon = icon)

  def item(icon: Icon, label: String, shortcut: String, enabled: Boolean): Boolean =
    gui.menuItem(label, shortcut, enabled, None, icon = icon)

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

  /** An item that opens a menu next to it when the mouse is over it, or with
    * Right or Enter.
    */
  def submenu(label: String, enabled: Boolean = true)(body: Menu => Unit): Unit = gui.submenu(label, enabled, null)(body)

  def submenu(icon: Icon, label: String)(body: Menu => Unit): Unit = gui.submenu(label, enabled = true, icon)(body)
}

/** The menus of a [[Gui.menuBar]]. */
final class MenuBar private[gui] (gui: Gui) {
  private[gui] var barId = 0L
  // The titles of this frame and of the last one, and the title that Left or
  // Right in an open menu goes to.
  private[gui] var index = 0
  private[gui] var count = 0
  private[gui] var openIndex = -1
  private[gui] var switchTo = -1
  private[gui] var switchFrame = 0L

  /** A menu title. Its menu opens on a press, or when the mouse comes over
    * it while another menu of the bar is open. A press dragged down to an
    * item and released there picks it.
    */
  def menu(title: String, enabled: Boolean = true)(body: Menu => Unit): Unit = gui.barMenu(this, title, enabled)(body)
}

/** Popups, menus, dropdowns and modal dialogs.
  *
  * A popup is opened by name ([[openPopup]]) or by its widget, and drawn by
  * a call that declares it every frame, wherever is convenient: it shows over
  * everything, and takes the mouse before what is under it. A popup that is
  * not declared in a frame closes. A press outside of every popup closes them
  * and does nothing else; Escape closes the top one. A popup taller than the
  * screen scrolls, with the wheel or its bar.
  *
  * Menus are used with the keyboard as in Godot: Up and Down go through the
  * items, Enter picks one, Right opens a submenu (or the next menu of a bar),
  * Left closes it (or goes to the previous menu), Escape closes. Going over
  * another item on the way to a submenu does not close it.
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
    bar.index = 0
    if(bar.switchFrame < frameCount - 1) bar.switchTo = -1
    pushId(id)
    pushLayout(Layout.Horizontal, box.x + m.padding / 2f, box.y, box.width - m.padding, h).lineHeight = h
    try body(bar)
    finally {
      val _ = popLayout()
      popId()
      bar.count = bar.index
    }
  }

  private[gui] def barMenu(owner: MenuBar, title: String, enabled: Boolean)(body: Menu => Unit): Unit = {
    val text = shown(title)
    val id = widgetId(title)
    val index = owner.index
    owner.index += 1
    val popupId = hashLong(id, 0x6d)
    val box = nextBox(TextMetrics.width(text, m.fontSize) + 2 * m.padding * 1.5f, 0f)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val open = popupIndex(popupId) >= 0
    // Another menu of this bar is open: the mouse going over this one opens it.
    val barOpen = popupStack.nonEmpty && popupStack(0).ownerId == owner.barId
    val switched = enabled && owner.switchTo == index && !open
    // The mouse going over it switches only when it moves: not after a switch by keys.
    val movedOver = (bits & Hovered) != 0 && barOpen && popupDepth == 0 && (mouseDeltaX != 0f || mouseDeltaY != 0f)
    if(enabled && !open && ((bits & Pressed) != 0 || movedOver || switched)) {
      val p = openPopupId(popupId, modal = false)
      p.ownerId = owner.barId
      p.menuRoot = 0
      if(switched) {
        p.navIndex = -2
        owner.switchTo = -1
      }
      // Pressed, and held: a release over an item picks it.
      if((bits & Pressed) != 0) {
        clearActive()
        p.pickOnRelease = true
        p.pickButton = 0
      } else if(barOpen && popupStack(0).pickOnRelease && buttonDown(0)) {
        p.pickOnRelease = true
        p.pickButton = 0
      }
      if(isEditingText) clearFocus()
    }
    val isOpen = popupIndex(popupId) >= 0
    if(isOpen) {
      owner.openIndex = index
      drawRoundRect(box, c.buttonHover)
    } else if((bits & Hovered) != 0) drawRoundRect(box, c.hover)
    drawTextCentered(box, text, if(enabled) c.text else c.textDisabled)
    if(isOpen) {
      val p = popupStack(popupIndex(popupId))
      val _ = menuPopup(p, box.x, box.bottom, m.rowHeight * 6, owner)(body)
    }
  }

  /** Runs the items of a menu in its popup, after the keys of the frame. */
  private def menuPopup(p: PopupState, x: Float, y: Float, minWidth: Float, owner: MenuBar)(body: Menu => Unit): Boolean =
    inPopup(p.id, x, y, minWidth, m.padding / 2f) {
      layout.spacing = 0f
      if(popupIndex(p.id) == popupStack.length - 1 && p.shown) menuKeys(p, owner)
      p.itemCounter = 0
      try body(menu)
      finally {
        p.itemCount = p.itemCounter
        p.activateIndex = -1
        p.navMoved = false
        if(!buttonDown(p.pickButton)) p.pickOnRelease = false
      }
    }

  private def nextEnabled(p: PopupState, from: Int, step: Int): Int = {
    val n = p.itemCount
    if(n == 0) -1
    else {
      var i = from
      var k = 0
      var found = -1
      while(found < 0 && k < n) {
        i = ((i + step) % n + n) % n
        if(p.itemEnabled(i)) found = i
        k += 1
      }
      found
    }
  }

  // The keys of the menu on top.
  private def menuKeys(p: PopupState, owner: MenuBar): Unit = {
    if(p.navIndex == -2 && p.itemCount > 0) p.navIndex = nextEnabled(p, -1, 1)
    while(keyPressed(Keys.Down)) { p.navIndex = nextEnabled(p, p.navIndex.max(-1), 1); p.navMoved = true }
    while(keyPressed(Keys.Up)) { p.navIndex = nextEnabled(p, if(p.navIndex < 0) 0 else p.navIndex, -1); p.navMoved = true }
    if(keyPressed(Keys.Home)) { p.navIndex = nextEnabled(p, -1, 1); p.navMoved = true }
    if(keyPressed(Keys.End)) { p.navIndex = nextEnabled(p, 0, -1); p.navMoved = true }
    if(p.navIndex >= 0 && (keyPressed(Keys.Enter, repeat = false) || keyPressed(Keys.NumpadEnter, repeat = false) ||
        keyPressed(Keys.Space, repeat = false))) p.activateIndex = p.navIndex
    val at = popupIndex(p.id)
    val isSubmenu = at > p.menuRoot
    if(keyPressed(Keys.Right)) {
      if(p.navIndex >= 0 && p.navIndex < p.itemCount && p.itemSubmenu(p.navIndex)) p.activateIndex = p.navIndex
      else if(owner != null && owner.count > 0) switchBar(owner, 1)
      else if(owner == null && p.menuRoot < popupStack.length && popupStack(p.menuRoot).ownerId == bar.barId && bar.count > 0)
        switchBar(bar, 1)
    }
    if(keyPressed(Keys.Left)) {
      if(isSubmenu) closePopupsFrom(at)
      else if(owner != null && owner.count > 0) switchBar(owner, -1)
    }
  }

  private def switchBar(owner: MenuBar, direction: Int): Unit = {
    owner.switchTo = ((owner.openIndex + direction) % owner.count + owner.count) % owner.count
    owner.switchFrame = frameCount
    closePopupsFrom(0)
  }

  /** Declares a menu opened by [[openPopup]], where the mouse was then: the
    * menu of a right click on a row of a tree, for example.
    */
  def popupMenu(label: String)(body: Menu => Unit): Boolean = popupMenuId(idOf(label))(body)

  private[gui] def popupMenuId(id: Long)(body: Menu => Unit): Boolean = {
    val at = popupIndex(id)
    if(at < 0) false
    else {
      val p = popupStack(at)
      p.menuRoot = at
      // A menu takes the keyboard from a field under it.
      if(!p.wasShown && isEditingText) clearFocus()
      menuPopup(p, p.openX, p.openY, m.rowHeight * 6, null)(body)
    }
  }

  /** A menu that a right click in `area` opens where the mouse is, by default
    * on the last widget. Returns whether it is open. The right button held
    * from the click, dragged to an item and released there, picks it.
    */
  def contextMenu(label: String, area: Box = null)(body: Menu => Unit): Boolean = {
    val id = idOf(label)
    val box = if(area == null) item.box else area
    if(buttonPressed(1) && !pressTaken && mouseIn(box)) {
      pressTaken = true
      val p = openPopupId(id, modal = false)
      p.pickOnRelease = true
      p.pickButton = 1
    }
    popupMenuId(id)(body)
  }

  private[gui] def menuItem(label: String, shortcut: String, enabled: Boolean, checked: Option[Boolean], submenu: Boolean = false,
      icon: Icon = null): Boolean = {
    val text = shown(label)
    val id = widgetId(label)
    val gutter = m.checkboxSize + m.padding
    val shortcutWidth = if(shortcut.isEmpty) 0f else TextMetrics.width(shortcut, m.fontSize) + m.padding * 6
    val natural = gutter + TextMetrics.width(text, m.fontSize) + shortcutWidth + (if(submenu) m.indent else 0f) + m.padding * 2
    val box = nextBox(natural, m.menuItemHeight)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); passiveHover(id, box); 0 }
    val hovered = (bits & Hovered) != 0
    // The menu the code is in; none once an item before closed it.
    val p = if(popupDepth > 0 && popupDepth <= popupStack.length) popupStack(popupDepth - 1) else null
    val index = if(p != null) p.noteItem(enabled, submenu) else -1
    val moved = mouseDeltaX != 0f || mouseDeltaY != 0f
    if(p != null && hovered && (moved || p.navIndex < 0)) p.navIndex = index
    // Going over another item closes a submenu open from this menu, unless
    // the mouse is on its way to it.
    if(hovered && !submenu && popupStack.length > popupDepth && moved && !headingToSubmenu(p)) closePopupsFrom(popupDepth)
    val root = if(p != null && p.menuRoot < popupStack.length) popupStack(p.menuRoot.min(popupDepth - 1)) else null
    val dragged = root != null && root.pickOnRelease && buttonReleased(root.pickButton) && enabled && mouseIn(box) &&
      ((mouseX - pressX(root.pickButton)).abs > theme.dragThreshold || (mouseY - pressY(root.pickButton)).abs > theme.dragThreshold)
    val keyed = p != null && index >= 0 && p.activateIndex == index
    val clicked = enabled && !submenu && ((bits & Clicked) != 0 || keyed || dragged)
    if(keyed && submenu) item._clicked = true
    // In sight, when the keyboard moves to it in a menu that scrolls.
    if(p != null && p.navMoved && p.navIndex == index && p.measuredHeight > screenHeight) {
      val content = box.y - (p.box.y - p.scroll.offset)
      if(box.y < p.box.y) p.scroll.offset = content - m.padding
      else if(box.bottom > p.box.bottom) p.scroll.offset = content + box.height - p.box.height + m.padding
    }
    val highlighted = (p != null && p.navIndex == index && enabled) || (hovered && p == null) ||
      (submenu && enabled && popupIndex(hashLong(id, 0x5b)) >= 0)
    if(highlighted) drawRoundRect(box, c.selection)
    checked.foreach { on =>
      val tick = Box(box.x + m.padding, box.y + (box.height - m.checkboxSize) / 2f, m.checkboxSize, m.checkboxSize)
      if(on) drawCheck(tick.inset(px(2f)), if(enabled) c.text else c.textDisabled)
    }
    val color = if(enabled) c.text else c.textDisabled
    if(icon != null && checked.isEmpty)
      drawIcon(icon, box.x + m.padding, box.y + (box.height - m.iconSize) / 2f, m.iconSize, if(enabled) null else c.textDisabled)
    drawTextFit(box, text, color, m.padding + gutter, rightInset = m.padding + shortcutWidth + (if(submenu) m.indent else 0f))
    if(shortcut.nonEmpty) drawTextIn(box, shortcut, c.textDim, box.width - m.padding - TextMetrics.width(shortcut, m.fontSize))
    if(submenu) drawArrow(box.right - m.padding - m.indent / 3f, box.centerY, m.fontSize * 0.5f, open = false, color)
    if(clicked) closeMenus()
    item._clicked = item._clicked || clicked
    clicked
  }

  // Whether the mouse moves towards the submenu open from the menu `p`: then
  // going over other items on the way keeps it open, for a while.
  private def headingToSubmenu(p: PopupState): Boolean =
    if(p == null || popupStack.length <= popupDepth) false
    else {
      val sub = popupStack(popupDepth).lastBox
      val px0 = mouseX - mouseDeltaX
      val py0 = mouseY - mouseDeltaY
      val edgeX = if(sub.x >= px0) sub.x else sub.right
      val toward = (mouseDeltaX != 0f || mouseDeltaY != 0f) &&
        inTriangle(mouseX, mouseY, px0, py0, edgeX, sub.y - px(8f), edgeX, sub.bottom + px(8f))
      if(toward) p.submenuGrace = time + 0.3
      toward || time < p.submenuGrace
    }

  private def inTriangle(x: Float, y: Float, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Boolean = {
    val d1 = (x - bx) * (ay - by) - (ax - bx) * (y - by)
    val d2 = (x - cx) * (by - cy) - (bx - cx) * (y - cy)
    val d3 = (x - ax) * (cy - ay) - (cx - ax) * (y - ay)
    val negative = d1 < 0f || d2 < 0f || d3 < 0f
    val positive = d1 > 0f || d2 > 0f || d3 > 0f
    !(negative && positive)
  }

  // Closes the menu the code is in, with the menus it was opened from.
  private def closeMenus(): Unit =
    if(popupDepth > 0 && popupDepth <= popupStack.length) closePopupsFrom(popupStack(popupDepth - 1).menuRoot.min(popupDepth - 1))

  private[gui] def menuSeparator(): Unit = {
    val box = nextBox(0f, m.spacing * 2 + px(1f))
    drawRect(box.x + m.padding, box.centerY, box.width - 2 * m.padding, m.lineWidth, c.separator)
  }

  private[gui] def submenu(label: String, enabled: Boolean, icon: Icon)(body: Menu => Unit): Unit = {
    val _ = menuItem(label, "", enabled, None, submenu = true, icon = icon)
    val box = item.box
    val subId = hashLong(item.id, 0x5b)
    val parent = if(popupDepth > 0 && popupDepth <= popupStack.length) popupStack(popupDepth - 1) else null
    val byKey = item.clicked
    val other = popupStack.length > popupDepth && popupStack(popupDepth).id != subId
    if(enabled && (item.hovered || byKey) && popupIndex(subId) < 0 && (byKey || !other || !headingToSubmenu(parent))) {
      val root = if(parent != null) parent.menuRoot else 0
      val p = openPopupId(subId, modal = false)
      p.menuRoot = root
      if(byKey) p.navIndex = -2
    }
    val at = popupIndex(subId)
    if(at >= 0) {
      val p = popupStack(at)
      val x = if(box.right + p.measuredWidth > screenWidth) box.x - p.measuredWidth else box.right
      val _ = menuPopup(p, x, box.y - m.padding / 2f, m.rowHeight * 6, null)(body)
    }
  }

  // ---------------------------------------------------------------------------
  // Dropdown

  /** A button that shows the selected option and opens the list of all of
    * them, Godot's `OptionButton`. Returns the index selected. The list is
    * used with the keyboard as a menu, and a press dragged to an option and
    * released there picks it.
    */
  def dropdown(label: String, selected: Int, options: collection.IndexedSeq[String], enabled: Boolean = true): Int = {
    val id = widgetId(label)
    val popupId = hashLong(id, 0x64)
    val current = if(selected >= 0 && selected < options.length) options(selected) else ""
    val box = nextBox(TextMetrics.width(current, m.fontSize) + m.padding * 3 + m.indent, 0f)
    if(enabled) focusable(id)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); passiveHover(id, box); 0 }
    if(enabled && ((bits & Pressed) != 0 || keyActivated(id)) && popupIndex(popupId) < 0) {
      val p = openPopupId(popupId, modal = false)
      p.navIndex = selected
      if((bits & Pressed) != 0) {
        clearActive()
        p.pickOnRelease = true
        p.pickButton = 0
      }
    }
    val open = popupIndex(popupId) >= 0
    drawRoundRect(box, if(!enabled) c.buttonPressed else if(open || (bits & Hovered) != 0) c.buttonHover else c.button,
      if(focusedId == id && focusByKeyboard) c.accent else null)
    clipped(box.withoutRight(m.indent + m.padding)) {
      drawTextFit(box.withoutRight(m.indent), current, if(enabled) c.text else c.textDisabled, m.padding)
    }
    drawArrow(box.right - m.padding - m.indent / 3f, box.centerY, m.fontSize * 0.5f, open = true, c.textDim)
    var result = selected
    if(open) {
      val p = popupStack(popupIndex(popupId))
      p.menuRoot = popupIndex(popupId)
      val _ = menuPopup(p, box.x, box.bottom, box.width, null) { _ =>
        var i = 0
        while(i < options.length) {
          if(withId(i)(menuItem(options(i), "", enabled = true, Some(i == selected)))) result = i
          i += 1
        }
      }
    }
    item.reset(id, box)
    item._hovered = (bits & Hovered) != 0
    item._edited = result != selected
    item._committed = result != selected
    result
  }

  // ---------------------------------------------------------------------------
  // Modal dialogs

  /** Opens a modal dialog: it shows from the next frame, over a dimmed
    * screen, and nothing under it can be used until it closes. The commands
    * of [[shortcuts]] do not run while it is open.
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
        drawTextFit(titleBox, title, c.text, m.padding * 2, bold = true)
        padded(m.padding * 2) {
          layout.spacing = m.spacing * 2
          body
        }
      }
    }
  }

  /** A row of buttons sized to their text and centered, as Godot's dialogs
    * have. Returns the index of the button clicked, or -1.
    */
  def dialogButtons(labels: String*): Int = {
    val minimum = px(80f)
    var total = 0f
    var i = 0
    while(i < labels.length) {
      total += (TextMetrics.width(shown(labels(i)), m.fontSize) + 3 * m.padding).max(minimum)
      i += 1
    }
    total += m.spacing * 2 * (labels.length - 1).max(0)
    var result = -1
    horizontal() {
      layout.spacing = m.spacing * 2
      val room = remaining.width
      if(room > total) space(((room - total) / 2f - layout.spacing).max(0f))
      var k = 0
      while(k < labels.length) {
        if(withId(k)(sizedButton(labels(k), minimum))) result = k
        k += 1
      }
    }
    result
  }

  /** A modal dialog with a message and buttons. Returns the index of the
    * button clicked in this frame, which closes it, or -1. Enter clicks the
    * first button, Escape the last.
    */
  def messageDialog(label: String, title: String, message: String, buttons: String*): Int = {
    var result = -1
    val _ = modal(label, title) {
      paragraph(message)
      result = dialogButtons(buttons*)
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
      dialogButtons(ok, cancel) match {
        case 0 => result = PromptResult.Accepted(st.text)
        case 1 => result = PromptResult.Cancelled
        case _ => ()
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
