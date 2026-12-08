package sgl.editor.gui

import scala.collection.mutable

import sgl.Input.Keys
import sgl.render.Color

/** Where rows are dropped, relative to the row under the mouse: in the
  * upper quarter, above it; in the lower quarter, below it; between, onto it.
  */
enum DropPosition {
  case Above, Onto, Below
}

/** Rows of a tree dropped on rows of the same tree.
  *
  * @param keys the rows dragged, in the order they are shown.
  * @param target the row dropped on, or `None` for the empty space below
  *   the last row.
  */
final case class TreeDrop[K](keys: Vector[K], target: Option[K], position: DropPosition)

/** Something dragged from another widget and dropped on rows of a tree. */
final case class TreePayloadDrop[K](payload: Any, target: Option[K], position: DropPosition)

/** What a tree drags: rows of the tree of that identifier. Another tree, or a
  * viewport, receives it through `Gui.acceptDrop`.
  */
final case class TreeRows(treeId: Long, keys: Vector[Any])

/** A tree of rows, Godot's `Tree` as the scene and file docks use it, and its
  * state: which rows are open and selected, the scrolling, a rename, a drag.
  * Made by [[Gui.tree]], which calls `body` with it in every frame to declare
  * the rows.
  *
  * Rows are declared in the order they are shown, with their depth: the
  * caller walks its own tree, and goes into the children of a row when
  * [[row]] says it is open.
  *
  * {{{
  * val scene = gui.tree[NodePath]("scene") { t =>
  *   def walk(node: Node, depth: Int): Unit = {
  *     if(t.row(node.path, node.name, depth, hasChildren = node.children.nonEmpty, defaultOpen = depth == 0)) {
  *       if(t.button("V", "Toggle visibility")) node.visible = !node.visible
  *       node.children.foreach(walk(_, depth + 1))
  *     } else if(t.button("V", "Toggle visibility")) node.visible = !node.visible
  *   }
  *   walk(root, 0)
  * }
  * scene.renamed.foreach((path, name) => commands.run(Rename(path, name)))
  * scene.dropped.foreach(drop => commands.run(Reparent(drop.keys, drop.target, drop.position)))
  * }}}
  *
  * Only the rows in sight are drawn: a row out of sight costs a lookup of
  * whether it is open, so tens of thousands of rows are fine.
  *
  * With the mouse: a click selects a row, Ctrl+click adds or removes it,
  * Shift+click selects from the last one clicked; the arrow opens and closes
  * it; a double click activates it, and renames it if the tree allows; a
  * right click selects it and asks for a context menu ([[contextRequested]]);
  * rows are dragged onto, above or below other rows ([[dropped]]). With the
  * keyboard, once the tree has it: Up and Down move the selection (with
  * Shift, extend it), Left closes a row or goes to its parent, Right opens
  * it or goes to its first child, Home and End, F2 renames, Enter activates.
  *
  * What happened is told until the next frame: [[selectionChanged]],
  * [[activated]], [[renamed]], [[dropped]], [[payloadDropped]],
  * [[contextRequested]], [[toggled]].
  */
final class TreeView[K] private[gui] (val id: Long, gui: Gui) {
  import GuiCore._

  // Kept from frame to frame.
  private val openKeys = mutable.HashMap.empty[Any, Boolean]
  private val selectedKeys = mutable.LinkedHashSet.empty[Any]
  private var anchorKey: Any = null
  private var cursorKey: Any = null
  private[gui] val scroll = new ScrollState
  private var renamingKey: Any = null
  private var renameStarted = false
  private var pressedKey: Any = null
  private var pressedWasSelected = false
  private var pressX = 0f
  private var pressY = 0f
  private var dragging = false
  private var dragKeys: Vector[Any] = Vector.empty
  private var dropKey: Any = null
  private var dropOnEmpty = false
  private var dropPosition = DropPosition.Onto
  private var scrollToKey: Any = null
  private var buttonsWidth = 0f
  private var buttonsWidthNext = 0f
  // The buttons of each row in the last frame: a label is cut only by the
  // buttons of its own row, as in Godot.
  private val rowButtons = mutable.HashMap.empty[Any, Int]
  private var contentWidthNext = 0f
  // The keys of the rows over each depth while rows are declared, and the
  // last known parent of the selected rows and of their ancestors: a row
  // that is not declared again is gone when its parent is open.
  private var ancestors = new Array[Any](32)
  private val parentOf = mutable.HashMap.empty[Any, Any]
  private var seenSelected = 0
  // While rows are declared during a drag: the depth of the dragged row whose
  // subtree they are in, or -1. Nothing is dropped inside what is dragged.
  private var insideDragDepth = -1
  private var dropInvalid = false

  // The rows of this frame and of the last one, in order.
  private var rows = mutable.ArrayBuffer.empty[Any]
  private var prevRows = mutable.ArrayBuffer.empty[Any]
  private var depths = new Array[Int](256)
  private var hasChildrenFlags = new Array[Boolean](256)
  private var openFlags = new Array[Boolean](256)

  // The frame being drawn.
  private[gui] var view: Box = Box.Empty
  private[gui] var outer: Box = Box.Empty
  private var rowHeight = 0f
  private[gui] var multiSelect = true
  private[gui] var renameOnDoubleClick = true
  private[gui] var dragEnabled = true
  private[gui] var pruneSelection = true
  private var lastVisible = false
  private var lastBox: Box = Box.Empty
  private var lastKey: Any = null
  private var buttonsOnRow = 0
  private var candidateKey: Any = null
  private var candidateDouble = false

  // What happened in this frame.
  private var selectionChangedFlag = false
  private var activatedKey: Option[K] = None
  private var renamedTo: Option[(K, String)] = None
  private var droppedRows: Option[TreeDrop[K]] = None
  private var droppedPayload: Option[TreePayloadDrop[K]] = None
  private var contextKey: Option[K] = None
  private var contextOnEmpty = false
  private var toggledKey: Option[K] = None

  private def rowsId: Long = hashLong(id, 0x52)
  private val NoParent: AnyRef = new Object
  private def renameId: Long = hashLong(id, 0x4e)

  // ---------------------------------------------------------------------------
  // Rows

  /** Declares the next row. Returns whether it is open: whether its children
    * are to be declared after it, one level deeper.
    *
    * @param key what tells the row apart from all others of the tree, for
    *   all the frames it is shown: a path, an identifier.
    * @param depth 0 for the roots.
    * @param defaultOpen whether it is open until the user says otherwise.
    * @param color of its label, the theme's text color by default.
    * @param icon shown before its label, such as the glyph of a node type.
    */
  def row(key: K, label: String, depth: Int, hasChildren: Boolean = false, defaultOpen: Boolean = false, color: Color = null,
      icon: Icon = null): Boolean = {
    resolveCandidate()
    val m = gui.theme.metrics
    val c = gui.theme.colors
    val index = rows.length
    var open = hasChildren && openKeys.getOrElse(key, defaultOpen)
    ensureRows(index + 1)
    rows += key
    depths(index) = depth
    hasChildrenFlags(index) = hasChildren
    lastKey = key
    if(index > 0 && lastVisible) rowButtons(rows(index - 1)) = buttonsOnRow
    buttonsOnRow = 0
    // Where it is in the tree, for the selection and for drops.
    if(depth >= ancestors.length) ancestors = java.util.Arrays.copyOf(ancestors.asInstanceOf[Array[AnyRef]], (depth + 1) * 2).asInstanceOf[Array[Any]]
    ancestors(depth) = key
    val selected = selectedKeys.contains(key)
    if(selected) {
      seenSelected += 1
      var d = depth
      while(d >= 0) {
        val parent = if(d > 0) ancestors(d - 1) else null
        val at = ancestors(d)
        if(parentOf.getOrElse(at, NoParent) != parent) {
          if(parentOf.size > 4096) parentOf.clear()
          parentOf(at) = parent
        }
        d -= 1
      }
    }
    if(dragging) {
      if(insideDragDepth >= 0 && depth <= insideDragDepth) insideDragDepth = -1
      if(insideDragDepth < 0 && dragKeys.contains(key)) insideDragDepth = depth
    }
    val insideDragged = dragging && insideDragDepth >= 0 && insideDragDepth < depth
    val y = view.y + index * rowHeight - scroll.offset
    lastVisible = y + rowHeight > view.y && y < view.bottom
    if(lastVisible) {
      val box = Box(view.x, y, view.width, rowHeight)
      lastBox = box
      val hovered = gui.mouseIn(box) && (gui.activeId == 0L || gui.activeId == rowsId)
      if(selected) {
        gui.drawRect(box, if(gui.focusedId == id) c.selection else gui.faded(c.selection, c.selection.alpha * 0.6f))
        if(gui.focusedId == id && cursorKey == key) gui.drawFrame(box, gui.faded(c.accent, 0.6f))
      } else if(hovered && !dragging) gui.drawRect(box, c.hover)

      val indentX = view.x + m.padding / 2f + depth * m.indent - scroll.offsetX
      val arrowBox = Box(indentX, y, m.indent, rowHeight)
      if(hasChildren) gui.drawArrow(arrowBox.centerX, arrowBox.centerY, m.fontSize * 0.5f, open, c.textDim)
      val iconRoom = if(icon != null) m.iconSize + gui.px(4f) else 0f
      if(icon != null) gui.drawIcon(icon, arrowBox.right + gui.px(2f), y + (rowHeight - m.iconSize) / 2f, m.iconSize)
      val ownButtons = rowButtons.get(key).fold(buttonsWidth)(n => if(n == 0) 0f else n * rowHeight + m.padding)
      val labelBox = Box(arrowBox.right + gui.px(2f) + iconRoom, y,
        (box.right - arrowBox.right - gui.px(2f) - iconRoom - ownButtons).max(0f), rowHeight)
      if(scroll.horizontal) {
        val natural = labelBox.x + TextMetrics.width(label, m.fontSize) + m.padding + buttonsWidth - view.x + scroll.offsetX
        contentWidthNext = contentWidthNext.max(natural)
      }

      if(renamingKey == key) renameRow(key, label, labelBox)
      else {
        val text = TextMetrics.ellipsize(label, labelBox.width - m.padding, m.fontSize)
        gui.drawTextIn(labelBox, text, if(color == null) c.text else color, 0f)
      }

      if(hovered && gui.buttonPressed(0) && !gui.pressTaken) {
        if(hasChildren && arrowBox.contains(gui.mouseX, gui.mouseY)) {
          gui.pressTaken = true
          open = !open
          openKeys(key) = open
          toggledKey = Some(key)
          gui.setFocus(id, byKeyboard = false)
        } else {
          candidateKey = key
          candidateDouble = gui.clickCount(0) >= 2
        }
      }
      if(hovered && gui.buttonPressed(1) && !gui.pressTaken) {
        gui.pressTaken = true
        if(!selected) selectOnly(key)
        cursorKey = key
        contextKey = Some(key)
        gui.setFocus(id, byKeyboard = false)
      }

      // Where rows dragged over this one would go.
      // Into what is dragged (above, onto or below one of its descendants),
      // nothing goes: it is shown refused.
      if((dragging || externalDrag) && box.contains(gui.mouseX, gui.mouseY) && gui.layerHovered) {
        val f = (gui.mouseY - y) / rowHeight
        val position = if(f < 0.25f) DropPosition.Above else if(f > 0.75f) DropPosition.Below else DropPosition.Onto
        if(dragging && (dragKeys.contains(key) || insideDragged)) {
          dropKey = null
          dropInvalid = insideDragged
        } else {
          dropKey = key
          dropPosition = position
        }
        val t = gui.px(2f)
        if(dropKey != null) position match {
          case DropPosition.Above => gui.drawRect(labelBox.x, y, box.right - labelBox.x, t, c.accent)
          case DropPosition.Below => gui.drawRect(labelBox.x, y + rowHeight - t, box.right - labelBox.x, t, c.accent)
          case DropPosition.Onto => gui.drawFrame(box, c.accent)
        }
        else if(insideDragged) gui.drawFrame(box, gui.faded(c.error, 0.6f))
      }
    }
    openFlags(index) = open
    open
  }

  /** A small button at the right end of the last row declared, before those
    * declared after it on the same row, as Godot's visibility and script
    * buttons. Returns whether it was clicked. Does nothing for a row out of
    * sight.
    *
    * @param on draws it in the accent color, for a state that is on.
    * @param icon drawn instead of the text, such as Godot's eye.
    */
  def button(text: String, tooltip: String = "", on: Boolean = false, icon: Icon = null): Boolean = {
    if(!lastVisible) false
    else {
      val m = gui.theme.metrics
      val c = gui.theme.colors
      buttonsOnRow += 1
      val w = rowHeight
      val box = Box(lastBox.right - buttonsOnRow * w - m.padding / 2f, lastBox.y, w, rowHeight)
      buttonsWidthNext = buttonsWidthNext.max(buttonsOnRow * w + m.padding)
      val bid = hashLong(hashLong(id, lastKey.##.toLong), buttonsOnRow.toLong)
      val bits = gui.behavior(bid, box)
      if((bits & (Hovered | Held)) != 0) gui.drawRoundRect(box.inset(gui.px(2f)), c.hover)
      if(icon != null) gui.drawIcon(icon, box, if(on) c.accent else c.textDim)
      else gui.drawTextCentered(box, text, if(on) c.accent else c.textDim)
      if(tooltip.nonEmpty) gui.tooltip(tooltip)
      (bits & Clicked) != 0
    }
  }

  // ---------------------------------------------------------------------------
  // State

  def isOpen(key: K): Boolean = openKeys.getOrElse(key, false)
  def setOpen(key: K, open: Boolean): Unit = openKeys(key) = open

  def isSelected(key: K): Boolean = selectedKeys.contains(key)

  /** The selected rows, in the order they were selected. */
  def selection: Vector[K] = selectedKeys.toVector.asInstanceOf[Vector[K]]

  /** The row the keyboard is on, if any. */
  def cursor: Option[K] = Option(cursorKey).asInstanceOf[Option[K]]

  /** Selects only this row, as a click would, without telling it as a change. */
  def select(key: K): Unit = {
    selectedKeys.clear()
    selectedKeys += key
    anchorKey = key
    cursorKey = key
  }

  def setSelection(keys: Iterable[K]): Unit = {
    selectedKeys.clear()
    selectedKeys ++= keys
    anchorKey = keys.headOption.orNull
    cursorKey = anchorKey
  }

  def clearSelection(): Unit = {
    selectedKeys.clear()
    anchorKey = null
    cursorKey = null
  }

  /** Starts renaming a row: its label becomes a text field, selected. */
  def startRename(key: K): Unit = {
    renamingKey = key
    renameStarted = false
  }

  def isRenaming: Boolean = renamingKey != null

  /** Scrolls to show the row, from the next frame. */
  def scrollTo(key: K): Unit = scrollToKey = key

  /** The rows declared in the last frame. */
  def rowCount: Int = prevRows.length

  // ---------------------------------------------------------------------------
  // What happened in this frame

  /** The selection changed by a click or a key. */
  def selectionChanged: Boolean = selectionChangedFlag
  /** A row was double clicked, or Enter pressed on it: open it. */
  def activated: Option[K] = activatedKey
  /** A row was renamed to a text that is not empty and not its label. */
  def renamed: Option[(K, String)] = renamedTo
  /** Rows of this tree were dropped. */
  def dropped: Option[TreeDrop[K]] = droppedRows
  /** Something dragged from another widget was dropped on the rows. */
  def payloadDropped: Option[TreePayloadDrop[K]] = droppedPayload
  /** A row was right clicked: it is selected, and the caller opens a menu. */
  def contextRequested: Option[K] = contextKey
  /** The empty space under the rows was right clicked. */
  def contextRequestedOnEmpty: Boolean = contextOnEmpty
  /** A row was opened or closed with its arrow or a key. */
  def toggled: Option[K] = toggledKey

  // ---------------------------------------------------------------------------
  // The frame

  // Something from elsewhere is dragged, or dropped in this frame.
  private def externalDrag: Boolean =
    !dragging && (gui.dragPayloadValue != null || (gui.droppedPayload != null && !gui.dropTaken))

  private def ensureRows(n: Int): Unit = if(n > depths.length) {
    val size = (depths.length * 2).max(n)
    depths = java.util.Arrays.copyOf(depths, size)
    hasChildrenFlags = java.util.Arrays.copyOf(hasChildrenFlags, size)
    openFlags = java.util.Arrays.copyOf(openFlags, size)
  }

  private[gui] def begin(outerBox: Box): Unit = {
    outer = outerBox
    view = gui.scrollView(outerBox, scroll)
    rowHeight = gui.theme.metrics.treeRowHeight
    val swap = prevRows
    prevRows = rows
    rows = swap
    rows.clear()
    candidateKey = null
    lastVisible = false
    buttonsWidth = buttonsWidthNext
    buttonsWidthNext = 0f
    contentWidthNext = 0f
    seenSelected = 0
    insideDragDepth = -1
    dropInvalid = false
    selectionChangedFlag = false
    activatedKey = None
    renamedTo = None
    droppedRows = None
    droppedPayload = None
    contextKey = None
    contextOnEmpty = false
    toggledKey = None
    dropKey = null
    dropOnEmpty = false
  }

  private def selectOnly(key: Any): Unit = {
    if(!(selectedKeys.size == 1 && selectedKeys.contains(key))) selectionChangedFlag = true
    selectedKeys.clear()
    selectedKeys += key
    anchorKey = key
  }

  private def indexIn(keys: mutable.ArrayBuffer[Any], key: Any): Int = if(key == null) -1 else keys.indexOf(key)

  private def selectRange(keys: mutable.ArrayBuffer[Any], to: Any): Unit = {
    val a = indexIn(keys, anchorKey)
    val b = indexIn(keys, to)
    if(a < 0 || b < 0) selectOnly(to)
    else {
      selectedKeys.clear()
      var i = a.min(b)
      while(i <= a.max(b)) { selectedKeys += keys(i); i += 1 }
      selectionChangedFlag = true
    }
  }

  // The press on a row waits for the buttons of the row, which take it first.
  private def resolveCandidate(): Unit = {
    if(candidateKey != null) {
      val key = candidateKey
      candidateKey = null
      if(!gui.pressTaken) {
        gui.pressTaken = true
        gui.setActive(rowsId, 0)
        gui.setFocus(id, byKeyboard = false)
        pressedKey = key
        pressX = gui.mouseX
        pressY = gui.mouseY
        pressedWasSelected = false
        val mods = gui.modifiers
        if(candidateDouble) {
          selectOnly(key)
          activatedKey = Some(key.asInstanceOf[K])
          if(renameOnDoubleClick) startRename(key.asInstanceOf[K])
          pressedKey = null
        } else if(multiSelect && (mods & Modifiers.Ctrl) != 0) {
          if(selectedKeys.contains(key)) selectedKeys -= key else selectedKeys += key
          anchorKey = key
          selectionChangedFlag = true
        } else if(multiSelect && (mods & Modifiers.Shift) != 0) {
          // The rows of the last frame have the anchor even when it is
          // declared after this one.
          selectRange(if(indexIn(rows, anchorKey) >= 0) rows else prevRows, key)
        } else if(selectedKeys.contains(key)) {
          // Maybe the start of a drag of all the selection: select only this
          // one on the release.
          pressedWasSelected = true
        } else selectOnly(key)
        cursorKey = key
      }
    }
  }

  private def renameRow(key: Any, label: String, box: Box): Unit = {
    val m = gui.theme.metrics
    if(!renameStarted) {
      gui.setFocus(renameId, byKeyboard = true)
      renameStarted = true
    }
    val field = Box(box.x - 2f, box.y + 1f, box.width.max(m.rowHeight * 4), box.height - 2f)
    val text = gui.editText(renameId, field, label, "", live = false, selectAllOnFocus = true)
    gui.textEnded match {
      case TextEnded.Submitted | TextEnded.FocusLost | TextEnded.Tabbed =>
        if(text.nonEmpty && text != label) renamedTo = Some((key.asInstanceOf[K], text))
        renamingKey = null
        // Back to the tree, as in Godot, unless the keyboard went elsewhere.
        if(gui.textEnded == TextEnded.Submitted) gui.setFocus(id, byKeyboard = false)
      case TextEnded.Cancelled =>
        renamingKey = null
        gui.setFocus(id, byKeyboard = false)
      case _ =>
        if(gui.focusedId != renameId && renameStarted && gui.focusGainedFrame != gui.frameCount) renamingKey = null
    }
  }

  private[gui] def end(): Unit = {
    resolveCandidate()
    val m = gui.theme.metrics
    val count = rows.length
    if(count > 0 && lastVisible) rowButtons(rows(count - 1)) = buttonsOnRow
    if(rowButtons.size > 4 * count + 64) rowButtons.filterInPlace((k, _) => rows.contains(k))
    val content = count * rowHeight

    // Holding a row: a drag once the mouse moves far enough.
    if(gui.activeId == rowsId && pressedKey != null) {
      if(!dragging && dragEnabled && ((gui.mouseX - pressX).abs > gui.theme.dragThreshold || (gui.mouseY - pressY).abs > gui.theme.dragThreshold)) {
        dragging = true
        dragKeys =
          if(selectedKeys.contains(pressedKey)) rows.filter(selectedKeys.contains).toVector
          else Vector(pressedKey)
        val label = if(dragKeys.length == 1) "1 item" else s"${dragKeys.length} items"
        gui.beginDrag(TreeRows(id, dragKeys), label)
      }
      if(dragging) {
        // Near the edges, it scrolls.
        if(gui.mouseY < view.y + rowHeight / 2f) scroll.offset -= rowHeight / 2f
        else if(gui.mouseY > view.bottom - rowHeight / 2f) scroll.offset += rowHeight / 2f
      }
    }
    if((dragging || externalDrag) && view.contains(gui.mouseX, gui.mouseY) && gui.layerHovered &&
        gui.mouseY >= view.y + count * rowHeight - scroll.offset) {
      dropOnEmpty = true
      dropKey = null
    }
    if(dropInvalid && dropKey == null && !dropOnEmpty) gui.wantCursor(CursorShape.Forbidden)
    if(gui.activeId == rowsId && gui.buttonReleased(0)) {
      gui.clearActive()
      if(dragging) {
        // The window losing the mouse ends a drag without a drop.
        if((dropKey != null || dropOnEmpty) && !gui.windowFocusLost) {
          droppedRows = Some(TreeDrop(dragKeys.asInstanceOf[Vector[K]], Option(dropKey).asInstanceOf[Option[K]],
            if(dropOnEmpty) DropPosition.Onto else dropPosition))
          gui.dropTaken = true
        }
        dragging = false
        dragKeys = Vector.empty
      } else if(pressedWasSelected && pressedKey != null) selectOnly(pressedKey)
      pressedKey = null
      dropKey = null
    } else if(gui.activeId != rowsId && dragging) {
      // The drag ended elsewhere.
      dragging = false
      dragKeys = Vector.empty
    }
    if(gui.activeId == rowsId) gui.keepActive()
    // Something from elsewhere dropped on the rows.
    if(gui.droppedPayload != null && !gui.dropTaken && view.contains(gui.mouseX, gui.mouseY) && gui.layerHovered &&
        (dropKey != null || dropOnEmpty)) {
      gui.dropTaken = true
      droppedPayload = Some(TreePayloadDrop(gui.droppedPayload, Option(dropKey).asInstanceOf[Option[K]],
        if(dropOnEmpty) DropPosition.Onto else dropPosition))
    }

    // A press or a right click on the empty space under the rows.
    if(gui.mouseIn(view) && gui.mouseY >= view.y + count * rowHeight - scroll.offset) {
      if(gui.buttonPressed(0) && !gui.pressTaken) {
        gui.pressTaken = true
        gui.setFocus(id, byKeyboard = false)
        if(selectedKeys.nonEmpty) selectionChangedFlag = true
        selectedKeys.clear()
      }
      if(gui.buttonPressed(1) && !gui.pressTaken) {
        gui.pressTaken = true
        gui.setFocus(id, byKeyboard = false)
        contextOnEmpty = true
      }
    }

    if(gui.focusedId == id && renamingKey == null) keyboard(count)
    if(renamingKey != null && renameStarted && indexIn(rows, renamingKey) < 0) renamingKey = null

    if(scrollToKey != null) {
      val at = indexIn(rows, scrollToKey)
      if(at >= 0) {
        val top = at * rowHeight
        if(top < scroll.offset) scroll.offset = top
        else if(top + rowHeight > scroll.offset + view.height) scroll.offset = top + rowHeight - view.height
      }
      scrollToKey = null
    }
    if(pruneSelection && seenSelected < selectedKeys.size) prune()
    if(scroll.horizontal) scroll.contentWidth = contentWidthNext
    gui.scrollFinish(id, outer, scroll, content + m.padding)
  }

  // Drops from the selection the rows that are gone: those not declared in
  // this frame whose parent was, open. Those under a closed row, or whose
  // parent is not known, are kept: closing a row keeps what is selected in
  // it, as the scene dock of Godot does.
  private def prune(): Unit = {
    val it = selectedKeys.iterator
    var gone: List[Any] = Nil
    while(it.hasNext) {
      val key = it.next()
      if(indexIn(rows, key) < 0 && isGone(key)) gone = key :: gone
    }
    if(gone.nonEmpty) {
      gone.foreach { key =>
        selectedKeys -= key
        parentOf -= key
        if(anchorKey == key) anchorKey = null
        if(cursorKey == key) cursorKey = null
      }
      selectionChangedFlag = true
    }
  }

  private def isGone(key: Any): Boolean = {
    var at = key
    // 0: not known yet, 1: gone, 2: kept.
    var result = 0
    var steps = 0
    while(result == 0 && steps < 256) {
      val parent = parentOf.getOrElse(at, NoParent)
      if(parent.asInstanceOf[AnyRef] eq NoParent) result = 2
      else if(parent == null) result = 1
      else {
        val i = indexIn(rows, parent)
        if(i >= 0) result = if(openFlags(i)) 1 else 2
        else at = parent
      }
      steps += 1
    }
    result == 1
  }

  // The keys of this frame, in order. Opening or closing a row changes the
  // rows of the next frame only: keys after it in the same frame are left.
  private def keyboard(count: Int): Unit = if(count > 0) {
    var at = indexIn(rows, cursorKey)
    def moveTo(index: Int, extend: Boolean): Unit = {
      val i = index.max(0).min(count - 1)
      val key = rows(i)
      if(extend && multiSelect) selectRange(rows, key) else selectOnly(key)
      cursorKey = key
      scrollToKey = key
      at = i
    }
    var stale = false
    var i = 0
    while(i < gui.events.length && !stale) {
      if(!gui.eventTaken(i)) gui.events(i) match {
        case GuiEvent.Key(key, true, echo) =>
          val mods = gui.eventModifiers(i)
          val shift = mods == Modifiers.Shift
          val plain = mods == 0
          var taken = true
          key match {
            case Keys.Down if plain || shift => moveTo(if(at < 0) 0 else at + 1, extend = shift)
            case Keys.Up if plain || shift => moveTo(if(at < 0) 0 else at - 1, extend = shift)
            case Keys.Home if plain || shift => moveTo(0, extend = shift)
            case Keys.End if plain || shift => moveTo(count - 1, extend = shift)
            case Keys.Left if plain && at >= 0 =>
              if(hasChildrenFlags(at) && openFlags(at)) {
                openKeys(rows(at)) = false
                toggledKey = Some(rows(at).asInstanceOf[K])
                stale = true
              } else {
                var parent = at - 1
                while(parent >= 0 && depths(parent) >= depths(at)) parent -= 1
                if(parent >= 0) moveTo(parent, extend = false)
              }
            case Keys.Right if plain && at >= 0 =>
              if(hasChildrenFlags(at) && !openFlags(at)) {
                openKeys(rows(at)) = true
                toggledKey = Some(rows(at).asInstanceOf[K])
                stale = true
              } else if(hasChildrenFlags(at) && at + 1 < count) moveTo(at + 1, extend = false)
            case Keys.F2 if plain && !echo && at >= 0 =>
              startRename(rows(at).asInstanceOf[K])
              stale = true
            case Keys.Enter | Keys.NumpadEnter if plain && !echo && at >= 0 =>
              activatedKey = Some(rows(at).asInstanceOf[K])
            case _ => taken = false
          }
          if(taken) gui.eventTaken(i) = true
        case _ => ()
      }
      i += 1
    }
  }
}

/** Trees of rows. */
trait Trees { this: Gui =>

  /** A tree of rows, `height` high (all that is left by default), that
    * scrolls. See [[TreeView]] for how rows are declared and what it tells.
    * The same view is returned every frame: read what it tells in the frame
    * it is returned in.
    *
    * @param multiSelect whether Ctrl and Shift select several rows.
    * @param renameOnDoubleClick whether a double click renames a row, as in
    *   the scene dock, or only activates it, as in the file dock.
    * @param draggable whether rows can be dragged.
    * @param horizontal whether it scrolls sideways, with Shift and the wheel
    *   or a bar, when its rows are wider than it: deep trees.
    * @param pruneSelection whether a selected row that is gone (not declared
    *   while its parent is declared and open) leaves the selection, which is
    *   then told as changed. A row under a closed one stays selected.
    */
  def tree[K](label: String, height: Float = Fill.Remaining, multiSelect: Boolean = true,
      renameOnDoubleClick: Boolean = true, draggable: Boolean = true, horizontal: Boolean = false,
      pruneSelection: Boolean = true)(body: TreeView[K] => Unit): TreeView[K] = {
    val id = widgetId(label)
    val t = state(id)(new TreeView[Any](id, this)).asInstanceOf[TreeView[K]]
    val outer = nextBox(remaining.width, height)
    t.multiSelect = multiSelect
    t.renameOnDoubleClick = renameOnDoubleClick
    t.dragEnabled = draggable
    t.pruneSelection = pruneSelection
    t.scroll.horizontal = horizontal
    focusable(id)
    drawRoundRect(outer, theme.colors.field)
    if(focusedId == id) drawFrame(outer, faded(theme.colors.accent, 0.35f))
    t.begin(outer)
    pushClip(t.view)
    pushId(id)
    try body(t)
    finally {
      popId()
      popClip()
    }
    t.end()
    item.reset(id, outer)
    t
  }
}
