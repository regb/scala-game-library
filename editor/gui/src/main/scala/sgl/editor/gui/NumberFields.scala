package sgl.editor.gui

import sgl.geometry.Vec2
import sgl.render.Color

/** Fields of numbers, as Godot's `EditorSpinSlider`: dragged sideways to
  * change the value, clicked to type it.
  */
trait NumberFields { this: Gui =>
  import GuiCore._

  private final class NumberState {
    var start = 0.0
    var startX = 0f
    var dragging = false
    // The text shown for the last value, made again only when it changes.
    var shownValue = Double.NaN
    var shownText = ""
  }

  /** A field of a `Float`. Returns the new value.
    *
    * Dragging it sideways changes the value by `dragSpeed` per pixel (by a
    * tenth with Shift); a click without a drag, or Tab, lets one type it, and
    * Enter commits what was typed, Escape cancels. Values are rounded to
    * `step` and kept between `min` and `max`; a field with both shows where
    * the value is between them. [[lastItem]] tells `edited` during a drag and
    * `committed` when it ends.
    *
    * @param dragSpeed 0 for one that suits the range and the step.
    */
  def floatField(label: String, value: Float, step: Float = 0.001f, min: Float = Float.NegativeInfinity,
      max: Float = Float.PositiveInfinity, dragSpeed: Float = 0f, suffix: String = ""): Float = {
    val id = idOf(label)
    val box = nextBox(theme.metrics.rowHeight * 4, 0f)
    numberBox(id, box, value.toDouble, step.toDouble, min.toDouble, max.toDouble, dragSpeed.toDouble,
      isInt = false, null, null, suffix).toFloat
  }

  /** A field of an `Int`, as [[floatField]]. */
  def intField(label: String, value: Int, step: Int = 1, min: Int = Int.MinValue, max: Int = Int.MaxValue,
      dragSpeed: Float = 0f, suffix: String = ""): Int = {
    val id = idOf(label)
    val box = nextBox(theme.metrics.rowHeight * 4, 0f)
    val lo = if(min == Int.MinValue) Double.NegativeInfinity else min.toDouble
    val hi = if(max == Int.MaxValue) Double.PositiveInfinity else max.toDouble
    numberBox(id, box, value.toDouble, step.max(1).toDouble, lo, hi, dragSpeed.toDouble,
      isInt = true, null, null, suffix).round.toInt
  }

  /** A pair of fields, x in red and y in green, as Godot shows a `Vector2`. */
  def vec2Field(label: String, value: Vec2, step: Float = 0.001f, dragSpeed: Float = 0f, suffix: String = ""): Vec2 = {
    val id = idOf(label)
    val box = nextBox(theme.metrics.rowHeight * 8, 0f)
    val gap = theme.metrics.spacing
    val half = (box.width - gap) / 2f
    val xBox = Box(box.x, box.y, half, box.height)
    val yBox = Box(box.x + half + gap, box.y, box.width - half - gap, box.height)
    val nx = numberBox(hashLong(id, 'x'.toLong), xBox, value.x.toDouble, step.toDouble, Double.NegativeInfinity,
      Double.PositiveInfinity, dragSpeed.toDouble, isInt = false, "x", theme.colors.axisX, suffix).toFloat
    val ex = item.edited; val cx = item.committed; val ax = item.active; val acx = item.activated; val hx = item.hovered
    val ny = numberBox(hashLong(id, 'y'.toLong), yBox, value.y.toDouble, step.toDouble, Double.NegativeInfinity,
      Double.PositiveInfinity, dragSpeed.toDouble, isInt = false, "y", theme.colors.axisY, suffix).toFloat
    val ey = item.edited; val cy = item.committed; val ay = item.active; val acy = item.activated; val hy = item.hovered
    item.reset(id, box)
    item._edited = ex || ey
    item._committed = cx || cy
    item._active = ax || ay
    item._activated = acx || acy
    item._hovered = hx || hy
    if(nx == value.x && ny == value.y) value else Vec2(nx, ny)
  }

  private def decimalsOf(step: Double, isInt: Boolean): Int =
    if(isInt || step >= 1.0) 0
    else scala.math.ceil(-scala.math.log10(step) - 1e-9).toInt.max(0).min(6)

  /** A number as Godot shows it: rounded to the step, without zeros at the end. */
  private[gui] def formatNumber(value: Double, decimals: Int): String = {
    if(value.isNaN) "nan"
    else if(value.isInfinite) (if(value > 0) "inf" else "-inf")
    else if(decimals <= 0) scala.math.round(value).toString
    else {
      var p = 1L
      var d = 0
      while(d < decimals) { p *= 10L; d += 1 }
      val r = scala.math.round(value * p)
      val negative = r < 0
      val a = scala.math.abs(r)
      val whole = a / p
      var frac = a % p
      val b = new java.lang.StringBuilder
      if(negative) b.append('-')
      b.append(whole)
      if(frac != 0L) {
        var digits = decimals
        while(frac % 10L == 0L) { frac /= 10L; digits -= 1 }
        b.append('.')
        val f = frac.toString
        var pad = digits - f.length
        while(pad > 0) { b.append('0'); pad -= 1 }
        b.append(f)
      }
      b.toString
    }
  }

  private def snap(v: Double, step: Double, min: Double, max: Double, isInt: Boolean): Double = {
    var r = if(step > 0.0) scala.math.round(v / step) * step else v
    if(isInt) r = scala.math.round(r).toDouble
    // Rounding to a step like 0.1 leaves digits that the step does not have.
    else if(step > 0.0) {
      val p = scala.math.pow(10.0, decimalsOf(step, isInt).toDouble)
      r = scala.math.round(r * p) / p
    }
    r.max(min).min(max)
  }

  private def isNumberChar(c: Char): Boolean = c.isDigit || c == '.' || c == '-' || c == '+' || c == 'e' || c == 'E'

  private[gui] def numberBox(id: Long, box: Box, value: Double, step: Double, min: Double, max: Double, dragSpeed: Double,
      isInt: Boolean, prefix: String, prefixColor: Color, suffix: String): Double = {
    val m = theme.metrics
    val c = theme.colors
    val st = state(id)(new NumberState)
    val decimals = decimalsOf(step, isInt)
    if(st.shownValue != value) {
      st.shownValue = value
      st.shownText = formatNumber(value, decimals)
    }
    val editId = hashLong(id, 0x7e)
    // Tab gives the field the keyboard: it is then typed in.
    if(focusedId == id) setFocus(editId, byKeyboard = true)

    val typing = focusedId == editId ||
      (textEdit != null && textEdit.id == editId) || (lostEdit != null && lostEdit.id == editId)
    var result = value
    if(typing) {
      val inset = if(prefix != null) TextMetrics.width(prefix, m.fontSize) + m.padding else 0f
      if(prefix != null) {
        drawRect(box, c.field)
        drawTextIn(box, prefix, prefixColor, m.padding * 0.75f)
      }
      val typed = editText(editId, Box(box.x + inset, box.y, box.width - inset, box.height), st.shownText, "",
        live = false, selectAllOnFocus = true, filter = isNumberChar)
      val committed = item.committed
      val activated = item.activated
      if(committed) {
        result = typed.trim.toDoubleOption.map(snap(_, step, min, max, isInt)).getOrElse(value)
      }
      item.reset(id, box)
      item._active = focusedId == editId
      item._activated = activated
      item._edited = result != value
      item._committed = committed && result != value
      item._deactivated = textEnded != TextEnded.None
    } else {
      focusable(id)
      val bits = behavior(id, box)
      if((bits & (Hovered | Held)) != 0) wantCursor(CursorShape.ResizeHorizontal)
      if((bits & Pressed) != 0) {
        st.start = value
        st.startX = mouseX
        st.dragging = false
      }
      val speed =
        if(dragSpeed > 0.0) dragSpeed
        else if(isInt) step
        else if(!min.isInfinite && !max.isInfinite) ((max - min) / 200.0).max(step)
        else step.max(0.1)
      var committed = false
      if((bits & (Held | Released)) != 0) {
        val dx = mouseX - st.startX
        if(!st.dragging && dx.abs >= theme.dragThreshold) {
          st.dragging = true
          // The drag counts from where it became one, without a jump.
          st.startX += (if(dx > 0f) theme.dragThreshold else -theme.dragThreshold)
        }
        if(st.dragging) {
          val moved = (mouseX - st.startX).toDouble * speed * (if(shiftHeld) 0.1 else 1.0)
          result = snap(st.start + moved, step, min, max, isInt)
        }
        if((bits & Released) != 0) {
          if(st.dragging) committed = result != st.start
          else setFocus(editId, byKeyboard = true)
          st.dragging = false
        }
      }
      val shownText = if(result == value) st.shownText else formatNumber(result, decimals)
      val hovered = (bits & Hovered) != 0
      drawRect(box, if(hovered || (bits & Held) != 0) c.fieldHover else c.field)
      drawFrame(box, c.border)
      if(!min.isInfinite && !max.isInfinite && max > min) {
        val t = ((result - min) / (max - min)).max(0.0).min(1.0).toFloat
        drawRect(box.x + 1f, box.bottom - 3f, (box.width - 2f) * t, 2f, c.accent.withAlpha(0.7f))
      }
      clipped(box.inset(m.lineWidth)) {
        var x = box.x + m.padding * 0.75f
        if(prefix != null) {
          drawTextIn(box, prefix, prefixColor, m.padding * 0.75f)
          x += TextMetrics.width(prefix, m.fontSize) + m.padding
        }
        drawText(shownText, x, box.y + (box.height - TextMetrics.lineHeight(m.fontSize)) / 2f, c.text)
        if(suffix.nonEmpty) {
          val sw = TextMetrics.width(suffix, m.fontSize)
          drawTextIn(box, suffix, c.textDim, box.width - sw - m.padding)
        }
      }
      item._edited = result != value
      item._committed = committed
      item._active = activeId == id
    }
    result
  }
}
