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
    *
    * A panel that is in no slot of the layout, such as one added since the
    * layout was saved, goes to the slot it has in the initial layout, or to
    * the first slot with tabs; it shows from the next frame, when selected.
    */
  def panel(name: String)(body: => Unit): Boolean = {
    st.ensureDocked(name)
    val box = st.boxOf(name)
    if(box == null) false
    else {
      gui.withId(name) {
        gui.clipped(box)(gui.area(box)(body))
      }
      true
    }
  }

  /** Where a panel is, if it shows. */
  def panelBox(name: String): Option[Box] = Option(st.boxOf(name))

  /** The layout now, to save it. */
  def layout: DockNode = st.layout

  /** Replaces the layout, from what was saved. */
  def layout_=(node: DockNode): Unit = st.layout = node

  /** Shows a panel: selects its tab in its slot, docking it first if it is in
    * no slot.
    */
  def show(name: String): Unit = {
    st.ensureDocked(name)
    st.layout = Docking.select(st.layout, name)
  }
}

/** What a tab of a dock drags, to be dropped on another slot. */
final case class DockPanelDrag(dockId: Long, panel: String)

/** Docks as in Godot's window: slots of tabbed panels, in rows and columns
  * whose splitters are dragged. A tab is dragged along its row to reorder
  * it, or onto another slot to move the panel there; a right click on it
  * opens a menu to move it to another dock ("Move to Left Top", ...). A row
  * of tabs too narrow for them scrolls with the wheel, and has a button that
  * lists them all.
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
    * [[dockLayout]] and [[setDockLayout]] read and replace it. Ratios of a
    * restored layout out of 0 to 1, or not numbers, are brought back in.
    */
  def dockSpace(label: String, box: Box = null, initial: => DockNode = DockNode.Godot)(body: DockSpace => Unit): DockSpace = {
    val id = widgetId(label)
    val st = state(id)(new Docking.DockState(initial))
    if(st.initial == null) st.initial = initial
    val area = if(box == null) nextBox(remaining.width, Fill.Remaining) else box
    st.frame = frameCount
    drawRect(area, theme.colors.background)
    st.layout = place(id, st, st.layout, area, 1L)
    acceptPanelDrop(id, st)
    space.dockId = id
    space.st = st
    pushId(id)
    try {
      body(space)
      tabMenu(id, st)
    } finally popId()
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

  // A ratio of a saved layout, brought back between 0 and 1.
  private def safeRatio(r: Float): Float = if(r.isNaN) 0.5f else r.max(0f).min(1f)

  // The ratio that leaves both sides at least two rows, where there is room.
  private def roomyRatio(r: Float, extent: Float): Float = {
    val available = (extent - theme.metrics.splitterWidth).max(1f)
    val minimum = theme.metrics.rowHeight * 2
    (r * available).max(minimum.min(available / 2f)).min((available - minimum).max(available / 2f)) / available
  }

  // Places a node in a box: splitters, tab bars, the boxes of panels.
  // Returns the node, changed if a splitter or a tab was used.
  private def place(dockId: Long, st: Docking.DockState, node: DockNode, box: Box, path: Long): DockNode = node match {
    case DockNode.Row(rawRatio, left, right) =>
      val ratio = safeRatio(rawRatio)
      if(DockNode.isEmpty(left)) DockNode.Row(ratio, left, place(dockId, st, right, box, path * 2 + 1)).sameAs(node)
      else if(DockNode.isEmpty(right)) DockNode.Row(ratio, place(dockId, st, left, box, path * 2), right).sameAs(node)
      else {
        val s = theme.metrics.splitterWidth
        val shown = roomyRatio(ratio, box.width)
        val leftWidth = ((box.width - s) * shown).max(0f)
        val splitter = Box(box.x + leftWidth, box.y, s, box.height)
        val dragged = splitterDrag(hashLong(dockId, path), splitter, horizontal = true, box.x, box.width, shown)
        val r = if(dragged == shown) ratio else dragged
        val lw = ((box.width - s) * (if(dragged == shown) shown else dragged)).max(0f)
        val a = place(dockId, st, left, Box(box.x, box.y, lw, box.height), path * 2)
        val b = place(dockId, st, right, Box(box.x + lw + s, box.y, (box.width - lw - s).max(0f), box.height), path * 2 + 1)
        if(r == rawRatio && (a eq left) && (b eq right)) node else DockNode.Row(r, a, b)
      }
    case DockNode.Column(rawRatio, top, bottom) =>
      val ratio = safeRatio(rawRatio)
      if(DockNode.isEmpty(top)) DockNode.Column(ratio, top, place(dockId, st, bottom, box, path * 2 + 1)).sameAs(node)
      else if(DockNode.isEmpty(bottom)) DockNode.Column(ratio, place(dockId, st, top, box, path * 2), bottom).sameAs(node)
      else {
        val s = theme.metrics.splitterWidth
        val shown = roomyRatio(ratio, box.height)
        val topHeight = ((box.height - s) * shown).max(0f)
        val splitter = Box(box.x, box.y + topHeight, box.width, s)
        val dragged = splitterDrag(hashLong(dockId, path), splitter, horizontal = false, box.y, box.height, shown)
        val r = if(dragged == shown) ratio else dragged
        val th = ((box.height - s) * (if(dragged == shown) shown else dragged)).max(0f)
        val a = place(dockId, st, top, Box(box.x, box.y, box.width, th), path * 2)
        val b = place(dockId, st, bottom, Box(box.x, box.y + th + s, box.width, (box.height - th - s).max(0f)), path * 2 + 1)
        if(r == rawRatio && (a eq top) && (b eq bottom)) node else DockNode.Column(r, a, b)
      }
    case slot: DockNode.Slot => placeSlot(dockId, st, slot, box, path)
  }

  extension (node: DockNode) {
    // The same node when nothing changed in it, to keep the layout as it is.
    private def sameAs(original: DockNode): DockNode = (node, original) match {
      case (DockNode.Row(r, a, b), DockNode.Row(q, c, d)) if (a eq c) && (b eq d) && (r == q || r.isNaN && q.isNaN) => original
      case (DockNode.Column(r, a, b), DockNode.Column(q, c, d)) if (a eq c) && (b eq d) && (r == q || r.isNaN && q.isNaN) => original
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
      drawRect(splitter, faded(theme.colors.accent, 0.4f))
    } else if((bits & Hovered) != 0) drawRect(splitter, theme.colors.hover)
    r
  }

  private def tabWidth(name: String): Float = TextMetrics.width(name, theme.metrics.fontSize) + theme.metrics.padding * 3

  private def placeSlot(dockId: Long, st: Docking.DockState, slot: DockNode.Slot, box: Box, path: Long): DockNode = {
    val m = theme.metrics
    val c = theme.colors
    st.placeSlot(path, box, slot)
    if(slot.panels.isEmpty) slot
    else {
      var selected = slot.selected.max(0).min(slot.panels.length - 1)
      var panels = slot.panels
      val slotId = hashLong(dockId, path)
      val content =
        if(!slot.tabs) box
        else {
          val bar = box.topPart(m.tabHeight)
          drawRect(bar, c.panelDark)
          var total = 0f
          var i = 0
          while(i < panels.length) { total += tabWidth(panels(i)) + px(1f); i += 1 }
          // Too narrow for its tabs: they scroll, and a button lists them.
          val overflow = total > bar.width + 0.5f
          val listBox = if(overflow) Box(bar.right - m.tabHeight, bar.y, m.tabHeight, bar.height) else Box.Empty
          val strip = if(overflow) bar.withoutRight(m.tabHeight) else bar
          val scroll = st.tabScroll.getOrElseUpdate(path, new Docking.TabScroll)
          if(overflow) {
            if(mouseIn(bar) && !wheelTaken && (wheelY != 0f || wheelX != 0f)) {
              scroll.offset += wheelY + wheelX
              wheelTaken = true
            }
            // The selected tab in sight, when the selection changes.
            if(scroll.selected != selected || scroll.count != panels.length) {
              var x0 = 0f
              var k = 0
              while(k < selected) { x0 += tabWidth(panels(k)) + px(1f); k += 1 }
              val x1 = x0 + tabWidth(panels(selected))
              if(x0 < scroll.offset) scroll.offset = x0
              if(x1 > scroll.offset + strip.width) scroll.offset = x1 - strip.width
            }
            scroll.offset = scroll.offset.min(total - strip.width).max(0f)
          } else scroll.offset = 0f
          scroll.selected = selected
          scroll.count = panels.length
          var x = strip.x - scroll.offset
          var reorder = -1
          var reorderTo = -1
          pushClip(strip)
          i = 0
          while(i < panels.length) {
            val name = panels(i)
            val w = tabWidth(name)
            val tab = Box(x, bar.y, w, bar.height)
            val id = hashString(slotId, name)
            val bits = behavior(id, tab)
            if((bits & Pressed) != 0) selected = i
            if((bits & Held) != 0) {
              keepActive()
              val farX = (mouseX - pressX(0)).abs > theme.dragThreshold * 2
              val farY = (mouseY - pressY(0)).abs > theme.dragThreshold * 2
              val inBar = mouseY >= bar.y && mouseY < bar.bottom && mouseX >= strip.x && mouseX < strip.right
              // Along the row of tabs it reorders; out of it, the tab goes
              // to another slot.
              if(dragPayloadValue == null && (farX || farY) && !inBar) beginDrag(DockPanelDrag(dockId, name), name)
            }
            if(activeId != 0L && activeId != id && dragPayloadValue == null && tab.contains(mouseX, mouseY) && buttonDown(0)) {
              var k = 0
              while(k < panels.length) {
                if(k != i && activeId == hashString(slotId, panels(k))) { reorder = k; reorderTo = i }
                k += 1
              }
            }
            // A right click opens the menu of the tab.
            if(mouseIn(tab) && buttonPressed(1) && !pressTaken) {
              pressTaken = true
              st.menuPanel = name
              val _ = openPopupId(hashLong(dockId, 0x6d), modal = false)
            }
            if(i == selected) {
              drawRoundRect(tab.x, tab.y, tab.width, tab.height + m.cornerRadius, c.panel, null)
              drawRect(tab.x, tab.y, tab.width, m.accentWidth, c.accent)
            } else if((bits & Hovered) != 0) drawRoundRect(tab.x, tab.y, tab.width, tab.height + m.cornerRadius, c.hover, null)
            drawTextFit(tab, name, if(i == selected) c.text else c.textDim, m.padding * 1.5f)
            x += w + px(1f)
            i += 1
          }
          popClip()
          if(reorder >= 0) {
            val moved = panels(reorder)
            val selectedName = panels(selected)
            panels = panels.patch(reorder, Nil, 1).patch(reorderTo, List(moved), 0)
            selected = panels.indexOf(selectedName)
          }
          if(overflow) {
            val listId = hashLong(slotId, 0x4c)
            val bits = behavior(listId, listBox)
            if((bits & Hovered) != 0) drawRoundRect(listBox.inset(px(2f)), c.hover)
            drawIcon(Icon.ChevronDown, listBox, c.textDim)
            if((bits & Pressed) != 0) {
              val p = openPopupId(hashLong(listId, 0x70), modal = false)
              p.anchor = listBox
              p.openX = listBox.x
              p.openY = listBox.bottom
            }
            val popupId = hashLong(listId, 0x70)
            if(popupIndex(popupId) >= 0) {
              val _ = popupMenuId(popupId) { menu =>
                var k = 0
                while(k < panels.length) {
                  if(withId(k)(menu.item(panels(k), "", enabled = true, checked = Some(k == selected)))) selected = k
                  k += 1
                }
              }
            }
          }
          box.withoutTop(m.tabHeight)
        }
      drawRect(content, c.panel)
      st.placePanel(panels(selected), content)
      // What a dragged tab would do here.
      dragPayloadValue match {
        case DockPanelDrag(`dockId`, name) if mouseIn(box) && !panels.contains(name) =>
          drawFrame(box, c.accent, m.accentWidth)
        case _ => ()
      }
      if(selected != slot.selected || (panels ne slot.panels)) slot.copy(panels = panels, selected = selected) else slot
    }
  }

  // The menu of a tab: where to move its panel.
  private def tabMenu(dockId: Long, st: Docking.DockState): Unit = {
    val menuId = hashLong(dockId, 0x6d)
    if(popupIndex(menuId) >= 0 && st.menuPanel != null) {
      val name = st.menuPanel
      val _ = popupMenuId(menuId) { menu =>
        val here = Docking.slotOf(st.layout, name)
        Docking.slotNames(st.layout).foreach { (path, title) =>
          if(withId(path)(menu.item("Move to " + title, "", enabled = !here.contains(path), checked = None)))
            st.layout = Docking.moveToPath(st.layout, name, path)
        }
      }
    }
  }

  // A tab dropped on another slot moves its panel there, selected.
  private def acceptPanelDrop(dockId: Long, st: Docking.DockState): Unit = droppedPayload match {
    case DockPanelDrag(`dockId`, name) if !dropTaken =>
      st.slotPlaces.valuesIterator.foreach { place =>
        if(!dropTaken && place.frame == frameCount && place.box.contains(mouseX, mouseY) && layerHovered &&
            !place.slot.panels.contains(name)) {
          dropTaken = true
          st.layout = Docking.move(st.layout, name, place.slot)
        }
      }
    case _ => ()
  }
}

object Docking {
  private[gui] final class TabScroll {
    var offset = 0f
    var selected = -1
    var count = 0
  }

  // Where a panel or a slot was placed, and in which frame: kept from frame to
  // frame, so placing allocates nothing.
  private[gui] final class Place {
    var box: Box = Box.Empty
    var slot: DockNode.Slot = null
    var frame = -1L
  }

  private[gui] final class DockState(var layout: DockNode) {
    /** The layout the dock space started from, where panels find their slot. */
    var initial: DockNode = null
    var frame = 0L
    val panelPlaces = mutable.HashMap.empty[String, Place]
    val slotPlaces = mutable.HashMap.empty[Long, Place]

    def placePanel(name: String, box: Box): Unit = {
      val p = panelPlaces.getOrElseUpdate(name, new Place)
      p.box = box
      p.frame = frame
    }

    def placeSlot(path: Long, box: Box, slot: DockNode.Slot): Unit = {
      val p = slotPlaces.getOrElseUpdate(path, new Place)
      p.box = box
      p.slot = slot
      p.frame = frame
    }

    /** Where the panel shows in this frame, or null. */
    def boxOf(name: String): Box = {
      val p = panelPlaces.getOrElse(name, null)
      if(p != null && p.frame == frame) p.box else null
    }
    val tabScroll = mutable.HashMap.empty[Long, TabScroll]
    /** The panel whose tab menu is open. */
    var menuPanel: String = null
    private var knownLayout: DockNode = null
    private val known = mutable.HashSet.empty[String]

    def ensureDocked(name: String): Unit = {
      if(knownLayout ne layout) {
        known.clear()
        known ++= DockNode.panels(layout)
        knownLayout = layout
      }
      if(!known.contains(name)) layout = dock(layout, initial, name)
    }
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
      if(s eq target) s.copy(panels = s.panels.filterNot(_ == panel) :+ panel, selected = s.panels.count(_ != panel))
      else if(s.panels.contains(panel)) {
        val rest = s.panels.filterNot(_ == panel)
        s.copy(panels = rest, selected = s.selected.min(rest.length - 1).max(0))
      } else s
  }

  /** The slot at a path of the tree: 1 for the root, then twice it for the
    * left or top child, twice plus one for the right or bottom one.
    */
  def slotAt(node: DockNode, path: Long): Option[DockNode.Slot] = {
    def walk(n: DockNode, at: Long): Option[DockNode.Slot] = n match {
      case s: DockNode.Slot => if(at == path) Some(s) else None
      case DockNode.Row(_, a, b) => walk(a, at * 2).orElse(walk(b, at * 2 + 1))
      case DockNode.Column(_, a, b) => walk(a, at * 2).orElse(walk(b, at * 2 + 1))
    }
    walk(node, 1L)
  }

  /** The path of the slot that has `panel`, if any. */
  def slotOf(node: DockNode, panel: String): Option[Long] = {
    def walk(n: DockNode, at: Long): Option[Long] = n match {
      case s: DockNode.Slot => if(s.panels.contains(panel)) Some(at) else None
      case DockNode.Row(_, a, b) => walk(a, at * 2).orElse(walk(b, at * 2 + 1))
      case DockNode.Column(_, a, b) => walk(a, at * 2).orElse(walk(b, at * 2 + 1))
    }
    walk(node, 1L)
  }

  /** The layout with `panel` moved to the end of the slot at `path`, selected.
    * The slot may be empty: it takes room again.
    */
  def moveToPath(node: DockNode, panel: String, path: Long): DockNode =
    slotAt(node, path).fold(node)(target => move(node, panel, target))

  /** The slots with tabs, by path, named by where they are in the window, as
    * the docks of Godot are: "Left Top", "Left Bottom", "Bottom", "Right".
    * Empty slots are named where they would be.
    */
  def slotNames(node: DockNode): Vector[(Long, String)] = {
    val out = Vector.newBuilder[(Long, String)]
    def walk(n: DockNode, at: Long, x: Float, y: Float, w: Float, h: Float): Unit = n match {
      case s: DockNode.Slot =>
        if(s.tabs) {
          val cx = x + w / 2f
          val cy = y + h / 2f
          val horizontal = if(cx < 0.34f) "Left" else if(cx > 0.66f) "Right" else ""
          val vertical = if(h > 0.75f) "" else if(cy < 0.5f) "Top" else "Bottom"
          val name = Seq(horizontal, vertical).filter(_.nonEmpty).mkString(" ")
          out += at -> (if(name.isEmpty) "Center" else name)
        }
      case DockNode.Row(r, a, b) =>
        val q = if(r.isNaN) 0.5f else r.max(0f).min(1f)
        walk(a, at * 2, x, y, w * q, h)
        walk(b, at * 2 + 1, x + w * q, y, w * (1f - q), h)
      case DockNode.Column(r, a, b) =>
        val q = if(r.isNaN) 0.5f else r.max(0f).min(1f)
        walk(a, at * 2, x, y, w, h * q)
        walk(b, at * 2 + 1, x, y + h * q, w, h * (1f - q))
    }
    walk(node, 1L, 0f, 0f, 1f, 1f)
    // Names given twice are told apart by their order.
    val all = out.result()
    all.zipWithIndex.map { case ((path, name), i) =>
      val same = all.take(i).count(_._2 == name)
      path -> (if(same == 0 && all.count(_._2 == name) == 1) name else s"$name ${same + 1}")
    }
  }

  /** The layout with a panel that is in no slot docked where it is in the
    * `initial` layout: in the slot that has a panel of its slot there, or
    * else in the first slot with tabs.
    */
  def dock(node: DockNode, initial: DockNode, panel: String): DockNode = {
    val companions: Vector[String] =
      if(initial == null) Vector.empty
      else slotOf(initial, panel).flatMap(slotAt(initial, _)).fold(Vector.empty[String])(_.panels.filterNot(_ == panel))
    def all(n: DockNode, at: Long): Vector[(Long, DockNode.Slot)] = n match {
      case s: DockNode.Slot => Vector(at -> s)
      case DockNode.Row(_, a, b) => all(a, at * 2) ++ all(b, at * 2 + 1)
      case DockNode.Column(_, a, b) => all(a, at * 2) ++ all(b, at * 2 + 1)
    }
    val slots = all(node, 1L)
    val target = slots.find(_._2.panels.exists(companions.contains))
      .orElse(slots.find(_._2.tabs))
      .orElse(slots.headOption)
    target.fold(node) { (_, slot) =>
      def put(n: DockNode): DockNode = n match {
        case s: DockNode.Slot => if(s eq slot) s.copy(panels = s.panels :+ panel) else s
        case DockNode.Row(r, a, b) => DockNode.Row(r, put(a), put(b))
        case DockNode.Column(r, a, b) => DockNode.Column(r, put(a), put(b))
      }
      put(node)
    }
  }
}
