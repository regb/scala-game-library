package sgl.editor.gui

/** How far an area is scrolled, and how large its content was. */
private[gui] final class ScrollState {
  var offset = 0f
  var content = 0f
  var grab = 0f
  /** Sideways, for an area that scrolls both ways. */
  var offsetX = 0f
  var contentWidth = 0f
  var grabX = 0f
  var horizontal = false
}

/** Areas larger inside than outside, scrolled with the wheel or bars. */
trait ScrollAreas { this: Gui =>
  import GuiCore._

  /** Lays `body` out in a column that scrolls vertically, `height` high (all
    * that is left by default). The wheel scrolls the innermost area under the
    * mouse that can still scroll that way: an area at its end leaves the
    * wheel to the one around it, as in Godot. The bar on the right shows when
    * the content is taller than the area, and is dragged, or clicked to jump.
    *
    * Content that shrinks under the scrolling shows in the same frame: the
    * body is then run a second time, scrolled back into its content.
    *
    * @param horizontal whether it also scrolls sideways, with Shift and the
    *   wheel or a bar at the bottom, for content wider than the area: its
    *   widgets get the width of the widest one.
    */
  def scrollArea[T](label: String, height: Float = Fill.Remaining, horizontal: Boolean = false)(body: => T): T = {
    val id = widgetId(label)
    val outer = nextBox(remaining.width, height)
    val st = state(id)(new ScrollState)
    st.horizontal = horizontal
    val opMark = drawList.size
    val floatMark = drawList.floatMark
    val objectMark = drawList.objectMark
    val focusMark = focusCount
    val claimMark = claimLogCount
    val duplicatesMark = duplicateCount
    val marksMark = duplicateMarkCount

    var result = runScrolled(id, outer, st, body)
    val maxOffset = (st.content - scrollView(outer, st).height).max(0f)
    if(st.offset > maxOffset + 0.5f) {
      // Shrunk under the scrolling: what was drawn was out of sight. Again,
      // scrolled to the end of what is there now.
      drawList.truncate(opMark, floatMark, objectMark)
      focusCount = focusMark
      unclaimSince(claimMark, duplicatesMark, marksMark)
      st.offset = maxOffset
      result = runScrolled(id, outer, st, body)
    }
    scrollFinish(id, outer, st, st.content)
    item.reset(id, outer)
    result
  }

  private def runScrolled[T](id: Long, outer: Box, st: ScrollState, body: => T): T = {
    val view = scrollView(outer, st)
    val innerWidth = if(st.horizontal) view.width.max(st.contentWidth) else view.width
    pushClip(view)
    pushLayout(Layout.Vertical, view.x - (if(st.horizontal) st.offsetX else 0f), view.y - st.offset, innerWidth, view.height + st.offset)
    pushId(id)
    try body
    finally {
      popId()
      val l = popLayout()
      st.content = l.usedHeight
      if(st.horizontal) st.contentWidth = l.naturalWidth
      popClip()
    }
  }

  /** Scrolls the area of that label so that `y`, from the top of its content,
    * is in sight, from the next frame.
    */
  def scrollAreaTo(label: String, y: Float): Unit = {
    val st = state(idOf(label))(new ScrollState)
    st.offset = y
  }

  /** The inside of an area: without the bars, when the content of the last
    * frame needed them.
    */
  private[gui] def scrollView(outer: Box, st: ScrollState): Box = {
    val wide = st.horizontal && st.contentWidth > outer.width + 0.5f
    val h = if(wide) outer.height - theme.metrics.scrollbarWidth else outer.height
    val tall = st.content > h + 0.5f
    Box(outer.x, outer.y, if(tall) (outer.width - theme.metrics.scrollbarWidth).max(0f) else outer.width, h.max(0f))
  }

  /** Scrolls with the wheel and the bars, keeping the offsets in the content. */
  private[gui] def scrollFinish(id: Long, outer: Box, st: ScrollState, content: Float): Unit = {
    val m = theme.metrics
    val c = theme.colors
    st.content = content
    val view = scrollView(outer, st)
    val maxOffset = (content - view.height).max(0f)
    val maxOffsetX = if(st.horizontal) (st.contentWidth - view.width).max(0f) else 0f
    if(!wheelTaken && mouseIn(outer)) {
      // Shift turns the wheel sideways.
      val dx = if(shiftHeld) wheelY + wheelX else wheelX
      val dy = if(shiftHeld) 0f else wheelY
      if(maxOffsetX > 0f && dx != 0f && !((dx > 0f && st.offsetX >= maxOffsetX - 0.5f) || (dx < 0f && st.offsetX <= 0.5f))) {
        st.offsetX += dx
        wheelTaken = true
      } else if(maxOffset > 0f && dy != 0f && !((dy > 0f && st.offset >= maxOffset - 0.5f) || (dy < 0f && st.offset <= 0.5f))) {
        st.offset += dy
        wheelTaken = true
      }
    }
    if(maxOffset > 0f) {
      val track = Box(view.right, outer.y, m.scrollbarWidth, view.height)
      val thumbH = (track.height * view.height / content).max(m.scrollbarWidth * 2f).min(track.height)
      val bits = behavior(hashLong(id, 0x5c), track)
      if((bits & Pressed) != 0) {
        val thumbY = track.y + (st.offset / maxOffset).min(1f) * (track.height - thumbH)
        st.grab = if(mouseY >= thumbY && mouseY < thumbY + thumbH) mouseY - thumbY else thumbH / 2f
      }
      if((bits & (Pressed | Held)) != 0 && track.height > thumbH)
        st.offset = (mouseY - st.grab - track.y) / (track.height - thumbH) * maxOffset
      st.offset = st.offset.max(0f).min(maxOffset)
      val thumbY = track.y + (st.offset / maxOffset) * (track.height - thumbH)
      drawRect(track, faded(c.border, 0.35f))
      drawRoundRect(track.x + px(2f), thumbY + px(1f), track.width - px(4f), thumbH - px(2f),
        if((bits & (Hovered | Held)) != 0) c.scrollbarHover else c.scrollbar, null)
    }
    st.offset = st.offset.max(0f).min(maxOffset)
    if(maxOffsetX > 0f) {
      val track = Box(outer.x, view.bottom, view.width, m.scrollbarWidth)
      val thumbW = (track.width * view.width / st.contentWidth).max(m.scrollbarWidth * 2f).min(track.width)
      val bits = behavior(hashLong(id, 0x5d), track)
      if((bits & Pressed) != 0) {
        val thumbX = track.x + (st.offsetX / maxOffsetX).min(1f) * (track.width - thumbW)
        st.grabX = if(mouseX >= thumbX && mouseX < thumbX + thumbW) mouseX - thumbX else thumbW / 2f
      }
      if((bits & (Pressed | Held)) != 0 && track.width > thumbW)
        st.offsetX = (mouseX - st.grabX - track.x) / (track.width - thumbW) * maxOffsetX
      st.offsetX = st.offsetX.max(0f).min(maxOffsetX)
      val thumbX = track.x + (st.offsetX / maxOffsetX) * (track.width - thumbW)
      drawRect(track, faded(c.border, 0.35f))
      drawRoundRect(thumbX + px(1f), track.y + px(2f), thumbW - px(2f), track.height - px(4f),
        if((bits & (Hovered | Held)) != 0) c.scrollbarHover else c.scrollbar, null)
    }
    st.offsetX = st.offsetX.max(0f).min(maxOffsetX)
  }
}
