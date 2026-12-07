package sgl.editor.gui

import scala.collection.mutable

/** The layout of docks, as plain data: the editor saves it and restores it.
  *
  * A layout is a tree of splits, whose leaves are slots of tabbed panels,
  * named. A panel shows in the slot that has it, when it is the selected tab.
  */
sealed trait DockNode

object DockNode {
  /** Side by side: `left` takes `ratio` of the width. */
  final case class Row(ratio: Float, left: DockNode, right: DockNode) extends DockNode

  /** One over the other: `top` takes `ratio` of the height. */
  final case class Column(ratio: Float, top: DockNode, bottom: DockNode) extends DockNode

  /** Panels in tabs. A slot without panels takes no room.
    *
    * @param tabs whether the tabs show, even for one panel. The middle of
    *   Godot's window, which has its own scene tabs, has none.
    */
  final case class Slot(panels: Vector[String], selected: Int = 0, tabs: Boolean = true) extends DockNode {
    def selectedPanel: Option[String] = panels.lift(selected.min(panels.length - 1).max(0))
  }

  /** The panels of a layout, in order. */
  def panels(node: DockNode): Vector[String] = node match {
    case Row(_, a, b) => panels(a) ++ panels(b)
    case Column(_, a, b) => panels(a) ++ panels(b)
    case Slot(p, _, _) => p
  }

  def isEmpty(node: DockNode): Boolean = node match {
    case Row(_, a, b) => isEmpty(a) && isEmpty(b)
    case Column(_, a, b) => isEmpty(a) && isEmpty(b)
    case Slot(p, _, _) => p.isEmpty
  }

  /** The layout of Godot's editor: scene and import docks over the file dock
    * on the left, the main screen over the bottom panel in the middle, the
    * inspector on the right.
    */
  val Godot: DockNode = Row(0.2f,
    Column(0.5f, Slot(Vector("Scene", "Import")), Slot(Vector("FileSystem"))),
    Row(0.75f,
      Column(0.72f, Slot(Vector("Main"), tabs = false), Slot(Vector("Output", "Debugger"))),
      Slot(Vector("Inspector", "Node", "History"))))
}

/** Panels placed by a dock layout, given to the body of [[Gui.dockSpace]]. */
final class DockSpace private[gui] (gui: Gui) {
  private[gui] var dockId = 0L
  private[gui] var st: Docking.DockState = null

  /** Runs `body` laid out in the panel's box, if the panel is the selected
    * tab of its slot. Returns whether it is shown.
    */
  def panel(name: String)(body: => Unit): Boolean = {
    val box = st.boxes.getOrElse(name, null)
    if(box == null) false
    else {
      gui.withId(name) {
        gui.clipped(box)(gui.area(box)(body))
      }
      true
    }
  }

  /** Where a panel is, if it shows. */
  def panelBox(name: String): Option[Box] = st.boxes.get(name)

  /** The layout now, to save it. */
  def layout: DockNode = st.layout

  /** Replaces the layout, from what was saved. */
  def layout_=(node: DockNode): Unit = st.layout = node

  /** Shows a panel: selects its tab in its slot. */
  def show(name: String): Unit = st.layout = Docking.select(st.layout, name)
}

/** What a tab of a dock drags, to be dropped on another slot. */
final case class DockPanelDrag(dockId: Long, panel: String)

/** Docks as in Godot's window: slots of tabbed panels, in rows and columns
  * whose splitters are dragged. A tab is dragged onto another slot to move
  * the panel there.
  */
trait Docking { this: Gui =>
  import GuiCore._

  private val space = new DockSpace(this)

  /** Lays docks out in `box` (all that is left by default):
    *
    * {{{
    * gui.dockSpace("main", initial = DockNode.Godot) { dock =>
    *   dock.panel("Scene") { sceneDock() }
    *   dock.panel("Inspector") { inspector() }
    *   dock.panel("Main") { viewport() }
    * }
    * }}}
    *
    * The layout is kept by the toolkit for the label, starting from `initial`;
    * [[dockLayout]] and [[setDockLayout]] read and replace it.
    */
  def dockSpace(label: String, box: Box = null, initial: => DockNode = DockNode.Godot)(body: DockSpace => Unit): DockSpace = {
    val id = idOf(label)
    val st = state(id)(new Docking.DockState(initial))
    val area = if(box == null) nextBox(remaining.width, Fill.Remaining) else box
    st.boxes.clear()
    drawRect(area, theme.colors.background)
    st.layout = place(id, st, st.layout, area, 1L)
    acceptPanelDrop(id, st)
    space.dockId = id
    space.st = st
    pushId(id)
    try body(space)
    finally popId()
    item.reset(id, area)
    space
  }

  /** The layout of the dock space of that label, to save it. */
  def dockLayout(label: String): Option[DockNode] =
    Option(stateIfAny[Docking.DockState](idOf(label))).map(_.layout)

  /** Replaces the layout of the dock space of that label, before or after it
    * is first shown.
    */
  def setDockLayout(label: String, layout: DockNode): Unit = {
    val st = state(idOf(label))(new Docking.DockState(layout))
    st.layout = layout
  }

  // Places a node in a box: splitters, tab bars, the boxes of panels.
  // Returns the node, changed if a splitter or a tab was used.
  private def place(dockId: Long, st: Docking.DockState, node: DockNode, box: Box, path: Long): DockNode = node match {
    case DockNode.Row(ratio, left, right) =>
      if(DockNode.isEmpty(left)) DockNode.Row(ratio, left, place(dockId, st, right, box, path * 2 + 1)).sameAs(node)
      else if(DockNode.isEmpty(right)) DockNode.Row(ratio, place(dockId, st, left, box, path * 2), right).sameAs(node)
      else {
        val s = theme.metrics.splitterWidth
        val leftWidth = ((box.width - s) * ratio).max(0f)
        val splitter = Box(box.x + leftWidth, box.y, s, box.height)
        val r = splitterDrag(hashLong(dockId, path), splitter, horizontal = true, box.x, box.width, ratio)
        val lw = ((box.width - s) * r).max(0f)
        val a = place(dockId, st, left, Box(box.x, box.y, lw, box.height), path * 2)
        val b = place(dockId, st, right, Box(box.x + lw + s, box.y, (box.width - lw - s).max(0f), box.height), path * 2 + 1)
        if(r == ratio && (a eq left) && (b eq right)) node else DockNode.Row(r, a, b)
      }
    case DockNode.Column(ratio, top, bottom) =>
      if(DockNode.isEmpty(top)) DockNode.Column(ratio, top, place(dockId, st, bottom, box, path * 2 + 1)).sameAs(node)
      else if(DockNode.isEmpty(bottom)) DockNode.Column(ratio, place(dockId, st, top, box, path * 2), bottom).sameAs(node)
      else {
        val s = theme.metrics.splitterWidth
        val topHeight = ((box.height - s) * ratio).max(0f)
        val splitter = Box(box.x, box.y + topHeight, box.width, s)
        val r = splitterDrag(hashLong(dockId, path), splitter, horizontal = false, box.y, box.height, ratio)
        val th = ((box.height - s) * r).max(0f)
        val a = place(dockId, st, top, Box(box.x, box.y, box.width, th), path * 2)
        val b = place(dockId, st, bottom, Box(box.x, box.y + th + s, box.width, (box.height - th - s).max(0f)), path * 2 + 1)
        if(r == ratio && (a eq top) && (b eq bottom)) node else DockNode.Column(r, a, b)
      }
    case slot: DockNode.Slot => placeSlot(dockId, st, slot, box, path)
  }

  extension (node: DockNode) {
    // The same node when nothing changed in it, to keep the layout as it is.
    private def sameAs(original: DockNode): DockNode = (node, original) match {
      case (DockNode.Row(_, a, b), DockNode.Row(_, c, d)) if (a eq c) && (b eq d) => original
      case (DockNode.Column(_, a, b), DockNode.Column(_, c, d)) if (a eq c) && (b eq d) => original
      case _ => node
    }
  }

  private def splitterDrag(id: Long, splitter: Box, horizontal: Boolean, start: Float, extent: Float, ratio: Float): Float = {
    val bits = behavior(id, splitter)
    var r = ratio
    if((bits & (Hovered | Held)) != 0)
      wantCursor(if(horizontal) CursorShape.ResizeHorizontal else CursorShape.ResizeVertical)
    if((bits & Held) != 0) {
      val s = theme.metrics.splitterWidth
      val minimum = theme.metrics.rowHeight * 2
      val available = (extent - s).max(1f)
      val at = (if(horizontal) mouseX else mouseY) - start - s / 2f
      r = (at.max(minimum.min(available / 2f)).min((available - minimum).max(available / 2f)) / available)
      drawRect(splitter, theme.colors.accent.withAlpha(0.4f))
    } else if((bits & Hovered) != 0) drawRect(splitter, theme.colors.hover)
    r
  }

  private def placeSlot(dockId: Long, st: Docking.DockState, slot: DockNode.Slot, box: Box, path: Long): DockNode = {
    val m = theme.metrics
    val c = theme.colors
    st.slotBoxes(path) = (box, slot)
    if(slot.panels.isEmpty) slot
    else {
      var selected = slot.selected.max(0).min(slot.panels.length - 1)
      val content =
        if(!slot.tabs) box
        else {
          val bar = box.topPart(m.tabHeight)
          drawRect(bar, c.panelDark)
          var x = bar.x
          var i = 0
          while(i < slot.panels.length) {
            val name = slot.panels(i)
            val w = TextMetrics.width(name, m.fontSize) + m.padding * 3
            val tab = Box(x, bar.y, w.min((bar.right - x).max(0f)), bar.height)
            val id = hashString(hashLong(dockId, path), name)
            val bits = behavior(id, tab)
            if((bits & Pressed) != 0) selected = i
            // Dragged far enough, the tab goes to another slot.
            if((bits & Held) != 0 && dragPayloadValue == null &&
                ((mouseX - pressX(0)).abs > theme.dragThreshold * 2 || (mouseY - pressY(0)).abs > theme.dragThreshold * 2))
              beginDrag(DockPanelDrag(dockId, name), name)
            if((bits & Held) != 0) keepActive()
            if(i == selected) {
              drawRect(tab, c.panel)
              drawRect(tab.x, tab.y, tab.width, m.accentWidth, c.accent)
            } else if((bits & Hovered) != 0) drawRect(tab, c.hover)
            clipped(tab) {
              drawTextIn(tab, name, if(i == selected) c.text else c.textDim, m.padding * 1.5f)
            }
            x += w + 1f
            i += 1
          }
          box.withoutTop(m.tabHeight)
        }
      drawRect(content, c.panel)
      st.boxes(slot.panels(selected)) = content
      // What a dragged tab would do here.
      dragPayloadValue match {
        case DockPanelDrag(`dockId`, name) if mouseIn(box) && !slot.panels.contains(name) =>
          drawFrame(box, c.accent, m.accentWidth)
        case _ => ()
      }
      if(selected != slot.selected) slot.copy(selected = selected) else slot
    }
  }

  // A tab dropped on another slot moves its panel there, selected.
  private def acceptPanelDrop(dockId: Long, st: Docking.DockState): Unit = droppedPayload match {
    case DockPanelDrag(`dockId`, name) if !dropTaken =>
      st.slotBoxes.foreach { case (_, (box, slot)) =>
        if(!dropTaken && box.contains(mouseX, mouseY) && layerHovered && !slot.panels.contains(name)) {
          dropTaken = true
          st.layout = Docking.move(st.layout, name, slot)
        }
      }
      st.slotBoxes.clear()
    case _ => st.slotBoxes.clear()
  }
}

object Docking {
  private[gui] final class DockState(var layout: DockNode) {
    val boxes = mutable.HashMap.empty[String, Box]
    val slotBoxes = mutable.HashMap.empty[Long, (Box, DockNode.Slot)]
  }

  /** The layout with `panel` selected in its slot. */
  def select(node: DockNode, panel: String): DockNode = node match {
    case DockNode.Row(r, a, b) => DockNode.Row(r, select(a, panel), select(b, panel))
    case DockNode.Column(r, a, b) => DockNode.Column(r, select(a, panel), select(b, panel))
    case s @ DockNode.Slot(p, _, _) => if(p.contains(panel)) s.copy(selected = p.indexOf(panel)) else s
  }

  /** The layout with `panel` moved from its slot to the end of `target`. */
  def move(node: DockNode, panel: String, target: DockNode.Slot): DockNode = node match {
    case DockNode.Row(r, a, b) => DockNode.Row(r, move(a, panel, target), move(b, panel, target))
    case DockNode.Column(r, a, b) => DockNode.Column(r, move(a, panel, target), move(b, panel, target))
    case s: DockNode.Slot =>
      if(s eq target) s.copy(panels = s.panels :+ panel, selected = s.panels.length)
      else if(s.panels.contains(panel)) {
        val rest = s.panels.filterNot(_ == panel)
        s.copy(panels = rest, selected = s.selected.min(rest.length - 1).max(0))
      } else s
  }
}
