package sgl
package native

import _root_.sgl._
import _root_.sgl.util._

import scalanative.unsafe._
import scalanative.unsigned._

import sdl2.SDL._
import sdl2.Extras._

trait NativeInputProvider {
  this: LoggingProvider =>

  private implicit val LogTag: NativeInputProvider.this.Logger.Tag = Logger.Tag("sgl.native.input")

  def registerInputListeners(): Unit = { }

  // Events are being processed in the game loop main thread, so they can be dispatched right away.
  def handleEvent(event: Ptr[SDL_Event]): Unit = {
    event.type_ match {
      case SDL_KEYDOWN =>
        val keyEvent = event.key
        //SDL2 re-trigger events when holding the key for some time
        val repeated = keyEvent.repeat != 0.toUByte
        keycodeToEvent
        .andThen(key =>
          if(repeated) Input.inputProcessor.keyRepeated(key) else Input.inputProcessor.keyDown(key))
        .applyOrElse(keyEvent.keysym.sym,
                     (keycode: SDL_Keycode) => logger.debug("ignoring event with keycode: " + keycode))
      case SDL_KEYUP =>
        keycodeToEvent
        .andThen(key =>
          Input.inputProcessor.keyUp(key))
        .applyOrElse(event.key.keysym.sym,
                     (keycode: SDL_Keycode) => logger.debug("ignoring event with keycode: " + keycode))

      case SDL_TEXTINPUT =>
        // With the left alt key it is a shortcut: the right one is AltGr.
        val modifiers = SDL_GetModState()
        val text = fromCString(event.text.at4.asInstanceOf[CString], java.nio.charset.StandardCharsets.UTF_8)
        if(text.nonEmpty && !text.exists(Character.isISOControl) && (modifiers & (KMOD_LALT | KMOD_GUI)) == 0.toUInt)
          Input.inputProcessor.textInput(text)

      case SDL_MOUSEBUTTONDOWN =>
        //TODO: check 'which' field to ignore TOUCH events
        val mouseButtonEvent = event.button
        Input.inputProcessor.mouseDown(mouseButtonEvent.x, mouseButtonEvent.y, buttonToMouseButton(mouseButtonEvent.button))

      case SDL_MOUSEBUTTONUP =>
        //TODO: check 'which' field to ignore TOUCH events
        val mouseButtonEvent = event.button
        Input.inputProcessor.mouseUp(mouseButtonEvent.x, mouseButtonEvent.y, buttonToMouseButton(mouseButtonEvent.button))

      case SDL_MOUSEMOTION =>
        val motionEvent = event.motion
        Input.inputProcessor.mouseMoved(motionEvent.x, motionEvent.y)

      case SDL_MOUSEWHEEL =>
        // SDL counts to the right, and up.
        val wheelEvent = event.wheel
        Input.inputProcessor.mouseScrolled(wheelEvent.x.toFloat, (-wheelEvent.y).toFloat, Input.ScrollUnits.Notches)

      case _ =>
        ()
    }
  }

  private def buttonToMouseButton(mouseButton: UByte): Input.MouseButtons.MouseButton =
    mouseButton match {
      case SDL_BUTTON_LEFT => Input.MouseButtons.Left
      case SDL_BUTTON_MIDDLE => Input.MouseButtons.Middle
      case SDL_BUTTON_RIGHT => Input.MouseButtons.Right
      case other => Input.MouseButtons.Other(other.toInt)
    }

  private def keycodeToEvent: PartialFunction[SDL_Keycode, Input.Keys.Key] = {
    case SDLK_a => Input.Keys.A
    case SDLK_b => Input.Keys.B
    case SDLK_c => Input.Keys.C
    case SDLK_d => Input.Keys.D
    case SDLK_e => Input.Keys.E
    case SDLK_f => Input.Keys.F
    case SDLK_g => Input.Keys.G
    case SDLK_h => Input.Keys.H
    case SDLK_i => Input.Keys.I
    case SDLK_j => Input.Keys.J
    case SDLK_k => Input.Keys.K
    case SDLK_l => Input.Keys.L
    case SDLK_m => Input.Keys.M
    case SDLK_n => Input.Keys.N
    case SDLK_o => Input.Keys.O
    case SDLK_p => Input.Keys.P
    case SDLK_q => Input.Keys.Q
    case SDLK_r => Input.Keys.R
    case SDLK_s => Input.Keys.S
    case SDLK_t => Input.Keys.T
    case SDLK_u => Input.Keys.U
    case SDLK_v => Input.Keys.V
    case SDLK_w => Input.Keys.W
    case SDLK_x => Input.Keys.X
    case SDLK_y => Input.Keys.Y
    case SDLK_z => Input.Keys.Z

    case SDLK_0 => Input.Keys.Num0
    case SDLK_1 => Input.Keys.Num1
    case SDLK_2 => Input.Keys.Num2
    case SDLK_3 => Input.Keys.Num3
    case SDLK_4 => Input.Keys.Num4
    case SDLK_5 => Input.Keys.Num5
    case SDLK_6 => Input.Keys.Num6
    case SDLK_7 => Input.Keys.Num7
    case SDLK_8 => Input.Keys.Num8
    case SDLK_9 => Input.Keys.Num9

    case SDLK_KP_0 => Input.Keys.Num0
    case SDLK_KP_1 => Input.Keys.Num1
    case SDLK_KP_2 => Input.Keys.Num2
    case SDLK_KP_3 => Input.Keys.Num3
    case SDLK_KP_4 => Input.Keys.Num4
    case SDLK_KP_5 => Input.Keys.Num5
    case SDLK_KP_6 => Input.Keys.Num6
    case SDLK_KP_7 => Input.Keys.Num7
    case SDLK_KP_8 => Input.Keys.Num8
    case SDLK_KP_9 => Input.Keys.Num9

    case SDLK_SPACE => Input.Keys.Space
    case SDLK_RETURN => Input.Keys.Enter
    case SDLK_KP_ENTER => Input.Keys.NumpadEnter
    case SDLK_ESCAPE => Input.Keys.Escape
    case SDLK_BACKSPACE => Input.Keys.Backspace
    case SDLK_LSHIFT => Input.Keys.LeftShift
    case SDLK_RSHIFT => Input.Keys.RightShift
    case SDLK_LCTRL => Input.Keys.LeftControl
    case SDLK_RCTRL => Input.Keys.RightControl
    case SDLK_LALT => Input.Keys.LeftAlt
    case SDLK_RALT => Input.Keys.RightAlt
    case SDLK_LGUI => Input.Keys.LeftMeta
    case SDLK_RGUI => Input.Keys.RightMeta
    case SDLK_TAB => Input.Keys.Tab
    case SDLK_DELETE => Input.Keys.Delete
    case SDLK_HOME => Input.Keys.Home
    case SDLK_END => Input.Keys.End
    case SDLK_PAGEUP => Input.Keys.PageUp
    case SDLK_PAGEDOWN => Input.Keys.PageDown
    case SDLK_F1 => Input.Keys.F1
    case SDLK_F2 => Input.Keys.F2
    case SDLK_F3 => Input.Keys.F3
    case SDLK_F4 => Input.Keys.F4
    case SDLK_F5 => Input.Keys.F5
    case SDLK_F6 => Input.Keys.F6
    case SDLK_F7 => Input.Keys.F7
    case SDLK_F8 => Input.Keys.F8
    case SDLK_F9 => Input.Keys.F9
    case SDLK_F10 => Input.Keys.F10
    case SDLK_F11 => Input.Keys.F11
    case SDLK_F12 => Input.Keys.F12

    case SDLK_UP => Input.Keys.Up
    case SDLK_DOWN => Input.Keys.Down
    case SDLK_LEFT => Input.Keys.Left
    case SDLK_RIGHT => Input.Keys.Right
  }

}
