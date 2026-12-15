package sgl.editor.gui

import scala.collection.mutable

import sgl.Input.Keys

/** A key with the modifiers held with it, such as Ctrl+Shift+Z. Modifiers
  * must match exactly: Ctrl+Z is not pressed by Ctrl+Shift+Z.
  */
final case class KeyChord(key: Keys.Key, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false) {
  private[gui] def modifiers: Int =
    (if(ctrl) Modifiers.Ctrl else 0) | (if(shift) Modifiers.Shift else 0) | (if(alt) Modifiers.Alt else 0)

  /** As menus show it: "Ctrl+Shift+Z". */
  val label: String = {
    val b = new StringBuilder
    if(ctrl) b ++= "Ctrl+"
    if(shift) b ++= "Shift+"
    if(alt) b ++= "Alt+"
    b ++= KeyChord.keyName(key)
    b.result()
  }

  override def toString: String = label
}

object KeyChord {
  /** Reads a chord as menus show it: "Ctrl+S", "Ctrl+Shift+Z", "F5", "Delete".
    * Keys are named as in `sgl.Input.Keys`, digits as themselves.
    */
  def parse(text: String): KeyChord = {
    val parts = text.split('+').map(_.trim).filter(_.nonEmpty)
    require(parts.nonEmpty, s"No key in '$text'")
    var chord = KeyChord(keyNamed(parts.last))
    parts.init.foreach(_.toLowerCase match {
      case "ctrl" | "control" | "cmd" => chord = chord.copy(ctrl = true)
      case "shift" => chord = chord.copy(shift = true)
      case "alt" => chord = chord.copy(alt = true)
      case other => throw new IllegalArgumentException(s"Unknown modifier '$other' in '$text'")
    })
    chord
  }

  private val named: Map[String, Keys.Key] = {
    import Keys._
    val all: Seq[Keys.Key] = Seq(
      A, B, C, D, E, F, G, H, I, J, K, L, M, N, O, P, Q, R, S, T, U, V, W, X, Y, Z,
      Num0, Num1, Num2, Num3, Num4, Num5, Num6, Num7, Num8, Num9,
      Space, Enter, NumpadEnter, Escape, Backspace, Tab, Delete, Home, End, PageUp, PageDown,
      F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12, Left, Up, Right, Down
    )
    all.map(k => keyName(k).toLowerCase -> k).toMap ++ all.map(k => k.toString.toLowerCase -> k).toMap ++
      Map("del" -> Delete, "esc" -> Escape, "return" -> Enter)
  }

  private def keyNamed(name: String): Keys.Key =
    named.getOrElse(name.toLowerCase, throw new IllegalArgumentException(s"Unknown key '$name'"))

  private[gui] def keyName(key: Keys.Key): String = key match {
    case n: Keys.NumKey => n.toInt.toString
    case Keys.Escape => "Esc"
    case Keys.PageUp => "Page Up"
    case Keys.PageDown => "Page Down"
    case other => other.toString
  }
}

/** Bits of the modifier keys held, as the toolkit tracks them from key
  * events: core reports the keys, not modifiers.
  */
object Modifiers {
  final val Ctrl = 1
  final val Shift = 2
  final val Alt = 4
}

/** A named action of the application, with the chords that run it, Godot's
  * shortcuts of the editor settings. Made by [[Shortcuts.register]].
  *
  * @param whileEditingText whether its chords work while a text field has
  *   the keyboard, where most keys are typing.
  * @param repeat whether a key held down runs it again with each repeat.
  */
final class Command private[gui] (
    val name: String,
    val label: String,
    private[gui] var chordList: Vector[KeyChord],
    val whileEditingText: Boolean,
    val repeat: Boolean
) {
  // The presses not taken yet: those of the frame `newerFrame`, and those of
  // the frame before it. Older ones are dropped.
  private[gui] var older = 0
  private[gui] var newer = 0
  private[gui] var newerFrame = Long.MinValue

  private[gui] def age(frame: Long): Unit = if(newerFrame != frame) {
    older = if(newerFrame == frame - 1) newer else 0
    newer = 0
    newerFrame = frame
  }

  def chords: Vector[KeyChord] = chordList

  /** The first chord, as menus show it, or "". */
  def shortcutLabel: String = chordList.headOption.fold("")(_.label)

  override def toString: String = s"Command($name)"
}

/** The registry of commands and their key chords.
  *
  * {{{
  * val save = gui.shortcuts.register("scene.save", "Save Scene", KeyChord.parse("Ctrl+S"))
  * // each frame, wherever it is handled:
  * if(gui.shortcuts.pressed(save)) saveScene()
  * // a command that repeats runs once per press: a slow frame can see several
  * while(gui.shortcuts.pressed(undo)) history.undo()
  * // and in a menu, which shows the chord and runs the same command:
  * m.item(save)
  * }}}
  *
  * At the start of each frame, key presses that match a chord trigger its
  * command, unless a text field has the keyboard (see
  * [[Command.whileEditingText]]; the chords a text field edits with, such as
  * Ctrl+Z, stay the field's even then), or a modal dialog is open; the key is
  * then taken from the widgets. Menus and code trigger commands too. Each
  * press is pending until [[pressed]] takes it, which can be later in the
  * same frame or in the next one; after that it is dropped.
  */
final class Shortcuts private[gui] () {
  private val byName = mutable.LinkedHashMap.empty[String, Command]
  private val ordered = mutable.ArrayBuffer.empty[Command]
  private var frame = 0L

  /** Adds a command, or replaces the one of that name. */
  def register(name: String, label: String, chords: KeyChord*): Command = register(name, label, whileEditingText = false, repeat = false, chords*)

  def register(name: String, label: String, whileEditingText: Boolean, repeat: Boolean, chords: KeyChord*): Command = {
    val command = new Command(name, label, chords.toVector, whileEditingText, repeat)
    byName.get(name) match {
      case Some(old) => ordered(ordered.indexOf(old)) = command
      case None => ordered += command
    }
    byName(name) = command
    command
  }

  def apply(name: String): Command = byName.getOrElse(name, throw new NoSuchElementException(s"No command named '$name'"))
  def get(name: String): Option[Command] = byName.get(name)
  def commands: Iterable[Command] = byName.values

  /** Binds other chords to a command, from the user's settings. */
  def rebind(command: Command, chords: KeyChord*): Unit = command.chordList = chords.toVector

  /** The command a chord runs, if any. */
  def commandFor(chord: KeyChord): Option[Command] = byName.values.find(_.chordList.contains(chord))

  /** Runs a command as if its chord was pressed. */
  def trigger(command: Command): Unit = {
    command.age(frame)
    command.newer += 1
  }

  /** Whether the command was triggered and not taken yet. Takes one press:
    * a key held down that repeats can press it several times in a frame.
    */
  def pressed(command: Command): Boolean = {
    command.age(frame)
    if(command.older > 0) { command.older -= 1; true }
    else if(command.newer > 0) { command.newer -= 1; true }
    else false
  }

  /** Takes every press of the command pending, and tells how many there were. */
  def pressedCount(command: Command): Int = {
    command.age(frame)
    val n = command.older + command.newer
    command.older = 0
    command.newer = 0
    n
  }

  /** Whether the command is pending, without taking it. */
  def isPending(command: Command): Boolean = {
    command.age(frame)
    command.older + command.newer > 0
  }

  private[gui] def beginFrame(frameNumber: Long): Unit = frame = frameNumber

  /** Triggers the command of a key press, and tells whether there was one. */
  private[gui] def dispatch(key: Keys.Key, modifiers: Int, echo: Boolean, editingText: Boolean): Boolean =
    if(editingText && TextEnded.reserved(key, modifiers)) false
    else {
      var found = false
      var i = 0
      while(!found && i < ordered.length) {
        val command = ordered(i)
        if((!editingText || command.whileEditingText) && (!echo || command.repeat) && matches(command, key, modifiers)) {
          trigger(command)
          found = true
        }
        i += 1
      }
      found
    }

  private def matches(command: Command, key: Keys.Key, modifiers: Int): Boolean = {
    val chords = command.chordList
    var i = 0
    var found = false
    while(!found && i < chords.length) {
      val c = chords(i)
      found = c.key == key && c.modifiers == modifiers
      i += 1
    }
    found
  }
}
