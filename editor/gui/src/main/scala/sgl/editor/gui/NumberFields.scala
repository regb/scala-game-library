package sgl.editor.gui

import sgl.geometry.Vec2
import sgl.render.Color

import scala.util.chaining.scalaUtilChainingOps

/** Fields of numbers, as Godot's `EditorSpinSlider`: dragged sideways to
  * change the value, clicked to type it.
  */
trait NumberFields { this: Gui =>
  import GuiCore._

  private final val MaxDecimals = 8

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
    * Enter commits what was typed, Escape cancels. What is typed can be an
    * expression, as in Godot's inspector: `2*3+1`, `10/4`, `-(1+2)`, `pi/2`,
    * `sqrt(2)`; one that cannot be read, or that is not finite, changes
    * nothing. Values are rounded to
    * `step` and kept between `min` and `max`; a field with both shows where
    * the value is between them. [[lastItem]] tells `edited` during a drag and
    * `committed` when it ends.
    *
    * @param dragSpeed 0 for one that suits the range and the step.
    */
  def floatField(label: String, value: Float, step: Float = 0.001f, min: Float = Float.NegativeInfinity,
      max: Float = Float.PositiveInfinity, dragSpeed: Float = 0f, suffix: String = ""): Float = {
    val id = widgetId(label)
    val box = nextBox(theme.metrics.rowHeight * 4, 0f)
    toFloatClamped(numberBox(id, box, value.toDouble, step.toDouble, min.toDouble, max.toDouble, dragSpeed.toDouble,
      isInt = false, null, null, suffix))
  }

  /** A field of an `Int`, as [[floatField]]. Values past the range of an
    * `Int` stop at its ends.
    */
  def intField(label: String, value: Int, step: Int = 1, min: Int = Int.MinValue, max: Int = Int.MaxValue,
      dragSpeed: Float = 0f, suffix: String = ""): Int = {
    val id = widgetId(label)
    val box = nextBox(theme.metrics.rowHeight * 4, 0f)
    val lo = if(min == Int.MinValue) Double.NegativeInfinity else min.toDouble
    val hi = if(max == Int.MaxValue) Double.PositiveInfinity else max.toDouble
    val v = numberBox(id, box, value.toDouble, step.max(1).toDouble, lo, hi, dragSpeed.toDouble,
      isInt = true, null, null, suffix)
    if(v.isNaN) value
    else if(v >= Int.MaxValue.toDouble) Int.MaxValue
    else if(v <= Int.MinValue.toDouble) Int.MinValue
    else scala.math.floor(v + 0.5).toInt
  }

  /** A pair of fields, x in red and y in green, as Godot shows a `Vector2`.
    *
    * @param stacked x over y, on two rows, as Godot lays a vector out when
    *   the inspector is narrow.
    */
  def vec2Field(label: String, value: Vec2, step: Float = 0.001f, dragSpeed: Float = 0f, suffix: String = "",
      stacked: Boolean = false): Vec2 = {
    val id = widgetId(label)
    val gap = theme.metrics.spacing
    val rowH = theme.metrics.rowHeight
    val box = nextBox(rowH * 8, if(stacked) rowH * 2 + gap else 0f)
    val (xBox, yBox) =
      if(stacked) (Box(box.x, box.y, box.width, rowH), Box(box.x, box.y + rowH + gap, box.width, rowH))
      else {
        val half = (box.width - gap) / 2f
        (Box(box.x, box.y, half, box.height), Box(box.x + half + gap, box.y, box.width - half - gap, box.height))
      }
    val nx = numberBox(hashLong(id, 'x'.toLong), xBox, value.x.toDouble, step.toDouble, Double.NegativeInfinity,
      Double.PositiveInfinity, dragSpeed.toDouble, isInt = false, "x", theme.colors.axisX, suffix).pipe(toFloatClamped)
    val ex = item.edited; val cx = item.committed; val ax = item.active; val acx = item.activated; val hx = item.hovered
    val ny = numberBox(hashLong(id, 'y'.toLong), yBox, value.y.toDouble, step.toDouble, Double.NegativeInfinity,
      Double.PositiveInfinity, dragSpeed.toDouble, isInt = false, "y", theme.colors.axisY, suffix).pipe(toFloatClamped)
    val ey = item.edited; val cy = item.committed; val ay = item.active; val acy = item.activated; val hy = item.hovered
    item.reset(id, box)
    item._edited = ex || ey
    item._committed = cx || cy
    item._active = ax || ay
    item._activated = acx || acy
    item._hovered = hx || hy
    if(nx == value.x && ny == value.y) value else Vec2(nx, ny)
  }

  // A Double past the range of a Float is its largest value, not infinite.
  private def toFloatClamped(v: Double): Float =
    if(v > Float.MaxValue && !v.isInfinite) Float.MaxValue
    else if(v < -Float.MaxValue && !v.isInfinite) -Float.MaxValue
    else v.toFloat

  /** The decimals a step has: 0.25 has 2, 0.1 has 1, 0.001 has 3. Steps that
    * are floats are read with the precision of a float.
    */
  private[gui] def decimalsOf(step: Double, isInt: Boolean): Int =
    if(isInt || step <= 0.0 || step.isNaN || step.isInfinite) 0
    else {
      var d = 0
      var scaled = step
      while(d < MaxDecimals && (scaled - scala.math.floor(scaled + 0.5)).abs > 1e-6 * scaled.abs.max(1.0)) {
        d += 1
        scaled *= 10.0
      }
      d
    }

  /** A number as Godot shows it: rounded to the step, without zeros at the
    * end; very large ones with an exponent, as "1e20".
    */
  private[gui] def formatNumber(value: Double, decimals: Int): String = {
    if(value.isNaN) "nan"
    else if(value.isInfinite) (if(value > 0) "inf" else "-inf")
    else if(value.abs >= 1e15) {
      // Past what a Long holds exactly: six digits and an exponent.
      var e = scala.math.floor(scala.math.log10(value.abs)).toInt
      var mantissa = value / scala.math.pow(10.0, e.toDouble)
      if(mantissa.abs >= 9.9999995) { mantissa /= 10.0; e += 1 }
      formatNumber(mantissa, 6) + "e" + e
    }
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

  // Doubles past this are whole numbers already: rounding them changes nothing.
  private final val Exact = 4.503599627370496e15

  private def roundHalfUp(v: Double): Double = if(v.abs >= Exact) v else scala.math.floor(v + 0.5)

  private def snap(v: Double, step: Double, min: Double, max: Double, isInt: Boolean): Double = {
    var r = if(step > 0.0 && (v / step).abs < Exact) roundHalfUp(v / step) * step else v
    if(isInt) r = roundHalfUp(r)
    // Rounding to a step like 0.1 leaves digits that the step does not have.
    else if(step > 0.0) {
      val p = scala.math.pow(10.0, decimalsOf(step, isInt).toDouble)
      if((r * p).abs < Exact) r = roundHalfUp(r * p) / p
    }
    r.max(min).min(max)
  }

  private def isNumberChar(c: Char): Boolean =
    c.isLetterOrDigit || c == '.' || c == '-' || c == '+' || c == '*' || c == '/' || c == '%' || c == '(' || c == ')' ||
      c == ' ' || c == ',' || c == '_'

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
        drawRoundRect(box, c.field)
        drawTextIn(box, prefix, prefixColor, m.padding * 0.75f)
      }
      val typed = editText(editId, Box(box.x + inset, box.y, box.width - inset, box.height), st.shownText, "",
        live = false, selectAllOnFocus = true, filter = isNumberChar)
      val committed = item.committed
      val activated = item.activated
      if(committed) {
        // An expression that cannot be read, or is not finite, changes nothing.
        val parsed = NumberExpression.evaluate(typed)
        result = if(parsed.isNaN || parsed.isInfinite) value else snap(parsed, step, min, max, isInt)
      }
      item.reset(id, box)
      item._active = focusedId == editId
      item._activated = activated
      item._edited = result != value
      item._committed = committed && result != value
      item._submitted = textEnded == TextEnded.Submitted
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
          mouseWrapWanted = true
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
      drawRoundRect(box, if(hovered || (bits & Held) != 0) c.fieldHover else c.field)
      if(!min.isInfinite && !max.isInfinite && max > min) {
        val t = ((result - min) / (max - min)).max(0.0).min(1.0).toFloat
        drawRect(box.x + px(1f), box.bottom - px(3f), (box.width - px(2f)) * t, px(2f), faded(c.accent, 0.7f))
      }
      clipped(box.inset(m.lineWidth)) {
        var x = box.x + m.padding * 0.75f
        if(prefix != null) {
          drawTextIn(box, prefix, prefixColor, m.padding * 0.75f)
          x += TextMetrics.width(prefix, m.fontSize) + m.padding
        }
        val sw = if(suffix.nonEmpty) TextMetrics.width(suffix, m.fontSize) + m.padding else 0f
        drawTextFit(Box(x, box.y, (box.right - x - sw).max(0f), box.height), shownText, c.text, 0f, rightInset = m.padding * 0.75f)
        if(suffix.nonEmpty) drawTextIn(box, suffix, c.textDim, box.width - sw)
      }
      item._edited = result != value
      item._committed = committed
      item._active = activeId == id
    }
    result
  }
}

/** Expressions typed in number fields, as Godot's inspector reads them:
  * numbers (with an exponent, as `1e3`), `+ - * / %`, parentheses, signs,
  * the constants `pi`, `tau` and `e`, and the functions `sqrt`, `abs`,
  * `sin`, `cos`, `tan`, `floor`, `ceil`, `round`, `min`, `max` and `pow`.
  */
object NumberExpression {
  /** The value of an expression, or NaN when it cannot be read. */
  def evaluate(text: String): Double = {
    val p = new Parser(text)
    try {
      val v = p.expression()
      p.skip()
      if(p.at < text.length) Double.NaN else v
    } catch { case _: IllegalArgumentException => Double.NaN }
  }

  private final class Parser(s: String) {
    var at = 0

    def skip(): Unit = while(at < s.length && s.charAt(at) == ' ') at += 1

    private def peek: Char = { skip(); if(at < s.length) s.charAt(at) else '\u0000' }

    private def fail(): Nothing = throw new IllegalArgumentException(s"Cannot read '$s'")

    def expression(): Double = {
      var v = term()
      var more = true
      while(more) peek match {
        case '+' => at += 1; v += term()
        case '-' => at += 1; v -= term()
        case _ => more = false
      }
      v
    }

    private def term(): Double = {
      var v = unary()
      var more = true
      while(more) peek match {
        case '*' => at += 1; v *= unary()
        case '/' => at += 1; v /= unary()
        case '%' => at += 1; v %= unary()
        case _ => more = false
      }
      v
    }

    private def unary(): Double = peek match {
      case '-' => at += 1; -unary()
      case '+' => at += 1; unary()
      case _ => primary()
    }

    private def primary(): Double = {
      val c = peek
      if(c == '(') {
        at += 1
        val v = expression()
        if(peek != ')') fail()
        at += 1
        v
      } else if(c.isDigit || c == '.') number()
      else if(c.isLetter) {
        val start = at
        while(at < s.length && (s.charAt(at).isLetterOrDigit || s.charAt(at) == '_')) at += 1
        s.substring(start, at).toLowerCase match {
          case "pi" => scala.math.Pi
          case "tau" => 2 * scala.math.Pi
          case "e" => scala.math.E
          case name =>
            if(peek != '(') fail()
            at += 1
            val args = scala.collection.mutable.ArrayBuffer(expression())
            while(peek == ',') { at += 1; args += expression() }
            if(peek != ')') fail()
            at += 1
            (name, args.length) match {
              case ("sqrt", 1) => scala.math.sqrt(args(0))
              case ("abs", 1) => args(0).abs
              case ("sin", 1) => scala.math.sin(args(0))
              case ("cos", 1) => scala.math.cos(args(0))
              case ("tan", 1) => scala.math.tan(args(0))
              case ("floor", 1) => scala.math.floor(args(0))
              case ("ceil", 1) => scala.math.ceil(args(0))
              case ("round", 1) => scala.math.floor(args(0) + 0.5)
              case ("min", 2) => args(0).min(args(1))
              case ("max", 2) => args(0).max(args(1))
              case ("pow", 2) => scala.math.pow(args(0), args(1))
              case _ => fail()
            }
        }
      } else fail()
    }

    private def number(): Double = {
      val start = at
      while(at < s.length && (s.charAt(at).isDigit || s.charAt(at) == '.' || s.charAt(at) == '_')) at += 1
      // An exponent: e, a sign, digits.
      if(at < s.length && (s.charAt(at) == 'e' || s.charAt(at) == 'E')) {
        var j = at + 1
        if(j < s.length && (s.charAt(j) == '+' || s.charAt(j) == '-')) j += 1
        if(j < s.length && s.charAt(j).isDigit) {
          at = j
          while(at < s.length && s.charAt(at).isDigit) at += 1
        }
      }
      s.substring(start, at).replace("_", "").toDoubleOption.getOrElse(fail())
    }
  }
}
