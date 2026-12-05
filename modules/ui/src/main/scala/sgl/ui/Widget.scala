package sgl.ui

final case class Size(width: Float, height: Float)

/** A part of an interface: a description, made anew whenever what it shows
  * changes. What has to outlive it, such as how far an area was scrolled, is
  * kept by [[Ui]] under the widget's `key`.
  */
abstract class Widget {
  // Where it is, once laid out.
  private[ui] var x = 0f
  private[ui] var y = 0f
  private[ui] var w = 0f
  private[ui] var h = 0f

  // Wishes about its size and its surroundings, see the methods below.
  private[ui] var wishWidth = -1f
  private[ui] var wishHeight = -1f
  private[ui] var limitWidth = Float.MaxValue
  private[ui] var limitHeight = Float.MaxValue
  private[ui] var growth = 0f
  private[ui] var aligned = -1f
  private[ui] var tip: () => Widget = null
  private[ui] var id = ""

  def width(value: Float): this.type = { wishWidth = value; this }
  def height(value: Float): this.type = { wishHeight = value; this }
  def size(width: Float, height: Float): this.type = { wishWidth = width; wishHeight = height; this }
  def maxWidth(value: Float): this.type = { limitWidth = value; this }
  def maxHeight(value: Float): this.type = { limitHeight = value; this }
  /** Takes a share of the room left in a row or a column. */
  def grow(share: Float = 1f): this.type = { growth = share; this }
  /** Across a row or a column: 0 at the start, 0.5 in the middle, 1 at the end. */
  def align(value: Float): this.type = { aligned = value; this }
  def key(value: String): this.type = { id = value; this }
  def tooltip(text: => String): this.type = { tip = () => Label(text).maxWidth(340f); this }
  def tooltipOf(widget: => Widget): this.type = { tip = () => widget; this }

  /** The bounds of the last layout. */
  def bounds: (Float, Float, Float, Float) = (x, y, w, h)

  final def measure(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val limitW = scala.math.min(if(wishWidth >= 0f) wishWidth else maxWidth, limitWidth)
    val limitH = scala.math.min(if(wishHeight >= 0f) wishHeight else maxHeight, limitHeight)
    val content = measureContent(ui, limitW, limitH)
    Size(
      if(wishWidth >= 0f) wishWidth else scala.math.min(content.width, limitW),
      if(wishHeight >= 0f) wishHeight else scala.math.min(content.height, limitH)
    )
  }
  final def place(ui: Ui, left: Float, top: Float, width: Float, height: Float): Unit = {
    x = left
    y = top
    w = width
    h = height
    placeContent(ui)
  }

  protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size
  protected def placeContent(ui: Ui): Unit = ()
  def draw(ui: Ui, s: Surface): Unit

  private[ui] def children: Seq[Widget] = Nil
  private[ui] def contains(px: Float, py: Float): Boolean = px >= x && py >= y && px < x + w && py < y + h

  /** Whether it does something with the pointer, rather than let it through. */
  private[ui] def catches: Boolean = false
  private[ui] def focusable: Boolean = false
  /** Whether pressing it gives it the keyboard. Keys are the game's after a button was pressed. */
  private[ui] def takesKeyboard: Boolean = focusable
  /** Whether children outside of it can be seen. */
  private[ui] def clips: Boolean = false

  private[ui] def pressed(ui: Ui, px: Float, py: Float): Unit = ()
  private[ui] def dragged(ui: Ui, px: Float, py: Float): Unit = ()
  private[ui] def released(ui: Ui, px: Float, py: Float, inside: Boolean): Unit = ()
  private[ui] def secondary(ui: Ui): Boolean = false
  private[ui] def wheel(ui: Ui, amount: Float, px: Float, py: Float): Boolean = false
  private[ui] def typed(ui: Ui, text: String): Boolean = false
  private[ui] def keyed(ui: Ui, key: sgl.Input.Keys.Key): Boolean = false
}

/** Text, with the markup of [[RichText]]. */
final class Label(val value: String, textSize: Float = 0f, color: Int = 0, font: Font = Font.Regular, horizontal: Float = 0f) extends Widget {
  private var laid: RichText.Laid = null
  private var laidFor = -1f
  private def sizeIn(ui: Ui): Float = if(textSize > 0f) textSize else ui.theme.textSize

  private def lay(ui: Ui, maxWidth: Float): RichText.Laid = {
    if(laid == null || laidFor != maxWidth) {
      laid = RichText.layout(ui.surface, value, scala.math.max(1f, maxWidth), sizeIn(ui), font)
      laidFor = maxWidth
    }
    laid
  }
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val l = lay(ui, maxWidth)
    // A hair more, so that laying it out at its own width does not wrap it.
    Size(l.width + 0.5f, l.height)
  }
  override protected def placeContent(ui: Ui): Unit = if(laid == null || laid.width > w + 0.6f) { val _ = lay(ui, w) }
  override def draw(ui: Ui, s: Surface): Unit = {
    val l = if(laid == null) lay(ui, w) else laid
    RichText.draw(s, l, x, y + scala.math.max(0f, (h - l.height) / 2f), w, horizontal, sizeIn(ui), font, if(color == 0) ui.theme.text else color, ui.theme)
  }
}

object Label {
  def apply(value: String, size: Float = 0f, color: Int = 0, font: Font = Font.Regular, align: Float = 0f): Label = new Label(value, size, color, font, align)
  def bold(value: String, size: Float = 0f, color: Int = 0, align: Float = 0f): Label = new Label(value, size, color, Font.Bold, align)
  def title(value: String, size: Float = 24f, color: Int = 0, align: Float = 0f): Label = new Label(value, size, color, Font.Title, align)
}

final class Picture(name: String, tint: Int = Ink.White) extends Widget {
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(24f, 24f)
  override def draw(ui: Ui, s: Surface): Unit = s.image(name, x, y, w, h, tint)
}
object Picture {
  def apply(name: String, side: Float, tint: Int = Ink.White): Picture = new Picture(name, tint).size(side, side)
}

/** Nothing, of some size. */
final class Gap extends Widget {
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(0f, 0f)
  override def draw(ui: Ui, s: Surface): Unit = ()
}
object Gap {
  def apply(side: Float): Gap = new Gap().size(side, side)
  def grow: Gap = new Gap().grow()
}

/** A thin line across a row or a column. */
final class Rule(color: Int = 0) extends Widget {
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(1f, 1f)
  override def draw(ui: Ui, s: Surface): Unit = s.rect(x, y, w, h, if(color == 0) Ink.fade(ui.theme.dim, 0.4f) else color)
}
object Rule {
  def apply(color: Int = 0): Rule = new Rule(color)
}

/** How full something is. */
final class Bar(value: Float, color: Int, back: Int = 0x80000000, text: String = "") extends Widget {
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = Size(scala.math.min(maxWidth, 120f), if(text.isEmpty) 8f else 18f)
  override def draw(ui: Ui, s: Surface): Unit = {
    s.rect(x, y, w, h, back)
    val full = scala.math.max(0f, scala.math.min(1f, value)) * (w - 2f)
    s.gradient(x + 1f, y + 1f, full, h - 2f, Ink.mix(color, Ink.White, 0.25f), color)
    if(text.nonEmpty) {
      val size = h * 0.66f
      val shown = text
      val tw = s.textWidth(shown, size, Font.Bold)
      s.text(shown, x + (w - tw) / 2f + 1f, y + (h - s.lineHeight(size, Font.Bold)) / 2f + 1f, size, 0xc0000000, Font.Bold)
      s.text(shown, x + (w - tw) / 2f, y + (h - s.lineHeight(size, Font.Bold)) / 2f, size, ui.theme.text, Font.Bold)
    }
  }
}
object Bar {
  def apply(value: Float, color: Int, text: String = ""): Bar = new Bar(value, color, text = text)
}

/** Widgets one after the other: along a row, or down a column. */
final class Line(horizontal: Boolean, items: Seq[Widget], gap: Float, justify: Float, cross: Float) extends Widget {
  override private[ui] def children: Seq[Widget] = items
  // Sizes along the line, for the room it has.
  private def along(ui: Ui, main: Float, across: Float): (Array[Float], Array[Float]) = {
    val n = items.size
    val mains = new Array[Float](n)
    val crosses = new Array[Float](n)
    val gaps = gap * scala.math.max(0, n - 1)
    var used = gaps
    var shares = 0f
    var i = 0
    // Those that do not grow go first, then what is left is shared.
    while(i < n) {
      val c = items(i)
      if(c.growth > 0f) shares += c.growth
      else {
        val room = scala.math.max(0f, main - used)
        val m = if(horizontal) c.measure(ui, room, across) else c.measure(ui, across, room)
        mains(i) = if(horizontal) m.width else m.height
        crosses(i) = if(horizontal) m.height else m.width
        used += mains(i)
      }
      i += 1
    }
    val left = scala.math.max(0f, main - used)
    i = 0
    while(i < n) {
      val c = items(i)
      if(c.growth > 0f) {
        val room = left * c.growth / shares
        val m = if(horizontal) c.measure(ui, room, across) else c.measure(ui, across, room)
        mains(i) = if(main >= Ui.Unbounded) (if(horizontal) m.width else m.height) else room
        crosses(i) = if(horizontal) m.height else m.width
      }
      i += 1
    }
    (mains, crosses)
  }
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val (mains, crosses) = if(horizontal) along(ui, maxWidth, maxHeight) else along(ui, maxHeight, maxWidth)
    val main = mains.sum + gap * scala.math.max(0, items.size - 1)
    val across = if(crosses.isEmpty) 0f else crosses.max
    if(horizontal) Size(main, across) else Size(across, main)
  }
  override protected def placeContent(ui: Ui): Unit = {
    val (mains, crosses) = if(horizontal) along(ui, w, h) else along(ui, h, w)
    val total = mains.sum + gap * scala.math.max(0, items.size - 1)
    var at = (if(horizontal) x else y) + scala.math.max(0f, (if(horizontal) w else h) - total) * justify
    var i = 0
    while(i < items.size) {
      val c = items(i)
      val room = if(horizontal) h else w
      val a = if(c.aligned >= 0f) c.aligned else cross
      val wish = if(horizontal) c.wishHeight else c.wishWidth
      // Less than 0 is to stretch, for those with no size of their own.
      val size = if(a < 0f && wish < 0f) scala.math.min(room, if(horizontal) c.limitHeight else c.limitWidth) else scala.math.min(crosses(i), room)
      val offset = scala.math.max(0f, room - size) * scala.math.max(0f, a)
      if(horizontal) c.place(ui, at, y + offset, mains(i), size) else c.place(ui, x + offset, at, size, mains(i))
      at += mains(i) + gap
      i += 1
    }
  }
  override def draw(ui: Ui, s: Surface): Unit = items.foreach(ui.drawChild(_, s))
}
object Row {
  def apply(items: Widget*): Line = new Line(true, items, 8f, 0f, 0.5f)
  def of(items: Seq[Widget], gap: Float = 8f, justify: Float = 0f, cross: Float = 0.5f): Line = new Line(true, items, gap, justify, cross)
}
object Column {
  def apply(items: Widget*): Line = new Line(false, items, 8f, 0f, -1f)
  def of(items: Seq[Widget], gap: Float = 8f, justify: Float = 0f, cross: Float = -1f): Line = new Line(false, items, gap, justify, cross)
}

/** Widgets one over the other, each as large as all of it. */
final class Stack(items: Seq[Widget]) extends Widget {
  override private[ui] def children: Seq[Widget] = items
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val sizes = items.map(_.measure(ui, maxWidth, maxHeight))
    Size(sizes.map(_.width).maxOption.getOrElse(0f), sizes.map(_.height).maxOption.getOrElse(0f))
  }
  override protected def placeContent(ui: Ui): Unit = items.foreach(_.place(ui, x, y, w, h))
  override def draw(ui: Ui, s: Surface): Unit = items.foreach(ui.drawChild(_, s))
}
object Stack {
  def apply(items: Widget*): Stack = new Stack(items)
}

/** Puts a widget somewhere in the room there is: 0 at the start, 1 at the end. */
final class Anchor(child: Widget, horizontal: Float, vertical: Float, margin: Float) extends Widget {
  override private[ui] def children: Seq[Widget] = Seq(child)
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val m = child.measure(ui, maxWidth - margin * 2f, maxHeight - margin * 2f)
    Size(m.width + margin * 2f, m.height + margin * 2f)
  }
  override protected def placeContent(ui: Ui): Unit = {
    val m = child.measure(ui, w - margin * 2f, h - margin * 2f)
    // What would like to be larger than the room there is makes do with it.
    val width = scala.math.min(m.width, scala.math.max(0f, w - margin * 2f))
    val height = scala.math.min(m.height, scala.math.max(0f, h - margin * 2f))
    child.place(ui, x + margin + (w - margin * 2f - width) * horizontal, y + margin + (h - margin * 2f - height) * vertical, width, height)
  }
  override def draw(ui: Ui, s: Surface): Unit = ui.drawChild(child, s)
}
object Anchor {
  def apply(child: Widget, horizontal: Float = 0.5f, vertical: Float = 0.5f, margin: Float = 0f): Anchor = new Anchor(child, horizontal, vertical, margin)
}

/** Space around a widget, with something behind it. The pointer does not go through a box that has a skin. */
final class Box(child: Widget, padX: Float, padY: Float, skin: Skin) extends Widget {
  override private[ui] def children: Seq[Widget] = Seq(child)
  override private[ui] def catches: Boolean = skin != null
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val m = child.measure(ui, scala.math.max(0f, maxWidth - padX * 2f), scala.math.max(0f, maxHeight - padY * 2f))
    Size(m.width + padX * 2f, m.height + padY * 2f)
  }
  override protected def placeContent(ui: Ui): Unit =
    child.place(ui, x + padX, y + padY, scala.math.max(0f, w - padX * 2f), scala.math.max(0f, h - padY * 2f))
  override def draw(ui: Ui, s: Surface): Unit = {
    if(skin != null) skin.draw(s, x, y, w, h)
    ui.drawChild(child, s)
  }
}
object Box {
  def apply(child: Widget, skin: Skin, pad: Float = 12f): Box = new Box(child, pad, pad, skin)
  def pad(child: Widget, horizontal: Float, vertical: Float): Box = new Box(child, horizontal, vertical, null)
}

/** Rows of cells in columns as wide as their widest cell. Columns that grow share what is left. */
final class Grid(columns: Int, cells: Seq[Widget], gapX: Float, gapY: Float, growing: Set[Int]) extends Widget {
  private val rows = (cells.size + columns - 1) / columns
  override private[ui] def children: Seq[Widget] = cells
  private def sizes(ui: Ui, maxWidth: Float): (Array[Float], Array[Float]) = {
    val widths = new Array[Float](columns)
    val heights = new Array[Float](rows)
    val room = scala.math.max(0f, maxWidth - gapX * (columns - 1))
    cells.indices.foreach { i =>
      if(!growing(i % columns)) widths(i % columns) = scala.math.max(widths(i % columns), cells(i).measure(ui, room, Ui.Unbounded).width)
    }
    val left = scala.math.max(0f, room - widths.sum)
    if(growing.nonEmpty && maxWidth < Ui.Unbounded) growing.foreach(c => widths(c) = left / growing.size)
    else cells.indices.foreach(i => if(growing(i % columns)) widths(i % columns) = scala.math.max(widths(i % columns), cells(i).measure(ui, room, Ui.Unbounded).width))
    cells.indices.foreach { i =>
      heights(i / columns) = scala.math.max(heights(i / columns), cells(i).measure(ui, widths(i % columns), Ui.Unbounded).height)
    }
    (widths, heights)
  }
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = {
    val (widths, heights) = sizes(ui, maxWidth)
    Size(widths.sum + gapX * (columns - 1), heights.sum + gapY * scala.math.max(0, rows - 1))
  }
  override protected def placeContent(ui: Ui): Unit = {
    val (widths, heights) = sizes(ui, w)
    var top = y
    for(r <- 0 until rows) {
      var left = x
      for(c <- 0 until columns) {
        val i = r * columns + c
        if(i < cells.size) {
          val cell = cells(i)
          val m = cell.measure(ui, widths(c), heights(r))
          val a = scala.math.max(0f, cell.aligned)
          val width = if(cell.aligned < 0f && cell.wishWidth < 0f) widths(c) else m.width
          val height = if(cell.wishHeight >= 0f) m.height else heights(r)
          cell.place(ui, left + (widths(c) - width) * a, top + (heights(r) - height) / 2f, width, height)
        }
        left += widths(c) + gapX
      }
      top += heights(r) + gapY
    }
  }
  override def draw(ui: Ui, s: Surface): Unit = cells.foreach(ui.drawChild(_, s))
}
object Grid {
  def apply(columns: Int, cells: Seq[Widget], gapX: Float = 12f, gapY: Float = 6f, growing: Set[Int] = Set.empty): Grid = new Grid(columns, cells, gapX, gapY, growing)
}

/** Widgets side by side, on as many lines as they need. */
final class Wrap(items: Seq[Widget], gap: Float) extends Widget {
  override private[ui] def children: Seq[Widget] = items
  private def flow(ui: Ui, maxWidth: Float)(each: (Widget, Float, Float, Size) => Unit): Size = {
    var left = 0f
    var top = 0f
    var line = 0f
    var widest = 0f
    items.foreach { item =>
      val m = item.measure(ui, maxWidth, Ui.Unbounded)
      if(left > 0f && left + m.width > maxWidth + 0.5f) {
        left = 0f
        top += line + gap
        line = 0f
      }
      each(item, left, top, m)
      left += m.width + gap
      widest = scala.math.max(widest, left - gap)
      line = scala.math.max(line, m.height)
    }
    Size(widest, top + line)
  }
  override protected def measureContent(ui: Ui, maxWidth: Float, maxHeight: Float): Size = flow(ui, maxWidth)((_, _, _, _) => ())
  override protected def placeContent(ui: Ui): Unit = {
    val _ = flow(ui, w)((item, left, top, m) => item.place(ui, x + left, y + top, m.width, m.height))
  }
  override def draw(ui: Ui, s: Surface): Unit = items.foreach(ui.drawChild(_, s))
}
object Wrap {
  def apply(items: Seq[Widget], gap: Float = 6f): Wrap = new Wrap(items, gap)
}
