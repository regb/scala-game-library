package sgl.editor.gui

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

  /** Declares the next tab. Returns whether it is the selected one.
    *
    * @param dirty marks it as having unsaved changes, with "(*)" as Godot.
    * @param closable gives it a close button, which shows on the selected tab
    *   and the one under the mouse. A middle click closes it too.
    */
  def tab(title: String, dirty: Boolean = false, closable: Boolean = true): Boolean = {
    val m = gui.theme.metrics
    val c = gui.theme.colors
    val index = count
    count += 1
    val text = if(dirty) title + "(*)" else title
    val closeSize = m.tabHeight * 0.5f
    val width = TextMetrics.width(text, m.fontSize) + m.padding * 3 + (if(closable) closeSize + m.padding else 0f)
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
      gui.drawRect(box, c.panel)
      gui.drawRect(box.x, box.y, box.width, m.accentWidth, c.accent)
    } else gui.drawRect(box, if(hovered) c.buttonHover.withAlpha(0.5f) else c.panelDark)
    gui.drawTextIn(box, text, if(isSelected) c.text else c.textDim, m.padding * 1.5f)
    if(closable && (isSelected || hovered)) {
      if((closeBits & (Hovered | Held)) != 0) gui.drawRect(closeBox, c.hover)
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
    * @param selected the tab selected, as the application has it.
    */
  def tabBar(label: String, selected: Int, reorderable: Boolean = true)(body: TabBar => Unit): TabBar = {
    val id = idOf(label)
    val bar = bars.getOrElseUpdate(id, new TabBar(this))
    val m = theme.metrics
    val box = nextBox(remaining.width, m.tabHeight)
    drawRect(box, theme.colors.panelDark.withAlpha(0.6f))
    bar.barId = id
    bar.current = selected
    bar.count = 0
    bar.closeIndex = -1
    bar.moveFrom = -1
    bar.moveTo = -1
    bar.reorderable = reorderable
    if(activeId == 0L) bar.dragged = -1
    pushLayout(Layout.Horizontal, box.x, box.y, box.width, box.height).lineHeight = box.height
    layout.spacing = 1f
    try clipped(box)(body(bar))
    finally { val _ = popLayout() }
    item.reset(id, box)
    bar
  }
}
