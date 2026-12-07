package sgl.engine.scenetree

import scala.collection.mutable

import sgl.InputProcessor
import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.geometry.Vec2

/** Turns the callbacks of core's input processing into [[InputEvent]]s for a
  * tree, the bridge between a platform and the engine.
  *
  * A game that is the whole window installs it once:
  * `sgl.Input.setInputProcessor(new TreeInputProcessor(tree))`. The editor
  * makes its own events, in the coordinates of a panel, and calls
  * `dispatchInput` itself. An event counts as handled when a node called
  * `setInputAsHandled`.
  *
  * @param dispatch hands an event on and says whether it was handled. A
  *   [[SceneView]] maps the positions from its target to its viewport first.
  */
class TreeInputProcessor(dispatch: InputEvent => Boolean) extends InputProcessor {
  private var lastMouse: Option[Vec2] = None
  private val lastTouch = mutable.Map.empty[Int, Vec2]

  def this(tree: SceneTree) = this(event => {
    tree.dispatchInput(event)
    tree.isInputHandled
  })

  override def keyDown(key: Keys.Key): Boolean = dispatch(InputEvent.Key(key, pressed = true))
  override def keyUp(key: Keys.Key): Boolean = dispatch(InputEvent.Key(key, pressed = false))
  override def keyRepeated(key: Keys.Key): Boolean = dispatch(InputEvent.Key(key, pressed = true, echo = true))
  override def textInput(text: String): Boolean = dispatch(InputEvent.Text(text))

  override def mouseMoved(x: Int, y: Int): Boolean = {
    val position = Vec2(x.toFloat, y.toFloat)
    val relative = lastMouse.map(position - _).getOrElse(Vec2(0, 0))
    lastMouse = Some(position)
    dispatch(InputEvent.MouseMotion(position, relative))
  }

  override def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    val position = Vec2(x.toFloat, y.toFloat)
    lastMouse = Some(position)
    dispatch(InputEvent.MouseButton(mouseButton, pressed = true, position))
  }

  override def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    val position = Vec2(x.toFloat, y.toFloat)
    lastMouse = Some(position)
    dispatch(InputEvent.MouseButton(mouseButton, pressed = false, position))
  }

  override def mouseScrolled(amountX: Float, amountY: Float, unit: ScrollUnits.ScrollUnit): Boolean =
    dispatch(InputEvent.Scroll(Vec2(amountX, amountY), unit, lastMouse.getOrElse(Vec2(0, 0))))

  override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    val position = Vec2(x.toFloat, y.toFloat)
    lastTouch(pointer) = position
    dispatch(InputEvent.Touch(pointer, pressed = true, position))
  }

  override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    val position = Vec2(x.toFloat, y.toFloat)
    val relative = lastTouch.get(pointer).map(position - _).getOrElse(Vec2(0, 0))
    lastTouch(pointer) = position
    dispatch(InputEvent.Drag(pointer, position, relative))
  }

  override def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    lastTouch.remove(pointer)
    dispatch(InputEvent.Touch(pointer, pressed = false, Vec2(x.toFloat, y.toFloat)))
  }
}
