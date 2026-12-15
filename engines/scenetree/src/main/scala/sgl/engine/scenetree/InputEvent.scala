package sgl.engine.scenetree

import scala.collection.mutable

import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.geometry.Vec2

/** An input event, as the tree hands it to nodes.
  *
  * The host converts what its platform reports into these and passes them to
  * [[SceneTree.dispatchInput]]. Positions are in the coordinates of the tree's
  * viewport: the window for a game, the panel for an editor view. The keys and
  * buttons are core's (`sgl.Input.Keys`, `sgl.Input.MouseButtons`) used as plain
  * values: nothing here reads the global `sgl.Input`.
  */
sealed trait InputEvent {
  /** Whether the event presses a key, a button, a finger or an action,
    * Godot's `is_pressed`. A key repeat is pressed too.
    */
  def isPressed: Boolean = this match {
    case InputEvent.Key(_, pressed, _) => pressed
    case InputEvent.MouseButton(_, pressed, _) => pressed
    case InputEvent.Touch(_, pressed, _) => pressed
    case InputEvent.Action(_, pressed, _) => pressed
    case _ => false
  }

  /** Whether the event releases a key, a button, a finger or an action,
    * Godot's `is_released`.
    */
  def isReleased: Boolean = this match {
    case InputEvent.Key(_, pressed, _) => !pressed
    case InputEvent.MouseButton(_, pressed, _) => !pressed
    case InputEvent.Touch(_, pressed, _) => !pressed
    case InputEvent.Action(_, pressed, _) => !pressed
    case _ => false
  }

  /** Whether the event is a key repeat, Godot's `is_echo`. */
  def isEcho: Boolean = this match {
    case InputEvent.Key(_, _, echo) => echo
    case _ => false
  }
}

object InputEvent {
  /** Godot's `InputEventKey`. `echo` is a repeat sent while the key is held. */
  final case class Key(key: Keys.Key, pressed: Boolean, echo: Boolean = false) extends InputEvent

  /** Godot's `InputEventMouseButton`. */
  final case class MouseButton(button: MouseButtons.MouseButton, pressed: Boolean, position: Vec2) extends InputEvent

  /** Godot's `InputEventMouseMotion`. `relative` is the move since the last one. */
  final case class MouseMotion(position: Vec2, relative: Vec2) extends InputEvent

  /** Scrolling, from a wheel or a trackpad. Godot sends wheel steps as mouse
    * buttons; core reports an amount and a unit, which this keeps.
    */
  final case class Scroll(delta: Vec2, unit: ScrollUnits.ScrollUnit, position: Vec2) extends InputEvent

  /** Godot's `InputEventScreenTouch`. `index` tells fingers apart. */
  final case class Touch(index: Int, pressed: Boolean, position: Vec2) extends InputEvent

  /** Godot's `InputEventScreenDrag`. */
  final case class Drag(index: Int, position: Vec2, relative: Vec2) extends InputEvent

  /** Text typed by the user, after the keyboard layout and input method. */
  final case class Text(text: String) extends InputEvent

  /** Godot's `InputEventAction`: an action pressed or released directly, by
    * a virtual button for example, without a key bound to it.
    */
  final case class Action(action: String, pressed: Boolean, strength: Float = 1f) extends InputEvent
}

/** What can press an action of the [[InputMap]]. */
sealed trait InputTrigger

object InputTrigger {
  final case class Key(key: Keys.Key) extends InputTrigger
  final case class Mouse(button: MouseButtons.MouseButton) extends InputTrigger
  /** Any finger touching the screen. */
  case object Touch extends InputTrigger

  /** The trigger that an event presses or releases, if any. A key repeat
    * presses nothing, unless `echo` says it does.
    */
  def of(event: InputEvent, echo: Boolean = false): Option[(InputTrigger, Boolean)] = event match {
    case InputEvent.Key(key, pressed, isEcho) if echo || !isEcho => Some((Key(key), pressed))
    case InputEvent.MouseButton(button, pressed, _) => Some((Mouse(button), pressed))
    case InputEvent.Touch(_, pressed, _) => Some((Touch, pressed))
    case _ => None
  }
}

/** Named actions and the state of the input, Godot's `InputMap` and `Input`
  * in one object owned by a [[SceneTree]].
  *
  * A game declares its actions and binds keys or buttons to them:
  *
  * {{{
  * tree.input.addAction("jump", InputTrigger.Key(Keys.Space), InputTrigger.Key(Keys.Up))
  * }}}
  *
  * The tree updates the state from each event it dispatches, before nodes see
  * the event. "Just pressed" means pressed since the previous frame: it is true
  * for the whole frame that follows the press, in `process`, and for the first
  * physics step after it, in `physicsProcess`, even if the action was released
  * since (a quick tap), as in Godot 4.3. It is also true in the callbacks of
  * the event that pressed it.
  *
  * Nodes reach it as `Input`, as in Godot: `Input.isActionPressed("jump")`.
  */
final class InputMap private[scenetree] (tree: SceneTree) {

  private final class ActionState(var deadzone: Float) {
    val bindings = mutable.LinkedHashSet.empty[InputTrigger]
    val activeTriggers = mutable.Set.empty[InputTrigger]
    // Strength set by an InputEvent.Action, 0 when not pressed that way.
    var direct = 0f
    var pressedFrame = -1L
    var pressedPhysicsFrame = -1L
    var pressedEvent = -1L
    var releasedFrame = -1L
    var releasedPhysicsFrame = -1L
    var releasedEvent = -1L

    def strength: Float = if(activeTriggers.nonEmpty) 1f else direct
    def pressed: Boolean = strength > 0f && strength >= deadzone
  }

  private val actions = mutable.LinkedHashMap.empty[String, ActionState]
  private val keys = mutable.Set.empty[Keys.Key]
  private val mouseButtons = mutable.Set.empty[MouseButtons.MouseButton]
  private val touches = mutable.Map.empty[Int, Vec2]
  private var mousePositionValue = Vec2(0, 0)

  /** Declares an action, Godot's `InputMap.add_action`. Adding an existing
    * action adds the triggers to it.
    *
    * @param deadzone the strength from which the action counts as pressed.
    */
  def addAction(name: String, triggers: InputTrigger*): Unit = addAction(name, 0.5f, triggers*)

  def addAction(name: String, deadzone: Float, triggers: InputTrigger*): Unit = {
    val state = actions.getOrElseUpdate(name, new ActionState(deadzone))
    state.deadzone = deadzone
    triggers.foreach(state.bindings += _)
  }

  /** Binds one more trigger to an action, declaring it if needed. */
  def bind(name: String, trigger: InputTrigger): Unit = addAction(name, trigger)

  def unbind(name: String, trigger: InputTrigger): Unit =
    actions.get(name).foreach { state =>
      state.bindings -= trigger
      state.activeTriggers -= trigger
    }

  def eraseAction(name: String): Unit = actions.remove(name)

  def hasAction(name: String): Boolean = actions.contains(name)

  def actionNames: Vector[String] = actions.keysIterator.toVector

  def bindings(name: String): Vector[InputTrigger] =
    actions.get(name).map(_.bindings.toVector).getOrElse(Vector.empty)

  def isActionPressed(name: String): Boolean = state(name).pressed

  def isActionJustPressed(name: String): Boolean = {
    val s = state(name)
    isNow(s.pressedFrame, s.pressedPhysicsFrame, s.pressedEvent)
  }

  def isActionJustReleased(name: String): Boolean = {
    val s = state(name)
    isNow(s.releasedFrame, s.releasedPhysicsFrame, s.releasedEvent)
  }

  // Whether a change stamped with these frames and event is "just" now: in
  // the callbacks of the event, or in the frame or physics step it is seen
  // in. Between frames, that is the coming frame.
  private def isNow(frame: Long, physicsFrame: Long, event: Long): Boolean =
    (tree.currentEvent != 0L && event == tree.currentEvent) || (
      if(tree.inPhysicsStep) physicsFrame == tree.physicsFrames
      else if(tree.inFrame) frame == tree.processFrames
      else frame == tree.processFrames + 1
    )

  /** From 0 to 1: 1 for a key or button, what the event said for an action event. */
  def getActionStrength(name: String): Float = {
    val s = state(name)
    if(s.pressed) s.strength else 0f
  }

  /** `positive` minus `negative`, from -1 to 1, Godot's `Input.get_axis`. */
  def getAxis(negative: String, positive: String): Float =
    getActionStrength(positive) - getActionStrength(negative)

  /** A direction from four actions, of length 1 at most, Godot's
    * `Input.get_vector`. Y grows downwards, as on screen: `negativeY` is up.
    */
  def getVector(negativeX: String, positiveX: String, negativeY: String, positiveY: String): Vec2 = {
    val v = Vec2(getAxis(negativeX, positiveX), getAxis(negativeY, positiveY))
    val length = v.norm
    if(length > 1f) v * (1f / length) else v
  }

  def isKeyPressed(key: Keys.Key): Boolean = keys.contains(key)

  def isMouseButtonPressed(button: MouseButtons.MouseButton): Boolean = mouseButtons.contains(button)

  /** The last position of the mouse, in viewport coordinates. */
  def mousePosition: Vec2 = mousePositionValue

  /** The fingers on the screen and where they are. */
  def touchPositions: Map[Int, Vec2] = touches.toMap

  /** Whether an event presses or releases `action`, key repeats included,
    * Godot's `InputEvent.is_action`.
    */
  def isAction(event: InputEvent, action: String): Boolean = event match {
    case InputEvent.Action(name, _, _) => name == action
    case _ =>
      InputTrigger.of(event, echo = true).exists((trigger, _) => actions.get(action).exists(_.bindings.contains(trigger)))
  }

  /** Whether an event presses `action`, Godot's `InputEvent.is_action_pressed`.
    * A key repeat counts only with `allowEcho`.
    */
  def isActionPressed(event: InputEvent, action: String, allowEcho: Boolean): Boolean =
    isAction(event, action) && (event match {
      case InputEvent.Action(_, pressed, _) => pressed
      case _ => InputTrigger.of(event, allowEcho).exists(_._2)
    })

  def isActionPressed(event: InputEvent, action: String): Boolean = isActionPressed(event, action, allowEcho = false)

  /** Whether an event releases `action`, Godot's `is_action_released`. */
  def isActionReleased(event: InputEvent, action: String): Boolean = isAction(event, action) && (event match {
    case InputEvent.Action(_, pressed, _) => !pressed
    case _ => InputTrigger.of(event).exists(!_._2)
  })

  /** How much an event presses `action`, from 0 to 1, Godot's
    * `InputEvent.get_action_strength`.
    */
  def getActionStrength(event: InputEvent, action: String): Float =
    if(!isActionPressed(event, action)) 0f
    else event match {
      case InputEvent.Action(_, _, strength) => strength.max(0f).min(1f)
      case _ => 1f
    }

  /** Forgets every pressed key, button and action, for a host that loses the
    * focus and will not see the releases.
    */
  def releaseAll(): Unit = {
    keys.clear()
    mouseButtons.clear()
    touches.clear()
    actions.valuesIterator.foreach { s =>
      val wasPressed = s.pressed
      s.activeTriggers.clear()
      s.direct = 0f
      if(wasPressed) markReleased(s)
    }
    tree.gui.releaseAll()
  }

  private def state(name: String): ActionState =
    actions.getOrElse(name, throw new NoSuchElementException(s"No input action named '$name'"))

  // The frame and physics step in which an event dispatched now is seen.
  private def markPressed(s: ActionState): Unit = {
    s.pressedFrame = tree.processFrames + 1
    s.pressedPhysicsFrame = tree.physicsFrames + 1
    s.pressedEvent = tree.currentEvent
  }

  private def markReleased(s: ActionState): Unit = {
    s.releasedFrame = tree.processFrames + 1
    s.releasedPhysicsFrame = tree.physicsFrames + 1
    s.releasedEvent = tree.currentEvent
  }

  private[scenetree] def update(event: InputEvent): Unit = {
    event match {
      case InputEvent.Key(key, pressed, echo) if !echo =>
        if(pressed) keys += key else keys -= key
      case InputEvent.MouseButton(button, pressed, position) =>
        if(pressed) mouseButtons += button else mouseButtons -= button
        mousePositionValue = position
      case InputEvent.MouseMotion(position, _) =>
        mousePositionValue = position
      case InputEvent.Touch(index, pressed, position) =>
        if(pressed) touches(index) = position else touches -= index
      case InputEvent.Drag(index, position, _) =>
        touches(index) = position
      case _ => ()
    }

    event match {
      case InputEvent.Action(name, pressed, strength) =>
        actions.get(name).foreach { s =>
          val was = s.pressed
          s.direct = if(pressed) strength.max(0f).min(1f) else 0f
          if(!was && s.pressed) markPressed(s)
          else if(was && !s.pressed) markReleased(s)
        }
      case _ =>
        InputTrigger.of(event).foreach { (trigger, pressed) =>
          // A touch is released when the last finger leaves.
          val active = if(trigger == InputTrigger.Touch) touches.nonEmpty else pressed
          actions.valuesIterator.foreach { s =>
            if(s.bindings.contains(trigger)) {
              val was = s.pressed
              if(active) s.activeTriggers += trigger else s.activeTriggers -= trigger
              if(!was && s.pressed) markPressed(s)
              else if(was && !s.pressed) markReleased(s)
            }
          }
        }
    }
  }
}
