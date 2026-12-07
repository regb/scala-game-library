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
    * selection with the mouse, a double click selects a word. The text
    * scrolls sideways to keep the caret in sight.
    *
    * Enter, Tab, or a click elsewhere, ends the edit and keeps the text, which
    * [[lastItem]] tells as `committed`; Escape ends it and gives back the
    * text it started with.
    *
    * @param live whether the text returned changes as it is typed, or only
    *   when the edit is committed: an inspector, which makes an undo step of
    *   each change, wants the latter.
    * @param hint shown, dimmed, while the field is empty.
    */
  def textField(label: String, value: String, hint: String = "", live: Boolean = true, enabled: Boolean = true): String = {
    val id = idOf(label)
    val box = nextBox(theme.metrics.rowHeight * 6, 0f)
    if(!enabled) {
      item.reset(id, box)
      drawField(box, hovered = false, focused = false)
      drawTextIn(box, value, theme.colors.textDisabled, theme.metrics.padding)
      value
    } else editText(id, box, value, hint, live, selectAllOnFocus = false)
  }

  private[gui] def drawField(box: Box, hovered: Boolean, focused: Boolean): Unit = {
    drawRect(box, if(hovered && !focused) theme.colors.fieldHover else theme.colors.field)
    drawFrame(box, if(focused) theme.colors.accent else theme.colors.border)
  }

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
    var edited = false
    var committed = false
    var activated = false
    textEnded = TextEnded.None

    // The field lost the keyboard: what was typed is kept.
    if(focusedId != id) {
      val lost =
        if(textEdit != null && textEdit.id == id) textEdit
        else if(lostEdit != null && lostEdit.id == id) lostEdit
        else null
      if(lost != null) {
        if(lost.changed) {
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
      if(e == null || e.id != id) {
        if(e != null) {
          e.lostFrame = frameCount
          lostEdit = e
        }
        e = new TextEditState(id, value)
        textEdit = e
        e.blinkStart = time
        if(selectAllOnFocus || focusByKeyboard) e.selectAll()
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
              val clean = sanitize(typed, filter)
              if(clean.nonEmpty) e.insert(clean)
            }
            e.blinkStart = time
          case GuiEvent.Key(key, true, echo) =>
            val mods = eventModifiers(i)
            val ctrl = (mods & Modifiers.Ctrl) != 0
            val shift = (mods & Modifiers.Shift) != 0
            eventTaken(i) = true
            e.blinkStart = time
            key match {
              case Keys.Left =>
                val to = if(e.hasSelection && !shift) e.selectionStart else if(ctrl) wordLeft(e, e.caret) else (e.caret - 1).max(0)
                moveCaret(e, to, shift)
              case Keys.Right =>
                val to = if(e.hasSelection && !shift) e.selectionEnd else if(ctrl) wordRight(e, e.caret) else (e.caret + 1).min(e.buffer.length)
                moveCaret(e, to, shift)
              case Keys.Home | Keys.Up => moveCaret(e, 0, shift)
              case Keys.End | Keys.Down => moveCaret(e, e.buffer.length, shift)
              case Keys.Backspace =>
                if(e.hasSelection) e.deleteSelection()
                else if(e.caret > 0) {
                  e.anchor = if(ctrl) wordLeft(e, e.caret) else e.caret - 1
                  e.deleteSelection()
                }
              case Keys.Delete =>
                if(e.hasSelection) e.deleteSelection()
                else if(e.caret < e.buffer.length) {
                  e.anchor = if(ctrl) wordRight(e, e.caret) else e.caret + 1
                  e.deleteSelection()
                }
              case Keys.A if ctrl => e.selectAll()
              case Keys.C if ctrl => if(e.hasSelection) clipboard.copyText(e.selected)
              case Keys.X if ctrl =>
                if(e.hasSelection) {
                  clipboard.copyText(e.selected)
                  e.deleteSelection()
                }
              case Keys.V if ctrl =>
                val target = id
                clipboard.pasteText().onLoad {
                  case Success(text) =>
                    pendingPaste = text
                    pendingPasteId = target
                  case _ => ()
                }
              case Keys.Enter | Keys.NumpadEnter if !echo =>
                result = e.text
                committed = true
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
                committed = e.changed
                textEnded = TextEnded.Tabbed
                ended = true
                byTab = true
              case _ => ()
            }
          case _ => ()
        }
        // A paste completes now, or in a later frame.
        if(!ended && pendingPaste != null && pendingPasteId == id) {
          e.insert(sanitize(pendingPaste, filter))
          pendingPaste = null
        }
        i += 1
      }
      if(!ended && pendingPaste != null && pendingPasteId == id) {
        e.insert(sanitize(pendingPaste, filter))
        pendingPaste = null
      }

      if(ended) {
        textEdit = null
        // Tab leaves the keyboard for the end of the frame to move on.
        if(!byTab) setFocus(0L, byKeyboard = false)
        e = null
      } else {
        if(live) result = e.text
        // Keep the caret in sight.
        val inner = (box.width - 2 * m.padding).max(1f)
        val caretX = TextMetrics.prefixWidth(e.buffer, e.caret, size)
        val total = TextMetrics.prefixWidth(e.buffer, e.buffer.length, size)
        if(caretX - e.scroll > inner) e.scroll = caretX - inner
        if(caretX - e.scroll < 0f) e.scroll = caretX
        e.scroll = e.scroll.min((total - inner + m.lineWidth * 2).max(0f)).max(0f)
      }
    }
    edited = result != value

    // Drawing.
    val focused = e != null
    drawField(box, (bits & Hovered) != 0, focused)
    clipped(box.inset(m.lineWidth)) {
      val size = m.fontSize
      val ty = box.y + (box.height - TextMetrics.lineHeight(size)) / 2f
      if(focused) {
        val textX = box.x + m.padding - e.scroll
        if(e.hasSelection) {
          val x0 = textX + TextMetrics.prefixWidth(e.buffer, e.selectionStart, size)
          val x1 = textX + TextMetrics.prefixWidth(e.buffer, e.selectionEnd, size)
          drawRect(x0, ty, x1 - x0, TextMetrics.lineHeight(size), c.selection)
        }
        drawText(e.text, textX, ty, c.text, size)
        if(((time - e.blinkStart) % 1.0) < 0.6) {
          val cx = textX + TextMetrics.prefixWidth(e.buffer, e.caret, size)
          drawRect(cx, ty, m.lineWidth.max(1f), TextMetrics.lineHeight(size), c.text)
        }
      } else if(result.isEmpty) drawText(hint, box.x + m.padding, ty, c.textDisabled, size)
      else drawText(result, box.x + m.padding, ty, c.text, size)
    }

    item.reset(id, box)
    item._hovered = (bits & Hovered) != 0
    item._active = focused
    item._activated = activated
    item._deactivated = textEnded != TextEnded.None
    item._edited = edited
    item._committed = committed
    result
  }

  private def sanitize(text: String, filter: Char => Boolean): String = {
    val b = new java.lang.StringBuilder(text.length)
    var i = 0
    while(i < text.length) {
      val ch = text.charAt(i)
      val c = if(ch == '\n' || ch == '\t') ' ' else ch
      if(c >= ' ' && c != '\u007f' && (filter == null || filter(c))) b.append(c)
      i += 1
    }
    b.toString
  }

  private def moveCaret(e: TextEditState, to: Int, extend: Boolean): Unit = {
    e.caret = to
    if(!extend) e.anchor = to
  }

  private def isWord(c: Char): Boolean = c.isLetterOrDigit || c == '_'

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

  private def selectWord(e: TextEditState, at: Int): Unit = {
    val n = e.buffer.length
    var start = at.min(n)
    var end = at.min(n)
    while(start > 0 && isWord(e.buffer.charAt(start - 1))) start -= 1
    while(end < n && isWord(e.buffer.charAt(end))) end += 1
    e.anchor = start
    e.caret = end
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
}
