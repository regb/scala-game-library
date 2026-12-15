package sgl.engine.scenetree

import scala.collection.mutable

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2

/** The controls' part of a tree, Godot's GUI input and layout of a
  * `Viewport`.
  *
  * Pointer input: after the `input` callbacks and before `unhandledInput`, a
  * pointer event goes to the topmost visible control under it whose
  * `mouseFilter` is not `Ignore`, in its own coordinates. A `Pass` control
  * hands it on to its parent controls; a `Stop` control, or one calling
  * `acceptEvent`, ends the event, which then does not reach
  * `unhandledInput` (a wheel event goes on past `Stop` controls until one
  * accepts it, as in Godot). A control that got a press gets the moves and
  * the release of that button or finger, even away from it. Touches go to
  * the controls under them; buttons take the first finger as Godot's
  * `emulate_mouse_from_touch` does, see [[emulatesMouse]]. A control that
  * cannot process (the tree is paused and it is pausable) gets nothing, but
  * still stops the events it would stop.
  *
  * Keyboard: the control with the keyboard focus (see [[Control.grabFocus]])
  * gets the key, text and action events. If it does not accept one,
  * `ui_focus_next` and `ui_focus_prev` (Tab, Shift+Tab) move the focus to
  * the next or previous control whose `focusMode` is `All`, in tree order,
  * and `ui_left`, `ui_right`, `ui_up` and `ui_down` to the nearest one that
  * way. These and `ui_accept`, `ui_select` and `ui_cancel` are declared in
  * the input map of every tree, as Godot's built-in actions.
  *
  * Layout: containers place their children before a frame, a drawing or a
  * pointer event, only when something of the layout changed since the last
  * time (a property, a child, a minimum size, a visibility, the size of the
  * viewport).
  */
final class Gui private[scenetree] (tree: SceneTree) {
  private var hoveredControl: Control | Null = null
  private var mouseFocus: Control | Null = null
  private val pressedButtons = mutable.LinkedHashSet.empty[MouseButtons.MouseButton]
  private val touchFocus = mutable.LinkedHashMap.empty[Int, Control]
  private var primaryTouch = -1
  private var keyFocus: Control | Null = null
  private var accepted = false
  private var dropping = false

  private var layoutDirty = true
  private var lastViewport: Vec2 | Null = null
  private val unstable = mutable.LinkedHashSet.empty[Control]
  private var layoutPasses = 0L

  Gui.defaultActions(tree.input)

  /** The control under the mouse. */
  def hovered: Option[Control] = alive(hoveredControl)

  /** The control that got the press of a mouse button now down. */
  def focused: Option[Control] = alive(mouseFocus)

  /** The control with the keyboard focus, Godot's `gui_get_focus_owner`. */
  def keyFocused: Option[Control] = alive(keyFocus)

  /** Whether a touch is the one buttons take as the mouse: the finger that
    * touched the screen while no other did, until it is lifted (Godot
    * emulates the mouse with the first finger).
    */
  def emulatesMouse(touchIndex: Int): Boolean = touchIndex == primaryTouch

  /** Takes the keyboard focus from the control that has it, Godot's
    * `gui_release_focus`.
    */
  def releaseFocus(): Unit = setKeyFocus(null)

  private def alive(c: Control | Null): Option[Control] =
    if(c != null && (c.notNull.getTree eq tree) && c.notNull.isVisibleInTree) Some(c.notNull) else None

  private[scenetree] def accept(): Unit = accepted = true

  // Whether the presses being dropped are being sent: a button released
  // that way does not fire.
  private[scenetree] def isDropping: Boolean = dropping

  // ---------------------------------------------------------------------------
  // Layout.

  /** How many times the containers were placed, for tests. */
  private[scenetree] def layoutPassCount: Long = layoutPasses

  private[scenetree] def invalidateLayout(): Unit = layoutDirty = true

  // A control whose minimum size depends on something loading.
  private[scenetree] def watchMinimumSize(control: Control): Unit = unstable += control

  /** Places the children of every visible container, parents first, if
    * something of the layout changed since the last time.
    */
  def layout(): Unit = {
    if(unstable.nonEmpty) {
      val now = unstable.filter(c => c.stableMinimumSize || !(c.getTree eq tree))
      now.foreach { c =>
        unstable -= c
        if(c.getTree eq tree) c.updateMinimumSize()
      }
    }
    val viewport = tree.viewportSize
    if(lastViewport == null || lastViewport.notNull != viewport) {
      lastViewport = viewport
      layoutDirty = true
    }
    // Placing children changes their offsets, and a size can change a
    // minimum size (a wrapping label): a few passes settle it.
    var rounds = 0
    while(layoutDirty && rounds < 8) {
      layoutDirty = false
      rounds += 1
      layoutPasses += 1
      pass()
    }
  }

  private def pass(): Unit = {
    def visit(node: Node): Unit = {
      node match {
        case c: Container if c.visible => c.runSortChildren()
        case _ => ()
      }
      node match {
        case item: CanvasItem if !item.visible => ()
        case _ =>
          val kids = node.children
          var i = 0
          while(i < kids.size) {
            visit(kids(i))
            i += 1
          }
      }
      node match {
        case c: Control if c.visible => c.checkResized()
        case _ => ()
      }
    }
    visit(tree.root)
  }

  // ---------------------------------------------------------------------------
  // Finding controls.

  /** The topmost control under a point of the viewport that takes the
    * pointer, Godot's `gui_find_control`.
    */
  def controlAt(point: Vec2): Option[Control] = {
    val entries = CanvasDrawer.entries(tree, tree.canvasTransform)
    var i = entries.size - 1
    while(i >= 0) {
      entries(i).item match {
        case c: Control if c.mouseFilter != MouseFilter.Ignore =>
          val toItem = entries(i).canvas * c.globalTransform
          if(toItem.determinant != 0f && c.hasPoint(toItem.inverse(point)) && !clippedOut(c, point, entries(i).canvas)) return Some(c)
        case _ => ()
      }
      i -= 1
    }
    None
  }

  // Whether an ancestor that clips its contents hides the point.
  private def clippedOut(control: Control, point: Vec2, canvas: Transform2D): Boolean = {
    var parent = control.parentItem
    while(parent.isDefined) {
      parent.get match {
        case c: Control if c.clipContents =>
          val t = canvas * c.globalTransform
          if(t.determinant != 0f && !c.hasPoint(t.inverse(point))) return true
        case _ => ()
      }
      parent = parent.get.parentItem
    }
    false
  }

  // ---------------------------------------------------------------------------
  // Events.

  private[scenetree] def dispatch(event: InputEvent): Unit = event match {
    case InputEvent.MouseButton(button, pressed, position) =>
      layout()
      if(pressed) {
        val under = controlAt(position)
        if(pressedButtons.isEmpty) mouseFocus = under.orNull
        pressedButtons += button
        val target = focused.orElse(under)
        if(button == MouseButtons.Left && pressedButtons.size == 1) target.foreach(clickFocus)
        target.foreach(deliver(_, event))
      } else {
        pressedButtons -= button
        val focus = focused
        if(pressedButtons.isEmpty) mouseFocus = null
        focus.orElse(controlAt(position)).foreach(deliver(_, event))
      }
    case InputEvent.MouseMotion(position, _) =>
      layout()
      val under = controlAt(position)
      updateHover(under)
      focused.orElse(under).foreach(deliver(_, event))
    case InputEvent.Scroll(_, _, position) =>
      layout()
      controlAt(position).foreach(deliver(_, event))
    case InputEvent.Touch(index, pressed, position) =>
      layout()
      if(pressed) {
        // The input map has the finger already.
        if(tree.input.touchPositions.keySet == Set(index)) primaryTouch = index
        val under = controlAt(position)
        under.foreach(touchFocus(index) = _)
        if(index == primaryTouch) under.foreach(clickFocus)
        under.foreach(deliver(_, event))
      } else {
        val focus = touchFocus.remove(index).flatMap(c => alive(c))
        focus.orElse(controlAt(position)).foreach(deliver(_, event))
        if(index == primaryTouch) primaryTouch = -1
      }
    case InputEvent.Drag(index, position, _) =>
      touchFocus.get(index).flatMap(c => alive(c)).orElse(controlAt(position)).foreach(deliver(_, event))
    case _: InputEvent.Key | _: InputEvent.Text | _: InputEvent.Action =>
      keyFocused match {
        case Some(c) =>
          if(c.canProcess) {
            accepted = false
            c.runGuiInput(event)
            if(accepted) tree.setInputAsHandled()
            accepted = false
          }
          if(!tree.isInputHandled) navigate(c, event)
        case None => ()
      }
  }

  // A click or a touch gives the keyboard focus to a control that takes it.
  private def clickFocus(c: Control): Unit = if(c.focusMode != FocusMode.None && c.canProcess) c.grabFocus()

  private def updateHover(under: Option[Control]): Unit = {
    val previous = hovered
    if(!(previous.isDefined && under.isDefined && (previous.get eq under.get)) && !(previous.isEmpty && under.isEmpty)) {
      hoveredControl = under.orNull
      previous.foreach(_.mouseExited.emit())
      under.foreach(_.mouseEntered.emit())
    }
  }

  // Godot's `_gui_call_input`: the control, then its parents while they pass.
  private def deliver(target: Control, event: InputEvent): Unit = {
    val wheel = event.isInstanceOf[InputEvent.Scroll]
    var current: Option[CanvasItem] = Some(target)
    var done = false
    var stopped = false
    while(current.isDefined && !done) {
      current.get match {
        case c: Control =>
          if(c.mouseFilter != MouseFilter.Ignore) {
            accepted = false
            if(c.isInsideTree && c.canProcess) {
              val canvas = c.getCanvasTransform
              c.runGuiInput(Gui.localized(event, canvas * c.globalTransform))
            }
            if(accepted) done = true
            else if(c.mouseFilter == MouseFilter.Stop) {
              stopped = true
              if(!wheel) done = true
            }
          }
        case _ => ()
      }
      current = current.get.parentItem
    }
    accepted = false
    if(done || stopped) tree.setInputAsHandled()
  }

  // ---------------------------------------------------------------------------
  // Keyboard focus.

  private[scenetree] def setKeyFocus(control: Control | Null): Unit = {
    val old = keyFocus
    if(!(old eq control)) {
      keyFocus = control
      if(old != null && (old.notNull.getTree eq tree)) old.notNull.focusExited.emit()
      if(control != null) control.notNull.focusEntered.emit()
    }
  }

  private def focusable(c: Control): Boolean =
    c.focusMode == FocusMode.All && c.isVisibleInTree && c.canProcess

  private def navigate(from: Control, event: InputEvent): Unit = if(event.isPressed) {
    val input = tree.input
    def is(action: String): Boolean = input.hasAction(action) && input.isActionPressed(event, action, allowEcho = true)
    val shift = input.isKeyPressed(Keys.LeftShift) || input.isKeyPressed(Keys.RightShift)
    val next: Option[Control] =
      if(is("ui_focus_prev") || (is("ui_focus_next") && shift)) step(from, -1)
      else if(is("ui_focus_next")) step(from, 1)
      else if(is("ui_up")) neighbor(from, Vec2(0, -1))
      else if(is("ui_down")) neighbor(from, Vec2(0, 1))
      else if(is("ui_left")) neighbor(from, Vec2(-1, 0))
      else if(is("ui_right")) neighbor(from, Vec2(1, 0))
      else None
    next.foreach { c =>
      c.grabFocus()
      tree.setInputAsHandled()
    }
  }

  // The next or previous control that takes the focus, in tree order, Godot's
  // `find_next_valid_focus`.
  private def step(from: Control, direction: Int): Option[Control] = {
    val all = tree.nodesInTreeOrder.iterator.collect { case c: Control if (c eq from) || focusable(c) => c }.toVector
    val at = all.indexWhere(_ eq from)
    if(all.size < 2 || at < 0) None
    else Some(all(((at + direction) % all.size + all.size) % all.size))
  }

  // The nearest control that takes the focus in a direction, on screen.
  private def neighbor(from: Control, direction: Vec2): Option[Control] = {
    def rect(c: Control): Rect2 = {
      val t = c.getGlobalTransformWithCanvas
      val s = c.size
      val corners = Vector(t(Vec2(0, 0)), t(Vec2(s.x, 0)), t(s), t(Vec2(0, s.y)))
      val min = corners.reduce(_.pmin(_))
      Rect2(min, corners.reduce(_.pmax(_)) - min)
    }
    val origin = rect(from)
    var best: Option[Control] = None
    var bestScore = Float.MaxValue
    tree.nodesInTreeOrder.foreach {
      case c: Control if !(c eq from) && focusable(c) =>
        val r = rect(c)
        val d = r.center - origin.center
        val along = d.x * direction.x + d.y * direction.y
        // Its far side must be past the near side of the current one.
        val reach =
          if(direction.x > 0) r.end.x > origin.end.x
          else if(direction.x < 0) r.x < origin.x
          else if(direction.y > 0) r.end.y > origin.end.y
          else r.y < origin.y
        if(along > 0f && reach) {
          val across = math.abs(d.x * direction.y - d.y * direction.x)
          val score = along + 2f * across
          if(score < bestScore) {
            bestScore = score
            best = Some(c)
          }
        }
      case _ => ()
    }
    best
  }

  // ---------------------------------------------------------------------------
  // Dropping what is held.

  // Sends the release of what the mouse holds to the control that holds it,
  // without it firing, Godot's `_drop_mouse_focus`.
  private def dropMouseFocus(send: Boolean): Unit = {
    val control = mouseFocus
    val buttons = pressedButtons.toVector
    mouseFocus = null
    pressedButtons.clear()
    if(send && control != null && (control.notNull.getTree eq tree)) {
      val c = control.notNull
      val at = Gui.localized(InputEvent.MouseMotion(tree.input.mousePosition, Vec2(0, 0)), c.getCanvasTransform * c.globalTransform) match {
        case InputEvent.MouseMotion(p, _) => p
        case _ => Vec2(0, 0)
      }
      sendDropped(c, buttons.map(b => InputEvent.MouseButton(b, pressed = false, at)))
    }
  }

  private def dropTouch(index: Int, control: Control, send: Boolean): Unit = {
    touchFocus.remove(index)
    if(index == primaryTouch) {
      if(send && (control.getTree eq tree)) sendDropped(control, Vector(InputEvent.Touch(index, pressed = false, Vec2(Float.NaN, Float.NaN))))
      primaryTouch = -1
    } else if(send && (control.getTree eq tree)) sendDropped(control, Vector(InputEvent.Touch(index, pressed = false, Vec2(Float.NaN, Float.NaN))))
  }

  private def sendDropped(c: Control, events: Vector[InputEvent]): Unit = {
    dropping = true
    try events.foreach { e =>
      accepted = false
      c.runGuiInput(e)
    } finally {
      dropping = false
      accepted = false
    }
  }

  /** Lets go of every press the controls hold, telling them, for a host
    * that loses the focus and will not see the releases: what
    * `InputMap.releaseAll` does to the controls.
    */
  def releaseAll(): Unit = {
    dropMouseFocus(send = true)
    touchFocus.toVector.foreach((i, c) => dropTouch(i, c, send = true))
    primaryTouch = -1
  }

  // A canvas item was hidden: what it holds lets go, Godot's `_gui_hide_control`.
  private[scenetree] def itemHidden(item: CanvasItem): Unit = {
    def inside(c: Control | Null): Boolean = c != null && ((c eq item) || item.isAncestorOf(c.notNull))
    if(inside(mouseFocus)) dropMouseFocus(send = true)
    touchFocus.toVector.foreach((i, c) => if(inside(c)) dropTouch(i, c, send = true))
    if(inside(keyFocus)) setKeyFocus(null)
    if(inside(hoveredControl)) {
      val c = hoveredControl.notNull
      hoveredControl = null
      c.mouseExited.emit()
    }
  }

  // A control leaves the tree, Godot's `_gui_remove_control`.
  private[scenetree] def controlRemoved(c: Control): Unit = {
    if(mouseFocus eq c) dropMouseFocus(send = false)
    touchFocus.toVector.foreach((i, t) => if(t eq c) dropTouch(i, t, send = false))
    if(keyFocus eq c) {
      keyFocus = null
      c.focusExited.emit()
    }
    if(hoveredControl eq c) hoveredControl = null
    unstable -= c
  }
}

object Gui {
  /** The event with its positions in the space that `toViewport` takes to the
    * viewport.
    */
  def localized(event: InputEvent, toViewport: Transform2D): InputEvent = {
    if(toViewport.determinant == 0f) event
    else {
      val inverse = toViewport.inverse
      event match {
        case e: InputEvent.MouseButton => e.copy(position = inverse(e.position))
        case e: InputEvent.MouseMotion => e.copy(position = inverse(e.position), relative = inverse.basis(e.relative))
        case e: InputEvent.Scroll => e.copy(position = inverse(e.position))
        case e: InputEvent.Touch => e.copy(position = inverse(e.position))
        case e: InputEvent.Drag => e.copy(position = inverse(e.position), relative = inverse.basis(e.relative))
        case other => other
      }
    }
  }

  // Keys a text field leaves to focus navigation and to the game.
  private[scenetree] def isNavigationKey(key: Keys.Key): Boolean = key match {
    case Keys.Tab | Keys.Up | Keys.Down | Keys.Escape | Keys.LeftShift | Keys.RightShift |
         Keys.LeftControl | Keys.RightControl | Keys.LeftAlt | Keys.RightAlt => true
    case _: Keys.FunctionKey => true
    case _ => false
  }

  /** Godot's built-in `ui_*` actions, declared in every tree's input map.
    * `ui_focus_prev` has no key of its own: Shift with the keys of
    * `ui_focus_next` (Tab) goes back, as Godot's Shift+Tab.
    */
  def defaultActions(input: InputMap): Unit = {
    import InputTrigger.Key
    input.addAction("ui_accept", Key(Keys.Enter), Key(Keys.NumpadEnter), Key(Keys.Space))
    input.addAction("ui_select", Key(Keys.Space))
    input.addAction("ui_cancel", Key(Keys.Escape))
    input.addAction("ui_focus_next", Key(Keys.Tab))
    input.addAction("ui_focus_prev")
    input.addAction("ui_left", Key(Keys.Left))
    input.addAction("ui_right", Key(Keys.Right))
    input.addAction("ui_up", Key(Keys.Up))
    input.addAction("ui_down", Key(Keys.Down))
  }
}
