package sgl.editor.gui

/** How far an area is scrolled, and how tall its content was. */
private[gui] final class ScrollState {
  var offset = 0f
  var content = 0f
  var grab = 0f
}

/** Areas taller inside than outside, scrolled with the wheel or a bar. */
trait ScrollAreas { this: Gui =>
  import GuiCore._

  /** Lays `body` out in a column that scrolls vertically, `height` high (all
    * that is left by default). The wheel scrolls the innermost area under the
    * mouse that can scroll; the bar on the right shows when the content is
    * taller than the area, and is dragged, or clicked to jump.
    */
  def scrollArea[T](label: String, height: Float = Fill.Remaining)(body: => T): T = {
    val id = idOf(label)
    val outer = nextBox(remaining.width, height)
    val st = state(id)(new ScrollState)
    val view = scrollView(outer, st)
    pushClip(view)
    pushLayout(Layout.Vertical, view.x, view.y - st.offset, view.width, view.height + st.offset)
    pushId(id)
    var content = 0f
    try body
    finally {
      popId()
      content = popLayout().usedHeight
      popClip()
      scrollFinish(id, outer, st, content)
      item.reset(id, outer)
    }
  }

  /** Scrolls the area of that label so that `y`, from the top of its content,
    * is in sight, from the next frame.
    */
  def scrollAreaTo(label: String, y: Float): Unit = {
    val st = state(idOf(label))(new ScrollState)
    st.offset = y
  }

  /** The inside of an area: without the bar, when the content of the last
    * frame needed one.
    */
  private[gui] def scrollView(outer: Box, st: ScrollState): Box =
    if(st.content > outer.height + 0.5f) outer.withoutRight(theme.metrics.scrollbarWidth) else outer

  /** Scrolls with the wheel and the bar, keeping the offset in the content. */
  private[gui] def scrollFinish(id: Long, outer: Box, st: ScrollState, content: Float): Unit = {
    val m = theme.metrics
    val c = theme.colors
    st.content = content
    val maxOffset = (content - outer.height).max(0f)
    if(maxOffset > 0f && !wheelTaken && wheelY != 0f && mouseIn(outer)) {
      st.offset += wheelY
      wheelTaken = true
    }
    if(maxOffset > 0f) {
      val track = outer.rightPart(m.scrollbarWidth)
      val thumbH = (track.height * outer.height / content).max(m.scrollbarWidth * 2f).min(track.height)
      val bits = behavior(hashLong(id, 0x5c), track)
      if((bits & Pressed) != 0) {
        val thumbY = track.y + (st.offset / maxOffset).min(1f) * (track.height - thumbH)
        st.grab = if(mouseY >= thumbY && mouseY < thumbY + thumbH) mouseY - thumbY else thumbH / 2f
      }
      if((bits & (Pressed | Held)) != 0 && track.height > thumbH)
        st.offset = (mouseY - st.grab - track.y) / (track.height - thumbH) * maxOffset
      st.offset = st.offset.max(0f).min(maxOffset)
      val thumbY = track.y + (st.offset / maxOffset) * (track.height - thumbH)
      drawRect(track, c.border.withAlpha(0.35f))
      drawRect(track.x + 2f, thumbY + 1f, track.width - 4f, thumbH - 2f,
        if((bits & (Hovered | Held)) != 0) c.scrollbarHover else c.scrollbar)
    }
    st.offset = st.offset.max(0f).min(maxOffset)
  }
}
