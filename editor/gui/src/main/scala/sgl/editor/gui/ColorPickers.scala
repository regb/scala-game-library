package sgl.editor.gui

import sgl.render.Color

/** Colors in hue, saturation and value, each from 0 to 1. */
object Hsv {
  /** (hue, saturation, value) of a color. */
  def fromColor(color: Color): (Float, Float, Float) = {
    val r = color.red; val g = color.green; val b = color.blue
    val max = r.max(g).max(b)
    val min = r.min(g).min(b)
    val d = max - min
    val h =
      if(d == 0f) 0f
      else if(max == r) (((g - b) / d) % 6f + 6f) % 6f / 6f
      else if(max == g) ((b - r) / d + 2f) / 6f
      else ((r - g) / d + 4f) / 6f
    val s = if(max == 0f) 0f else d / max
    (h, s, max)
  }

  def toColor(h: Float, s: Float, v: Float, alpha: Float = 1f): Color = {
    val hh = (((h % 1f) + 1f) % 1f) * 6f
    val i = hh.toInt.min(5)
    val f = hh - i
    val p = v * (1f - s)
    val q = v * (1f - s * f)
    val t = v * (1f - s * (1f - f))
    i match {
      case 0 => Color(v, t, p, alpha)
      case 1 => Color(q, v, p, alpha)
      case 2 => Color(p, v, t, alpha)
      case 3 => Color(p, q, v, alpha)
      case 4 => Color(t, p, v, alpha)
      case _ => Color(v, p, q, alpha)
    }
  }

  /** "#rrggbb", or "#rrggbbaa" with `alpha`. */
  def toHex(color: Color, alpha: Boolean): String = {
    def byte(v: Float): String = {
      val s = Integer.toHexString((v.max(0f).min(1f) * 255f).round)
      if(s.length < 2) "0" + s else s
    }
    "#" + byte(color.red) + byte(color.green) + byte(color.blue) + (if(alpha) byte(color.alpha) else "")
  }

  /** Reads "#rgb", "#rrggbb" or "#rrggbbaa", with or without "#". */
  def fromHex(text: String): Option[Color] = {
    val t = text.trim.stripPrefix("#")
    def hex(s: String): Option[Float] = scala.util.Try(Integer.parseInt(s, 16) / 255f).toOption
    t.length match {
      case 3 =>
        for(r <- hex(t.substring(0, 1) * 2); g <- hex(t.substring(1, 2) * 2); b <- hex(t.substring(2, 3) * 2)) yield Color(r, g, b)
      case 6 | 8 =>
        for {
          r <- hex(t.substring(0, 2)); g <- hex(t.substring(2, 4)); b <- hex(t.substring(4, 6))
          a <- if(t.length == 8) hex(t.substring(6, 8)) else Some(1f)
        } yield Color(r, g, b, a)
      case _ => None
    }
  }
}

/** A swatch of a color, which opens a picker. */
trait ColorPickers { this: Gui =>
  import GuiCore._

  private final class PickerState {
    var h = 0f
    var s = 0f
    var v = 0f
    var a = 1f
    var start: Color = null
    var wasOpen = false
  }

  private val checkerLight = Color(0.75f, 0.75f, 0.75f)
  private val checkerDark = Color(0.45f, 0.45f, 0.45f)

  private[gui] def drawSwatch(box: Box, color: Color): Unit = {
    if(color.alpha < 1f) {
      val cell = (box.height / 2f).max(4f)
      clipped(box) {
        var y = box.y
        var row = 0
        while(y < box.bottom) {
          var x = box.x
          var col = row % 2
          while(x < box.right) {
            drawRect(x, y, cell, cell, if(col % 2 == 0) checkerLight else checkerDark)
            x += cell
            col += 1
          }
          y += cell
          row += 1
        }
      }
    }
    drawRect(box, color)
  }

  /** A swatch of a color; a click opens a picker under it: a square of
    * saturation and value, a bar of hue, fields of red, green, blue and
    * alpha from 0 to 255, and the color in hexadecimal. Returns the color,
    * which changes as it is picked; [[lastItem]] tells `committed` when the
    * picker closes on a changed color.
    *
    * @param alpha whether the alpha can be picked.
    */
  def colorField(label: String, color: Color, alpha: Boolean = true): Color = {
    val m = theme.metrics
    val c = theme.colors
    val id = widgetId(label)
    val popupId = hashLong(id, 0x63)
    val st = state(popupId)(new PickerState)
    val box = nextBox(m.rowHeight * 3, 0f)
    focusable(id)
    val bits = behavior(id, box)
    if((bits & Pressed) != 0 || keyActivated(id)) {
      val _ = openPopupId(popupId, modal = false)
      val (h, s, v) = Hsv.fromColor(color)
      st.h = h; st.s = s; st.v = v; st.a = color.alpha
      st.start = color
    }
    drawSwatch(box.inset(2f), color)
    drawFrame(box, if((bits & Hovered) != 0 || (focusedId == id && focusByKeyboard)) c.accent else c.border)

    var result = color
    val open = popupIndex(popupId) >= 0
    if(open) {
      val _ = inPopup(popupId, box.x, box.bottom, m.rowHeight * 8, m.padding) {
        result = picker(popupId, st, color, alpha)
      }
    }
    val committed = st.wasOpen && !open && st.start != null && st.start != color
    if(!open && st.wasOpen) st.start = null
    st.wasOpen = open
    item.reset(id, box)
    item._hovered = (bits & Hovered) != 0
    item._active = open
    item._edited = result != color
    item._committed = committed
    result
  }

  private def picker(popupId: Long, st: PickerState, color: Color, alpha: Boolean): Color = {
    val m = theme.metrics
    val c = theme.colors
    var result = color
    val squareSize = m.rowHeight * 7
    val barWidth = m.rowHeight * 0.8f
    var changed = false

    row(Size.Px(squareSize / theme.scale), Size.Px(barWidth / theme.scale)) {
      val square = nextBox(squareSize, squareSize)
      val bar = nextBox(barWidth, squareSize)

      val hue = Hsv.toColor(st.h, 1f, 1f)
      drawGradient(square, Color.White, hue, hue, Color.White)
      drawGradient(square, Color.Transparent, Color.Transparent, Color.Black, Color.Black)
      val sqBits = behavior(hashLong(popupId, 1), square)
      if((sqBits & (Pressed | Held)) != 0) {
        st.s = ((mouseX - square.x) / square.width).max(0f).min(1f)
        st.v = 1f - ((mouseY - square.y) / square.height).max(0f).min(1f)
        changed = true
      }
      val mx = square.x + st.s * square.width
      val my = square.y + (1f - st.v) * square.height
      drawFrame(Box(mx - 4f, my - 4f, 8f, 8f), Color.White)
      drawFrame(Box(mx - 5f, my - 5f, 10f, 10f), Color.Black)

      val segment = bar.height / 6f
      var i = 0
      while(i < 6) {
        val top = Hsv.toColor(i / 6f, 1f, 1f)
        val bottom = Hsv.toColor((i + 1) / 6f, 1f, 1f)
        drawGradient(Box(bar.x, bar.y + i * segment, bar.width, segment + 0.5f), top, top, bottom, bottom)
        i += 1
      }
      val barBits = behavior(hashLong(popupId, 2), bar)
      if((barBits & (Pressed | Held)) != 0) {
        st.h = ((mouseY - bar.y) / bar.height).max(0f).min(0.9999f)
        changed = true
      }
      val hy = bar.y + st.h * bar.height
      drawRect(bar.x - 2f, hy - 1.5f, bar.width + 4f, 3f, Color.White)
    }
    if(changed) result = Hsv.toColor(st.h, st.s, st.v, st.a)

    // Red, green, blue, alpha.
    def channel(label: String, value: Float, tint: Color): Int = {
      var v = (value * 255f).round
      row(Size.Px(16f), Size.Flex()) {
        this.label(label, tint)
        v = intField(label, v, 1, 0, 255)
      }
      v
    }
    val r = channel("R", result.red, c.axisX)
    val g = channel("G", result.green, c.axisY)
    val b = channel("B", result.blue, c.axisZ)
    val a = if(alpha) channel("A", result.alpha, c.textDim) else 255
    val fromFields = Color(r / 255f, g / 255f, b / 255f, if(alpha) a / 255f else result.alpha)
    if(!changed && fromFields != Color(
        (result.red * 255f).round / 255f, (result.green * 255f).round / 255f,
        (result.blue * 255f).round / 255f, if(alpha) (result.alpha * 255f).round / 255f else result.alpha)) {
      result = fromFields
      val (h, s, v) = Hsv.fromColor(result)
      if(s > 0f) st.h = h
      st.s = s; st.v = v; st.a = result.alpha
    }

    // Hexadecimal, committed with Enter.
    row(Size.Px(36f), Size.Flex()) {
      label("Hex", c.textDim)
      val hexId = idOf("hex")
      val typed = editText(hexId, nextBox(m.rowHeight * 4, 0f), Hsv.toHex(result, alpha), "", live = false, selectAllOnFocus = true)
      if(item.committed) Hsv.fromHex(typed).foreach { parsed =>
        result = if(alpha) parsed else parsed.copy(alpha = result.alpha)
        val (h, s, v) = Hsv.fromColor(result)
        if(s > 0f) st.h = h
        st.s = s; st.v = v; st.a = result.alpha
      }
    }
    result
  }
}
