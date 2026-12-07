package sgl.editor.gui.scenetree

import sgl.editor.gui.GuiEvent
import sgl.engine.scenetree.InputEvent

/** The events of the toolkit as the node engine takes them: what a viewport
  * showing a running game hands to its tree.
  *
  * {{{
  * val view = gui.viewport("game", target.texture)
  * view.events.foreach(e => SceneTreeEvents.toInputEvent(e).foreach(tree.dispatchInput))
  * }}}
  *
  * Kept apart from the toolkit, which depends on core only.
  */
object SceneTreeEvents {
  /** The same event, or `None` for one the engine has no event for. */
  def toInputEvent(event: GuiEvent): Option[InputEvent] = event match {
    case GuiEvent.Key(key, pressed, echo) => Some(InputEvent.Key(key, pressed, echo))
    case GuiEvent.MouseButton(button, pressed, position) => Some(InputEvent.MouseButton(button, pressed, position))
    case GuiEvent.MouseMotion(position, relative) => Some(InputEvent.MouseMotion(position, relative))
    case GuiEvent.Scroll(delta, unit, position) => Some(InputEvent.Scroll(delta, unit, position))
    case GuiEvent.Text(text) => Some(InputEvent.Text(text))
    case GuiEvent.FocusLost => None
  }
}
