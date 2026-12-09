package sgl.editor.gui

import scala.collection.mutable

import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.geometry.Vec2
import sgl.render.{Color, Painter2D, Texture2D}

/** What a layout gives a widget when it does not ask for a size. */
object Fill {
  /** As a height: what is left of the layout down to its bottom. */
  final val Remaining = -1f
}

/** Sizes of the cells of [[Gui.row]]. */
sealed trait Size
object Size {
  /** A width in pixels, scaled with the theme. */
  final case class Px(value: Float) extends Size
  /** A share of what fixed cells leave, in proportion to the weight. */
  final case class Flex(weight: Float = 1f) extends Size
}

/** The state of an interaction with the last widget, for code that reacts to
  * more than the value: [[edited]] and [[committed]] are what an editor needs
  * to make one undo step of a whole drag.
  */
final class ItemStatus private[gui] () {
  private[gui] var _box = Box.Empty
  private[gui] var _id = 0L
  private[gui] var _hovered = false
  private[gui] var _active = false
  private[gui] var _activated = false
  private[gui] var _deactivated = false
  private[gui] var _edited = false
  private[gui] var _committed = false
  private[gui] var _clicked = false
  private[gui] var _submitted = false
  private[gui] var _doubleClicked = false
  private[gui] var _line = -1

  private[gui] def reset(id: Long, box: Box): Unit = {
    _id = id
    _box = box
    _hovered = false
    _active = false
    _activated = false
    _deactivated = false
    _edited = false
    _committed = false
    _clicked = false
    _submitted = false
    _doubleClicked = false
    _line = -1
  }

  /** Where the widget is on the screen. */
  def box: Box = _box
  def id: Long = _id
  def hovered: Boolean = _hovered
  /** Held by the mouse, or being typed in. */
  def active: Boolean = _active
  /** Became active in this frame: a drag or an edit starts. */
  def activated: Boolean = _activated
  /** Stopped being active in this frame. */
  def deactivated: Boolean = _deactivated
  /** Its value changed in this frame, during a drag or as it is typed. */
  def edited: Boolean = _edited
  /** An edit ended in this frame with a changed value to keep: the mouse was
    * released after a drag that changed it, Enter was pressed, or the field
    * lost the keyboard after a change. An edit that leaves the value as it
    * was commits nothing, so it makes no empty undo step; Escape cancels.
    */
  def committed: Boolean = _committed
  def clicked: Boolean = _clicked
  /** Enter was pressed in a field that was typed in, whether its text
    * changed or not: what a search field or a dialog reacts to.
    */
  def submitted: Boolean = _submitted
  /** Clicked twice in this frame. */
  def doubleClicked: Boolean = _doubleClicked
  /** The line of a text view pressed in this frame, -1 if none. */
  def line: Int = _line
}

/** The machinery of [[Gui]]: input, identifiers, interaction, layers, layout
  * and drawing. Widgets are in the traits that `Gui` mixes in.
  */
abstract class GuiCore(initialTheme: Theme, val clipboard: Clipboard) {
  import GuiCore._

  /** Colors and sizes. Can be changed between frames, for a new scale. */
  var theme: Theme = initialTheme

  /** The commands and their chords. */
  val shortcuts: Shortcuts = new Shortcuts

  // ---------------------------------------------------------------------------
  // Frames

  private[gui] var frameCount = 0L
  private[gui] var time = 0.0
  private[gui] var screenWidth = 0f
  private[gui] var screenHeight = 0f
  private var inFrame = false

  /** Seconds since the first frame, as the host gave them. */
  def now: Double = time

  /** The number of the current frame, or of the last one. */
  def frameNumber: Long = frameCount

  /** A size given for a scale of 1, in pixels at the scale of the theme: every
    * constant of a drawing goes through it, so a fractional scale keeps the
    * proportions.
    */
  private[gui] def px(v: Float): Float = v * theme.scale

  /** Runs one frame of the interface: consumes the input given since the last
    * one, runs `body`, in which widgets are called, and records what they
    * draw, to be painted by [[paint]].
    *
    * @param screenSize the size of the window in pixels.
    * @param dt seconds since the previous frame, for double clicks, tooltips
    *   and the caret.
    */
  def frame(screenSize: Vec2, dt: Double)(body: => Unit): Unit = {
    beginFrame(screenSize, dt)
    try body
    finally endFrame()
  }

  /** Paints what the last frame recorded: the panels, then the popups, the
    * tooltip and what is dragged, each over the previous ones.
    */
  def paint(painter: Painter2D): Unit = {
    baseLayer.paint(painter)
    var i = 0
    while(i < popupStack.length) {
      val popup = popupStack(i)
      if(popup.shown) popup.drawList.paint(painter)
      i += 1
    }
    overlayLayer.paint(painter)
  }

  // ---------------------------------------------------------------------------
  // Input

  private val pending = mutable.Queue.empty[GuiEvent]
  /** The events consumed in this frame, in order. */
  private[gui] val events = mutable.ArrayBuffer.empty[GuiEvent]
  // For each event of the frame: the modifiers held, and whether a widget took it.
  private[gui] var eventModifiers = new Array[Int](32)
  private[gui] var eventTaken = new Array[Boolean](32)

  private[gui] var mouseX = -1e6f
  private[gui] var mouseY = -1e6f
  private[gui] var mouseDeltaX = 0f
  private[gui] var mouseDeltaY = 0f
  private[gui] val buttonDown = new Array[Boolean](3)
  private[gui] val buttonPressed = new Array[Boolean](3)
  private[gui] val buttonReleased = new Array[Boolean](3)
  private[gui] val pressX = new Array[Float](3)
  private[gui] val pressY = new Array[Float](3)
  private[gui] val clickCount = new Array[Int](3)
  private val lastPressTime = Array.fill(3)(-10.0)
  private val lastPressX = new Array[Float](3)
  private val lastPressY = new Array[Float](3)
  private val lastClickCount = new Array[Int](3)
  private[gui] var wheelX = 0f
  private[gui] var wheelY = 0f
  private[gui] var wheelTaken = false
  /** Whether a widget took the press of a button in this frame. */
  private[gui] var pressTaken = false
  /** The frame in which the window lost the keyboard and mouse. The buttons
    * it releases click nothing, and a drag ends without a drop.
    */
  private[gui] var focusLostFrame = -1L
  private[gui] def windowFocusLost: Boolean = focusLostFrame == frameCount

  /** Whether a widget dragged with the mouse would like the pointer to wrap
    * around the edges of the window and to be hidden, as Godot does while a
    * number is dragged. Core cannot move or hide the pointer yet: a host
    * applies it when it can.
    */
  def wantsMouseWrap: Boolean = mouseWrapWanted
  private[gui] var mouseWrapWanted = false

  private var ctrlLeft, ctrlRight, shiftLeft, shiftRight, altLeft, altRight = false

  /** Gives the toolkit an event. It is consumed by the next frame, or a later
    * one: a press and a move after it go to different frames, so that the
    * press lands where it was made.
    */
  def input(event: GuiEvent): Unit = pending.enqueue(event)

  /** The modifier keys held now, as bits of [[Modifiers]]. */
  def modifiers: Int =
    (if(ctrlLeft || ctrlRight) Modifiers.Ctrl else 0) |
      (if(shiftLeft || shiftRight) Modifiers.Shift else 0) |
      (if(altLeft || altRight) Modifiers.Alt else 0)

  def ctrlHeld: Boolean = ctrlLeft || ctrlRight
  def shiftHeld: Boolean = shiftLeft || shiftRight
  def altHeld: Boolean = altLeft || altRight

  /** Where the mouse is, in pixels of the window. */
  def mousePosition: Vec2 = Vec2(mouseX, mouseY)

  def isMouseDown(button: MouseButtons.MouseButton): Boolean = { val i = buttonIndex(button); i >= 0 && buttonDown(i) }

  /** Whether the button was pressed in this frame, wherever, taken by a
    * widget or not: for an application to know where the user clicked last.
    */
  def wasMousePressed(button: MouseButtons.MouseButton): Boolean = { val i = buttonIndex(button); i >= 0 && buttonPressed(i) }

  /** Where the button was last pressed, in pixels of the window. */
  def pressPosition(button: MouseButtons.MouseButton): Vec2 = {
    val i = buttonIndex(button)
    if(i < 0) Vec2(-1, -1) else Vec2(pressX(i), pressY(i))
  }

  /** The scrolling of this frame, in pixels, positive down. */
  def wheel: Vec2 = Vec2(wheelX, wheelY)

  private[gui] def buttonIndex(button: MouseButtons.MouseButton): Int = button match {
    case MouseButtons.Left => 0
    case MouseButtons.Right => 1
    case MouseButtons.Middle => 2
    case _ => -1
  }

  private def scrollPixels(amount: Float, unit: ScrollUnits.ScrollUnit): Float = unit match {
    case ScrollUnits.Notches => amount * theme.metrics.rowHeight * 2f
    case ScrollUnits.Pixels => amount
    case ScrollUnits.Lines => amount * theme.metrics.rowHeight
    case ScrollUnits.Pages => amount * screenHeight * 0.8f
  }

  private def consumeEvents(): Unit = {
    events.clear()
    var buttonEvents = 0
    var stop = false
    while(!stop && pending.nonEmpty) {
      val event = pending.head
      stop = event match {
        // A move after a press or a release waits for the next frame, so the
        // press is seen where it was made.
        case _: GuiEvent.MouseMotion => buttonEvents > 0
        // A press and its release fit in one frame; a second click does not.
        case _: GuiEvent.MouseButton => buttonEvents >= 2
        case _ => false
      }
      if(!stop) {
        pending.dequeue()
        event match {
          case _: GuiEvent.MouseButton => buttonEvents += 1
          case _ => ()
        }
        apply(event)
      }
    }
  }

  private def apply(event: GuiEvent): Unit = {
    event match {
      case GuiEvent.Key(key, pressed, _) =>
        key match {
          case Keys.LeftControl => ctrlLeft = pressed
          case Keys.RightControl => ctrlRight = pressed
          case Keys.LeftShift => shiftLeft = pressed
          case Keys.RightShift => shiftRight = pressed
          case Keys.LeftAlt => altLeft = pressed
          case Keys.RightAlt => altRight = pressed
          case _ => ()
        }
      case GuiEvent.MouseMotion(position, _) =>
        mouseDeltaX += position.x - mouseX
        mouseDeltaY += position.y - mouseY
        mouseX = position.x
        mouseY = position.y
      case GuiEvent.MouseButton(button, pressed, position) =>
        mouseX = position.x
        mouseY = position.y
        val i = buttonIndex(button)
        if(i >= 0) {
          if(pressed) {
            buttonDown(i) = true
            buttonPressed(i) = true
            pressX(i) = position.x
            pressY(i) = position.y
            val near = (position.x - lastPressX(i)).abs <= theme.dragThreshold &&
              (position.y - lastPressY(i)).abs <= theme.dragThreshold
            clickCount(i) = if(near && time - lastPressTime(i) <= theme.doubleClickTime) lastClickCount(i) + 1 else 1
            lastClickCount(i) = clickCount(i)
            lastPressTime(i) = time
            lastPressX(i) = position.x
            lastPressY(i) = position.y
          } else if(buttonDown(i)) {
            buttonDown(i) = false
            buttonReleased(i) = true
          }
        }
      case GuiEvent.Scroll(delta, unit, _) =>
        wheelX += scrollPixels(delta.x, unit)
        wheelY += scrollPixels(delta.y, unit)
      case GuiEvent.FocusLost =>
        focusLostFrame = frameCount
        ctrlLeft = false; ctrlRight = false; shiftLeft = false; shiftRight = false; altLeft = false; altRight = false
        var i = 0
        while(i < 3) {
          if(buttonDown(i)) { buttonDown(i) = false; buttonReleased(i) = true }
          i += 1
        }
      case _ => ()
    }
    val n = events.length
    if(n == eventModifiers.length) {
      eventModifiers = java.util.Arrays.copyOf(eventModifiers, n * 2)
      eventTaken = java.util.Arrays.copyOf(eventTaken, n * 2)
    }
    eventModifiers(n) = modifiers
    eventTaken(n) = false
    events += event
  }

  /** Whether a key was pressed (or repeated, with `repeat`) in this frame and
    * no widget took it, with exactly these modifiers. Takes it.
    */
  def keyPressed(key: Keys.Key, modifiers: Int = 0, repeat: Boolean = true): Boolean = {
    var i = 0
    var found = false
    while(!found && i < events.length) {
      events(i) match {
        case GuiEvent.Key(k, true, echo) if k == key && !eventTaken(i) && eventModifiers(i) == modifiers && (repeat || !echo) =>
          eventTaken(i) = true
          found = true
        case _ => ()
      }
      i += 1
    }
    found
  }

  // ---------------------------------------------------------------------------
  // Identifiers

  private var idStack = new Array[Long](32)
  private var idDepth = 1
  idStack(0) = RootSeed

  /** The identifier that a widget labelled `label` has here. */
  def idOf(label: String): Long = hashString(idStack(idDepth - 1), label)

  private[gui] def idOf(label: String, salt: Int): Long = hashLong(idOf(label), salt.toLong)

  private[gui] def currentIdSeed: Long = idStack(idDepth - 1)

  private[gui] def pushId(id: Long): Unit = {
    if(idDepth == idStack.length) idStack = java.util.Arrays.copyOf(idStack, idDepth * 2)
    idStack(idDepth) = id
    idDepth += 1
  }

  private[gui] def popId(): Unit = {
    if(idDepth <= 1) throw new IllegalStateException("More identifiers popped than pushed")
    idDepth -= 1
  }

  /** Runs `body` with `key` in the identifiers of its widgets, so that the
    * same labels in a loop are told apart: `withId(i) { button("Remove") }`.
    *
    * A widget is identified by its label (or what follows "##" in it, which
    * is not shown) and the keys of the enclosing `withId`, panels, popups and
    * trees. Identifiers do not depend on the order of calls, so state stays
    * with its widget when others before it come and go.
    */
  def withId[T](key: String)(body: => T): T = {
    pushId(hashString(currentIdSeed, key))
    try body
    finally popId()
  }

  def withId[T](key: Int)(body: => T): T = {
    pushId(hashLong(currentIdSeed, key.toLong))
    try body
    finally popId()
  }

  def withId[T](key: Long)(body: => T): T = {
    pushId(hashLong(currentIdSeed, key))
    try body
    finally popId()
  }

  // Identifiers claimed by widgets in this frame: an open addressing table
  // stamped with the frame, so it is never cleared, and the order of claims,
  // to take back those of a body run again.
  private var claimKeys = new Array[Long](512)
  private var claimCounts = new Array[Int](512)
  private var claimFrames = new Array[Long](512)
  private var claimUsed = 0
  private var claimLog = new Array[Long](256)
  private[gui] var claimLogCount = 0
  private val reportedDuplicates = mutable.HashSet.empty[Long]
  // The identifiers given to widgets that came second, and where they are.
  private var duplicateIds = new Array[Long](8)
  private[gui] var duplicateCount = 0
  private var duplicateMarks = new Array[Float](32)
  private[gui] var duplicateMarkCount = 0

  /** Where the toolkit reports mistakes of the code that calls it, each one
    * once: two widgets of the same identifier in a frame, for now. Prints to
    * the standard error by default.
    */
  var diagnostics: String => Unit = GuiCore.printDiagnostic

  /** Whether widgets that share an identifier with one before them are
    * outlined in the error color, as Dear ImGui does.
    */
  var showDiagnostics: Boolean = true

  /** The identifier of a widget labelled `label` here, claimed for this
    * frame. A second widget of the same identifier in a frame gets another
    * one, derived from it and from how many came before, so it still works
    * while it keeps its place among them; it is reported to [[diagnostics]].
    */
  private[gui] def widgetId(label: String): Long = claimId(idOf(label), label)

  private[gui] def claimId(id: Long, label: String): Long = {
    val n = claim(id)
    if(n == 0) id
    else {
      val other = hashLong(id, 0x0d0dL + n)
      if(duplicateCount == duplicateIds.length) duplicateIds = java.util.Arrays.copyOf(duplicateIds, duplicateCount * 2)
      duplicateIds(duplicateCount) = other
      duplicateCount += 1
      if(reportedDuplicates.add(id) && diagnostics != null)
        diagnostics(s"Two widgets have the identifier of '$label' in one frame; the second one is told apart by its order. " +
          "Give it another label, a '##' suffix, or put it in withId.")
      other
    }
  }

  // How many times the identifier was claimed before in this frame.
  private def claim(id: Long): Int = {
    if((claimUsed + 1) * 2 > claimKeys.length) growClaims()
    val mask = claimKeys.length - 1
    var i = (mix(id) & mask).toInt
    while(claimFrames(i) == frameCount && claimKeys(i) != id) i = (i + 1) & mask
    if(claimLogCount == claimLog.length) claimLog = java.util.Arrays.copyOf(claimLog, claimLogCount * 2)
    claimLog(claimLogCount) = id
    claimLogCount += 1
    if(claimFrames(i) != frameCount) {
      claimFrames(i) = frameCount
      claimKeys(i) = id
      claimCounts(i) = 1
      claimUsed += 1
      0
    } else {
      claimCounts(i) += 1
      claimCounts(i) - 1
    }
  }

  private def growClaims(): Unit = {
    val keys = claimKeys
    val counts = claimCounts
    val frames = claimFrames
    claimKeys = new Array[Long](keys.length * 2)
    claimCounts = new Array[Int](keys.length * 2)
    claimFrames = new Array[Long](keys.length * 2)
    val mask = claimKeys.length - 1
    var j = 0
    while(j < keys.length) {
      if(frames(j) == frameCount) {
        var i = (mix(keys(j)) & mask).toInt
        while(claimFrames(i) == frameCount) i = (i + 1) & mask
        claimFrames(i) = frameCount
        claimKeys(i) = keys(j)
        claimCounts(i) = counts(j)
      }
      j += 1
    }
  }

  /** Takes back the claims made since `mark`, a [[claimLogCount]], for a body
    * that is run again in the same frame.
    */
  private[gui] def unclaimSince(mark: Int, duplicatesMark: Int, marksMark: Int): Unit = {
    val mask = claimKeys.length - 1
    while(claimLogCount > mark) {
      claimLogCount -= 1
      val id = claimLog(claimLogCount)
      var i = (mix(id) & mask).toInt
      while(claimFrames(i) == frameCount && claimKeys(i) != id) i = (i + 1) & mask
      // A count of 0 keeps the slot, so the probes of others still find them.
      if(claimFrames(i) == frameCount && claimCounts(i) > 0) claimCounts(i) -= 1
    }
    duplicateCount = duplicatesMark
    duplicateMarkCount = marksMark
  }

  private def isDuplicate(id: Long): Boolean = {
    var i = 0
    var found = false
    while(!found && i < duplicateCount) { found = duplicateIds(i) == id; i += 1 }
    found
  }

  // Outlines a widget that came second with its identifier, in the overlay.
  private def markDuplicate(box: Box): Unit = {
    if(duplicateMarkCount + 4 > duplicateMarks.length) duplicateMarks = java.util.Arrays.copyOf(duplicateMarks, duplicateMarks.length * 2)
    duplicateMarks(duplicateMarkCount) = box.x
    duplicateMarks(duplicateMarkCount + 1) = box.y
    duplicateMarks(duplicateMarkCount + 2) = box.width
    duplicateMarks(duplicateMarkCount + 3) = box.height
    duplicateMarkCount += 4
  }

  /** The text shown for a label: what is before "##". */
  private[gui] def shown(label: String): String = {
    val at = label.indexOf("##")
    if(at < 0) label else label.substring(0, at)
  }

  // ---------------------------------------------------------------------------
  // Interaction: hot, active, focus

  /** The widget held by the mouse, from a press until its release, or 0. */
  private[gui] var activeId = 0L
  private[gui] var activeButton = 0
  private var activeSeen = false
  private[gui] var activatedFrame = 0L
  /** The widget that has the keyboard, or 0. */
  private[gui] var focusedId = 0L
  private var focusSeen = false
  // How the focus was given: by Tab, which selects the text of a field.
  private[gui] var focusByKeyboard = false
  private[gui] var focusGainedFrame = 0L
  // The widgets that take the keyboard, in the order of this frame, for Tab.
  private var focusOrder = new Array[Long](64)
  private[gui] var focusCount = 0
  private var focusRequest = 0L
  private var hoverStartId = 0L
  private var hoverStartTime = 0.0
  private[gui] var hoveredThisFrame = 0L
  /** The widget under the mouse in the previous frame, for tooltips. */
  private[gui] var hoveredLastFrame = 0L

  private[gui] val item = new ItemStatus

  /** The state of the last widget called. */
  def lastItem: ItemStatus = item

  /** The cursor the widget under the mouse, or the one held, asks for. */
  def wantedCursor: CursorShape = cursor
  private[gui] var cursor: CursorShape = CursorShape.Arrow
  private[gui] def wantCursor(shape: CursorShape): Unit = cursor = shape

  /** Whether a widget has the keyboard, so keys are not for the application. */
  def wantsKeyboard: Boolean = focusedId != 0L
  /** Whether a text field has the keyboard, so keys are typing. */
  def isEditingText: Boolean = textEdit != null && focusedId == textEdit.id

  /** The viewport of the last frame that takes the keys while it has the
    * keyboard, see [[Gui.viewport]].
    */
  private[gui] var keyCaptureId = 0L

  /** Whether a viewport that captures keys has the keyboard. */
  def isCapturingKeys: Boolean = keyCaptureId != 0L && focusedId == keyCaptureId

  /** Gives the keyboard to a widget, as a click on it would. */
  def focus(id: Long): Unit = setFocus(id, byKeyboard = false)

  /** Gives the keyboard to the widget of that label here, before it is drawn
    * in this frame or the next: for a field to type in as a dialog opens.
    */
  def focus(label: String): Unit = focus(idOf(label))

  def clearFocus(): Unit = setFocus(0L, byKeyboard = false)

  def isFocused(id: Long): Boolean = focusedId == id

  private[gui] def setFocus(id: Long, byKeyboard: Boolean): Unit = {
    if(focusedId != id) {
      focusedId = id
      focusByKeyboard = byKeyboard
      focusGainedFrame = frameCount
      focusSeen = true
    }
  }

  private[gui] def setActive(id: Long, button: Int): Unit = {
    activeId = id
    activeButton = button
    activeSeen = true
    activatedFrame = frameCount
  }

  private[gui] def clearActive(): Unit = activeId = 0L

  /** Keeps the active widget active in a frame where it does not go through
    * [[behavior]].
    */
  private[gui] def keepActive(): Unit = activeSeen = true

  /** Registers a widget that takes the keyboard, for Tab, and marks it seen.
    * Under a modal dialog, nothing takes it.
    */
  private[gui] def focusable(id: Long): Unit = if(!underModal) {
    if(focusCount == focusOrder.length) focusOrder = java.util.Arrays.copyOf(focusOrder, focusCount * 2)
    focusOrder(focusCount) = id
    focusCount += 1
    if(id == focusedId) focusSeen = true
  }

  /** Whether a modal dialog is open, anywhere. */
  def modalOpen: Boolean = {
    var i = 0
    var found = false
    while(!found && i < popupStack.length) { found = popupStack(i).modal; i += 1 }
    found
  }

  /** Whether a modal dialog is open over the layer the code draws in. */
  private[gui] def underModal: Boolean = {
    var i = popupStack.length - 1
    var found = false
    while(!found && i >= popupDepth) {
      if(popupStack(i).modal) found = true
      i -= 1
    }
    found
  }

  /** Marks the focused widget as still there, without a place in Tab order. */
  private[gui] def keepFocus(id: Long): Unit = if(id == focusedId) focusSeen = true

  /** Whether the mouse can hover something in the current layer. */
  private[gui] def layerHovered: Boolean = currentLayer == hoveredLayer

  /** Whether the mouse is over `box`, in sight in the current clip, in the
    * layer it is over, and nothing else holds it.
    */
  private[gui] def hovers(id: Long, box: Box): Boolean =
    (activeId == 0L || activeId == id) && layerHovered && box.contains(mouseX, mouseY) && clipContains(mouseX, mouseY)

  /** Whether the mouse is over `box` in this layer, whatever holds it. */
  private[gui] def mouseIn(box: Box): Boolean =
    layerHovered && box.contains(mouseX, mouseY) && clipContains(mouseX, mouseY)

  /** The usual behavior of something that is pressed: returns bits of
    * [[GuiCore.Hovered]] and the others. A press on it makes it active,
    * holding the mouse until the release, wherever the mouse goes. The first
    * widget to see a press takes it.
    *
    * @param focusable whether a press gives it the keyboard.
    */
  private[gui] def behavior(id: Long, box: Box, focusable: Boolean = false, button: Int = 0): Int = {
    var result = 0
    val hovered = hovers(id, box)
    if(hovered) {
      result |= Hovered
      hoveredThisFrame = id
    }
    if(hovered && buttonPressed(button) && !pressTaken && activeId != id) {
      pressTaken = true
      setActive(id, button)
      result |= Pressed
      if(clickCount(button) >= 2) result |= DoubleClicked
      // Pressing anything else takes the keyboard from the widget that has
      // it: a field being typed in commits.
      if(focusable) setFocus(id, byKeyboard = false)
      else if(focusedId != id) setFocus(0L, byKeyboard = false)
    }
    if(activeId == id && activeButton == button) {
      activeSeen = true
      if(buttonDown(button)) result |= Held
      if(buttonReleased(button)) {
        result |= Released
        if(box.contains(mouseX, mouseY) && clipContains(mouseX, mouseY) && !windowFocusLost) result |= Clicked
        clearActive()
      }
    }
    if(duplicateCount > 0 && isDuplicate(id)) markDuplicate(box)
    item.reset(id, box)
    item._hovered = hovered
    item._active = activeId == id || focusedId == id
    item._activated = (result & Pressed) != 0
    item._deactivated = (result & Released) != 0
    item._clicked = (result & Clicked) != 0
    result
  }

  /** Whether the tooltip of the last widget is due. */
  private[gui] def tooltipDue: Boolean =
    item.hovered && activeId == 0L && hoverStartId == item.id && time - hoverStartTime >= theme.tooltipDelay

  /** The hover of a widget that does not take the mouse, such as a disabled
    * one: enough for its tooltip.
    */
  private[gui] def passiveHover(id: Long, box: Box): Unit = {
    val hovered = hovers(id, box)
    if(hovered) hoveredThisFrame = id
    item._hovered = hovered
  }

  // ---------------------------------------------------------------------------
  // Text editing: one field at a time has the keyboard

  private[gui] var textEdit: TextEditState = null
  /** The edit of a field that lost the keyboard to another field before it
    * saw it, kept until it commits on its next call.
    */
  private[gui] var lostEdit: TextEditState = null
  private[gui] var pendingPaste: String = null
  private[gui] var pendingPasteId = 0L

  // ---------------------------------------------------------------------------
  // Drag and drop between widgets

  private[gui] var dragPayloadValue: Any = null
  private[gui] var dragLabel: String = null
  private[gui] var dragSourceId = 0L
  private[gui] var droppedPayload: Any = null
  private[gui] var dropTaken = false

  /** What is being dragged from a widget that offers it, such as rows of a
    * tree, to be dropped on another one.
    */
  def dragPayload: Option[Any] = Option(dragPayloadValue)

  /** Starts dragging a value from the widget being held, shown by `label` next
    * to the mouse until it is released.
    */
  def beginDrag(payload: Any, label: String): Unit = {
    dragPayloadValue = payload
    dragLabel = label
    dragSourceId = activeId
  }

  /** The value dropped on `box` in this frame, if the mouse was released over
    * it during a drag. Takes it.
    */
  def acceptDrop(box: Box): Option[Any] = {
    if(droppedPayload != null && !dropTaken && box.contains(mouseX, mouseY) && layerHovered && clipContains(mouseX, mouseY)) {
      dropTaken = true
      Some(droppedPayload)
    } else None
  }

  /** Whether something is dragged over `box`, to show where it would go. */
  def dragHovers(box: Box): Boolean = dragPayloadValue != null && box.contains(mouseX, mouseY) && layerHovered

  // ---------------------------------------------------------------------------
  // Layers: the base, popups, the overlay

  private[gui] val baseLayer = new DrawList
  private val overlayLayer = new DrawList
  private[gui] var drawList: DrawList = baseLayer
  private[gui] var currentLayer = BaseLayer
  private[gui] var hoveredLayer = BaseLayer
  /** The open popups, from the bottom one. */
  private[gui] val popupStack = mutable.ArrayBuffer.empty[PopupState]
  /** How many popups enclose the code running now. */
  private[gui] var popupDepth = 0
  private var tooltipText: String = null

  private def findHoveredLayer(): Long = {
    var i = popupStack.length - 1
    var found = NoLayer
    var blocked = false
    while(found == NoLayer && !blocked && i >= 0) {
      val p = popupStack(i)
      if(p.wasShown && p.lastBox.contains(mouseX, mouseY)) found = p.id
      else if(p.modal) blocked = true
      i -= 1
    }
    if(found != NoLayer) found else if(blocked) NoLayer else BaseLayer
  }

  // A press closes the popups over the one it is in. A press in none of them
  // closes them all, down to a modal dialog, and goes no further: it only
  // closes, as in Godot.
  private def closePopupsOnPressOutside(): Unit = {
    if(popupStack.nonEmpty && (buttonPressed(0) || buttonPressed(1) || buttonPressed(2))) {
      var inside = -1
      var modal = -1
      var i = popupStack.length - 1
      while(i >= 0) {
        val p = popupStack(i)
        if(inside < 0 && p.wasShown && p.lastBox.contains(mouseX, mouseY)) inside = i
        if(modal < 0 && p.modal) modal = i
        i -= 1
      }
      val keep = (inside + 1).max(modal + 1)
      if(keep < popupStack.length) popupStack.dropRightInPlace(popupStack.length - keep)
      if(inside < 0) pressTaken = true
      hoveredLayer = findHoveredLayer()
    }
  }

  // ---------------------------------------------------------------------------
  // Clipping

  private var clipStack = new Array[Float](64)
  private var clipDepth = 0
  private[gui] var clipX0 = 0f
  private[gui] var clipY0 = 0f
  private[gui] var clipX1 = 0f
  private[gui] var clipY1 = 0f

  private[gui] def clipContains(x: Float, y: Float): Boolean = x >= clipX0 && y >= clipY0 && x < clipX1 && y < clipY1

  /** The part of the screen where drawings show now. */
  def clipBox: Box = Box(clipX0, clipY0, (clipX1 - clipX0).max(0f), (clipY1 - clipY0).max(0f))

  private[gui] def isClippedOut(x: Float, y: Float, w: Float, h: Float): Boolean =
    x >= clipX1 || y >= clipY1 || x + w <= clipX0 || y + h <= clipY0

  private def saveClip(): Unit = {
    if(clipDepth + 4 > clipStack.length) clipStack = java.util.Arrays.copyOf(clipStack, clipStack.length * 2)
    clipStack(clipDepth) = clipX0
    clipStack(clipDepth + 1) = clipY0
    clipStack(clipDepth + 2) = clipX1
    clipStack(clipDepth + 3) = clipY1
    clipDepth += 4
  }

  private def restoreClip(): Unit = {
    clipDepth -= 4
    clipX0 = clipStack(clipDepth)
    clipY0 = clipStack(clipDepth + 1)
    clipX1 = clipStack(clipDepth + 2)
    clipY1 = clipStack(clipDepth + 3)
  }

  private[gui] def pushClip(box: Box): Unit = {
    saveClip()
    clipX0 = clipX0.max(box.x)
    clipY0 = clipY0.max(box.y)
    clipX1 = clipX1.min(box.right).max(clipX0)
    clipY1 = clipY1.min(box.bottom).max(clipY0)
    drawList.pushClip(clipX0, clipY0, clipX1 - clipX0, clipY1 - clipY0)
  }

  private[gui] def popClip(): Unit = {
    restoreClip()
    drawList.popClip()
  }

  /** Shows only what `body` draws inside `box`, and lets the mouse reach only
    * what is inside it.
    */
  def clipped[T](box: Box)(body: => T): T = {
    pushClip(box)
    try body
    finally popClip()
  }

  // ---------------------------------------------------------------------------
  // Layout

  private val layoutPool = mutable.ArrayBuffer.empty[Layout]
  private var layoutDepth = 0
  private[gui] def layout: Layout = layoutPool(layoutDepth - 1)

  private[gui] def pushLayout(kind: Int, x: Float, y: Float, width: Float, height: Float): Layout = {
    if(layoutDepth == layoutPool.length) layoutPool += new Layout
    val l = layoutPool(layoutDepth)
    layoutDepth += 1
    l.reset(kind, x, y, width, height, theme.metrics.spacing)
    l
  }

  private[gui] def popLayout(): Layout = {
    if(layoutDepth <= 1) throw new IllegalStateException("More layouts closed than opened")
    layoutDepth -= 1
    layoutPool(layoutDepth)
  }

  /** The space for the next widget, of a natural width and a height (0 for a
    * line of controls, [[Fill.Remaining]] for all that is left). A column
    * gives the whole width; a horizontal flow the natural width; a cell of a
    * row the width of the cell.
    */
  def nextBox(naturalWidth: Float, height: Float = 0f): Box = layout.take(naturalWidth, height, theme.metrics.rowHeight)

  /** What is left in the current layout, without taking it. */
  def remaining: Box = layout.peek

  /** Lays `body` out in a column inside `box`, wherever the enclosing layout
    * is: for panels placed by hand.
    */
  def area[T](box: Box)(body: => T): T = {
    pushLayout(Layout.Vertical, box.x, box.y, box.width, box.height)
    try body
    finally { val _ = popLayout() }
  }

  /** Lays `body` out in a column, the widgets one under the other, each the
    * whole width.
    */
  def column[T](body: => T): T = {
    val space = layout.peek
    pushLayout(Layout.Vertical, space.x, space.y, space.width, space.height)
    try body
    finally {
      val l = popLayout()
      layout.advance(l.usedWidth, l.usedHeight)
    }
  }

  /** Lays `body` out side by side, each widget its natural width: toolbars.
    * Widgets are `height` high, a line of controls by default.
    */
  def horizontal[T](height: Float = 0f)(body: => T): T = {
    val space = layout.peek
    val h = if(height > 0f) height else theme.metrics.rowHeight
    val l = pushLayout(Layout.Horizontal, space.x, space.y, space.width, h)
    l.lineHeight = h
    try body
    finally {
      val done = popLayout()
      layout.advance(done.usedWidth, done.usedHeight)
    }
  }

  /** Lays `body` out in cells of the given widths, side by side, one widget
    * per cell; more widgets than cells start another line.
    *
    * {{{
    * gui.row(Size.Px(60), Size.Flex()) { gui.label("Name"); gui.textField("name", name) }
    * }}}
    */
  def row[T](sizes: Size*)(body: => T): T = {
    val space = layout.peek
    val l = pushLayout(Layout.Cells, space.x, space.y, space.width, space.height)
    l.setCells(sizes, theme.scale, theme.metrics.rowHeight)
    try body
    finally {
      val done = popLayout()
      layout.advance(done.usedWidth, done.usedHeight)
    }
  }

  /** `count` cells of the same width. */
  def columns[T](count: Int)(body: => T): T = row(Seq.fill(count)(Size.Flex(1f))*)(body)

  /** Lays `body` out in a column with a margin around it. */
  def padded[T](padding: Float)(body: => T): T = {
    val space = layout.peek
    pushLayout(Layout.Vertical, space.x + padding, space.y + padding, (space.width - 2 * padding).max(0f), (space.height - 2 * padding).max(0f))
    try body
    finally {
      val l = popLayout()
      layout.advance(l.usedWidth + 2 * padding, l.usedHeight + 2 * padding)
    }
  }

  /** Lays `body` out in a column moved right by one level of indentation. */
  def indented[T](body: => T): T = {
    val space = layout.peek
    val by = theme.metrics.indent
    pushLayout(Layout.Vertical, space.x + by, space.y, (space.width - by).max(0f), space.height)
    try body
    finally {
      val l = popLayout()
      layout.advance(l.usedWidth + by, l.usedHeight)
    }
  }

  /** Empty space: down in a column, right in a flow. */
  def space(pixels: Float): Unit = { val _ = layout.take(pixels, pixels, theme.metrics.rowHeight) }

  // ---------------------------------------------------------------------------
  // Drawing, in the current layer

  /** Draws a filled rectangle in the current layer, as widgets do. */
  def drawRect(box: Box, color: Color): Unit = drawRect(box.x, box.y, box.width, box.height, color)

  def drawRect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit =
    if(color.alpha > 0f && !isClippedOut(x, y, width, height)) {
      val _ = drawList.rect(x, y, width, height, color)
    }

  /** The outline of a rectangle, inside of it. */
  def drawFrame(box: Box, color: Color, thickness: Float = theme.metrics.lineWidth): Unit =
    if(!isClippedOut(box.x, box.y, box.width, box.height)) {
      drawList.rect(box.x, box.y, box.width, thickness, color)
      drawList.rect(box.x, box.bottom - thickness, box.width, thickness, color)
      drawList.rect(box.x, box.y + thickness, thickness, (box.height - 2 * thickness).max(0f), color)
      drawList.rect(box.right - thickness, box.y + thickness, thickness, (box.height - 2 * thickness).max(0f), color)
    }

  def drawLine(x0: Float, y0: Float, x1: Float, y1: Float, color: Color, thickness: Float = theme.metrics.lineWidth): Unit =
    drawList.line(x0, y0, x1, y1, thickness, color)

  def drawTriangle(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, color: Color): Unit =
    drawList.triangle(ax, ay, bx, by, cx, cy, color)

  /** Draws a line of text with its line box's top left at (`x`, `y`). */
  def drawText(text: String, x: Float, y: Float, color: Color, size: Float = theme.metrics.fontSize, bold: Boolean = false): Unit =
    if(text.nonEmpty && x < clipX1 && y < clipY1 && y + TextMetrics.lineHeight(size, bold) > clipY0) drawList.text(text, x, y, size, color, bold)

  /** Draws a text centered vertically in a box, from its left plus `inset`. */
  private[gui] def drawTextIn(box: Box, text: String, color: Color, inset: Float, bold: Boolean = false, size: Float = theme.metrics.fontSize): Unit =
    drawText(text, box.x + inset, box.y + (box.height - TextMetrics.lineHeight(size, bold)) / 2f, color, size, bold)

  private[gui] def drawTextCentered(box: Box, text: String, color: Color, bold: Boolean = false, size: Float = theme.metrics.fontSize): Unit = {
    val w = TextMetrics.width(text, size, bold)
    drawText(text, box.x + (box.width - w) / 2f, box.y + (box.height - TextMetrics.lineHeight(size, bold)) / 2f, color, size, bold)
  }

  def drawImage(texture: Texture2D, box: Box, color: Color = Color.White,
      u0: Float = 0f, v0: Float = 0f, u1: Float = 1f, v1: Float = 1f): Unit =
    if(!isClippedOut(box.x, box.y, box.width, box.height)) drawList.image(texture, box.x, box.y, box.width, box.height, color, u0, v0, u1, v1)

  def drawGradient(box: Box, topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color): Unit =
    if(!isClippedOut(box.x, box.y, box.width, box.height)) drawList.gradient(box.x, box.y, box.width, box.height, topLeft, topRight, bottomRight, bottomLeft)

  // Colors made more transparent, kept: Color.withAlpha makes a new one.
  private val fadedFrom = new Array[Color](64)
  private val fadedAlpha = new Array[Float](64)
  private val fadedTo = new Array[Color](64)

  /** `color` with that alpha, made once for a color of the theme. */
  private[gui] def faded(color: Color, alpha: Float): Color = {
    val slot = (System.identityHashCode(color) * 31 + java.lang.Float.floatToIntBits(alpha)) & 63
    if((fadedFrom(slot) eq color) && fadedAlpha(slot) == alpha) fadedTo(slot)
    else {
      val made = color.withAlpha(alpha)
      fadedFrom(slot) = color
      fadedAlpha(slot) = alpha
      fadedTo(slot) = made
      made
    }
  }

  /** A rectangle with rounded corners, of the theme's radius by default,
    * filled, and outlined with `border` unless it is null.
    *
    * The painter's triangles take points, which a frame would allocate, so
    * the corners are bands of rectangles, one per pixel of the radius: a few
    * more rectangles per box, and nothing allocated.
    */
  def drawRoundRect(box: Box, fill: Color, border: Color): Unit =
    drawRoundRect(box.x, box.y, box.width, box.height, fill, border, theme.metrics.cornerRadius)

  def drawRoundRect(box: Box, fill: Color): Unit =
    drawRoundRect(box.x, box.y, box.width, box.height, fill, null, theme.metrics.cornerRadius)

  def drawRoundRect(x: Float, y: Float, width: Float, height: Float, fill: Color, border: Color,
      radius: Float = theme.metrics.cornerRadius): Unit =
    if(width > 0f && height > 0f && !isClippedOut(x, y, width, height)) {
      if(border != null && border.alpha > 0f) {
        val t = theme.metrics.lineWidth
        roundBands(x, y, width, height, radius, border)
        if(fill != null && fill.alpha > 0f) roundBands(x + t, y + t, width - 2 * t, height - 2 * t, (radius - t * 0.5f).max(0f), fill)
      } else if(fill != null && fill.alpha > 0f) roundBands(x, y, width, height, radius, fill)
    }

  private def roundBands(x: Float, y: Float, w: Float, h: Float, radius: Float, color: Color): Unit =
    if(w > 0f && h > 0f) {
      val r = radius.min(w / 2f).min(h / 2f)
      if(r < 0.75f) { val _ = drawList.rect(x, y, w, h, color) }
      else {
        // As many bands at every scale: what is drawn scales with it.
        val n = scala.math.ceil((r / theme.scale).toDouble).toInt.max(1)
        val step = r / n
        var k = 0
        while(k < n) {
          val dy = r - (k + 0.5f) * step
          val inset = r - scala.math.sqrt((r * r - dy * dy).toDouble).toFloat
          drawList.rect(x + inset, y + k * step, w - 2 * inset, step, color)
          drawList.rect(x + inset, y + h - (k + 1) * step, w - 2 * inset, step, color)
          k += 1
        }
        val _ = drawList.rect(x, y + r, w, h - 2 * r, color)
      }
    }

  /** Draws an icon in the square of side `size` at (`x`, `y`): in `color`, or
    * in its own color when it has one and `color` is null, or else in the
    * text color.
    */
  def drawIcon(icon: Icon, x: Float, y: Float, size: Float, color: Color = null): Unit =
    if(icon != null && !isClippedOut(x, y, size, size)) {
      val tint = if(color != null) color else if(icon.color != null) icon.color else theme.colors.text
      Icon.draw(drawList, icon, x, y, size, tint)
    }

  /** Draws an icon centered in a box, at the theme's icon size or smaller. */
  def drawIcon(icon: Icon, box: Box, color: Color): Unit = {
    val s = theme.metrics.iconSize.min(box.width).min(box.height)
    drawIcon(icon, box.x + (box.width - s) / 2f, box.y + (box.height - s) / 2f, s, color)
  }

  /** Draws a line of text centered vertically in a box from its left plus
    * `inset`, cut with "…" where it does not fit in the box.
    */
  private[gui] def drawTextFit(box: Box, text: String, color: Color, inset: Float, bold: Boolean = false,
      size: Float = theme.metrics.fontSize, rightInset: Float = -1f): Unit = {
    val room = box.width - inset - (if(rightInset >= 0f) rightInset else inset)
    drawTextIn(box, TextMetrics.ellipsize(text, room, size, bold), color, inset, bold, size)
  }

  /** A small triangle pointing right, or down when `open`: tree and section arrows. */
  private[gui] def drawArrow(cx: Float, cy: Float, size: Float, open: Boolean, color: Color): Unit = {
    val h = size / 2f
    if(open) drawTriangle(cx - h, cy - h / 2f, cx + h, cy - h / 2f, cx, cy + h * 0.75f, color)
    else drawTriangle(cx - h / 2f, cy - h, cx + h * 0.75f, cy, cx - h / 2f, cy + h, color)
  }

  /** A check mark in a box. */
  private[gui] def drawCheck(box: Box, color: Color): Unit = {
    val t = (box.width / 7f).max(1.5f)
    drawLine(box.x + box.width * 0.2f, box.y + box.height * 0.52f, box.x + box.width * 0.42f, box.y + box.height * 0.74f, color, t)
    drawLine(box.x + box.width * 0.40f, box.y + box.height * 0.75f, box.x + box.width * 0.82f, box.y + box.height * 0.26f, color, t)
  }

  /** A cross, for close buttons. */
  private[gui] def drawCross(cx: Float, cy: Float, size: Float, color: Color): Unit = {
    val h = size / 2f
    val t = (size / 6f).max(1.2f)
    drawLine(cx - h, cy - h, cx + h, cy + h, color, t)
    drawLine(cx - h, cy + h, cx + h, cy - h, color, t)
  }

  /** Shows `text` next to the mouse over everything, in this frame. */
  def showTooltip(text: String): Unit = tooltipText = text

  // ---------------------------------------------------------------------------
  // Persistent state of widgets, by identifier

  // By identifier, in a map of Longs that does not box them.
  private val states = mutable.LongMap.empty[AnyRef]

  private[gui] def state[S <: AnyRef](id: Long)(make: => S): S = {
    val existing = states.getOrElse(id, null)
    if(existing != null) existing.asInstanceOf[S]
    else {
      val created = make
      states(id) = created
      created
    }
  }

  private[gui] def stateIfAny[S <: AnyRef](id: Long): S = states.getOrElse(id, null).asInstanceOf[S]

  /** Drops what the toolkit keeps for a widget: scrolling, open nodes, … */
  def forget(id: Long): Unit = { val _ = states.remove(id) }

  /** Drops the state of every tree, which holds the keys of its rows (its
    * selection, open rows, the row under the mouse), and the payload of a
    * drag: what a program does when the objects it gave are gone for good,
    * so that they are not kept.
    */
  def forgetTrees(): Unit = {
    states.filterInPlace((_, s) => !s.isInstanceOf[TreeView[?]])
    dragPayloadValue = null
    dragLabel = null
    droppedPayload = null
  }

  // ---------------------------------------------------------------------------
  // The frame

  private def beginFrame(screenSize: Vec2, dt: Double): Unit = {
    if(inFrame) throw new IllegalStateException("A frame of the interface is already running")
    inFrame = true
    frameCount += 1
    time += dt.max(0.0)
    screenWidth = screenSize.x
    screenHeight = screenSize.y

    var i = 0
    while(i < 3) { buttonPressed(i) = false; buttonReleased(i) = false; i += 1 }
    wheelX = 0f
    wheelY = 0f
    mouseDeltaX = 0f
    mouseDeltaY = 0f
    consumeEvents()

    pressTaken = false
    wheelTaken = false
    activeSeen = false
    focusSeen = false
    focusCount = 0
    hoveredThisFrame = 0L
    cursor = CursorShape.Arrow
    tooltipText = null
    droppedPayload = null
    dropTaken = false
    item.reset(0L, Box.Empty)
    claimUsed = 0
    claimLogCount = 0
    duplicateCount = 0
    duplicateMarkCount = 0
    mouseWrapWanted = false

    // Under a modal dialog, keys are for the dialog: no command runs.
    shortcuts.beginFrame(frameCount)
    if(!modalOpen) {
      val editing = isEditingText || isCapturingKeys
      i = 0
      while(i < events.length) {
        events(i) match {
          case GuiEvent.Key(key, true, echo) =>
            if(shortcuts.dispatch(key, eventModifiers(i), echo, editing)) eventTaken(i) = true
          case _ => ()
        }
        i += 1
      }
    }
    // Set again by the viewport that captures keys, if it is still drawn.
    keyCaptureId = 0L

    // A drag ends with the release of the button that holds it; the value is
    // dropped where the mouse is, for whoever accepts it in this frame. The
    // window losing the mouse ends it without a drop.
    if(dragPayloadValue != null && !buttonDown(0)) {
      if(!windowFocusLost) droppedPayload = dragPayloadValue
      dragPayloadValue = null
      dragLabel = null
    }

    hoveredLayer = findHoveredLayer()
    closePopupsOnPressOutside()
    i = 0
    while(i < popupStack.length) { popupStack(i).seen = false; i += 1 }

    baseLayer.clear()
    overlayLayer.clear()
    drawList = baseLayer
    currentLayer = BaseLayer
    popupDepth = 0
    clipDepth = 0
    clipX0 = 0f
    clipY0 = 0f
    clipX1 = screenWidth
    clipY1 = screenHeight
    idDepth = 1
    layoutDepth = 0
    val _ = pushLayout(Layout.Vertical, 0f, 0f, screenWidth, screenHeight)
  }

  private def endFrame(): Unit = {
    inFrame = false

    // Popups not declared in this frame are closed, with those over them.
    var i = 0
    var keep = popupStack.length
    while(i < popupStack.length && keep == popupStack.length) {
      if(!popupStack(i).seen) keep = i
      i += 1
    }
    popupStack.dropRightInPlace(popupStack.length - keep)
    i = 0
    while(i < popupStack.length) {
      val p = popupStack(i)
      p.wasShown = p.shown
      p.lastBox = p.box
      i += 1
    }

    // Escape closes the popup on top, if nothing took it.
    if(popupStack.nonEmpty && keyPressed(Keys.Escape, repeat = false)) closePopupsFrom(popupStack.length - 1)

    if(activeId != 0L && !activeSeen) activeId = 0L
    if(focusedId != 0L && !focusSeen && focusGainedFrame != frameCount) focusedId = 0L
    if(textEdit != null && (textEdit.id != focusedId) && textEdit.lastSeenFrame < frameCount) textEdit = null
    if(lostEdit != null && lostEdit.lostFrame < frameCount) lostEdit = null
    // A press that nothing took, on the base, takes the keyboard away.
    if(buttonPressed(0) && !pressTaken && hoveredLayer == BaseLayer && focusGainedFrame != frameCount) focusedId = 0L

    // Tab gives the keyboard to the next widget that takes it.
    if(focusRequest != 0L) {
      setFocus(focusRequest, byKeyboard = true)
      focusRequest = 0L
    }
    i = 0
    while(i < events.length) {
      events(i) match {
        case GuiEvent.Key(Keys.Tab, true, _) if !eventTaken(i) && focusCount > 0 =>
          eventTaken(i) = true
          val back = (eventModifiers(i) & Modifiers.Shift) != 0
          var at = -1
          var j = 0
          while(j < focusCount) { if(focusOrder(j) == focusedId) at = j; j += 1 }
          val next =
            if(at < 0) (if(back) focusCount - 1 else 0)
            else if(back) (at - 1 + focusCount) % focusCount
            else (at + 1) % focusCount
          setFocus(focusOrder(next), byKeyboard = true)
        case _ => ()
      }
      i += 1
    }

    if(hoveredThisFrame != hoverStartId) {
      hoverStartId = hoveredThisFrame
      hoverStartTime = time
    }
    hoveredLastFrame = hoveredThisFrame

    paintOverlay()
  }

  private def paintOverlay(): Unit = {
    val previous = drawList
    drawList = overlayLayer
    clipX0 = 0f; clipY0 = 0f; clipX1 = screenWidth; clipY1 = screenHeight
    val m = theme.metrics
    val c = theme.colors
    def note(text: String, x: Float, y: Float, color: Color): Unit = {
      val w = TextMetrics.width(text, m.fontSize) + 2 * m.padding
      val h = TextMetrics.lineHeight(m.fontSize) + m.padding
      val bx = x.min(screenWidth - w).max(0f)
      val by = (if(y + h > screenHeight) y - h - px(24f) else y).max(0f)
      drawRect(bx + px(2f), by + px(2f), w, h, c.shadow)
      drawRoundRect(bx, by, w, h, c.tooltip, c.border)
      drawText(text, bx + m.padding, by + m.padding / 2f, color)
    }
    if(dragLabel != null) note(dragLabel, mouseX + px(14f), mouseY + px(10f), c.text)
    else if(tooltipText != null) note(tooltipText, mouseX + px(12f), mouseY + px(20f), c.text)
    if(showDiagnostics) {
      var i = 0
      while(i < duplicateMarkCount) {
        val b = Box(duplicateMarks(i), duplicateMarks(i + 1), duplicateMarks(i + 2), duplicateMarks(i + 3))
        drawFrame(b, c.error, px(2f))
        drawText("!", b.right - px(8f), b.y, c.error, m.smallFontSize, bold = true)
        i += 4
      }
    }
    drawList = previous
  }

  /** Asks for the keyboard to go to a widget at the end of the frame. */
  private[gui] def requestFocus(id: Long): Unit = focusRequest = id

  /** Scrolls an area with the wheel and its bar: see [[ScrollAreas]]. */
  private[gui] def scrollFinish(id: Long, outer: Box, st: ScrollState, content: Float): Unit

  // Popups -------------------------------------------------------------------

  private[gui] def popupIndex(id: Long): Int = {
    var i = 0
    var found = -1
    while(found < 0 && i < popupStack.length) {
      if(popupStack(i).id == id) found = i
      i += 1
    }
    found
  }

  /** Opens a popup over what is open at this level, closing what was open
    * over it. It shows where its widget declares it, from the next frame.
    */
  private[gui] def openPopupId(id: Long, modal: Boolean): PopupState = {
    val at = popupIndex(id)
    if(at >= 0 && at == popupDepth) popupStack(at)
    else {
      if(popupStack.length > popupDepth) popupStack.dropRightInPlace(popupStack.length - popupDepth)
      val p = new PopupState(id, modal, frameCount)
      // The keyboard goes to the dialog: what had it under it loses it.
      if(modal) setFocus(0L, byKeyboard = false)
      p.anchor = item.box
      p.openX = mouseX
      p.openY = mouseY
      popupStack += p
      p.menuRoot = popupStack.length - 1
      p
    }
  }

  private[gui] def closePopupsFrom(index: Int): Unit =
    if(index >= 0 && index < popupStack.length) popupStack.dropRightInPlace(popupStack.length - index)

  /** Runs `body` in a popup's layer, placed at (`x`, `y`) and clamped to the
    * screen, with a background sized to what it holds. Returns whether it is
    * open.
    */
  private[gui] def inPopup(id: Long, x: Float, y: Float, minWidth: Float, pad: Float)(body: => Unit): Boolean = {
    val at = popupIndex(id)
    if(at < 0) false
    else {
      val p = popupStack(at)
      p.seen = true
      val m = theme.metrics
      val c = theme.colors
      // Taller than the screen, it scrolls, with the wheel or its bar.
      val scrolls = p.measuredHeight > screenHeight + 0.5f
      val bar = if(scrolls) m.scrollbarWidth else 0f
      val w = p.measuredWidth.max(minWidth).min(screenWidth)
      val h = p.measuredHeight.min(screenHeight)
      val left = x.min(screenWidth - w).max(0f)
      val top = y.min(screenHeight - h).max(0f)
      p.box = Box(left, top, w, h)
      // Shown once it has been measured, so it never shows at a wrong size.
      p.shown = p.openedFrame < frameCount

      val savedList = drawList
      val savedLayer = currentLayer
      val savedDepth = popupDepth
      saveClip()
      drawList = p.drawList
      drawList.clear()
      currentLayer = p.id
      popupDepth = at + 1
      clipX0 = 0f; clipY0 = 0f; clipX1 = screenWidth; clipY1 = screenHeight
      pushId(p.id)
      if(p.modal) drawRect(0f, 0f, screenWidth, screenHeight, c.modalDim)
      val shadowMark = drawList.rect(left + px(3f), top + px(3f), w, h, c.shadow)
      val backMark = drawList.rect(left, top, w, h, c.popup)
      if(scrolls) pushClip(Box(left, top + m.lineWidth, w - bar, h - 2 * m.lineWidth))
      val offset = if(scrolls) p.scroll.offset else 0f
      val l = pushLayout(Layout.Vertical, left + pad, top + pad - offset, (w - bar - 2 * pad).max(0f), screenHeight + offset)
      try body
      finally {
        val measuredW = (l.naturalWidth + 2 * pad).max(minWidth).max(m.rowHeight) + bar
        val measuredH = l.usedHeight + 2 * pad
        val _ = popLayout()
        if(scrolls) {
          popClip()
          scrollFinish(hashLong(p.id, 0x5c), p.box, p.scroll, measuredH)
        } else p.scroll.offset = 0f
        popId()
        p.measuredWidth = measuredW
        p.measuredHeight = measuredH
        val finalH = measuredH.min(screenHeight)
        drawList.resizeRect(shadowMark, w, finalH)
        drawList.resizeRect(backMark, w, finalH)
        drawFrame(Box(left, top, w, finalH), c.border)
        p.box = Box(left, top, w, finalH)
        drawList = savedList
        currentLayer = savedLayer
        popupDepth = savedDepth
        restoreClip()
      }
      true
    }
  }
}

object GuiCore {
  final val Hovered = 1
  final val Pressed = 2
  final val Held = 4
  final val Released = 8
  final val Clicked = 16
  final val DoubleClicked = 32

  private[gui] final val BaseLayer = 0L
  private[gui] final val NoLayer = -1L
  private final val RootSeed = 0x5f3759df1234abcdL

  private[gui] def hashString(seed: Long, s: String): Long = {
    var h = seed ^ 0xcbf29ce484222325L
    var i = 0
    while(i < s.length) {
      h ^= s.charAt(i).toLong
      h *= 0x100000001b3L
      i += 1
    }
    avoidReserved(h)
  }

  private[gui] def hashLong(seed: Long, v: Long): Long = {
    var h = seed ^ (v * 0x9e3779b97f4a7c15L)
    h ^= h >>> 33
    h *= 0xff51afd7ed558ccdL
    h ^= h >>> 33
    h *= 0xc4ceb9fe1a85ec53L
    h ^= h >>> 33
    avoidReserved(h)
  }

  private def avoidReserved(h: Long): Long = if(h == 0L || h == -1L) 1L else h

  private[gui] def mix(id: Long): Long = {
    val h = id * 0x9e3779b97f4a7c15L
    h ^ (h >>> 29)
  }

  private[gui] val printDiagnostic: String => Unit = message => System.err.println(s"[sgl.editor.gui] $message")
}

/** An open popup, from the frame it was opened in. */
private[gui] final class PopupState(val id: Long, val modal: Boolean, val openedFrame: Long) {
  val drawList = new DrawList
  var anchor: Box = Box.Empty
  var openX = 0f
  var openY = 0f
  var box: Box = Box.Empty
  var lastBox: Box = Box.Empty
  var measuredWidth = 0f
  var measuredHeight = 0f
  var seen = true
  var shown = false
  var wasShown = false
  /** The widget that opened it, such as a menu bar. */
  var ownerId = 0L
  /** For a menu: the index of the first menu of the chain it is in, which an
    * item closes with it.
    */
  var menuRoot = 0
  /** Its scrolling, when it is taller than the screen. */
  val scroll = new ScrollState

  // For a menu: the items of this frame and the last, by order.
  var itemCounter = 0
  var itemCount = 0
  var itemEnabled = new Array[Boolean](16)
  var itemSubmenu = new Array[Boolean](16)
  /** The item the keyboard is on, or -1. */
  var navIndex = -1
  /** The item that Enter or Right activates in this frame, or -1. */
  var activateIndex = -1
  /** Whether the keyboard moved in this frame, to scroll the item in sight. */
  var navMoved = false
  /** Opened by a press still held: releasing it over an item picks it. */
  var pickOnRelease = false
  var pickButton = 0
  /** Until when moving over another item keeps the submenu open, while the
    * mouse heads to it.
    */
  var submenuGrace = 0.0

  def noteItem(enabled: Boolean, submenu: Boolean): Int = {
    val i = itemCounter
    if(i >= itemEnabled.length) {
      itemEnabled = java.util.Arrays.copyOf(itemEnabled, i * 2)
      itemSubmenu = java.util.Arrays.copyOf(itemSubmenu, i * 2)
    }
    itemEnabled(i) = enabled
    itemSubmenu(i) = submenu
    itemCounter += 1
    i
  }
}

/** A layout in the stack: a column, a flow or cells. Reused across frames. */
private[gui] final class Layout {
  import Layout._

  var kind = Vertical
  var x = 0f
  var y = 0f
  var width = 0f
  var height = 0f
  var cursorX = 0f
  var cursorY = 0f
  var spacing = 0f
  var lineHeight = 0f
  var lineMax = 0f
  var naturalWidth = 0f
  var count = 0
  var cellX = new Array[Float](8)
  var cellW = new Array[Float](8)
  var cellCount = 0
  var cellIndex = 0

  def reset(kind: Int, x: Float, y: Float, width: Float, height: Float, spacing: Float): Unit = {
    this.kind = kind
    this.x = x
    this.y = y
    this.width = width
    this.height = height
    this.spacing = spacing
    cursorX = x
    cursorY = y
    lineHeight = 0f
    lineMax = 0f
    naturalWidth = 0f
    count = 0
    cellCount = 0
    cellIndex = 0
  }

  def setCells(sizes: Seq[Size], scale: Float, rowHeight: Float): Unit = {
    val n = sizes.length.max(1)
    if(cellX.length < n) { cellX = new Array[Float](n); cellW = new Array[Float](n) }
    cellCount = n
    lineHeight = rowHeight
    val gaps = spacing * (n - 1)
    var fixed = 0f
    var weights = 0f
    sizes.foreach {
      case Size.Px(v) => fixed += v * scale
      case Size.Flex(w) => weights += w
    }
    val flexible = (width - gaps - fixed).max(0f)
    var at = 0f
    var i = 0
    sizes.foreach { s =>
      val w = s match {
        case Size.Px(v) => v * scale
        case Size.Flex(weight) => if(weights > 0f) flexible * weight / weights else 0f
      }
      cellX(i) = at
      cellW(i) = w
      at += w + spacing
      i += 1
    }
    if(sizes.isEmpty) { cellX(0) = 0f; cellW(0) = width }
  }

  def take(natural: Float, h: Float, rowHeight: Float): Box = {
    count += 1
    kind match {
      case Vertical =>
        val hh = if(h == Fill.Remaining) (y + height - cursorY).max(0f) else if(h > 0f) h else rowHeight
        val b = Box(x, cursorY, width, hh)
        cursorY += hh + spacing
        naturalWidth = naturalWidth.max(natural)
        b
      case Horizontal =>
        val hh = if(h > 0f) h.min(lineHeight) else lineHeight
        val w = if(natural == Fill.Remaining) (x + width - cursorX).max(0f) else natural
        val b = Box(cursorX, y + (lineHeight - hh) / 2f, w, hh)
        cursorX += w + spacing
        b
      case _ =>
        val hh = if(h == Fill.Remaining) (y + height - cursorY).max(0f) else if(h > 0f) h else lineHeight
        val b = Box(x + cellX(cellIndex), cursorY, cellW(cellIndex), hh)
        lineMax = lineMax.max(hh)
        nextCell()
        b
    }
  }

  private def nextCell(): Unit = {
    cellIndex += 1
    if(cellIndex >= cellCount) {
      cursorY += lineMax + spacing
      lineMax = 0f
      cellIndex = 0
    }
  }

  def peek: Box = kind match {
    case Vertical => Box(x, cursorY, width, (y + height - cursorY).max(0f))
    case Horizontal => Box(cursorX, y, (x + width - cursorX).max(0f), lineHeight)
    case _ => Box(x + cellX(cellIndex), cursorY, cellW(cellIndex), (y + height - cursorY).max(0f))
  }

  def advance(w: Float, h: Float): Unit = {
    count += 1
    kind match {
      case Vertical =>
        cursorY += h + spacing
        naturalWidth = naturalWidth.max(w)
      case Horizontal =>
        cursorX += w + spacing
      case _ =>
        lineMax = lineMax.max(h)
        nextCell()
    }
  }

  def usedHeight: Float = kind match {
    case Vertical => if(count == 0) 0f else cursorY - spacing - y
    case Horizontal => lineHeight
    case _ => if(cellIndex > 0) cursorY - y + lineMax else if(count == 0) 0f else cursorY - spacing - y
  }

  def usedWidth: Float = kind match {
    case Vertical => naturalWidth
    case Horizontal => if(count == 0) 0f else cursorX - spacing - x
    case _ => width
  }
}

private[gui] object Layout {
  final val Vertical = 0
  final val Horizontal = 1
  final val Cells = 2
}

/** The field that has the keyboard: its text as it is typed, the caret, and
  * the selection between the anchor and the caret.
  */
private[gui] final class TextEditState(val id: Long, initial: String) {
  import TextEditState._

  val buffer = new java.lang.StringBuilder(initial)
  /** The text when the edit started, for Escape. */
  val original: String = initial
  /** What the field returned in the last frame: the value given to it in the
    * next one, unless the caller changed it under the edit.
    */
  var lastResult: String = initial
  var caret: Int = initial.length
  var anchor: Int = initial.length
  var scroll = 0f
  var lastSeenFrame = 0L
  var lostFrame = 0L
  var changed = false
  var blinkStart = 0.0
  /** The first line in sight, for a text of several lines. */
  var scrollY = 0f
  /** Where Up and Down aim, in pixels from the left, or -1 for the caret. */
  var goalX = -1f

  // The text as a String, made again only after a change.
  private var cached: String = initial
  private var cachedValid = true
  /** Counts the changes, for caches of what is derived from the text. */
  var version = 0

  // Undo and redo: the text, caret and anchor before each step. Typing
  // continues a step until something else is done.
  private val undoTexts = new scala.collection.mutable.ArrayBuffer[String]
  private val undoCarets = new scala.collection.mutable.ArrayBuffer[Long]
  private val redoTexts = new scala.collection.mutable.ArrayBuffer[String]
  private val redoCarets = new scala.collection.mutable.ArrayBuffer[Long]
  private var lastKind = KindNone

  def text: String = {
    if(!cachedValid) {
      cached = buffer.toString
      cachedValid = true
    }
    cached
  }

  // The part of the text in sight, made again when it moves or changes.
  private var sliceFrom = -1
  private var sliceTo = -1
  private var sliceVersion = -1
  private var sliceText = ""

  def slice(from: Int, to: Int): String =
    if(from <= 0 && to >= buffer.length) text
    else {
      if(from != sliceFrom || to != sliceTo || version != sliceVersion) {
        sliceText = buffer.substring(from.max(0), to.min(buffer.length).max(from.max(0)))
        sliceFrom = from
        sliceTo = to
        sliceVersion = version
      }
      sliceText
    }

  private def touched(): Unit = {
    changed = true
    cachedValid = false
    version += 1
  }

  def hasSelection: Boolean = caret != anchor
  def selectionStart: Int = caret.min(anchor)
  def selectionEnd: Int = caret.max(anchor)

  def selectAll(): Unit = { anchor = 0; caret = buffer.length; lastKind = KindNone }

  /** Starts an undo step of that kind, unless it continues the last one. */
  def step(kind: Int): Unit = {
    if(kind != lastKind || kind == KindOther) {
      undoTexts += text
      undoCarets += (caret.toLong << 32) | (anchor.toLong & 0xffffffffL)
      if(undoTexts.length > MaxSteps) { undoTexts.remove(0); undoCarets.remove(0) }
      redoTexts.clear()
      redoCarets.clear()
    }
    lastKind = kind
  }

  /** Ends the step being typed: the next change starts another one. */
  def breakStep(): Unit = lastKind = KindNone

  def deleteSelection(): Unit = if(hasSelection) {
    val s = selectionStart
    buffer.delete(s, selectionEnd)
    caret = s
    anchor = s
    touched()
  }

  def insert(text: String): Unit = {
    deleteSelection()
    buffer.insert(caret, text)
    caret += text.length
    anchor = caret
    touched()
  }

  def selected: String = buffer.substring(selectionStart, selectionEnd)

  def undo(): Boolean = restore(undoTexts, undoCarets, redoTexts, redoCarets)
  def redo(): Boolean = restore(redoTexts, redoCarets, undoTexts, undoCarets)

  private def restore(from: scala.collection.mutable.ArrayBuffer[String], fromCarets: scala.collection.mutable.ArrayBuffer[Long],
      to: scala.collection.mutable.ArrayBuffer[String], toCarets: scala.collection.mutable.ArrayBuffer[Long]): Boolean =
    if(from.isEmpty) false
    else {
      to += text
      toCarets += (caret.toLong << 32) | (anchor.toLong & 0xffffffffL)
      val t = from.remove(from.length - 1)
      val c = fromCarets.remove(fromCarets.length - 1)
      buffer.setLength(0)
      buffer.append(t)
      caret = ((c >>> 32).toInt).min(buffer.length).max(0)
      anchor = (c.toInt).min(buffer.length).max(0)
      lastKind = KindNone
      touched()
      true
    }
}

private[gui] object TextEditState {
  final val KindNone = 0
  final val KindTyping = 1
  final val KindDeleting = 2
  final val KindOther = 3
  final val MaxSteps = 100
}
