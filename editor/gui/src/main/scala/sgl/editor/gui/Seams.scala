package sgl.editor.gui

import sgl.util.Loader

/** Where text fields copy to and paste from.
  *
  * On a platform it is the system clipboard, through core's window:
  * `Clipboard(Window.copyText, () => Window.pasteText())`. Pasting completes
  * later where the platform asks the user, which text fields allow: the text
  * goes where the caret is when it arrives.
  */
trait Clipboard {
  def copyText(text: String): Unit
  def pasteText(): Loader[String]
}

object Clipboard {
  def apply(copy: String => Unit, paste: () => Loader[String]): Clipboard = new Clipboard {
    override def copyText(text: String): Unit = copy(text)
    override def pasteText(): Loader[String] = paste()
  }

  /** A clipboard of its own, for tests and for platforms without one. */
  final class InMemory(var text: String = "") extends Clipboard {
    override def copyText(value: String): Unit = text = value
    override def pasteText(): Loader[String] = Loader.successful(text)
  }
}

/** The shapes of mouse cursor the toolkit asks for, in [[Gui.wantedCursor]].
  * Core has no way to change the cursor yet: a host applies it when it can.
  */
enum CursorShape {
  case Arrow
  /** Over text that can be edited: an I-beam. */
  case Text
  /** Over what resizes or drags sideways: splitters, number fields. */
  case ResizeHorizontal
  case ResizeVertical
  case Move
  /** Over what can be clicked to go somewhere. */
  case Hand
  /** Over where what is dragged cannot be dropped. */
  case Forbidden
}
