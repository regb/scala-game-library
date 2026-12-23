package sgl

import Input._

/** An InputProcessor interface that can be registered and will be invoked by the framework.
  *
  * This is the abstraction that the framework uses to communicate with the game code for
  * each input event that happens in the game. A game will always have a single active
  * InputProcessor, and that's how it will be able to handle all inputs from the
  * Player. All the methods will be called automatically by the framework when the
  * xorresponding events occur.
  *
  * Each callback method returns a boolean which is meant to indicate whether
  * the event was fully processed or not. This will be used by the
  * CombinedInputProcessor to only apply the next processor if the first one
  * doesn't return true. An InputProcessor that doesn't want to stop an event
  * from propagating, but still might use it for some processing, can return
  * false to indicate the event is still processable.
  */
trait InputProcessor {

  def keyDown(key: Keys.Key): Boolean = {
    false
  }
  def keyUp(key: Keys.Key): Boolean = {
    false
  }
  /** A key that is held down repeats, as it does in a text field.
    *
    * When it starts to and how often is a setting of the user, and most
    * platforms only repeat the last key that went down. The key has been down
    * all along: this is not followed by a `keyUp` of its own.
    */
  def keyRepeated(key: Keys.Key): Boolean = {
    false
  }

  /** The player typed some text, mostly one character.
    *
    * It follows the keyboard layout and the modifiers, and has no control
    * characters, such as the line break of Enter. The keys typed for it are told
    * of too, by `keyDown` or `keyRepeated`. Keys that are shortcuts, with control
    * for example, type nothing.
    */
  def textInput(text: String): Boolean = {
    false
  }

  // Mouse events, no "drag" events as this is simply derived from down + moved events.
  def mouseMoved(x: Int, y: Int): Boolean = {
    false
  }
  def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    false
  }
  def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    false
  }
  /** The wheel or a trackpad scrolled, as the platform says.
    *
    * Amounts are positive when scrolling to the right and down, and often have
    * a fraction. They are not converted: desktop platforms count in notches,
    * and browsers mostly in pixels, about 100 for a notch, or in lines. The
    * system can have them reversed, and scaled, by a setting of the user.
    */
  def mouseScrolled(amountX: Float, amountY: Float, unit: ScrollUnits.ScrollUnit): Boolean = {
    false
  }

  def systemAction(action: InputActions.Action): Boolean = {
    false
  }

  /*
   * Touch events. Each touch is one `touchDown`, then any number of
   * `touchMoved`, then exactly one `touchUp` or `touchCancel`, all with the
   * same pointer and about that pointer only. A pointer is a number from 0 to
   * 9, the lowest one that no touch on the screen has: the first finger is 0,
   * and a number is used again once its touch has ended. Unlike `mouseMoved`,
   * `touchMoved` only comes while the finger is down.
   */

  def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    false
  }
  def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    false
  }
  def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    false
  }
  /** A touch ended without the finger being lifted on purpose: the system took
    * it for a gesture of its own, or the game lost the screen or the focus. The
    * position is the last one known.
    *
    * It is a `touchUp` unless a game says otherwise, so a touch always ends.
    * Override it to end a press or a drag without counting it as a tap or a
    * drop.
    */
  def touchCancel(x: Int, y: Int, pointer: Int): Boolean = {
    touchUp(x, y, pointer)
  }

}

/** InputProcessor that applies two processors, one after the other.
  *
  * This always applies the first one, and then checks if the event was processed
  * by the first one, and if so, doesn't apply the second one.
  **/
class CombinedInputProcessor(
  val firstProcessor: InputProcessor,
  val secondProcessor: InputProcessor
) extends InputProcessor {

  final override def keyDown(key: Keys.Key): Boolean = {
    firstProcessor.keyDown(key) ||
    secondProcessor.keyDown(key)
  }
  final override def keyUp(key: Keys.Key): Boolean = {
    firstProcessor.keyUp(key) ||
    secondProcessor.keyUp(key)
  }
  final override def keyRepeated(key: Keys.Key): Boolean = {
    firstProcessor.keyRepeated(key) ||
    secondProcessor.keyRepeated(key)
  }
  final override def textInput(text: String): Boolean = {
    firstProcessor.textInput(text) ||
    secondProcessor.textInput(text)
  }

  // Mouse events, no "drag" events as this is simply derived from down + moved events.
  final override def mouseMoved(x: Int, y: Int): Boolean = {
    firstProcessor.mouseMoved(x, y) ||
    secondProcessor.mouseMoved(x, y)
  }
  final override def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    firstProcessor.mouseDown(x, y, mouseButton) ||
    secondProcessor.mouseDown(x, y, mouseButton)
  }
  final override def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    firstProcessor.mouseUp(x, y, mouseButton) ||
    secondProcessor.mouseUp(x, y, mouseButton)
  }
  final override def mouseScrolled(amountX: Float, amountY: Float, unit: ScrollUnits.ScrollUnit): Boolean = {
    firstProcessor.mouseScrolled(amountX, amountY, unit) ||
    secondProcessor.mouseScrolled(amountX, amountY, unit)
  }

  final override def systemAction(action: InputActions.Action): Boolean = {
    firstProcessor.systemAction(action) ||
    secondProcessor.systemAction(action)
  }

  final override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    firstProcessor.touchMoved(x, y, pointer) ||
    secondProcessor.touchMoved(x, y, pointer)
  }
  final override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    firstProcessor.touchDown(x, y, pointer) ||
    secondProcessor.touchDown(x, y, pointer)
  }
  final override def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    firstProcessor.touchUp(x, y, pointer) ||
    secondProcessor.touchUp(x, y, pointer)
  }
  final override def touchCancel(x: Int, y: Int, pointer: Int): Boolean = {
    firstProcessor.touchCancel(x, y, pointer) ||
    secondProcessor.touchCancel(x, y, pointer)
  }

}

/** An InputProcessor mixin to treat mouse and touch as unified pointers.
  *
  * By mixing in this trait into your InputProcessor, you will only need to
  * handle pointer events, which abstract away both mouse and touch events into
  * a unified interface. This will actually prevent you from defining mouse or
  * touch callbacks, to avoid duplicated handling of events. For most games,
  * this should be the behavior that you want as it gives you easy
  * cross-platform from desktop to mobile, but in some rare case you may want
  * more fine-grained control and be able to treat mouse and touch events
  * slightly differently (most likely to adjust sensitivity of the moves), in
  * which case, you just do not use this mixin.
  *
  * The pointer of a touch is its own, from 0 to 9. The pointer of the mouse is
  * `PointerInputProcessor.MousePointer`, which is no finger: a mouse and a
  * finger that are down together stay apart.
  */
trait PointerInputProcessor extends InputProcessor {

  def pointerDown(x: Int, y: Int, pointer: Int, mouseButton: MouseButtons.MouseButton): Boolean = false
  final override def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    this.pointerDown(x, y, PointerInputProcessor.MousePointer, mouseButton)
  }
  final override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerDown(x, y, pointer, MouseButtons.Left)
  }

  def pointerUp(x: Int, y: Int, pointer: Int, mouseButton: MouseButtons.MouseButton): Boolean = false
  final override def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    this.pointerUp(x, y, PointerInputProcessor.MousePointer, mouseButton)
  }
  final override def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerUp(x, y, pointer, MouseButtons.Left)
  }

  /** A touch ended without being lifted on purpose: see `touchCancel`. It is a
    * `pointerUp` unless it is overridden. A mouse is never cancelled.
    */
  def pointerCancel(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerUp(x, y, pointer, MouseButtons.Left)
  }
  final override def touchCancel(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerCancel(x, y, pointer)
  }

  def pointerMoved(x: Int, y: Int, pointer: Int): Boolean = false
  final override def mouseMoved(x: Int, y: Int): Boolean = {
    this.pointerMoved(x, y, PointerInputProcessor.MousePointer)
  }
  final override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerMoved(x, y, pointer)
  }

}

object PointerInputProcessor {

  /** The pointer of the mouse. It is outside the pointers of touches, 0 to 9,
    * so it is not an index into an array of fingers.
    */
  final val MousePointer = -1

}

// TODO: We could probably do more mixins of InputProcessor to add functionalities
// like Click (sequence of down and up), or special move (like quick left/right drag on touch)
