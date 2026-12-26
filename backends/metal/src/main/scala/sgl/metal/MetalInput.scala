package sgl.metal

import sgl.Input
import sgl.Input.Keys

import scala.collection.mutable

/** Tells the game of the keyboard and the mouse of a Mac. */
private[metal] final class MetalInput {
  import MetalInput._

  private val pressedKeys = mutable.Set.empty[Keys.Key]
  private val pressedButtons = mutable.Set.empty[Input.MouseButtons.MouseButton]
  private var mouseX = 0
  private var mouseY = 0

  /** Returns whether the event was one of them. See sgl_metal.h for the values. */
  def handle(kind: Int, a: Int, b: Int, c: Int, dx: Float, dy: Float): Boolean = {
    kind match {
      case KeyDown => key(a, b).foreach { key =>
        pressedKeys += key
        Input.inputProcessor.keyDown(key)
      }
      case KeyUp => key(a, b).foreach(key => if(pressedKeys.remove(key)) Input.inputProcessor.keyUp(key))
      case KeyRepeated => key(a, b).foreach(key => if(pressedKeys.contains(key)) Input.inputProcessor.keyRepeated(key))
      case Text =>
        val text = MetalText(MetalBridge.sgl_window_event_text())
        if(!text.exists(Character.isISOControl(_))) Input.inputProcessor.textInput(text)
      case MouseMoved =>
        moveTo(a, b)
        Input.inputProcessor.mouseMoved(a, b)
      case MouseDown =>
        moveTo(a, b)
        val pressed = button(c)
        pressedButtons += pressed
        Input.inputProcessor.mouseDown(a, b, pressed)
      case MouseUp =>
        moveTo(a, b)
        val released = button(c)
        if(pressedButtons.remove(released)) Input.inputProcessor.mouseUp(a, b, released)
      case Scrolled =>
        Input.inputProcessor.mouseScrolled(dx, dy, if(a != 0) Input.ScrollUnits.Pixels else Input.ScrollUnits.Notches)
      case _ => return false
    }
    true
  }

  /** Releases what is pressed, as the system tells the window that has the focus
    * when it is.
    */
  def releaseAll(): Unit = {
    val buttons = pressedButtons.toVector
    val keys = pressedKeys.toVector
    pressedButtons.clear()
    pressedKeys.clear()
    buttons.foreach(Input.inputProcessor.mouseUp(mouseX, mouseY, _))
    keys.foreach(Input.inputProcessor.keyUp)
  }

  private def moveTo(x: Int, y: Int): Unit = {
    mouseX = x
    mouseY = y
  }

  private def button(number: Int): Input.MouseButtons.MouseButton = number match {
    case 0 => Input.MouseButtons.Left
    case 1 => Input.MouseButtons.Right
    case 2 => Input.MouseButtons.Middle
    case other => Input.MouseButtons.Other(other)
  }
}

private[metal] object MetalInput {
  // The events of sgl_metal.h.
  val KeyDown = 1
  val KeyUp = 2
  val KeyRepeated = 3
  val Text = 4
  val MouseMoved = 5
  val MouseDown = 6
  val MouseUp = 7
  val Scrolled = 8
  val Resized = 9
  val Focused = 10
  val Close = 11

  private val Letters: Vector[Keys.Key] = Vector(
    Keys.A, Keys.B, Keys.C, Keys.D, Keys.E, Keys.F, Keys.G, Keys.H, Keys.I, Keys.J, Keys.K, Keys.L, Keys.M,
    Keys.N, Keys.O, Keys.P, Keys.Q, Keys.R, Keys.S, Keys.T, Keys.U, Keys.V, Keys.W, Keys.X, Keys.Y, Keys.Z
  )

  private val Digits: Vector[Keys.Key] =
    Vector(Keys.Num0, Keys.Num1, Keys.Num2, Keys.Num3, Keys.Num4, Keys.Num5, Keys.Num6, Keys.Num7, Keys.Num8, Keys.Num9)

  /** The keys that do the same on every keyboard, by the code that the system
    * has for them, kVK_Return and the like.
    */
  private val Codes: Map[Int, Keys.Key] = Map(
    36 -> Keys.Enter, 76 -> Keys.NumpadEnter, 48 -> Keys.Tab, 49 -> Keys.Space, 51 -> Keys.Backspace, 53 -> Keys.Escape,
    117 -> Keys.Delete, 115 -> Keys.Home, 119 -> Keys.End, 116 -> Keys.PageUp, 121 -> Keys.PageDown,
    123 -> Keys.Left, 124 -> Keys.Right, 125 -> Keys.Down, 126 -> Keys.Up,
    56 -> Keys.LeftShift, 60 -> Keys.RightShift, 59 -> Keys.LeftControl, 62 -> Keys.RightControl,
    58 -> Keys.LeftAlt, 61 -> Keys.RightAlt, 55 -> Keys.LeftMeta, 54 -> Keys.RightMeta,
    122 -> Keys.F1, 120 -> Keys.F2, 99 -> Keys.F3, 118 -> Keys.F4, 96 -> Keys.F5, 97 -> Keys.F6,
    98 -> Keys.F7, 100 -> Keys.F8, 101 -> Keys.F9, 109 -> Keys.F10, 103 -> Keys.F11, 111 -> Keys.F12
  )

  // Where digits and letters are on an American keyboard.
  private val DigitCodes = Vector(29, 18, 19, 20, 21, 23, 22, 26, 28, 25)
  private val LetterCodes =
    Vector(0, 11, 8, 2, 14, 3, 5, 4, 34, 38, 40, 37, 46, 45, 31, 35, 12, 15, 1, 17, 32, 9, 13, 7, 16, 6)

  /** The key with that code, which types that character without modifiers.
    *
    * A letter is the key that types it, wherever it is on the keyboard. When a
    * key types none of the ones that SGL has, such as on a Greek keyboard or
    * for the digits of a French one, it is the one of an American keyboard.
    */
  def key(code: Int, character: Int): Option[Keys.Key] = Codes.get(code).orElse {
    if(character >= 'a' && character <= 'z') Some(Letters(character - 'a'))
    else if(character >= '0' && character <= '9') Some(Digits(character - '0'))
    else if(DigitCodes.contains(code)) Some(Digits(DigitCodes.indexOf(code)))
    else if(character > 127 && LetterCodes.contains(code)) Some(Letters(LetterCodes.indexOf(code)))
    else None
  }
}
