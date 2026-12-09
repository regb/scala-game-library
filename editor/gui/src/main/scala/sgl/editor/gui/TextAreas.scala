package sgl.editor.gui

import sgl.Input.Keys
import sgl.render.Color

/** Matches of a filter typed by the user in a text, as Godot's Create Node
  * dialog and FileSystem filter find them: case is ignored, a text that has
  * the filter in one piece comes first (the earlier the better), then one
  * that has its characters in order with gaps.
  */
object FilterMatch {
  /** How well `text` matches `query`: -1 for not at all, higher for better.
    * An empty query matches everything with 0.
    */
  def score(query: String, text: String): Int =
    if(query.isEmpty) 0
    else {
      val at = indexOfIgnoreCase(text, query)
      if(at >= 0) 100000 - at * 10 - (text.length - query.length)
      else {
        // In order, with gaps: fewer gaps is better.
        var i = 0
        var j = 0
        var gaps = 0
        var last = -1
        while(i < query.length && j < text.length) {
          if(same(query.charAt(i), text.charAt(j))) {
            if(last >= 0 && j != last + 1) gaps += 1
            last = j
            i += 1
          }
          j += 1
        }
        if(i < query.length) -1 else (50000 - gaps * 100 - text.length).max(1)
      }
    }

  def matches(query: String, text: String): Boolean = score(query, text) >= 0

  /** Whether the character at `index` of `text` is part of the match of
    * `query`, to highlight it. Allocates nothing.
    */
  def isMatched(query: String, text: String, index: Int): Boolean =
    if(query.isEmpty) false
    else {
      val at = indexOfIgnoreCase(text, query)
      if(at >= 0) index >= at && index < at + query.length
      else {
        var i = 0
        var j = 0
        var found = false
        while(!found && i < query.length && j <= index && j < text.length) {
          if(same(query.charAt(i), text.charAt(j))) {
            if(j == index) found = true
            i += 1
          }
          j += 1
        }
        found
      }
    }

  /** The texts that match, best first. */
  def filter[T](query: String, items: Iterable[T])(text: T => String): Vector[T] =
    if(query.isEmpty) items.toVector
    else items.iterator.map(t => (t, score(query, text(t)))).filter(_._2 >= 0).toVector.sortBy(-_._2).map(_._1)

  private def same(a: Char, b: Char): Boolean = a == b || Character.toLowerCase(a) == Character.toLowerCase(b)

  private def indexOfIgnoreCase(text: String, query: String): Int = {
    val n = text.length - query.length
    var i = 0
    var found = -1
    while(found < 0 && i <= n) {
      var k = 0
      while(k < query.length && same(text.charAt(i + k), query.charAt(k))) k += 1
      if(k == query.length) found = i
      i += 1
    }
    found
  }
}

/** Texts of several lines: a read-only view that is selected and copied
  * from, for the Output panel, and an area that is typed in, for the
  * properties of several lines; and a field to filter lists with.
  */
trait TextAreas { this: Gui =>
  import GuiCore._

  private def m = theme.metrics
  private def c = theme.colors

  private final class ViewState {
    val scroll = new ScrollState
    var anchorLine = -1
    var anchorColumn = 0
    var caretLine = -1
    var caretColumn = 0
    var atEnd = true
    var lastCount = -1
  }

  /** Lines of text, read only, that scroll, and are selected with the mouse
    * (a double click selects a word, Shift extends) and copied with Ctrl+C,
    * Ctrl+A selecting all: Godot's Output panel. Only the lines in sight are
    * drawn. While it shows its last line, new lines keep it at the end.
    *
    * {{{
    * gui.textView("output", log.lines, lineColor = i => if(log.isError(i)) gui.theme.colors.error else null)
    * }}}
    *
    * The line pressed in a frame is [[ItemStatus.line]] of `lastItem`, with
    * [[ItemStatus.doubleClicked]] for a double click: what makes the lines
    * of a log links.
    *
    * @param lineColor the color of a line by its index, or null for the
    *   text color.
    * @param lineNumbers numbers the lines, from 1, in a gutter: a source file.
    * @param highlight a line drawn on a band of the accent color, -1 for none.
    * @param scrollTo a line to bring to the middle of the view in this
    *   frame, -1 for none: given once, when it is asked for.
    * @param follow whether a view at its last line stays at its end as lines
    *   come, as a log does.
    */
  def textView(label: String, lines: collection.IndexedSeq[String], height: Float = Fill.Remaining,
      lineColor: Int => Color = null, lineNumbers: Boolean = false, highlight: Int = -1, scrollTo: Int = -1,
      follow: Boolean = true): Unit = {
    val id = widgetId(label)
    val outer = nextBox(remaining.width, height)
    val st = state(id)(new ViewState)
    st.scroll.horizontal = true
    val lh = m.textLineHeight
    val pad = m.padding / 2f
    val content = lines.length * lh + 2 * pad
    // A log at its end stays at its end.
    if(follow && st.atEnd && lines.length != st.lastCount) st.scroll.offset = content
    st.lastCount = lines.length
    if(scrollTo >= 0) {
      val viewHeight = scrollView(outer, st.scroll).height
      st.scroll.offset = (pad + scrollTo * lh + lh / 2f - viewHeight / 2f).max(0f).min((content - viewHeight).max(0f))
    }
    val view = scrollView(outer, st.scroll)
    focusable(id)
    drawRoundRect(outer, c.field)
    val bits = behavior(id, view, focusable = true)
    if((bits & Hovered) != 0) wantCursor(CursorShape.Text)
    val n = lines.length
    if(st.anchorLine >= n || st.caretLine >= n) { st.anchorLine = -1; st.caretLine = -1 }
    val gutter =
      if(!lineNumbers) 0f
      else TextMetrics.width(math.max(n, 99).toString, m.fontSize) + 3 * m.padding
    val textX = view.x + gutter + pad + m.spacing - st.scroll.offsetX
    val top = view.y + pad - st.scroll.offset
    def lineAt(y: Float): Int = (((y - top) / lh).toInt).max(0).min(n - 1)
    var pressedLine = -1
    if(n > 0 && (bits & Pressed) != 0) {
      val line = lineAt(mouseY)
      pressedLine = line
      val column = TextMetrics.indexAt(lines(line), mouseX - textX, m.fontSize)
      if((bits & DoubleClicked) != 0) {
        val text = lines(line)
        var s = column.min(text.length)
        var e = s
        while(s > 0 && isWordChar(text.charAt(s - 1))) s -= 1
        while(e < text.length && isWordChar(text.charAt(e))) e += 1
        st.anchorLine = line; st.anchorColumn = s; st.caretLine = line; st.caretColumn = e
      } else {
        if(!shiftHeld || st.anchorLine < 0) { st.anchorLine = line; st.anchorColumn = column }
        st.caretLine = line
        st.caretColumn = column
      }
    } else if(n > 0 && (bits & Held) != 0 && (mouseDeltaX != 0f || mouseDeltaY != 0f || mouseY < view.y || mouseY > view.bottom)) {
      st.caretLine = lineAt(mouseY)
      st.caretColumn = TextMetrics.indexAt(lines(st.caretLine), mouseX - textX, m.fontSize)
      // Near the edges, it scrolls.
      if(mouseY < view.y) st.scroll.offset -= lh / 2f
      else if(mouseY > view.bottom) st.scroll.offset += lh / 2f
    }
    if(focusedId == id && n > 0) {
      if(keyPressed(Keys.A, Modifiers.Ctrl)) {
        st.anchorLine = 0; st.anchorColumn = 0
        st.caretLine = n - 1; st.caretColumn = lines(n - 1).length
      }
      if(keyPressed(Keys.C, Modifiers.Ctrl) && st.anchorLine >= 0) clipboard.copyText(selectedLines(st, lines))
    }

    // The lines in sight.
    pushClip(view)
    val first = (((view.y - top) / lh).toInt).max(0)
    val last = (((view.bottom - top) / lh).toInt + 1).min(n)
    val forward = st.anchorLine < st.caretLine || (st.anchorLine == st.caretLine && st.anchorColumn <= st.caretColumn)
    val sl = if(forward) st.anchorLine else st.caretLine
    val sc = if(forward) st.anchorColumn else st.caretColumn
    val el = if(forward) st.caretLine else st.anchorLine
    val ec = if(forward) st.caretColumn else st.anchorColumn
    val selection = if(focusedId == id) c.selection else faded(c.selection, c.selection.alpha * 0.6f)
    var widest = 0f
    var i = first
    val lineH = TextMetrics.lineHeight(m.fontSize)
    while(i < last) {
      val text = lines(i)
      val y = top + i * lh
      val ty = y + (lh - lineH) / 2f
      if(i == highlight) drawRect(view.x, y, view.width, lh, faded(c.accent, 0.22f))
      if(st.anchorLine >= 0 && i >= sl && i <= el && !(sl == el && sc == ec)) {
        val from = if(i == sl) TextMetrics.prefixWidth(text, sc, m.fontSize) else 0f
        val to = if(i == el) TextMetrics.prefixWidth(text, ec, m.fontSize) else TextMetrics.width(text, m.fontSize) + m.spacing
        drawRect(textX + from, y, (to - from).max(0f), lh, selection)
      }
      val color = if(lineColor == null) null else lineColor(i)
      drawText(text, textX, ty, if(color == null) c.text else color)
      widest = widest.max(TextMetrics.width(text, m.fontSize))
      i += 1
    }
    // The numbers, over what scrolls sideways.
    if(lineNumbers) {
      drawRect(view.x, view.y, gutter, view.height, c.panelDark)
      i = first
      while(i < last) {
        val number = (i + 1).toString
        val y = top + i * lh + (lh - lineH) / 2f
        val x = view.x + gutter - m.padding - TextMetrics.width(number, m.fontSize)
        drawText(number, x, y, if(i == highlight) c.text else c.textDisabled)
        i += 1
      }
    }
    popClip()
    st.scroll.contentWidth = (widest + gutter + 2 * (pad + m.spacing)).max(st.scroll.contentWidth * 0.999f)
    scrollFinish(id, outer, st.scroll, content)
    st.atEnd = st.scroll.offset >= content - scrollView(outer, st.scroll).height - 1f
    item.reset(id, outer)
    item._hovered = (bits & Hovered) != 0
    item._active = focusedId == id
    item._line = pressedLine
    item._clicked = pressedLine >= 0
    item._doubleClicked = pressedLine >= 0 && (bits & DoubleClicked) != 0
  }

  private def selectedLines(st: ViewState, lines: collection.IndexedSeq[String]): String = {
    val forward = st.anchorLine < st.caretLine || (st.anchorLine == st.caretLine && st.anchorColumn <= st.caretColumn)
    val sl = if(forward) st.anchorLine else st.caretLine
    val sc = if(forward) st.anchorColumn else st.caretColumn
    val el = if(forward) st.caretLine else st.anchorLine
    val ec = if(forward) st.caretColumn else st.anchorColumn
    val b = new java.lang.StringBuilder
    var i = sl
    while(i <= el) {
      val text = lines(i)
      val from = if(i == sl) sc.min(text.length) else 0
      val to = if(i == el) ec.min(text.length) else text.length
      b.append(text, from, to.max(from))
      if(i < el) b.append('\n')
      i += 1
    }
    b.toString
  }

  private def isWordChar(ch: Char): Boolean = ch.isLetterOrDigit || ch == '_'

  // ---------------------------------------------------------------------------
  // Areas typed in

  // The lines of an area as shown: where each starts and ends in the text,
  // made again when the text or the width changes.
  private final class AreaLines {
    var starts = new Array[Int](16)
    var ends = new Array[Int](16)
    var count = 0
    var version = -1
    var width = -1f
    var source: AnyRef = null
  }

  /** A text of several lines to type in, Godot's `TextEdit` for the
    * properties marked `@multiline`. Returns its text.
    *
    * Enter starts a new line; Up and Down move by line, Home and End to the
    * ends of the line (with Ctrl, of the text); the rest is as in
    * [[textField]], undo included. Tab, a click elsewhere or Ctrl+Enter ends
    * the edit and keeps the text, told as `committed` when it changed;
    * Escape gives back the text it started with.
    *
    * @param wrap whether long lines are broken to the width of the area, or
    *   scroll sideways.
    */
  def textArea(label: String, value: String, height: Float = 0f, live: Boolean = true, wrap: Boolean = true): String = {
    val id = widgetId(label)
    val h = if(height > 0f) height else m.textLineHeight * 5 + m.padding
    val box = nextBox(m.rowHeight * 6, h)
    val st = state(id)(new ViewState)
    val lines = state(hashLong(id, 0x6c))(new AreaLines)
    focusable(id)
    val bits = behavior(id, box, focusable = true)
    if((bits & Hovered) != 0) wantCursor(CursorShape.Text)
    var result = value
    var committed = false
    var activated = false
    var ended = TextEnded.None
    val pad = m.padding / 2f + m.spacing
    val lh = m.textLineHeight
    val innerWidth = (box.width - 2 * pad - m.scrollbarWidth).max(m.fontSize)

    if(focusedId != id && textEdit != null && textEdit.id == id) {
      val lost = textEdit
      if(lost.changed && lost.text != lost.original && ((value eq lost.lastResult) || value == lost.lastResult || value == lost.original)) {
        result = lost.text
        committed = true
      }
      ended = TextEnded.FocusLost
      textEdit = null
    }

    var e: TextEditState = null
    if(focusedId == id) {
      e = textEdit
      if(e != null && e.id == id && !((value eq e.lastResult) || value == e.lastResult || value == e.original)) {
        textEdit = null
        e = null
      }
      if(e == null || e.id != id) {
        if(e != null) { e.lostFrame = frameCount; lostEdit = e }
        e = new TextEditState(id, value)
        textEdit = e
        e.blinkStart = time
        activated = true
      }
      e.lastSeenFrame = frameCount
    }
    val text: CharSequence = if(e != null) e.buffer else value
    layoutLines(lines, text, if(e != null) e.version else -1, if(e != null) null else value, if(wrap) innerWidth else Float.MaxValue)
    val top = box.y + pad - st.scroll.offset
    val left = box.x + pad - st.scroll.offsetX

    if(e != null) {
      // The mouse places the caret and selects.
      def indexAtMouse: Int = {
        val line = (((mouseY - top) / lh).toInt).max(0).min(lines.count - 1)
        lines.starts(line) + TextMetrics.indexAt(new SubSequence(e.buffer, lines.starts(line), lines.ends(line)), mouseX - left, m.fontSize)
      }
      if((bits & Pressed) != 0) {
        val at = indexAtMouse
        if((bits & DoubleClicked) != 0) selectWord(e, at)
        else {
          e.caret = at
          if(!shiftHeld) e.anchor = at
        }
        e.breakStep()
        e.goalX = -1f
        e.blinkStart = time
      } else if((bits & Held) != 0 && (mouseDeltaX != 0f || mouseDeltaY != 0f)) e.caret = indexAtMouse

      var i = 0
      while(i < events.length && ended == TextEnded.None) {
        if(!eventTaken(i)) events(i) match {
          case GuiEvent.Text(typed) =>
            eventTaken(i) = true
            val mods = eventModifiers(i)
            if((mods & Modifiers.Ctrl) == 0 || (mods & Modifiers.Alt) != 0) {
              val clean = sanitize(typed, null, multiline = true)
              if(clean.nonEmpty) { e.step(TextEditState.KindTyping); e.insert(clean) }
            }
            e.blinkStart = time
          case GuiEvent.Key(key, true, echo) =>
            val mods = eventModifiers(i)
            val shift = (mods & Modifiers.Shift) != 0
            val ctrl = (mods & Modifiers.Ctrl) != 0
            eventTaken(i) = true
            e.blinkStart = time
            if(!editKey(e, key, mods, id, null, multiline = true)) key match {
              case Keys.Up | Keys.Down =>
                val line = lineOf(lines, e.caret)
                val target = if(key == Keys.Up) line - 1 else line + 1
                if(e.goalX < 0f) e.goalX = TextMetrics.prefixWidth(new SubSequence(e.buffer, lines.starts(line), lines.ends(line)), e.caret - lines.starts(line), m.fontSize)
                val goal = e.goalX
                val to =
                  if(target < 0) 0
                  else if(target >= lines.count) e.buffer.length
                  else lines.starts(target) + TextMetrics.indexAt(new SubSequence(e.buffer, lines.starts(target), lines.ends(target)), goal, m.fontSize)
                e.caret = to
                if(!shift) e.anchor = to
                e.breakStep()
                e.goalX = goal
              case Keys.Enter | Keys.NumpadEnter if ctrl && !echo =>
                result = e.text
                committed = e.text != e.original
                ended = TextEnded.Submitted
              case Keys.Enter | Keys.NumpadEnter =>
                e.step(TextEditState.KindOther)
                e.insert("\n")
              case Keys.Escape if !echo =>
                result = if(live) e.original else value
                ended = TextEnded.Cancelled
              case Keys.Tab =>
                eventTaken(i) = false
                result = e.text
                committed = e.changed && e.text != e.original
                ended = TextEnded.Tabbed
              case _ => ()
            }
          case _ => ()
        }
        if(ended == TextEnded.None) takePaste(e, id, null, multiline = true)
        i += 1
      }
      if(ended != TextEnded.None) {
        textEdit = null
        if(ended != TextEnded.Tabbed) setFocus(0L, byKeyboard = false)
        e = null
        layoutLines(lines, result, -1, result, if(wrap) innerWidth else Float.MaxValue)
      } else {
        if(live) result = e.text
        e.lastResult = result
        layoutLines(lines, e.buffer, e.version, null, if(wrap) innerWidth else Float.MaxValue)
        // The caret in sight.
        val line = lineOf(lines, e.caret)
        val y = line * lh
        val viewH = box.height - 2 * pad
        if(y < st.scroll.offset) st.scroll.offset = y
        if(y + lh > st.scroll.offset + viewH) st.scroll.offset = y + lh - viewH
        if(!wrap) {
          val x = TextMetrics.prefixWidth(new SubSequence(e.buffer, lines.starts(line), lines.ends(line)), e.caret - lines.starts(line), m.fontSize)
          if(x < st.scroll.offsetX) st.scroll.offsetX = x
          if(x > st.scroll.offsetX + innerWidth) st.scroll.offsetX = x - innerWidth
        }
      }
    }

    // Drawing.
    val focused = e != null
    drawRoundRect(box, if((bits & Hovered) != 0 && !focused) c.fieldHover else c.field, if(focused) c.accent else null)
    val shownText: CharSequence = if(focused) e.buffer else result
    val clip = box.inset(m.lineWidth)
    pushClip(clip)
    val lineH = TextMetrics.lineHeight(m.fontSize)
    val first = (((clip.y - top) / lh).toInt).max(0)
    val last = (((clip.bottom - top) / lh).toInt + 1).min(lines.count)
    var widest = 0f
    var i = first
    while(i < last) {
      val s = lines.starts(i)
      val t = lines.ends(i)
      val y = top + i * lh
      val ty = y + (lh - lineH) / 2f
      if(focused && e.hasSelection && e.selectionEnd > s && e.selectionStart <= t) {
        val seq = new SubSequence(e.buffer, s, t)
        val from = TextMetrics.prefixWidth(seq, (e.selectionStart - s).max(0), m.fontSize)
        val to = if(e.selectionEnd > t) TextMetrics.prefixWidth(seq, t - s, m.fontSize) + m.spacing
          else TextMetrics.prefixWidth(seq, e.selectionEnd - s, m.fontSize)
        drawRect(left + from, y, to - from, lh, c.selection)
      }
      val lineText = if(focused) e.slice(s, t) else lineString(lines, i, result)
      drawText(lineText, left, ty, c.text)
      if(!wrap) widest = widest.max(TextMetrics.width(lineText, m.fontSize))
      if(focused && e.caret >= s && e.caret <= t && ((time - e.blinkStart) % 1.0) < 0.6 &&
          (e.caret < t || i == lineOf(lines, e.caret))) {
        val cx = left + TextMetrics.prefixWidth(new SubSequence(e.buffer, s, t), e.caret - s, m.fontSize)
        drawRect(cx, ty, m.lineWidth, lineH, c.text)
      }
      i += 1
    }
    popClip()
    val _ = shownText
    st.scroll.horizontal = !wrap
    if(!wrap) st.scroll.contentWidth = (widest + 2 * pad).max(st.scroll.contentWidth * 0.999f)
    scrollFinish(id, box, st.scroll, lines.count * lh + 2 * pad)

    item.reset(id, box)
    item._hovered = (bits & Hovered) != 0
    item._active = focused
    item._activated = activated
    item._deactivated = ended != TextEnded.None
    item._edited = result != value
    item._committed = committed
    item._submitted = ended == TextEnded.Submitted
    result
  }

  // The text of a line of a text that is not typed in, kept until it changes.
  private val lineCache = new java.util.HashMap[String, Array[String]]()

  private def lineString(lines: AreaLines, i: Int, text: String): String = {
    var cached = lineCache.get(text)
    if(cached == null || cached.length != lines.count) {
      if(lineCache.size > 256) lineCache.clear()
      cached = Array.tabulate(lines.count)(k => text.substring(lines.starts(k), lines.ends(k)))
      lineCache.put(text, cached)
    }
    cached(i)
  }

  private def lineOf(lines: AreaLines, index: Int): Int = {
    var i = 0
    while(i + 1 < lines.count && lines.starts(i + 1) <= index) i += 1
    i
  }

  private def layoutLines(lines: AreaLines, text: CharSequence, version: Int, source: AnyRef, width: Float): Unit =
    if(lines.version != version || lines.width != width || (source != null && !(lines.source eq source)) || (source == null && version < 0)) {
      lines.version = version
      lines.width = width
      lines.source = source
      lines.count = 0
      var start = 0
      var i = 0
      val n = text.length
      var w = 0f
      var lastSpace = -1
      def add(s: Int, e: Int): Unit = {
        if(lines.count == lines.starts.length) {
          lines.starts = java.util.Arrays.copyOf(lines.starts, lines.count * 2)
          lines.ends = java.util.Arrays.copyOf(lines.ends, lines.count * 2)
        }
        lines.starts(lines.count) = s
        lines.ends(lines.count) = e
        lines.count += 1
      }
      while(i < n) {
        val ch = text.charAt(i)
        if(ch == '\n') {
          add(start, i)
          start = i + 1
          w = 0f
          lastSpace = -1
          i += 1
        } else {
          val a = TextMetrics.advanceAt(text, i, m.fontSize)
          if(w + a > width && i > start) {
            // Broken after the last space of the line, or where it is full.
            val at = if(lastSpace >= start) lastSpace + 1 else i
            add(start, at)
            start = at
            w = 0f
            lastSpace = -1
            i = at
          } else {
            if(ch == ' ') lastSpace = i
            w += a
            i += 1
          }
        }
      }
      add(start, n)
    }

  // A part of a text, without copying it.
  private final class SubSequence(text: CharSequence, from: Int, to: Int) extends CharSequence {
    override def length: Int = to - from
    override def charAt(i: Int): Char = text.charAt(from + i)
    override def subSequence(a: Int, b: Int): CharSequence = text.subSequence(from + a, from + b)
    override def toString: String = text.subSequence(from, to).toString
  }

  // ---------------------------------------------------------------------------
  // Filters

  /** A field to filter a list or a tree with, as Godot's: a magnifier, a hint,
    * and a button that clears it. Returns its text, which [[FilterMatch]]
    * matches against the items; [[labelMatching]] and the `highlight` of
    * tree rows show what matched.
    */
  def filterField(label: String, query: String, hint: String = "Filter"): String = {
    val box = remaining
    var result = query
    val clearSize = m.rowHeight
    row(Size.Flex(), Size.Px(if(query.nonEmpty) clearSize / theme.scale else 0f)) {
      result = textField(label, query, hint)
      val field = item.box
      drawIcon(Icon.Search, field.right - m.iconSize - m.padding, field.y + (field.height - m.iconSize) / 2f, m.iconSize, c.textDim)
      if(query.nonEmpty) {
        if(withId(label)(button(Icon.Close, "##clear filter"))) result = ""
      } else { val _ = nextBox(0f, 0f) }
    }
    val _ = box
    result
  }

  /** A line of text with the characters that match `query` highlighted. */
  def labelMatching(text: String, query: String, color: Color = null): Unit = {
    val box = nextBox(TextMetrics.width(text, m.fontSize) + m.spacing, 0f)
    item.reset(0L, box)
    drawMatching(text, query, box.x, box.y + (box.height - TextMetrics.lineHeight(m.fontSize)) / 2f, if(color == null) c.text else color)
  }

  /** Draws a text with the characters that match a filter on the accent
    * color, underlined. Allocates nothing.
    */
  private[gui] def drawMatching(text: String, query: String, x: Float, y: Float, color: Color): Unit = {
    if(query != null && query.nonEmpty) {
      val lh = TextMetrics.lineHeight(m.fontSize)
      var cx = x
      var i = 0
      while(i < text.length) {
        val a = TextMetrics.advanceAt(text, i, m.fontSize)
        if(FilterMatch.isMatched(query, text, i)) {
          drawRect(cx, y, a, lh, faded(c.accent, 0.22f))
          drawRect(cx, y + lh - m.lineWidth, a, m.lineWidth, c.accent)
        }
        cx += a
        i += 1
      }
    }
    drawText(text, x, y, color)
  }
}
