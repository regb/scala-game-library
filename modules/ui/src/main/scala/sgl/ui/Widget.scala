package sgl.ui

import sgl.Input.Keys

final case class Size(width: Float, height: Float)

/** Where a widget is, once laid out, in the units of the interface. */
final case class Bounds(x: Float, y: Float, width: Float, height: Float) {
  def centerX: Float = x + width / 2f
  def centerY: Float = y + height / 2f
  def contains(px: Float, py: Float): Boolean = px >= x && py >= y && px < x + width && py < y + height
}

/** A part of an interface: a description, made anew whenever what it shows
  * changes. What has to outlive it, such as how far an area was scrolled, is
  * kept by the [[Interface]] under the widget's `key`: see [[kept]].
  *
  * A game makes its own by extending it. One that only draws says how large it
  * would like to be and draws itself. One that holds others also names its
  * `children` and places them. One that is used says so with `catches`, and
  * is told of the pointer and of keys by the methods below.
  */
abstract class Widget {
  private var left = 0f
  private var top = 0f
  private var wide = 0f
  private var high = 0f

  // Wishes about its size and its surroundings, see the methods below.
  private var wishWidth = -1f
  private var wishHeight = -1f
  private var limitWidth = Float.MaxValue
  private var limitHeight = Float.MaxValue
  private var growth = 0f
  private var aligned = -1f
  private var tip: Option[() => Widget] = None
  private var id = ""

  // What it measured last, and for which room.
  private var measuredFor: Size = null
  private var measured: Size = null

  def width(value: Float): this.type = { wishWidth = value; measuredFor = null; this }
  def height(value: Float): this.type = { wishHeight = value; measuredFor = null; this }
  def size(width: Float, height: Float): this.type = { wishWidth = width; wishHeight = height; measuredFor = null; this }
  def maxWidth(value: Float): this.type = { limitWidth = value; measuredFor = null; this }
  def maxHeight(value: Float): this.type = { limitHeight = value; measuredFor = null; this }
  /** Takes a share of the room left in a row or a column. */
  def grow(share: Float = 1f): this.type = { growth = share; this }
  /** Across a row or a column: 0 at the start, 0.5 in the middle, 1 at the end. */
  def align(value: Float): this.type = { aligned = value; this }
  /** A name of its own in the interface, by which it is found again when the
    * interface is described anew: to keep what it holds, the focus, and what
    * the pointer has pressed.
    */
  def key(value: String): this.type = { id = value; this }
  /** A few words shown when the pointer rests on it. */
  def tooltip(text: => String): this.type = { tip = Some(() => Label(text)); this }
  /** Likewise, of text written by the game with the markup of [[RichText]]. */
  def tooltipRich(text: => String): this.type = { tip = Some(() => Label.rich(text)); this }
  /** Any widget shown when the pointer rests on it. */
  def tooltipOf(widget: => Widget): this.type = { tip = Some(() => widget); this }

  // ------------------------------------------------- what it is, once laid out

  final def x: Float = left
  final def y: Float = top
  final def w: Float = wide
  final def h: Float = high
  final def bounds: Bounds = Bounds(left, top, wide, high)
  final def key: String = id
  final def contains(px: Float, py: Float): Boolean = px >= left && py >= top && px < left + wide && py < top + high

  /** The width and height it was asked to have, if any, and no more than which. */
  final def wishedWidth: Option[Float] = Option.when(wishWidth >= 0f)(wishWidth)
  final def wishedHeight: Option[Float] = Option.when(wishHeight >= 0f)(wishHeight)
  final def widthLimit: Float = limitWidth
  final def heightLimit: Float = limitHeight
  final def growShare: Float = growth
  final def alignment: Option[Float] = Option.when(aligned >= 0f)(aligned)
  private[ui] def tooltipWidget: Option[() => Widget] = tip

  // ------------------------------------------------------------------- layout

  /** How large it would like to be, in the room there is. */
  final def measure(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    if(measuredFor == null || measuredFor.width != maxWidth || measuredFor.height != maxHeight) {
      val limitW = scala.math.min(if(wishWidth >= 0f) wishWidth else maxWidth, limitWidth)
      val limitH = scala.math.min(if(wishHeight >= 0f) wishHeight else maxHeight, limitHeight)
      val content = measureContent(ui, limitW, limitH)
      measured = Size(
        if(wishWidth >= 0f) wishWidth else scala.math.min(content.width, limitW),
        if(wishHeight >= 0f) wishHeight else scala.math.min(content.height, limitH)
      )
      measuredFor = Size(maxWidth, maxHeight)
    }
    measured
  }

  /** Puts it there, and has it place what it holds. */
  final def place(ui: Interface, x: Float, y: Float, width: Float, height: Float): Unit = {
    left = x
    top = y
    wide = width
    high = height
    placeContent(ui)
  }

  /** How large what it shows is, in a room of that size. It is asked again for
    * another room, and has to answer the same for the same room.
    */
  protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size
  /** Places its children within its bounds. */
  protected def placeContent(ui: Interface): Unit = ()
  /** Draws itself, and its children with `ui.draw(child, s)`. */
  def draw(ui: Interface, s: Surface): Unit

  /** The widgets it holds, the ones drawn last, and so on top, last. */
  def children: Seq[Widget] = Nil

  /** To be called by a widget when what it shows, and so how large it would
    * like to be, was changed after it was made.
    */
  final protected def resized(): Unit = measuredFor = null

  /** What is kept for it from one description of the interface to the next,
    * made when first asked for. It is kept under the key of the widget, which
    * has to have one: two widgets without a name would share it.
    */
  final protected def kept[A](ui: Interface, what: String)(make: => A): A = {
    if(id.isEmpty) throw new IllegalStateException(s"A ${getClass.getSimpleName} keeps its $what, and needs a key for it")
    ui.kept(id, what)(make)
  }

  // -------------------------------------------------------------- how it is used

  /** Whether it does something with the pointer, rather than let it through to
    * what is behind it, the game included.
    */
  def catches: Boolean = false
  /** Whether Tab stops on it, and keys go to it once it has the focus. */
  def focusable: Boolean = false
  /** Whether pressing it gives it the focus. Not so for a button: keys are the
    * game's again once it was pressed.
    */
  def focusedByPointer: Boolean = focusable
  /** Whether what is typed goes to it: a game has no keys of its own meanwhile. */
  def editsText: Boolean = false
  /** Whether a pointer pressed on it is its own to follow, as on a slider,
    * rather than one that drags the scrolling area around it.
    */
  def followsPointer: Boolean = false
  /** Whether it moves what it holds when the pointer is dragged over it. It
    * then gets the `pressed` and `dragged` of a drag that started on a child.
    */
  def scrolls: Boolean = false
  /** Whether what of its children is outside of its bounds is hidden, and out of reach. */
  def clips: Boolean = false

  /** The pointer went down on it. */
  def pressed(ui: Interface, px: Float, py: Float): Unit = ()
  /** The pointer moved, having gone down on it. */
  def dragged(ui: Interface, px: Float, py: Float): Unit = ()
  /** The pointer that went down on it came up: `inside` if still on it. */
  def released(ui: Interface, px: Float, py: Float, inside: Boolean): Unit = ()
  /** The other button of the mouse was pressed on it. Tells whether it did something. */
  def secondary(ui: Interface): Boolean = false
  /** The wheel turned over it, by notches, positive down. Tells whether it used
    * them: if not, what it is in is asked.
    */
  def wheel(ui: Interface, notches: Float, px: Float, py: Float): Boolean = false
  /** Text was typed while it had the focus. Tells whether it used it. */
  def typed(ui: Interface, text: String): Boolean = false
  /** A key went down, or repeated, while it had the focus. Tells whether it used it. */
  def keyed(ui: Interface, key: Keys.Key): Boolean = false
}

/** Text in one color, on as many lines as it needs. It is shown as it is given:
  * see [[Label.rich]] for pictures and colors within it.
  */
final class Label private[ui] (val value: String, rich: Boolean) extends Widget {
  private var textSize = 0f
  private var ink: Option[Ink] = None
  private var typeface = Typeface.Regular
  private var horizontal = 0f

  /** Its size, if not that of the theme. */
  def textSize(value: Float): this.type = { textSize = value; laid = null; resized(); this }
  /** Its color, if not that of the theme. */
  def color(value: Ink): this.type = { ink = Some(value); this }
  def typeface(value: Typeface): this.type = { typeface = value; laid = null; resized(); this }
  def bold: this.type = typeface(Typeface.Bold)
  /** Where its lines are in its width: 0 at the start, 0.5 in the middle, 1 at the end. */
  def justify(value: Float): this.type = { horizontal = value; this }

  private var laid: RichText.Laid = null
  private var laidFor = -1f
  private def sizeIn(ui: Interface): Float = if(textSize > 0f) textSize else ui.theme.textSize

  private def lay(ui: Interface, maxWidth: Float): RichText.Laid = {
    if(laid == null || laidFor != maxWidth) {
      laid = RichText.layout(ui.surface, value, scala.math.max(1f, maxWidth), sizeIn(ui), typeface, rich)
      laidFor = maxWidth
    }
    laid
  }
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    val l = lay(ui, maxWidth)
    // A hair more, so that laying it out at its own width does not wrap it.
    Size(l.width + 0.5f, l.height)
  }
  override protected def placeContent(ui: Interface): Unit = if(laid == null || laid.width > w + 0.6f) { val _ = lay(ui, w) }
  override def draw(ui: Interface, s: Surface): Unit = {
    val l = if(laid == null) lay(ui, w) else laid
    RichText.draw(s, l, x, y + scala.math.max(0f, (h - l.height) / 2f), w, horizontal, sizeIn(ui), typeface, ink.getOrElse(ui.theme.text), ui.theme)
  }
}

object Label {
  /** Text as it is: what a player typed, a name, a number. */
  def apply(value: String): Label = new Label(value, rich = false)
  /** Text written by the game with the markup of [[RichText]]. */
  def rich(value: String): Label = new Label(value, rich = true)
  def title(value: String, size: Float = 24f): Label = new Label(value, rich = false).typeface(Typeface.Title).textSize(size)
}

/** An image of the surface, by its name. */
final class Picture(name: String, tint: Ink) extends Widget {
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(24f, 24f)
  override def draw(ui: Interface, s: Surface): Unit = s.image(name, x, y, w, h, tint)
}
object Picture {
  def apply(name: String, side: Float, tint: Ink = Ink.White): Picture = new Picture(name, tint).size(side, side)
}

/** Nothing, of some size. */
final class Gap extends Widget {
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(0f, 0f)
  override def draw(ui: Interface, s: Surface): Unit = ()
}
object Gap {
  def apply(side: Float): Gap = new Gap().size(side, side)
  def grow: Gap = new Gap().grow()
}

/** A thin line across a row or a column, dim unless given a color. */
final class Rule(color: Option[Ink]) extends Widget {
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(1f, 1f)
  override def draw(ui: Interface, s: Surface): Unit = s.rect(x, y, w, h, color.getOrElse(ui.theme.dim.fade(0.4f)))
}
object Rule {
  def apply(): Rule = new Rule(None)
  def apply(color: Ink): Rule = new Rule(Some(color))
}

/** How full something is, from 0 to 1, with some words on it if any. */
final class Bar(value: Float, color: Ink, back: Ink, text: String) extends Widget {
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(scala.math.min(maxWidth, 120f), if(text.isEmpty) 8f else 18f)
  override def draw(ui: Interface, s: Surface): Unit = {
    s.rect(x, y, w, h, back)
    val full = scala.math.max(0f, scala.math.min(1f, value)) * (w - 2f)
    s.gradient(x + 1f, y + 1f, full, h - 2f, color.mix(Ink.White, 0.25f), color)
    if(text.nonEmpty) {
      val size = h * 0.66f
      val left = x + (w - s.textWidth(text, size, Typeface.Bold)) / 2f
      val top = y + (h - s.lineHeight(size, Typeface.Bold)) / 2f
      s.text(text, left + 1f, top + 1f, size, Ink.Black.fade(0.75f), Typeface.Bold)
      s.text(text, left, top, size, ui.theme.text, Typeface.Bold)
    }
  }
}
object Bar {
  def apply(value: Float, color: Ink, text: String = "", back: Ink = Ink.Black.fade(0.5f)): Bar = new Bar(value, color, back, text)
}

/** Widgets one after the other: along a row, or down a column. See [[Row]] and [[Column]]. */
final class Sequence private[ui] (horizontal: Boolean, items: Seq[Widget], gap: Float, justify: Float, cross: Option[Float]) extends Widget {
  override def children: Seq[Widget] = items
  // Sizes along it, for the room it has.
  private def along(ui: Interface, main: Float, across: Float): (Array[Float], Array[Float]) = {
    val n = items.size
    val mains = new Array[Float](n)
    val crosses = new Array[Float](n)
    var used = gap * scala.math.max(0, n - 1)
    var shares = 0f
    var i = 0
    // Those that do not grow go first, then what is left is shared.
    while(i < n) {
      val c = items(i)
      if(c.growShare > 0f) shares += c.growShare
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
      if(c.growShare > 0f) {
        val room = left * c.growShare / shares
        val m = if(horizontal) c.measure(ui, room, across) else c.measure(ui, across, room)
        mains(i) = if(main >= Interface.Unbounded) (if(horizontal) m.width else m.height) else room
        crosses(i) = if(horizontal) m.height else m.width
      }
      i += 1
    }
    (mains, crosses)
  }
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    val (mains, crosses) = if(horizontal) along(ui, maxWidth, maxHeight) else along(ui, maxHeight, maxWidth)
    val main = mains.sum + gap * scala.math.max(0, items.size - 1)
    val across = if(crosses.isEmpty) 0f else crosses.max
    if(horizontal) Size(main, across) else Size(across, main)
  }
  override protected def placeContent(ui: Interface): Unit = {
    val (mains, crosses) = if(horizontal) along(ui, w, h) else along(ui, h, w)
    val total = mains.sum + gap * scala.math.max(0, items.size - 1)
    var at = (if(horizontal) x else y) + scala.math.max(0f, (if(horizontal) w else h) - total) * justify
    var i = 0
    while(i < items.size) {
      val c = items(i)
      val room = if(horizontal) h else w
      val a = c.alignment.orElse(cross)
      val wish = if(horizontal) c.wishedHeight else c.wishedWidth
      // Without an alignment, those with no size of their own are stretched.
      val size =
        if(a.isEmpty && wish.isEmpty) scala.math.min(room, if(horizontal) c.heightLimit else c.widthLimit)
        else scala.math.min(crosses(i), room)
      val offset = scala.math.max(0f, room - size) * a.getOrElse(0f)
      if(horizontal) c.place(ui, at, y + offset, mains(i), size) else c.place(ui, x + offset, at, size, mains(i))
      at += mains(i) + gap
      i += 1
    }
  }
  override def draw(ui: Interface, s: Surface): Unit = items.foreach(ui.draw(_, s))
}

/** Widgets side by side. `justify` is where they are along the row if it is
  * wider than them, and `cross` where each is in its height: 0 at the start, 1
  * at the end, or None to make each as tall as the row.
  */
object Row {
  def apply(items: Widget*): Sequence = of(items)
  def of(items: Seq[Widget], gap: Float = 8f, justify: Float = 0f, cross: Option[Float] = Some(0.5f)): Sequence =
    new Sequence(true, items, gap, justify, cross)
}

/** Widgets one below the other, each as wide as the column unless `cross` says where it is in its width. */
object Column {
  def apply(items: Widget*): Sequence = of(items)
  def of(items: Seq[Widget], gap: Float = 8f, justify: Float = 0f, cross: Option[Float] = None): Sequence =
    new Sequence(false, items, gap, justify, cross)
}

/** Widgets one over the other, each as large as all of it. */
final class Stack(items: Seq[Widget]) extends Widget {
  override def children: Seq[Widget] = items
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    val sizes = items.map(_.measure(ui, maxWidth, maxHeight))
    Size(sizes.map(_.width).maxOption.getOrElse(0f), sizes.map(_.height).maxOption.getOrElse(0f))
  }
  override protected def placeContent(ui: Interface): Unit = items.foreach(_.place(ui, x, y, w, h))
  override def draw(ui: Interface, s: Surface): Unit = items.foreach(ui.draw(_, s))
}
object Stack {
  def apply(items: Widget*): Stack = new Stack(items)
}

/** Puts a widget somewhere in the room there is: 0 at the start, 1 at the end. */
final class Anchor(child: Widget, horizontal: Float, vertical: Float, margin: Float) extends Widget {
  override def children: Seq[Widget] = Seq(child)
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    val m = child.measure(ui, maxWidth - margin * 2f, maxHeight - margin * 2f)
    Size(m.width + margin * 2f, m.height + margin * 2f)
  }
  override protected def placeContent(ui: Interface): Unit = {
    val m = child.measure(ui, w - margin * 2f, h - margin * 2f)
    // What would like to be larger than the room there is makes do with it.
    val width = scala.math.min(m.width, scala.math.max(0f, w - margin * 2f))
    val height = scala.math.min(m.height, scala.math.max(0f, h - margin * 2f))
    child.place(ui, x + margin + (w - margin * 2f - width) * horizontal, y + margin + (h - margin * 2f - height) * vertical, width, height)
  }
  override def draw(ui: Interface, s: Surface): Unit = ui.draw(child, s)
}
object Anchor {
  def apply(child: Widget, horizontal: Float = 0.5f, vertical: Float = 0.5f, margin: Float = 0f): Anchor = new Anchor(child, horizontal, vertical, margin)
}

/** Space around a widget, with a skin behind it if it has one. The pointer does not go through a skin. */
final class Box(child: Widget, padX: Float, padY: Float, skin: Option[Skin]) extends Widget {
  override def children: Seq[Widget] = Seq(child)
  override def catches: Boolean = skin.nonEmpty
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    val m = child.measure(ui, scala.math.max(0f, maxWidth - padX * 2f), scala.math.max(0f, maxHeight - padY * 2f))
    Size(m.width + padX * 2f, m.height + padY * 2f)
  }
  override protected def placeContent(ui: Interface): Unit =
    child.place(ui, x + padX, y + padY, scala.math.max(0f, w - padX * 2f), scala.math.max(0f, h - padY * 2f))
  override def draw(ui: Interface, s: Surface): Unit = {
    skin.foreach(_.draw(s, x, y, w, h))
    ui.draw(child, s)
  }
}
object Box {
  def apply(child: Widget, skin: Skin, pad: Float = 12f): Box = new Box(child, pad, pad, Some(skin))
  def pad(child: Widget, horizontal: Float, vertical: Float): Box = new Box(child, horizontal, vertical, None)
}

/** Rows of cells in columns as wide as their widest cell. Columns that grow share what is left. */
final class Grid(columns: Int, cells: Seq[Widget], gapX: Float, gapY: Float, growing: Set[Int]) extends Widget {
  require(columns > 0, s"A grid has columns, not $columns")
  private val rows = (cells.size + columns - 1) / columns
  override def children: Seq[Widget] = cells
  private def sizes(ui: Interface, maxWidth: Float): (Array[Float], Array[Float]) = {
    val widths = new Array[Float](columns)
    val heights = new Array[Float](rows)
    val room = scala.math.max(0f, maxWidth - gapX * (columns - 1))
    def widest(i: Int): Unit = widths(i % columns) = scala.math.max(widths(i % columns), cells(i).measure(ui, room, Interface.Unbounded).width)
    cells.indices.foreach(i => if(!growing(i % columns)) widest(i))
    val left = scala.math.max(0f, room - widths.sum)
    if(growing.nonEmpty && maxWidth < Interface.Unbounded) growing.foreach(c => widths(c) = left / growing.size)
    else cells.indices.foreach(i => if(growing(i % columns)) widest(i))
    cells.indices.foreach { i =>
      heights(i / columns) = scala.math.max(heights(i / columns), cells(i).measure(ui, widths(i % columns), Interface.Unbounded).height)
    }
    (widths, heights)
  }
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = {
    val (widths, heights) = sizes(ui, maxWidth)
    Size(widths.sum + gapX * (columns - 1), heights.sum + gapY * scala.math.max(0, rows - 1))
  }
  override protected def placeContent(ui: Interface): Unit = {
    val (widths, heights) = sizes(ui, w)
    var top = y
    for(r <- 0 until rows) {
      var left = x
      for(c <- 0 until columns) {
        val i = r * columns + c
        if(i < cells.size) {
          val cell = cells(i)
          val m = cell.measure(ui, widths(c), heights(r))
          val width = if(cell.alignment.isEmpty && cell.wishedWidth.isEmpty) widths(c) else m.width
          val height = if(cell.wishedHeight.nonEmpty) m.height else heights(r)
          cell.place(ui, left + (widths(c) - width) * cell.alignment.getOrElse(0f), top + (heights(r) - height) / 2f, width, height)
        }
        left += widths(c) + gapX
      }
      top += heights(r) + gapY
    }
  }
  override def draw(ui: Interface, s: Surface): Unit = cells.foreach(ui.draw(_, s))
}
object Grid {
  def apply(columns: Int, cells: Seq[Widget], gapX: Float = 12f, gapY: Float = 6f, growing: Set[Int] = Set.empty): Grid = new Grid(columns, cells, gapX, gapY, growing)
}

/** Widgets side by side, on as many lines as they need. */
final class Wrap(items: Seq[Widget], gap: Float) extends Widget {
  override def children: Seq[Widget] = items
  private def flow(ui: Interface, maxWidth: Float)(each: (Widget, Float, Float, Size) => Unit): Size = {
    var left = 0f
    var top = 0f
    var line = 0f
    var widest = 0f
    items.foreach { item =>
      val m = item.measure(ui, maxWidth, Interface.Unbounded)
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
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = flow(ui, maxWidth)((_, _, _, _) => ())
  override protected def placeContent(ui: Interface): Unit = {
    val _ = flow(ui, w)((item, left, top, m) => item.place(ui, x + left, y + top, m.width, m.height))
  }
  override def draw(ui: Interface, s: Surface): Unit = items.foreach(ui.draw(_, s))
}
object Wrap {
  def apply(items: Seq[Widget], gap: Float = 6f): Wrap = new Wrap(items, gap)
}

/** Widgets at given places within it, such as the nodes of a graph. It draws
  * nothing of its own: what is behind them, such as the lines between the
  * nodes, is a [[Drawing]] below it in a [[Stack]].
  */
final class Absolute(naturalWidth: Float, naturalHeight: Float, items: Seq[(Float, Float, Widget)]) extends Widget {
  override def children: Seq[Widget] = items.map(_._3)
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(naturalWidth, naturalHeight)
  override protected def placeContent(ui: Interface): Unit = items.foreach { case (left, top, item) =>
    val m = item.measure(ui, naturalWidth - left, naturalHeight - top)
    item.place(ui, x + left, y + top, m.width, m.height)
  }
  override def draw(ui: Interface, s: Surface): Unit = items.foreach(item => ui.draw(item._3, s))
}
object Absolute {
  def apply(width: Float, height: Float, items: Seq[(Float, Float, Widget)]): Absolute = new Absolute(width, height, items)
}

/** A part that the game draws by itself, on the surface, within its bounds. */
final class Drawing(naturalWidth: Float, naturalHeight: Float, paint: (Surface, Bounds) => Unit) extends Widget {
  private var pointer: Option[(Float, Float) => Unit] = None
  /** Has it follow the pointer pressed on it: it is told where the pointer is
    * within it, from its top left, when it goes down and as it moves.
    */
  def onPointer(follow: (Float, Float) => Unit): this.type = { pointer = Some(follow); this }

  override def catches: Boolean = pointer.nonEmpty
  override def followsPointer: Boolean = pointer.nonEmpty
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(naturalWidth, naturalHeight)
  override def draw(ui: Interface, s: Surface): Unit = paint(s, bounds)
  override def pressed(ui: Interface, px: Float, py: Float): Unit = pointer.foreach(_(px - x, py - y))
  override def dragged(ui: Interface, px: Float, py: Float): Unit = pointer.foreach(_(px - x, py - y))
}
object Drawing {
  def apply(width: Float, height: Float)(paint: (Surface, Bounds) => Unit): Drawing = new Drawing(width, height, paint)
}
