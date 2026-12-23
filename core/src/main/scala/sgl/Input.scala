package sgl

import scala.collection.mutable.HashMap

trait InputConfigurationListener {
  def onInputConfigurationChanged(): Unit
}

 /* This is one of the few platform abstraction that doesn't use
  * the Cake pattern, the reason for this is because it doesn't need to access
  * other abstract type of the system, and since it doesn't need access to the
  * rest of the cake dependencies, it's more flexible if it's provided in the
  * global scope instead.
  *
  * Given that we guarantee that the events are happening outside a game loop
  * (so not in an asynchronous way), it might be tempting to replace the
  * observer pattern with a simpler polling of events from a queue. This is
  * actually questionable if this is really simpler, as it tends to lead to
  * akward code in the main game code. But that's besides the point anyway, the
  * main issue is that this doesn't work well in browser-games in Javascript,
  * because the browser has some security requirements and require some events
  * to happen in response to an action of the user (typically that's the case
  * with opening an external link), so if we want to be able to do such
  * actions, we need to provide an interface that can be directly hooked into
  * the user callback action, which requires a listener.
  *
  * TODO: We may want to improve our abstractions by requiring calls to
  * System.openUrl to always happen inside an event callback. This is an
  * interesting idea, which probably would require to wrap the Input module
  * into the cake and define a subset of the System module that provides
  * actions that can only be done in response to a user action. Then we pass a
  * reference to that object only as part of the callback. This can be a
  * similar design to the Canvas which is passed to the loop update.
  * Alternatively we can move to a slightly simpler model where we just
  * document in which state we should be to call which actions (openWebpage in
  * an event listner, canvas.draw in a loop update), and we can add runtime
  * code to catch error early, especially on development platform like the JVM
  * where this might not be an actual requirement. But having this reported as
  * an error at runtime will help. Other possibility is to explore linting.
  *
  * Another important limitation of using Event objects instead of callbacks,
  * is that this leads to a lot of memory allocation that needs to be garbage
  * collected. If we generate an object for each event that we communicate
  * through a queue, then we cannot safely pool and re-use that object since it
  * was passed to the game code and maybe the game would capture that object
  * and use it later. This is actually a reasonable way to handle event in the
  * game side, they might want to accumulate some sequence of events and then
  * do something with them, which is dangerous if we end up freeing and
  * re-using events in the core game engine.
  *
  */

/** Input handling module.
  *
  * The input handling module provides an abstraction to the various player
  * inputs coming from each platform.
  *
  * The lowest-level interface to the Input system is to register an event
  * processor which gets called on any input event occuring. This gives the
  * most fine-grained control to games, which can detect exactly when an event
  * happened and can also detect sequence of events which can be relevant for
  * things like UI interaction (click down and click up to trigger a pressed
  * event). The primary InputProcessor interface strictly exposes the
  * underlying platform events, and does not attept to abstract events together
  * (such as mouse click and touch event) or to aggregate events together.
  * These tasks are performed by helpers that are built around the core
  * abstraction.
  *
  * A game should register their input processor with a call to {{
  * Input.setInputProcessor }}. An input processor can be updated during the
  * lifetime of the game, it doesn't have to use the same input processor
  * implementation for the entire game. Events are guaranteed to always happen
  * outside a call to update from the game loop, meaning you can safely update
  * any state of game objects. This is enforced across all platforms. However,
  * there's no strong guarantee at which point the events actually happen
  * outside the game loop (but ordering will be preserved). In some platform,
  * it might be processed in batch just before a game loop update call, and in
  * others, it might happen at various point between loop updates (this is the
  * case in particular with Browser Javascript, due to the event loop model).
  * You should be able to assume that all these events are happening in the
  * same thread as the rendering thread.
  *
  * Events are one-off occurences. For example, when the key is pressed, a down
  * event is triggered, then as the key is held down, no event are triggered,
  * which can last for multiple loop updates. Eventually, the key is released,
  * at which point another single event is triggered. Complementary to events,
  * we maintain states for each possible input. States are always fully derived
  * from the sequence of events, so in theory they are not strictly necessary
  * and can be managed by the game directly. However, they are so convenient
  * and so commonly used, that the core library automatically maintains the
  * states as it processes events. An example of a state is whether a key is
  * down or not. This state becomes true when the key is first pressed down,
  * and remains true for as many loop update as the key is maintained down.
  * Note that, with low FPS, if the down and up event occur in the sleep time
  * between two frames, the state of the key will never be seen as pressed in a
  * game loop update, and the only way to perform an action there is to
  * actually listen to the events. For these reasons, this makes state polling
  * very useful in arcade and platformer style games, where there's continuous
  * move based on maintaining controls down. On the other hand, when
  * implementing buttons in a UI, this can lead to poor experiences (quick
  * click might be missed).
  *
  * Sometimes, some platform might issue repeated events for the same thing (a
  * key down event might be repeated every few seconds if the key is held).
  * This is not something that SGL exposes, as this is misleading.
  *
  * Each platform that implement SGL must collect and adapat the input events to
  * the configured Input.inputProcessor. Besides adapting them to the core abstraction,
  * it must also handle concurency and make sure the events don't happen in parallel
  * to the main game loop.
  */
object Input {

  // By default, there's no input processor from the game, but we still run the StateInputProcessor.
  // TODO: maybe we can add an option to disable the stateinputprocessor, that could help save
  // resources if we know we don't rely on reading the current input state.
  private case class ActiveInputConfiguration(
    inputProcessor: InputProcessor,
    handledSystemActions: Set[InputActions.Action]
  )

  @volatile private var activeConfiguration =
    ActiveInputConfiguration(new StateInputProcessor{}, Set.empty)
  private var configurationListeners: List[InputConfigurationListener] = List.empty

  private[sgl] def inputProcessor: InputProcessor = activeConfiguration.inputProcessor

  /** Sets the main application InputProcessor without intercepting system actions. */
  def setInputProcessor(processor: InputProcessor): Unit = {
    setInputProcessor(processor, Set.empty)
  }

  /** Sets the main application InputProcessor and the system actions it handles.
    *
    * Declaring handled system actions lets a platform decide whether to intercept
    * an action before it occurs. This is required by Android predictive back,
    * whose callback cannot return an unhandled event to the system.
    */
  def setInputProcessor(processor: InputProcessor, systemActions: Set[InputActions.Action]): Unit = {
    // TODO: Should this be synchronized so that this cannot change in the middle
    // of forwarding events?
    activeConfiguration = ActiveInputConfiguration(
      new CombinedInputProcessor(new StateInputProcessor(), processor),
      systemActions
    )
    notifyInputConfigurationChanged()
  }

  def clearInputProcessor(): Unit = {
    activeConfiguration = ActiveInputConfiguration(new StateInputProcessor(), Set.empty)
    notifyInputConfigurationChanged()
  }

  def handlesSystemAction(action: InputActions.Action): Boolean = {
    activeConfiguration.handledSystemActions.contains(action)
  }

  def addInputConfigurationListener(listener: InputConfigurationListener): Unit = {
    configurationListeners ::= listener
  }

  def removeInputConfigurationListener(listener: InputConfigurationListener): Unit = {
    configurationListeners = configurationListeners.filterNot(_ eq listener)
  }

  private def notifyInputConfigurationChanged(): Unit = {
    configurationListeners.foreach(_.onInputConfigurationChanged())
  }

  private val keyStates = new HashMap[Keys.Key, Boolean]
  def isKeyPressed(key: Keys.Key): Boolean = {
    keyStates.getOrElse(key, false)
  }

  /** Whether the left or the right key of the two is down, such as either Shift
    * with `isKeyPressed(Keys.Shift)`.
    */
  def isKeyPressed(keys: Keys.LeftOrRight): Boolean = {
    isKeyPressed(keys.left) || isKeyPressed(keys.right)
  }

  // We assume a max of 10 pointers.. that's 10 fingers.
  private val touchPressed: Array[Boolean] = Array.fill(10)(false)
  private val touchPressedX: Array[Int] = Array.fill(10)(0)
  private val touchPressedY: Array[Int] = Array.fill(10)(0)

  def isTouched(p: Int = 0): Boolean = {
    touchPressed(p)
  }

  /** Return the last known touch x-coordinate for the pointer.
    *
    * If the pointer is currently touching, this will be the current position.
    * If the pointer was lifted, this will be the last known when it was lifted.
    * If it never touched, or if there's no touch pointer, this will be 0.
    */
  def touchX(p: Int = 0): Int = {
    touchPressedX(p)
  }

  /** Return the last known touch y-coordinate for the pointer.
    *
    * If the pointer is currently touching, this will be the current position.
    * If the pointer was lifted, this will be the last known when it was lifted.
    * If it never touched, or if there's no touch pointer, this will be 0.
    */
  def touchY(p: Int = 0): Int = {
    touchPressedY(p)
  }

  private val pressedMouseButtons = scala.collection.mutable.Set.empty[MouseButtons.MouseButton]
  private var _mouseX  = 0
  private var _mouseY = 0

  /** Whether the left button, the one that points, is down. */
  def isMousePressed: Boolean = isMousePressed(MouseButtons.Left)

  /** Whether a button of the mouse is down. */
  def isMousePressed(button: MouseButtons.MouseButton): Boolean = pressedMouseButtons.contains(button)
  /** Return the current x-coordinate for the mouse. Default to 0 if no mouse or
   *  no position detected yet
   */
  def mouseX: Int = {
    _mouseX
  }
  /** Return the current y-coordinate for the mouse. Default to 0 if no mouse or
   *  no position detected yet
   */
  def mouseY: Int = {
    _mouseY
  }
  /** Whether the left button of the mouse or the first touch is down. */
  def isPointerPressed: Boolean = isTouched(0) || isMousePressed

  /*
   * Process all inputs to register state updates. Return false for each processed
   * input because the event is still processable by other input processors.
   */
  private class StateInputProcessor extends InputProcessor {
    override def keyDown(key: Keys.Key): Boolean = {
      keyStates(key) = true
      false
    }
    override def keyUp(key: Keys.Key): Boolean = {
      keyStates(key) = false
      false
    }

    override def mouseMoved(x: Int, y: Int): Boolean = {
      _mouseX = x
      _mouseY = y
      false
    }
    override def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
      pressedMouseButtons += mouseButton
      _mouseX = x
      _mouseY = y
      false
    }
    override def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
      pressedMouseButtons -= mouseButton
      _mouseX = x
      _mouseY = y
      false
    }

    override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
      touchPressedX(pointer) = x
      touchPressedY(pointer) = y
      false
    }
    override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
      touchPressed(pointer) = true
      touchPressedX(pointer) = x
      touchPressedY(pointer) = y
      false
    }
    override def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
      touchPressed(pointer) = false
      touchPressedX(pointer) = x
      touchPressedY(pointer) = y
      false
    }
  }

  /** What a platform counts scrolling in. See [[InputProcessor.mouseScrolled]]. */
  object ScrollUnits {
    sealed trait ScrollUnit
    /** Steps of a wheel. Trackpads and smooth wheels send parts of one. */
    case object Notches extends ScrollUnit
    case object Pixels extends ScrollUnit
    /** Lines of text, of no particular height. */
    case object Lines extends ScrollUnit
    case object Pages extends ScrollUnit
  }

  object MouseButtons {
    sealed trait MouseButton
    case object Left extends MouseButton
    case object Right extends MouseButton
    case object Middle extends MouseButton
    /** Another button, with the number that the platform has for it. The same
      * button can have another number on another platform: the one that goes
      * back is 3 with GLFW and in browsers, 4 with SDL, and 6 with AWT on X11,
      * where 4 and 5 are scrolling to the sides.
      */
    final case class Other(number: Int) extends MouseButton
  }

  object Keys {
    /*
     * One question is what is a key exactly. Could be only keyboard,
     * or could also be buttons from gamepad like Start/Select as well.
     */

    // With CanEqual, comparing a key with what is not one, such as Shift, does
    // not compile. It would always be false.
    sealed trait Key derives CanEqual

    // TODO: In scala 3, there's something like an opaque type alias, which we probably
    // can use to map all these keys to Integers from 0 to N, and have opaque type Key = Int
    // Then we can use a simple Array for the state of each key, instead of a less efficient map
    // as currently.

    case object A extends Key
    case object B extends Key
    case object C extends Key
    case object D extends Key
    case object E extends Key
    case object F extends Key
    case object G extends Key
    case object H extends Key
    case object I extends Key
    case object J extends Key
    case object K extends Key
    case object L extends Key
    case object M extends Key
    case object N extends Key
    case object O extends Key
    case object P extends Key
    case object Q extends Key
    case object R extends Key
    case object S extends Key
    case object T extends Key
    case object U extends Key
    case object V extends Key
    case object W extends Key
    case object X extends Key
    case object Y extends Key
    case object Z extends Key

    /* @regb: NumKey can either be numpad numbers, or regular numbers
     *        I don't see the point of making the distinction
     */
    sealed trait NumKey extends Key {
      def toInt = this match {
        case Num0 => 0
        case Num1 => 1
        case Num2 => 2
        case Num3 => 3
        case Num4 => 4
        case Num5 => 5
        case Num6 => 6
        case Num7 => 7
        case Num8 => 8
        case Num9 => 9
      }
    }
    case object Num0 extends NumKey
    case object Num1 extends NumKey
    case object Num2 extends NumKey
    case object Num3 extends NumKey
    case object Num4 extends NumKey
    case object Num5 extends NumKey
    case object Num6 extends NumKey
    case object Num7 extends NumKey
    case object Num8 extends NumKey
    case object Num9 extends NumKey

    case object Space extends Key
    case object Enter extends Key
    case object NumpadEnter extends Key
    case object Escape extends Key
    case object Backspace extends Key
    case object LeftShift extends Key
    case object RightShift extends Key
    case object LeftControl extends Key
    case object RightControl extends Key

    /** A key that is on both sides of the keyboard.
      *
      * It is not a [[Key]] itself: events always tell which of the two it was.
      * To match either one in an event, write `case Keys.Shift() =>`.
      */
    sealed abstract class LeftOrRight(val left: Key, val right: Key) {
      def unapply(key: Key): Boolean = key == left || key == right
    }
    /** Either Shift key, for `isKeyPressed(Keys.Shift)`. */
    case object Shift extends LeftOrRight(LeftShift, RightShift)
    /** Either Control key, for `isKeyPressed(Keys.Control)`. */
    case object Control extends LeftOrRight(LeftControl, RightControl)

    case object LeftAlt extends Key
    /** The right alt key, which many keyboards call AltGr. */
    case object RightAlt extends Key
    /** The left Meta key: Command on a Mac, the Windows key, Super on Linux.
      * The system or the browser takes many of the shortcuts made with it, so
      * a game is not told of every key pressed while it is held.
      */
    case object LeftMeta extends Key
    /** The right Meta key. See [[LeftMeta]]. */
    case object RightMeta extends Key
    /** Either Alt key, for `isKeyPressed(Keys.Alt)`. The right one is AltGr on
      * many keyboards, which types characters: for a shortcut, `LeftAlt` is safer.
      */
    case object Alt extends LeftOrRight(LeftAlt, RightAlt)
    /** Either Meta key, for `isKeyPressed(Keys.Meta)`. See [[LeftMeta]]. */
    case object Meta extends LeftOrRight(LeftMeta, RightMeta)
    case object Tab extends Key
    case object Delete extends Key
    case object Home extends Key
    case object End extends Key
    case object PageUp extends Key
    case object PageDown extends Key

    sealed trait FunctionKey extends Key
    case object F1 extends FunctionKey
    case object F2 extends FunctionKey
    case object F3 extends FunctionKey
    case object F4 extends FunctionKey
    case object F5 extends FunctionKey
    case object F6 extends FunctionKey
    case object F7 extends FunctionKey
    case object F8 extends FunctionKey
    case object F9 extends FunctionKey
    case object F10 extends FunctionKey
    case object F11 extends FunctionKey
    case object F12 extends FunctionKey

    case object Left extends Key
    case object Up extends Key
    case object Right extends Key
    case object Down extends Key

    /*
     * Maybe we should have a Button object to contain these
     */
    case object ButtonStart extends Key
    case object ButtonSelect extends Key
  }

}

object InputActions {
  /** A semantic action initiated by the operating system.
    *
    * Unlike keys, system actions are one-off events without separate down and
    * up states. A platform may need advance notice that the game handles one.
    */
  sealed trait Action

  case object Back extends Action
}
