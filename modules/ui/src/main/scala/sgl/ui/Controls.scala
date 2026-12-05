package sgl.ui

import sgl.Input.Keys

/** Something to press, with any content. */
final class Button(child: Widget, enabled: Boolean, on: Boolean, padX: Float, padY: Float, plain: Boolean, sound: String)(action: () => Unit) extends Widget {
  private var alternative: () => Unit = null
  /** What the other mouse button does. */
  def onSecondary(action: => Unit): this.type = { alternative = () => action; this }

  override private[ui] def children: Seq[Widget] = Seq(child)
  override private[ui] def catches: Boolean = true
  override private[ui] def focusable: Boolean = enabled
  override private[ui] def takesKeyboard: Boolean = false
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val m = child.measure(ui, scala.math.max(0f, maxWidth - padX * 2f), scala.math.max(0f, maxHeight - padY * 2f))
    Size(m.width + padX * 2f, m.height + padY * 2f)
  }
  override protected def placeContent(ui: Ui): Unit = {
    val m = child.measure(ui, scala.math.max(0f, w - padX * 2f), scala.math.max(0f, h - padY * 2f))
    val width = if(child.growth > 0f) w - padX * 2f else scala.math.min(m.width, w - padX * 2f)
    child.place(ui, x + (w - width) / 2f, y + (h - m.height) / 2f, width, m.height)
  }
  override def draw(ui: Ui, s: Surface): Unit = {
    val hovered = enabled && ui.hovers(this)
    val down = hovered && ui.holds(this)
    if(plain) {
      if(on) s.rect(x, y, w, h, Ink.fade(ui.theme.accent, 0.22f))
      else if(hovered) s.rect(x, y, w, h, Ink.fade(ui.theme.accent, if(down) 0.22f else 0.12f))
    } else {
      val t = ui.theme
      (if(!enabled) t.buttonOff else if(down) t.buttonDown else if(on) t.buttonOn else if(hovered) t.buttonHover else t.button).draw(s, x, y, w, h)
    }
    ui.drawChild(child, s)
    if(!enabled) s.rect(x, y, w, h, 0x50000000)
    if(ui.focuses(this)) ui.drawFocus(this, s)
  }
  override private[ui] def released(ui: Ui, px: Float, py: Float, inside: Boolean): Unit = if(inside) press(ui)
  override private[ui] def keyed(ui: Ui, key: Keys.Key): Boolean = key match {
    case Keys.Enter | Keys.Space => press(ui); true
    case _ => false
  }
  override private[ui] def secondary(ui: Ui): Boolean = if(alternative != null && enabled) { alternative(); ui.changed(); true } else false
  private def press(ui: Ui): Unit = if(enabled) {
    ui.sound(sound)
    action()
    ui.changed()
  }
}
object Button {
  def apply(text: String, enabled: Boolean = true, on: Boolean = false)(action: => Unit): Button =
    new Button(Label(text, color = 0, align = 0.5f), enabled, on, 14f, 7f, plain = false, "click")(() => action)
  def icon(name: String, side: Float = 24f, enabled: Boolean = true, on: Boolean = false)(action: => Unit): Button =
    new Button(Picture(name, side), enabled, on, 6f, 6f, plain = false, "click")(() => action)
  def of(child: Widget, enabled: Boolean = true, on: Boolean = false, pad: Float = 8f)(action: => Unit): Button =
    new Button(child, enabled, on, pad, pad, plain = false, "click")(() => action)
  /** Nothing is drawn behind it until it is pointed at. */
  def plain(child: Widget, enabled: Boolean = true, on: Boolean = false, pad: Float = 4f)(action: => Unit): Button =
    new Button(child, enabled, on, pad, pad, plain = true, "click")(() => action)
}

/** A box to tick. */
object Check {
  def apply(text: String, value: Boolean)(action: Boolean => Unit): Widget =
    Button.plain(Row(new Tick(value), Label(text)))(action(!value))
}
private final class Tick(value: Boolean) extends Widget {
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(18f, 18f)
  override def draw(ui: Ui, s: Surface): Unit = {
    ui.theme.inset.draw(s, x, y, w, h)
    if(value) {
      s.line(x + 4f, y + 9f, x + 8f, y + 13f, 2.5f, ui.theme.accent)
      s.line(x + 8f, y + 13f, x + 14f, y + 4f, 2.5f, ui.theme.accent)
    }
  }
}

/** A number in a range, chosen by dragging. */
final class Slider(value: Float, min: Float, max: Float, step: Float)(action: Float => Unit) extends Widget {
  override private[ui] def catches: Boolean = true
  override private[ui] def focusable: Boolean = true
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(scala.math.min(maxWidth, 180f), 22f)
  override def draw(ui: Ui, s: Surface): Unit = {
    val at = if(max > min) (value - min) / (max - min) else 0f
    s.rect(x + 8f, y + h / 2f - 2f, w - 16f, 4f, 0x80000000)
    s.rect(x + 8f, y + h / 2f - 2f, (w - 16f) * at, 4f, ui.theme.accent)
    val knob = x + (w - 16f) * at
    (if(ui.hovers(this) || ui.holds(this)) ui.theme.buttonHover else ui.theme.button).draw(s, knob, y + 2f, 16f, h - 4f)
    if(ui.focuses(this)) ui.drawFocus(this, s)
  }
  private def set(ui: Ui, raw: Float): Unit = {
    val stepped = if(step > 0f) min + scala.math.round((raw - min) / step) * step else raw
    val next = scala.math.max(min, scala.math.min(max, stepped))
    if(next != value) {
      action(next)
      ui.changed()
    }
  }
  private def at(ui: Ui, px: Float): Unit = set(ui, min + (px - x - 8f) / scala.math.max(1f, w - 16f) * (max - min))
  override private[ui] def pressed(ui: Ui, px: Float, py: Float): Unit = at(ui, px)
  override private[ui] def dragged(ui: Ui, px: Float, py: Float): Unit = at(ui, px)
  override private[ui] def keyed(ui: Ui, key: Keys.Key): Boolean = {
    val by = if(step > 0f) step else (max - min) / 20f
    key match {
      case Keys.Left => set(ui, value - by); true
      case Keys.Right => set(ui, value + by); true
      case _ => false
    }
  }
}
object Slider {
  def apply(value: Float, min: Float, max: Float, step: Float = 0f)(action: Float => Unit): Slider = new Slider(value, min, max, step)(action)
}

/** A line of text to edit. Needs a `key`, under which where the caret is gets kept. */
final class TextField(value: String, hint: String, maxLength: Int, submit: () => Unit)(action: String => Unit) extends Widget {
  private final class Caret { var at = -1; var scroll = 0f }
  private def caret(ui: Ui): Caret = {
    val c = ui.memory("caret:" + id, new Caret)
    if(c.at < 0 || c.at > value.length) c.at = value.length
    c
  }
  override private[ui] def catches: Boolean = true
  override private[ui] def focusable: Boolean = true
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size =
    Size(scala.math.min(maxWidth, 220f), ui.surface.lineHeight(ui.theme.textSize, Font.Regular) + 14f)
  override def draw(ui: Ui, s: Surface): Unit = {
    val size = ui.theme.textSize
    val focused = ui.focuses(this)
    val top = y + (h - s.lineHeight(size, Font.Regular)) / 2f
    ui.theme.inset.draw(s, x, y, w, h)
    val c = caret(ui)
    val caretX = s.textWidth(value.take(c.at), size, Font.Regular)
    if(caretX - c.scroll > w - 18f) c.scroll = caretX - w + 18f
    if(caretX < c.scroll) c.scroll = caretX
    s.clipped(x + 6f, y, w - 12f, h) {
      if(value.isEmpty && !focused) s.text(hint, x + 8f, top, size, ui.theme.dim, Font.Regular)
      else s.text(value, x + 8f - c.scroll, top, size, ui.theme.text, Font.Regular)
      if(focused && (ui.time % 1f) < 0.55f) s.rect(x + 8f + caretX - c.scroll, top + 1f, 1.5f, s.lineHeight(size, Font.Regular) - 2f, ui.theme.accent)
    }
    if(focused) ui.drawFocus(this, s)
  }
  private def edit(ui: Ui, next: String, at: Int): Unit = {
    caret(ui).at = at
    action(next)
    ui.changed()
  }
  override private[ui] def pressed(ui: Ui, px: Float, py: Float): Unit = {
    val size = ui.theme.textSize
    val c = caret(ui)
    val target = px - x - 8f + c.scroll
    c.at = (0 to value.length).minBy(i => scala.math.abs(ui.surface.textWidth(value.take(i), size, Font.Regular) - target))
  }
  override private[ui] def typed(ui: Ui, text: String): Boolean = {
    val clean = text.filter(_ >= ' ')
    if(clean.nonEmpty && value.length + clean.length <= maxLength) {
      val at = caret(ui).at
      edit(ui, value.take(at) + clean + value.drop(at), at + clean.length)
    }
    true
  }
  override private[ui] def keyed(ui: Ui, key: Keys.Key): Boolean = {
    val c = caret(ui)
    // Characters outside of the basic plane are two chars, which go together.
    def before(at: Int): Int = if(at >= 2 && Character.isLowSurrogate(value.charAt(at - 1))) at - 2 else scala.math.max(0, at - 1)
    def after(at: Int): Int = if(at < value.length && Character.isHighSurrogate(value.charAt(at))) scala.math.min(value.length, at + 2) else scala.math.min(value.length, at + 1)
    key match {
      case Keys.Backspace =>
        if(c.at > 0) { val b = before(c.at); edit(ui, value.take(b) + value.drop(c.at), b) }
        true
      case Keys.Delete => if(c.at < value.length) edit(ui, value.take(c.at) + value.drop(after(c.at)), c.at); true
      case Keys.Left => c.at = before(c.at); true
      case Keys.Right => c.at = after(c.at); true
      case Keys.Home => c.at = 0; true
      case Keys.End => c.at = value.length; true
      case Keys.Enter => if(submit != null) { submit(); ui.changed() }; true
      case Keys.Tab | Keys.Escape => false
      // Others are for what they type.
      case _ => true
    }
  }
}
object TextField {
  def apply(value: String, hint: String = "", maxLength: Int = 60, onEnter: () => Unit = null)(action: String => Unit): TextField =
    new TextField(value, hint, maxLength, onEnter)(action)
}

/** Shows a part of something larger, to move around by wheel, dragging or touch. Needs a `key`. */
final class Scroll(child: Widget, vertical: Boolean, horizontal: Boolean) extends Widget {
  private var contentW = 0f
  private var contentH = 0f
  private def offset(ui: Ui): Scroll.Offset = ui.memory("scroll:" + id, new Scroll.Offset)
  override private[ui] def children: Seq[Widget] = Seq(child)
  override private[ui] def catches: Boolean = true
  override private[ui] def clips: Boolean = true
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val m = child.measure(ui, if(horizontal) Ui.Unbounded else maxWidth - 10f, if(vertical) Ui.Unbounded else maxHeight)
    Size(if(horizontal) m.width else m.width + 10f, m.height)
  }
  override protected def placeContent(ui: Ui): Unit = {
    val m = child.measure(ui, if(horizontal) Ui.Unbounded else w - 10f, if(vertical) Ui.Unbounded else h)
    contentW = if(horizontal) scala.math.max(w, m.width) else w - 10f
    contentH = if(vertical) scala.math.max(h, m.height) else h
    val o = offset(ui)
    o.x = scala.math.max(0f, scala.math.min(o.x, contentW - w))
    o.y = scala.math.max(0f, scala.math.min(o.y, contentH - h))
    child.place(ui, x - o.x, y - o.y, contentW, contentH)
  }
  override def draw(ui: Ui, s: Surface): Unit = {
    val o = offset(ui)
    s.clipped(x, y, w, h)(ui.drawChild(child, s))
    if(vertical && contentH > h + 1f) {
      val size = scala.math.max(24f, h * h / contentH)
      s.rect(x + w - 5f, y, 4f, h, 0x40000000)
      s.rect(x + w - 5f, y + (h - size) * o.y / (contentH - h), 4f, size, ui.theme.scrollbar)
    }
    if(horizontal && contentW > w + 1f) {
      val size = scala.math.max(24f, w * w / contentW)
      s.rect(x, y + h - 5f, w, 4f, 0x40000000)
      s.rect(x + (w - size) * o.x / (contentW - w), y + h - 5f, size, 4f, ui.theme.scrollbar)
    }
  }
  private def move(ui: Ui, dx: Float, dy: Float): Boolean = {
    val o = offset(ui)
    val (bx, by) = (o.x, o.y)
    if(horizontal) o.x = scala.math.max(0f, scala.math.min(o.x + dx, contentW - w))
    if(vertical) o.y = scala.math.max(0f, scala.math.min(o.y + dy, contentH - h))
    if(o.x != bx || o.y != by) { child.place(ui, x - o.x, y - o.y, contentW, contentH); true } else false
  }
  override private[ui] def wheel(ui: Ui, amount: Float, px: Float, py: Float): Boolean = {
    val by = amount * 52f
    val moved = if(vertical) move(ui, 0f, by) else move(ui, by, 0f)
    // What can scroll keeps the wheel, even at its end, so that nothing behind it moves.
    moved || contentH > h + 1f || contentW > w + 1f
  }
  override private[ui] def pressed(ui: Ui, px: Float, py: Float): Unit = {
    val o = offset(ui)
    o.lastX = px
    o.lastY = py
    o.bar = vertical && contentH > h + 1f && px > x + w - 12f
  }
  override private[ui] def dragged(ui: Ui, px: Float, py: Float): Unit = {
    val o = offset(ui)
    if(o.bar) { val _ = move(ui, 0f, (py - o.lastY) * contentH / h) }
    else { val _ = move(ui, o.lastX - px, o.lastY - py) }
    o.lastX = px
    o.lastY = py
  }
}
object Scroll {
  private final class Offset { var x = 0f; var y = 0f; var lastX = 0f; var lastY = 0f; var bar = false }
  def apply(child: Widget): Scroll = new Scroll(child, true, false)
  def both(child: Widget): Scroll = new Scroll(child, true, true)
  def sideways(child: Widget): Scroll = new Scroll(child, false, true)
}

/** A part that draws itself, and may follow the pointer. The positions it gets are within it. */
final class Canvas(naturalWidth: Float, naturalHeight: Float, paint: (Surface, Float, Float, Float, Float) => Unit, touch: (Float, Float, Float, Float) => Unit) extends Widget {
  override private[ui] def catches: Boolean = touch != null
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(naturalWidth, naturalHeight)
  override def draw(ui: Ui, s: Surface): Unit = paint(s, x, y, w, h)
  override private[ui] def pressed(ui: Ui, px: Float, py: Float): Unit = if(touch != null) touch(px - x, py - y, w, h)
  override private[ui] def dragged(ui: Ui, px: Float, py: Float): Unit = if(touch != null) touch(px - x, py - y, w, h)
}
object Canvas {
  def apply(width: Float, height: Float, touch: (Float, Float, Float, Float) => Unit = null)(paint: (Surface, Float, Float, Float, Float) => Unit): Canvas =
    new Canvas(width, height, paint, touch)
}

/** Widgets at fixed positions within it, such as the nodes of a tree. */
final class Absolute(naturalWidth: Float, naturalHeight: Float, items: Seq[(Float, Float, Widget)], behind: (Surface, Float, Float) => Unit) extends Widget {
  override private[ui] def children: Seq[Widget] = items.map(_._3)
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(naturalWidth, naturalHeight)
  override protected def placeContent(ui: Ui): Unit = items.foreach { case (left, top, item) =>
    val m = item.measure(ui, naturalWidth - left, naturalHeight - top)
    item.place(ui, x + left, y + top, m.width, m.height)
  }
  override def draw(ui: Ui, s: Surface): Unit = {
    if(behind != null) behind(s, x, y)
    items.foreach(item => ui.drawChild(item._3, s))
  }
}
object Absolute {
  def apply(width: Float, height: Float, items: Seq[(Float, Float, Widget)])(behind: (Surface, Float, Float) => Unit): Absolute =
    new Absolute(width, height, items, behind)
}
