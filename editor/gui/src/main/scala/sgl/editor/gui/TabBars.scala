package sgl.editor.gui

import scala.collection.mutable

/** The tabs of a [[Gui.tabBar]], declared in order by its body. What the
  * user did is told after the body, until the next frame.
  */
final class TabBar private[gui] (gui: Gui) {
  import GuiCore._

  private[gui] var barId = 0L
  private[gui] var current = 0
  private[gui] var count = 0
  private[gui] var closeIndex = -1
  private[gui] var moveFrom = -1
  private[gui] var moveTo = -1
  private[gui] var dragged = -1
  private[gui] var reorderable = true
  // Scrolling, when the tabs are wider than the bar.
  private[gui] var scroll = 0f
  private[gui] var totalWidth = 0f
  private[gui] var startX = 0f
  private[gui] var selectedFrom = 0f
  private[gui] var selectedTo = 0f
  private[gui] var shownSelected = -1
  private[gui] var measured = -1
  private[gui] val titles = mutable.ArrayBuffer.empty[String]

  /** Declares the next tab. Returns whether it is the selected one.
    *
    * @param dirty marks it as having unsaved changes, with "(*)" as Godot.
    * @param closable gives it a close button, which shows on the selected tab
    *   and the one under the mouse. A middle click closes it too.
    */
  def tab(title: String, dirty: Boolean = false, closable: Boolean = true): Boolean = tab(null, title, dirty, closable)

  /** A tab with an icon before its title, such as the type of a scene's root. */
  def tab(icon: Icon, title: String, dirty: Boolean, closable: Boolean): Boolean = {
    val m = gui.theme.metrics
    val c = gui.theme.colors
    val index = count
    count += 1
    titles += title
    val text = if(dirty) title + "(*)" else title
    val closeSize = m.tabHeight * 0.5f
    val iconRoom = if(icon != null) m.iconSize + m.spacing else 0f
    val width = TextMetrics.width(text, m.fontSize) + m.padding * 3 + iconRoom + (if(closable) closeSize + m.padding else 0f)
    val box = gui.nextBox(width, m.tabHeight)
    val id = hashLong(barId, index.toLong)
    val closeBox = Box(box.right - m.padding - closeSize, box.centerY - closeSize / 2f, closeSize, closeSize)
    val selected = index == current
    val hovered = gui.mouseIn(box) && (gui.activeId == 0L || gui.activeId == id)

    // The close button takes the press before the tab.
    var closeBits = 0
    if(closable && (selected || hovered)) closeBits = gui.behavior(hashLong(id, 0x78), closeBox)
    val bits = gui.behavior(id, box)
    if((bits & Pressed) != 0) {
      if(!selected) current = index
      dragged = index
    }
    if((bits & Held) != 0 && reorderable && dragged == index) gui.wantCursor(CursorShape.Move)
    if((closeBits & Clicked) != 0) closeIndex = index
    if(gui.buttonPressed(2) && !gui.pressTaken && hovered && closable) {
      gui.pressTaken = true
      closeIndex = index
    }
    // Dragging a tab over another one moves it there.
    if(reorderable && dragged >= 0 && dragged != index && gui.activeId == hashLong(barId, dragged.toLong) &&
        box.contains(gui.mouseX, gui.mouseY) && moveFrom < 0) {
      moveFrom = dragged
      moveTo = index
      if(current == dragged) current = index
      dragged = index
      // The tab held is at its new place from the next frame.
      gui.activeId = id
    }

    val isSelected = index == current
    if(isSelected) {
      measured = index
      selectedFrom = box.x - startX
      selectedTo = box.right - startX
      gui.drawRoundRect(box.x, box.y, box.width, box.height + m.cornerRadius, c.panel, null)
      gui.drawRect(box.x, box.y, box.width, m.accentWidth, c.accent)
    } else gui.drawRoundRect(box.x, box.y, box.width, box.height + m.cornerRadius, if(hovered) gui.faded(c.buttonHover, 0.5f) else c.panelDark, null)
    if(icon != null) gui.drawIcon(icon, box.x + m.padding * 1.5f, box.y + (box.height - m.iconSize) / 2f, m.iconSize)
    gui.drawTextFit(box, text, if(isSelected) c.text else c.textDim, m.padding * 1.5f + iconRoom,
      rightInset = if(closable) closeSize + m.padding * 1.5f else m.padding)
    if(closable && (isSelected || hovered)) {
      if((closeBits & (Hovered | Held)) != 0) gui.drawRoundRect(closeBox, c.hover)
      gui.drawCross(closeBox.centerX, closeBox.centerY, closeSize * 0.45f, if((closeBits & Hovered) != 0) c.text else c.textDim)
    }
    isSelected
  }

  /** The selected tab, after the clicks of this frame. */
  def selected: Int = current

  /** The tab whose close button was clicked in this frame, or -1. */
  def closeRequested: Int = closeIndex

  /** A tab dragged over another one in this frame, as (from, to): the caller
    * moves it in its list. The selection follows it.
    */
  def moved: Option[(Int, Int)] = if(moveFrom >= 0) Some((moveFrom, moveTo)) else None

  /** The number of tabs declared. */
  def size: Int = count
}

/** Bars of tabs, for the open scenes. */
trait TabBars { this: Gui =>
  import GuiCore._

  private val bars = scala.collection.mutable.HashMap.empty[Long, TabBar]

  /** A bar of tabs across the layout, Godot's scene tabs:
    *
    * {{{
    * val bar = gui.tabBar("scenes", current) { b =>
    *   scenes.foreach(s => b.tab(s.name, dirty = s.unsaved))
    * }
    * current = bar.selected
    * if(bar.closeRequested >= 0) close(bar.closeRequested)
    * bar.moved.foreach((from, to) => moveScene(from, to))
    * }}}
    *
    * Tabs wider than the bar scroll, with the wheel or the arrows at its end,
    * and the button after them lists them all; the selected one is kept in
    * sight.
    *
    * @param selected the tab selected, as the application has it.
    */
  def tabBar(label: String, selected: Int, reorderable: Boolean = true)(body: TabBar => Unit): TabBar = {
    val id = widgetId(label)
    val bar = bars.getOrElseUpdate(id, new TabBar(this))
    val m = theme.metrics
    val c = theme.colors
    val box = nextBox(remaining.width, m.tabHeight)
    drawRect(box, faded(c.panelDark, 0.6f))
    bar.barId = id
    bar.current = selected
    bar.count = 0
    bar.closeIndex = -1
    bar.moveFrom = -1
    bar.moveTo = -1
    bar.reorderable = reorderable
    bar.titles.clear()
    bar.measured = -1
    if(activeId == 0L) bar.dragged = -1

    // Wider than the bar: arrows and a list at its end.
    val overflow = bar.totalWidth > box.width + 0.5f
    val buttonWidth = m.tabHeight * 0.8f
    val strip = if(overflow) box.withoutRight(buttonWidth * 3) else box
    if(overflow) {
      if(mouseIn(strip) && !wheelTaken && (wheelY != 0f || wheelX != 0f)) {
        bar.scroll += wheelY + wheelX
        wheelTaken = true
      }
    } else bar.scroll = 0f
    bar.scroll = bar.scroll.min((bar.totalWidth - strip.width).max(0f)).max(0f)
    bar.startX = strip.x - bar.scroll

    val l = pushLayout(Layout.Horizontal, bar.startX, box.y, (bar.totalWidth + strip.width).max(box.width), box.height)
    l.lineHeight = box.height
    layout.spacing = px(1f)
    var used = 0f
    try clipped(strip)(body(bar))
    finally used = popLayout().usedWidth
    bar.totalWidth = used

    if(overflow) {
      val bx = strip.right
      val left = Box(bx, box.y, buttonWidth, box.height)
      val right = Box(bx + buttonWidth, box.y, buttonWidth, box.height)
      val list = Box(bx + buttonWidth * 2, box.y, buttonWidth, box.height)
      val step = (strip.width / 3f).max(m.rowHeight * 2)
      if(arrowButton(hashLong(id, 0x3c), left, Icon.ChevronLeft, bar.scroll > 0.5f)) bar.scroll -= step
      if(arrowButton(hashLong(id, 0x3e), right, Icon.ChevronRight, bar.scroll < bar.totalWidth - strip.width - 0.5f)) bar.scroll += step
      val listId = hashLong(id, 0x4c)
      val popupId = hashLong(listId, 0x70)
      if(arrowButton(listId, list, Icon.ChevronDown, enabled = true) && popupIndex(popupId) < 0) {
        val p = openPopupId(popupId, modal = false)
        p.openX = list.x
        p.openY = list.bottom
        p.navIndex = bar.current
      }
      if(popupIndex(popupId) >= 0) {
        val _ = popupMenuId(popupId) { menu =>
          var k = 0
          while(k < bar.titles.length) {
            if(withId(k)(menu.item(bar.titles(k), "", enabled = true, checked = Some(k == bar.current)))) bar.current = k
            k += 1
          }
        }
      }
    }
    // The selected tab in sight, when the selection changes.
    if(bar.current != bar.shownSelected && bar.measured == bar.current) {
      val visible = strip.width
      if(bar.selectedFrom < bar.scroll) bar.scroll = bar.selectedFrom
      else if(bar.selectedTo > bar.scroll + visible) bar.scroll = bar.selectedTo - visible
      bar.shownSelected = bar.current
    }
    item.reset(id, box)
    bar
  }

  private def arrowButton(id: Long, box: Box, icon: Icon, enabled: Boolean): Boolean = {
    val bits = if(enabled) behavior(id, box) else 0
    if((bits & (Hovered | Held)) != 0) drawRoundRect(box.inset(px(2f)), theme.colors.hover)
    drawIcon(icon, box, if(enabled) theme.colors.textDim else theme.colors.textDisabled)
    (bits & Clicked) != 0
  }
}
