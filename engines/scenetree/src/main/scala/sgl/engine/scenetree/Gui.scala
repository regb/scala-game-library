package sgl.engine.scenetree

import scala.collection.mutable

import sgl.geometry.Vec2

/** The controls' part of a tree, Godot's GUI input and layout of a
  * `Viewport`.
  *
  * Input: after the `input` callbacks and before `unhandledInput`, a pointer
  * event goes to the topmost visible control under it whose `mouseFilter` is
  * not `Ignore`, in its own coordinates. A `Pass` control hands it on to its
  * parent controls; a `Stop` control, or one calling `acceptEvent`, ends the
  * event, which then does not reach `unhandledInput`. A control that got a
  * press gets the moves and the release of that button or finger, even away
  * from it. Touches go to controls as mouse events would (Godot's
  * `emulate_mouse_from_touch`). Keys go to no control: there is no keyboard
  * focus.
  *
  * Layout: containers place their children at the start of each frame and
  * before drawing.
  */
final class Gui private[scenetree] (tree: SceneTree) {
  private var hoveredControl: Control | Null = null
  private var mouseFocus: Control | Null = null
  private val pressedButtons = mutable.Set.empty[sgl.Input.MouseButtons.MouseButton]
  private val touchFocus = mutable.Map.empty[Int, Control]
  private var accepted = false

  /** The control under the mouse. */
  def hovered: Option[Control] = alive(hoveredControl)

  /** The control that got the press of a mouse button now down. */
  def focused: Option[Control] = alive(mouseFocus)

  private def alive(c: Control | Null): Option[Control] =
    if(c != null && (c.notNull.getTree eq tree) && c.notNull.isVisibleInTree) Some(c.notNull) else None

  private[scenetree] def accept(): Unit = accepted = true

  /** Places the children of every visible container, parents first. */
  def layout(): Unit = {
    def visit(node: Node): Unit = {
      node match {
        case c: Container if c.visible => c.runSortChildren()
        case _ => ()
      }
      node match {
        case item: CanvasItem if !item.visible => ()
        case _ => node.children.foreach(visit)
      }
      node match {
        case c: Control => c.checkResized()
        case _ => ()
      }
    }
    visit(tree.root)
  }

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

  private[scenetree] def dispatch(event: InputEvent): Unit = event match {
    case InputEvent.MouseButton(button, pressed, position) =>
      layout()
      val target =
        if(pressed) {
          val under = controlAt(position)
          if(pressedButtons.isEmpty) mouseFocus = under.orNull
          pressedButtons += button
          focused.orElse(under)
        } else {
          pressedButtons -= button
          val focus = focused
          if(pressedButtons.isEmpty) mouseFocus = null
          focus.orElse(controlAt(position))
        }
      target.foreach(deliver(_, event))
    case InputEvent.MouseMotion(position, _) =>
      layout()
      val under = controlAt(position)
      updateHover(under)
      focused.orElse(under).foreach(deliver(_, event))
    case InputEvent.Scroll(_, _, position) =>
      controlAt(position).foreach(deliver(_, event))
    case InputEvent.Touch(index, pressed, position) =>
      layout()
      if(pressed) {
        val under = controlAt(position)
        under.foreach(touchFocus(index) = _)
        under.foreach(deliver(_, event))
      } else {
        val focus = touchFocus.remove(index).flatMap(c => alive(c))
        focus.orElse(controlAt(position)).foreach(deliver(_, event))
      }
    case InputEvent.Drag(index, position, _) =>
      touchFocus.get(index).flatMap(c => alive(c)).orElse(controlAt(position)).foreach(deliver(_, event))
    case _ => ()
  }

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
    var current: Option[CanvasItem] = Some(target)
    var done = false
    while(current.isDefined && !done) {
      current.get match {
        case c: Control =>
          if(c.mouseFilter != MouseFilter.Ignore) {
            accepted = false
            val canvas = if(c.isInsideTree) c.getCanvasTransform else Transform2D.Identity
            c.runGuiInput(Gui.localized(event, canvas * c.globalTransform))
            if(accepted || c.mouseFilter == MouseFilter.Stop) done = true
          }
        case _ => ()
      }
      current = current.get.parentItem
    }
    accepted = false
    if(done) tree.setInputAsHandled()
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
}
