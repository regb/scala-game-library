package sgl.editor.gui

import scala.util.Success

import sgl.Input.Keys

/** Fields of one line of text: Godot's `LineEdit`. */
trait TextFields { this: Gui =>
  import GuiCore._

  /** How the last call to [[editText]] ended an edit, if it did. */
  private[gui] var textEnded = TextEnded.None

  /** A field of one line of text. Returns its text.
    *
    * A click gives it the keyboard and puts the caret there; Tab gives it the
    * keyboard with its text selected. It edits as text fields do: arrows
    * (with Ctrl, by words; with Shift, selecting), Home and End, Backspace
    * and Delete, Ctrl+A, Ctrl+C, Ctrl+X and Ctrl+V with the [[clipboard]],
    * Ctrl+Z to undo and Ctrl+Shift+Z or Ctrl+Y to redo (before the commands
    * of the application bound to them), selection with the mouse, a double
    * click selects a word. The text scrolls sideways to keep the caret in
    * sight, and is cut with "…" when it does not fit and is not typed in.
    *
    * Enter, Tab, or a click elsewhere, ends the edit and keeps the text, which
    * [[lastItem]] tells as `committed` if it changed (Enter is told as
    * `submitted` in any case); Escape ends it and gives back the text it
    * started with.
    *
    * A field that is not drawn in a frame while it is typed in loses the
    * keyboard and its edit is cancelled, without a commit. When the value
    * given changes while it is typed in (an inspector showing another node),
    * the edit starts again from the new value: what was typed is dropped,
    * not committed onto it.
    *
    * @param live whether the text returned changes as it is typed, or only
    *   when the edit is committed: an inspector, which makes an undo step of
    *   each change, wants the latter.
    * @param hint shown, dimmed, while the field is empty.
    * @param tooltip shown when the mouse rests on it, even disabled.
    */
  def textField(label: String, value: String, hint: String = "", live: Boolean = true, enabled: Boolean = true): String =
    textField(label, value, hint, live, enabled, tooltip = "")

  def textField(label: String, value: String, hint: String, live: Boolean, enabled: Boolean, tooltip: String): String = {
    val id = widgetId(label)
    val box = nextBox(theme.metrics.rowHeight * 6, 0f)
    val result =
      if(!enabled) {
        item.reset(id, box)
        passiveHover(id, box)
        drawField(box, hovered = false, focused = false)
        clipped(box.inset(theme.metrics.lineWidth)) {
          drawTextFit(box, value, theme.colors.textDisabled, theme.metrics.padding)
        }
        value
      } else editText(id, box, value, hint, live, selectAllOnFocus = false)
    if(tooltip.nonEmpty) this.tooltip(tooltip)
    result
  }

  private[gui] def drawField(box: Box, hovered: Boolean, focused: Boolean): Unit =
    drawRoundRect(box, if(hovered && !focused) theme.colors.fieldHover else theme.colors.field,
      if(focused) theme.colors.accent else null)

  /** The editing of a text in a box, shared by every widget that is typed in.
    *
    * @param filter the characters that can be typed, or null for any.
    */
  private[gui] def editText(id: Long, box: Box, value: String, hint: String, live: Boolean,
      selectAllOnFocus: Boolean, filter: Char => Boolean = null): String = {
    val m = theme.metrics
    val c = theme.colors
    focusable(id)
    val bits = behavior(id, box, focusable = true)
    if((bits & Hovered) != 0 || activeId == id) wantCursor(CursorShape.Text)
    var result = value
    var committed = false
    var submitted = false
    var activated = false
    textEnded = TextEnded.None

    // The field lost the keyboard: what was typed is kept, unless the value
    // changed meanwhile.
    if(focusedId != id) {
      val lost =
        if(textEdit != null && textEdit.id == id) textEdit
        else if(lostEdit != null && lostEdit.id == id) lostEdit
        else null
      if(lost != null) {
        if(lost.changed && lost.text != lost.original && sameValue(lost, value)) {
          result = lost.text
          committed = true
        }
        textEnded = TextEnded.FocusLost
        if(lost eq textEdit) textEdit = null else lostEdit = null
      }
    }

    var e: TextEditState = null
    if(focusedId == id) {
      e = textEdit
      // The value changed under the edit: it starts again from the new one.
      var restartCaret = -1
      if(e != null && e.id == id && !sameValue(e, value)) {
        restartCaret = e.caret
        textEdit = null
        e = null
      }
      if(e == null || e.id != id) {
        if(e != null) {
          e.lostFrame = frameCount
          lostEdit = e
        }
        e = new TextEditState(id, value)
        textEdit = e
        e.blinkStart = time
        if(selectAllOnFocus || (focusByKeyboard && restartCaret < 0)) e.selectAll()
        else if(restartCaret >= 0) { e.caret = restartCaret.min(value.length); e.anchor = e.caret }
        activated = true
      }
      e.lastSeenFrame = frameCount
      val size = m.fontSize
      val textX = box.x + m.padding - e.scroll

      // The mouse places the caret, selects by dragging, and selects a word
      // with a double click. A press that gave the keyboard with everything
      // selected leaves it so.
      if((bits & Pressed) != 0 && !(activated && selectAllOnFocus)) {
        val at = TextMetrics.indexAt(e.buffer, mouseX - textX, size)
        if((bits & DoubleClicked) != 0) selectWord(e, at)
        else {
          e.caret = at
          if(!shiftHeld) e.anchor = at
        }
        e.breakStep()
        e.blinkStart = time
      } else if((bits & Held) != 0 && (mouseDeltaX != 0f || mouseDeltaY != 0f)) {
        e.caret = TextMetrics.indexAt(e.buffer, mouseX - textX, size)
      }

      var ended = false
      var byTab = false
      var i = 0
      while(i < events.length && !ended) {
        if(!eventTaken(i)) events(i) match {
          case GuiEvent.Text(typed) =>
            eventTaken(i) = true
            val mods = eventModifiers(i)
            // Ctrl alone makes shortcuts, not text; Ctrl and Alt is AltGr.
            if((mods & Modifiers.Ctrl) == 0 || (mods & Modifiers.Alt) != 0) {
              val clean = sanitize(typed, filter, multiline = false)
              if(clean.nonEmpty) {
                e.step(TextEditState.KindTyping)
                e.insert(clean)
              }
            }
            e.blinkStart = time
          case GuiEvent.Key(key, true, echo) =>
            val mods = eventModifiers(i)
            eventTaken(i) = true
            e.blinkStart = time
            if(!editKey(e, key, mods, id, filter, multiline = false)) key match {
              case Keys.Up => moveCaret(e, 0, (mods & Modifiers.Shift) != 0)
              case Keys.Down => moveCaret(e, e.buffer.length, (mods & Modifiers.Shift) != 0)
              case Keys.Enter | Keys.NumpadEnter if !echo =>
                result = e.text
                committed = e.text != e.original
                submitted = true
                textEnded = TextEnded.Submitted
                ended = true
              case Keys.Escape if !echo =>
                result = if(live) e.original else value
                textEnded = TextEnded.Cancelled
                ended = true
              case Keys.Tab =>
                // Left for the focus to move on.
                eventTaken(i) = false
                result = e.text
                committed = e.changed && e.text != e.original
                textEnded = TextEnded.Tabbed
                ended = true
                byTab = true
              case _ => ()
            }
          case _ => ()
        }
        // A paste completes now, or in a later frame.
        if(!ended) takePaste(e, id, filter, multiline = false)
        i += 1
      }
      if(!ended) takePaste(e, id, filter, multiline = false)

      if(ended) {
        textEdit = null
        // Tab leaves the keyboard for the end of the frame to move on.
        if(!byTab) setFocus(0L, byKeyboard = false)
        e = null
      } else {
        if(live) result = e.text
        e.lastResult = result
        // Keep the caret in sight.
        val inner = (box.width - 2 * m.padding).max(1f)
        val caretX = TextMetrics.prefixWidth(e.buffer, e.caret, size)
        val total = if(e.caret == e.buffer.length) caretX else caretX + widthFrom(e.buffer, e.caret, size)
        if(caretX - e.scroll > inner) e.scroll = caretX - inner
        if(caretX - e.scroll < 0f) e.scroll = caretX
        e.scroll = e.scroll.min((total - inner + m.lineWidth * 2).max(0f)).max(0f)
      }
    }
    val edited = result != value

    // Drawing.
    val focused = e != null
    drawField(box, (bits & Hovered) != 0, focused)
    clipped(box.inset(m.lineWidth)) {
      val size = m.fontSize
      val lineHeight = TextMetrics.lineHeight(size)
      val ty = box.y + (box.height - lineHeight) / 2f
      if(focused) {
        val textX = box.x + m.padding - e.scroll
        if(e.hasSelection) {
          val x0 = textX + TextMetrics.prefixWidth(e.buffer, e.selectionStart, size)
          val x1 = x0 + widthBetween(e.buffer, e.selectionStart, e.selectionEnd, size)
          drawRect(x0, ty, x1 - x0, lineHeight, c.selection)
        }
        // Only what is in sight is drawn: a field may hold a whole file.
        val n = e.buffer.length
        var start = 0
        var startX = 0f
        while(start < n && startX + TextMetrics.advanceAt(e.buffer, start, size) <= e.scroll) {
          startX += TextMetrics.advanceAt(e.buffer, start, size)
          start += 1
        }
        var end = start
        var w = startX
        val limit = e.scroll + box.width
        while(end < n && w < limit) {
          w += TextMetrics.advanceAt(e.buffer, end, size)
          end += 1
        }
        if(end < n && Character.isLowSurrogate(e.buffer.charAt(end))) end += 1
        drawText(e.slice(start, end), textX + startX, ty, c.text, size)
        if(((time - e.blinkStart) % 1.0) < 0.6) {
          val cx = textX + TextMetrics.prefixWidth(e.buffer, e.caret, size)
          drawRect(cx, ty, m.lineWidth.max(1f), lineHeight, c.text)
        }
      } else if(result.isEmpty) drawTextFit(box, hint, c.textDisabled, m.padding)
      else drawTextFit(box, result, c.text, m.padding)
    }

    item.reset(id, box)
    item._hovered = (bits & Hovered) != 0
    item._active = focused
    item._activated = activated
    item._deactivated = textEnded != TextEnded.None
    item._edited = edited
    item._committed = committed
    item._submitted = submitted
    result
  }

  // Whether the value given is the one the edit started from or the one it
  // returned last: anything else was changed by the caller under the edit.
  private def sameValue(e: TextEditState, value: String): Boolean =
    (value eq e.lastResult) || (value eq e.original) || value == e.lastResult || value == e.original

  private def widthFrom(text: CharSequence, from: Int, size: Float): Float = widthBetween(text, from, text.length, size)

  private[gui] def widthBetween(text: CharSequence, from: Int, to: Int, size: Float): Float = {
    var w = 0f
    var i = from
    while(i < to) { w += TextMetrics.advanceAt(text, i, size); i += 1 }
    w
  }

  private[gui] def takePaste(e: TextEditState, id: Long, filter: Char => Boolean, multiline: Boolean): Unit =
    if(pendingPaste != null && pendingPasteId == id) {
      val clean = sanitize(pendingPaste, filter, multiline)
      pendingPaste = null
      if(clean.nonEmpty || e.hasSelection) {
        e.step(TextEditState.KindOther)
        e.insert(clean)
      }
    }

  /** The keys that edit any text: the caret, deletion, the clipboard, undo.
    * Returns whether the key was one of them.
    */
  private[gui] def editKey(e: TextEditState, key: Keys.Key, mods: Int, id: Long, filter: Char => Boolean, multiline: Boolean): Boolean = {
    val ctrl = (mods & Modifiers.Ctrl) != 0
    val shift = (mods & Modifiers.Shift) != 0
    var handled = true
    key match {
      case Keys.Left =>
        val to = if(e.hasSelection && !shift) e.selectionStart else if(ctrl) wordLeft(e, e.caret) else prevIndex(e.buffer, e.caret)
        moveCaret(e, to, shift)
      case Keys.Right =>
        val to = if(e.hasSelection && !shift) e.selectionEnd else if(ctrl) wordRight(e, e.caret) else nextIndex(e.buffer, e.caret)
        moveCaret(e, to, shift)
      case Keys.Home =>
        moveCaret(e, if(multiline && !ctrl) lineStart(e.buffer, e.caret) else 0, shift)
      case Keys.End =>
        moveCaret(e, if(multiline && !ctrl) lineEnd(e.buffer, e.caret) else e.buffer.length, shift)
      case Keys.Backspace =>
        if(e.hasSelection) { e.step(TextEditState.KindDeleting); e.deleteSelection() }
        else if(e.caret > 0) {
          e.step(TextEditState.KindDeleting)
          e.anchor = if(ctrl) wordLeft(e, e.caret) else prevIndex(e.buffer, e.caret)
          e.deleteSelection()
        }
      case Keys.Delete =>
        if(e.hasSelection) { e.step(TextEditState.KindDeleting); e.deleteSelection() }
        else if(e.caret < e.buffer.length) {
          e.step(TextEditState.KindDeleting)
          e.anchor = if(ctrl) wordRight(e, e.caret) else nextIndex(e.buffer, e.caret)
          e.deleteSelection()
        }
      case Keys.A if ctrl && !shift => e.selectAll()
      case Keys.C if ctrl && !shift => if(e.hasSelection) clipboard.copyText(e.selected)
      case Keys.X if ctrl && !shift =>
        if(e.hasSelection) {
          clipboard.copyText(e.selected)
          e.step(TextEditState.KindOther)
          e.deleteSelection()
        }
      case Keys.V if ctrl && !shift =>
        val target = id
        clipboard.pasteText().onLoad {
          case Success(text) =>
            pendingPaste = text
            pendingPasteId = target
          case _ => ()
        }
      case Keys.Z if ctrl && !shift => val _ = e.undo()
      case Keys.Z if ctrl && shift => val _ = e.redo()
      case Keys.Y if ctrl && !shift => val _ = e.redo()
      case _ => handled = false
    }
    handled
  }

  private[gui] def sanitize(text: String, filter: Char => Boolean, multiline: Boolean): String = {
    val b = new java.lang.StringBuilder(text.length)
    var i = 0
    while(i < text.length) {
      val ch = text.charAt(i)
      if(multiline && ch == '\n') b.append(ch)
      else {
        // A carriage return is dropped: "\r\n" is one line break.
        val c = if(ch == '\n' || ch == '\t') ' ' else ch
        if(c >= ' ' && c != '\u007f' && (filter == null || filter(c))) b.append(c)
      }
      i += 1
    }
    b.toString
  }

  private[gui] def moveCaret(e: TextEditState, to: Int, extend: Boolean): Unit = {
    e.caret = to
    if(!extend) e.anchor = to
    e.breakStep()
    e.goalX = -1f
  }

  /** The index before `i`, by whole characters: a pair of surrogates is one. */
  private[gui] def prevIndex(b: CharSequence, i: Int): Int =
    if(i <= 0) 0
    else if(i >= 2 && Character.isLowSurrogate(b.charAt(i - 1)) && Character.isHighSurrogate(b.charAt(i - 2))) i - 2
    else i - 1

  private[gui] def nextIndex(b: CharSequence, i: Int): Int =
    if(i >= b.length) b.length
    else if(i + 1 < b.length && Character.isHighSurrogate(b.charAt(i)) && Character.isLowSurrogate(b.charAt(i + 1))) i + 2
    else i + 1

  private[gui] def lineStart(b: CharSequence, i: Int): Int = {
    var j = i.min(b.length)
    while(j > 0 && b.charAt(j - 1) != '\n') j -= 1
    j
  }

  private[gui] def lineEnd(b: CharSequence, i: Int): Int = {
    var j = i.max(0)
    while(j < b.length && b.charAt(j) != '\n') j += 1
    j
  }

  private def isWord(c: Char): Boolean = c.isLetterOrDigit || c == '_' || Character.isSurrogate(c)

  private def wordLeft(e: TextEditState, from: Int): Int = {
    var i = from
    while(i > 0 && !isWord(e.buffer.charAt(i - 1))) i -= 1
    while(i > 0 && isWord(e.buffer.charAt(i - 1))) i -= 1
    i
  }

  private def wordRight(e: TextEditState, from: Int): Int = {
    var i = from
    val n = e.buffer.length
    while(i < n && !isWord(e.buffer.charAt(i))) i += 1
    while(i < n && isWord(e.buffer.charAt(i))) i += 1
    i
  }

  private[gui] def selectWord(e: TextEditState, at: Int): Unit = {
    val n = e.buffer.length
    var start = at.min(n)
    var end = at.min(n)
    while(start > 0 && isWord(e.buffer.charAt(start - 1))) start -= 1
    while(end < n && isWord(e.buffer.charAt(end))) end += 1
    e.anchor = start
    e.caret = end
    e.breakStep()
  }
}

/** How an edit of text ended. */
private[gui] object TextEnded {
  final val None = 0
  /** With Enter: the text is kept. */
  final val Submitted = 1
  /** With Escape: the text is dropped. */
  final val Cancelled = 2
  /** The field lost the keyboard: the text is kept. */
  final val FocusLost = 3
  /** With Tab, to the next field: the text is kept. */
  final val Tabbed = 4

  /** Whether a chord is the text field's while one has the keyboard, before
    * any command bound to it: undo and redo, the clipboard, the caret.
    */
  def reserved(key: Keys.Key, modifiers: Int): Boolean = {
    val ctrl = (modifiers & Modifiers.Ctrl) != 0
    val alt = (modifiers & Modifiers.Alt) != 0
    !alt && (key match {
      case Keys.Z | Keys.Y | Keys.A | Keys.C | Keys.X | Keys.V => ctrl
      case Keys.Left | Keys.Right | Keys.Up | Keys.Down | Keys.Home | Keys.End | Keys.Backspace | Keys.Delete => true
      case Keys.Enter | Keys.NumpadEnter | Keys.Escape => !ctrl
      case _ => false
    })
  }
}
