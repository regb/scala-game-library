package sgl.editor.gui

import sgl.InputProcessor
import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.geometry.Vec2

/** An input event, as the toolkit consumes it.
  *
  * The same shapes as the node engine's `InputEvent`, so that a panel showing
  * a game forwards them with a one to one conversion, but its own type: the
  * toolkit depends on core only. Positions are in pixels of the window, from
  * the top left, except in what [[Gui.viewport]] hands out, which are relative
  * to the viewport. Keys and buttons are core's.
  */
sealed trait GuiEvent {
  /** The same event, with its position moved by (`dx`, `dy`). */
  def translate(dx: Float, dy: Float): GuiEvent = this
}

object GuiEvent {
  /** A key went down or up. `echo` is a repeat sent while it is held. */
  final case class Key(key: Keys.Key, pressed: Boolean, echo: Boolean = false) extends GuiEvent

  final case class MouseButton(button: MouseButtons.MouseButton, pressed: Boolean, position: Vec2) extends GuiEvent {
    override def translate(dx: Float, dy: Float): GuiEvent = copy(position = Vec2(position.x + dx, position.y + dy))
  }

  /** `relative` is the move since the previous one. */
  final case class MouseMotion(position: Vec2, relative: Vec2) extends GuiEvent {
    override def translate(dx: Float, dy: Float): GuiEvent = copy(position = Vec2(position.x + dx, position.y + dy))
  }

  /** Scrolling, positive to the right and down, in the unit of the platform. */
  final case class Scroll(delta: Vec2, unit: ScrollUnits.ScrollUnit, position: Vec2) extends GuiEvent {
    override def translate(dx: Float, dy: Float): GuiEvent = copy(position = Vec2(position.x + dx, position.y + dy))
  }

  /** Text typed, after the keyboard layout and input method. */
  final case class Text(text: String) extends GuiEvent

  /** The window lost the keyboard and mouse: whatever is held is released. */
  case object FocusLost extends GuiEvent
}

/** Feeds core's input callbacks to a [[Gui]], for a host where the toolkit is
  * the whole window: `sgl.Input.setInputProcessor(new GuiInputProcessor(gui))`.
  *
  * Touches are taken as the left mouse button, the first finger only. Every
  * event counts as handled.
  */
class GuiInputProcessor(gui: Gui) extends InputProcessor {
  private var lastX = 0f
  private var lastY = 0f

  private def at(x: Int, y: Int): Vec2 = {
    lastX = x.toFloat
    lastY = y.toFloat
    Vec2(lastX, lastY)
  }

  override def keyDown(key: Keys.Key): Boolean = { gui.input(GuiEvent.Key(key, pressed = true)); true }
  override def keyUp(key: Keys.Key): Boolean = { gui.input(GuiEvent.Key(key, pressed = false)); true }
  override def keyRepeated(key: Keys.Key): Boolean = { gui.input(GuiEvent.Key(key, pressed = true, echo = true)); true }
  override def textInput(text: String): Boolean = { gui.input(GuiEvent.Text(text)); true }

  override def mouseMoved(x: Int, y: Int): Boolean = {
    val dx = x - lastX
    val dy = y - lastY
    gui.input(GuiEvent.MouseMotion(at(x, y), Vec2(dx, dy)))
    true
  }

  override def mouseDown(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    gui.input(GuiEvent.MouseButton(mouseButton, pressed = true, at(x, y)))
    true
  }

  override def mouseUp(x: Int, y: Int, mouseButton: MouseButtons.MouseButton): Boolean = {
    gui.input(GuiEvent.MouseButton(mouseButton, pressed = false, at(x, y)))
    true
  }

  override def mouseScrolled(amountX: Float, amountY: Float, unit: ScrollUnits.ScrollUnit): Boolean = {
    gui.input(GuiEvent.Scroll(Vec2(amountX, amountY), unit, Vec2(lastX, lastY)))
    true
  }

  override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
    if(pointer == 0) gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, at(x, y)))
    true
  }

  override def touchMoved(x: Int, y: Int, pointer: Int): Boolean = {
    if(pointer == 0) mouseMoved(x, y)
    true
  }

  override def touchUp(x: Int, y: Int, pointer: Int): Boolean = {
    if(pointer == 0) gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, at(x, y)))
    true
  }
}
