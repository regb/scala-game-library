package sgl.ui

import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.InputProcessor

/** Tells an interface of the input of SGL, and tells SGL what the interface
  * made use of. Put it before the processor of the game, with a
  * `CombinedInputProcessor`, and the game gets what is left:
  *
  * {{{
  * Input.setInputProcessor(new CombinedInputProcessor(new InterfaceInput(ui), game))
  * }}}
  *
  * The left button of the mouse and the first finger are the pointer, and the
  * right button is the other one.
  *
  * @param scale how many pixels a unit of the interface is, asked for each event
  */
final class InterfaceInput(ui: Interface, scale: () => Float = () => 1f) extends InputProcessor {
  private var shift = 0

  private def unit(pixel: Int): Float = pixel / scale()

  override def keyDown(key: Keys.Key): Boolean = {
    if(key == Keys.LeftShift || key == Keys.RightShift) shift += 1
    ui.keyDown(key, shift > 0)
  }
  override def keyUp(key: Keys.Key): Boolean = {
    if(key == Keys.LeftShift || key == Keys.RightShift) shift = scala.math.max(0, shift - 1)
    false
  }
  override def keyRepeated(key: Keys.Key): Boolean = ui.keyRepeated(key)
  override def textInput(text: String): Boolean = ui.textInput(text)

  override def mouseMoved(x: Int, y: Int): Boolean = { at(x, y); ui.pointerMoved(unit(x), unit(y)) }
  override def mouseDown(x: Int, y: Int, button: MouseButtons.MouseButton): Boolean = button match {
    case MouseButtons.Left => at(x, y); ui.pointerDown(unit(x), unit(y))
    case MouseButtons.Right => ui.pointerSecondary(unit(x), unit(y))
    case _ => ui.catches(unit(x), unit(y))
  }
  override def mouseUp(x: Int, y: Int, button: MouseButtons.MouseButton): Boolean = button match {
    case MouseButtons.Left => ui.pointerUp(unit(x), unit(y))
    case _ => ui.catches(unit(x), unit(y))
  }
  override def mouseScrolled(amountX: Float, amountY: Float, unit: ScrollUnits.ScrollUnit): Boolean = {
    // Browsers count in pixels, about a hundred for a notch of a wheel.
    val notches = unit match {
      case ScrollUnits.Pixels => amountY / 100f
      case _ => amountY
    }
    ui.wheel(notches, pointerX, pointerY)
  }

  // Where the pointer was last, for the wheel, which is not told.
  private var pointerX = 0f
  private var pointerY = 0f
  private def at(x: Int, y: Int): Unit = {
    pointerX = unit(x)
    pointerY = unit(y)
  }

  override def touchDown(x: Int, y: Int, pointer: Int): Boolean =
    if(pointer == 0) ui.pointerDown(unit(x), unit(y)) else ui.catches(unit(x), unit(y))
  override def touchMoved(x: Int, y: Int, pointer: Int): Boolean =
    if(pointer == 0) ui.pointerMoved(unit(x), unit(y)) else ui.catches(unit(x), unit(y))
  override def touchUp(x: Int, y: Int, pointer: Int): Boolean =
    if(pointer == 0) {
      val used = ui.pointerUp(unit(x), unit(y))
      // A finger is nowhere once lifted: nothing stays pointed at.
      ui.pointerGone()
      used
    } else ui.catches(unit(x), unit(y))
  // What was pressed is let go of, and not clicked.
  override def touchCancel(x: Int, y: Int, pointer: Int): Boolean =
    if(pointer == 0) {
      val used = ui.pointerCancel()
      ui.pointerGone()
      used
    } else ui.catches(unit(x), unit(y))
}
