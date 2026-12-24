package sgl

import stainless.annotation.contracts.changesStable
import stainless.lang.StaticChecks._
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

  @changesStable
  def keyDown(key: Keys.Key): Boolean = {
    false
  }
  @changesStable
  def keyUp(key: Keys.Key): Boolean = {
    false
  }
  /** A key that is held down repeats, as it does in a text field.
    *
    * When it starts to and how often is a setting of the user, and most
    * platforms only repeat the last key that went down. The key has been down
    * all along: this is not followed by a `keyUp` of its own.
    */
  @changesStable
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
  @changesStable
  def textInput(text: String): Boolean = {
    false
  }

  // Mouse events, no "drag" events as this is simply derived from down + moved events.
  @changesStable
  def mouseMoved(x: Int, y: Int): Boolean = {
    false
  }
  @changesStable
  def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    false
  }
  @changesStable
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
  @changesStable
  def mouseScrolled(amountX: Float, amountY: Float, unit: ScrollUnits.ScrollUnit): Boolean = {
    false
  }

  @changesStable
  def systemAction(action: InputActions.Action): Boolean = {
    false
  }

  /*
   * Touch events: Moved means that the cursor is currently touching (different interpretation
   * from the mouse, where it just means moving and not necessarly pressed). The pointer is
   * the id of the pointer that is touching, to support multi-touch. Arguably, this
   * could be called touchDragged, and maybe that's a better name?
   */

  @changesStable
  def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    require(0 <= pointer && pointer < 10)
    false
  }
  @changesStable
  def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    require(0 <= pointer && pointer < 10)
    false
  }
  @changesStable
  def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    require(0 <= pointer && pointer < 10)
    false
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
  */
trait PointerInputProcessor extends InputProcessor {

  def pointerDown(x: Int, y: Int, pointer: Int, mouseButton: MouseButtons.MouseButton): Boolean = false
  final override def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    this.pointerDown(x, y, 1, mouseButton)
  }
  final override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerDown(x, y, pointer, MouseButtons.Left)
  }

  def pointerUp(x: Int, y: Int, pointer: Int, mouseButton: MouseButtons.MouseButton): Boolean = false
  final override def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    this.pointerUp(x, y, 1, mouseButton)
  }
  final override def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerUp(x, y, pointer, MouseButtons.Left)
  }

  def pointerMoved(x: Int, y: Int, pointer: Int): Boolean = false
  final override def mouseMoved(x: Int, y: Int): Boolean = {
    this.pointerMoved(x, y, 1) 
  }
  final override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    this.pointerMoved(x, y, pointer)
  }

}

// TODO: We could probably do more mixins of InputProcessor to add functionalities
// like Click (sequence of down and up), or special move (like quick left/right drag on touch)
