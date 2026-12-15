package sgl.editor.gui

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.{Color, Painter2D, Text2D, Texture2D}

/** Drawings recorded during a frame, painted later with a [[Painter2D]].
  *
  * Widgets record their drawings as they are called, and each layer of the
  * interface (the base, every popup, the tooltip) has its own list. Painting
  * them in the order of the layers is what puts a popup over the panels
  * declared after it. It also lets a host compute its interface before it
  * opens the frame that paints it, after drawing a game into a texture that
  * the interface shows.
  *
  * The list is flat arrays reused from frame to frame: recording allocates
  * nothing once they are large enough. Colors and strings are kept by
  * reference.
  */
final class DrawList {
  import DrawList._

  private var ops = new Array[Int](256)
  private var opCount = 0
  private var floats = new Array[Float](2048)
  private var floatCount = 0
  private var objects = new Array[AnyRef](512)
  private var objectCount = 0

  // Where replay is, in each array.
  private var opAt = 0
  private var floatAt = 0
  private var objectAt = 0

  def clear(): Unit = {
    opCount = 0
    floatCount = 0
    java.util.Arrays.fill(objects.asInstanceOf[Array[Object]], 0, objectCount, null)
    objectCount = 0
  }

  def isEmpty: Boolean = opCount == 0

  /** The number of drawings recorded, clips included. */
  def size: Int = opCount

  private[gui] def floatMark: Int = floatCount
  private[gui] def objectMark: Int = objectCount

  /** Drops what was recorded after the marks, for what is drawn again. */
  private[gui] def truncate(ops: Int, floatsAt: Int, objectsAt: Int): Unit = {
    java.util.Arrays.fill(objects.asInstanceOf[Array[Object]], objectsAt, objectCount, null)
    opCount = ops
    floatCount = floatsAt
    objectCount = objectsAt
  }

  private def op(code: Int): Unit = {
    if(opCount == ops.length) ops = java.util.Arrays.copyOf(ops, ops.length * 2)
    ops(opCount) = code
    opCount += 1
  }

  private def f(v: Float): Unit = {
    if(floatCount == floats.length) floats = java.util.Arrays.copyOf(floats, floats.length * 2)
    floats(floatCount) = v
    floatCount += 1
  }

  private def o(v: AnyRef): Unit = {
    if(objectCount == objects.length) objects = java.util.Arrays.copyOf(objects, objects.length * 2)
    objects(objectCount) = v
    objectCount += 1
  }

  /** A filled rectangle. Returns a mark for [[resizeRect]]. */
  def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Int = {
    op(OpRect)
    val at = floatCount
    f(x); f(y); f(width); f(height)
    o(color)
    at
  }

  /** Changes the size of a rectangle recorded earlier, for a background drawn
    * before what it is behind was measured.
    */
  def resizeRect(mark: Int, width: Float, height: Float): Unit = {
    floats(mark + 2) = width
    floats(mark + 3) = height
  }

  def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit = {
    op(OpLine)
    f(x0); f(y0); f(x1); f(y1); f(thickness)
    o(color)
  }

  def triangle(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float, color: Color): Unit = {
    op(OpTriangle)
    f(ax); f(ay); f(bx); f(by); f(cx); f(cy)
    o(color)
  }

  /** A line of text, (`x`, `y`) the top left of its line box. */
  def text(value: String, x: Float, y: Float, size: Float, color: Color, bold: Boolean): Unit = {
    op(OpText)
    f(x); f(y); f(size); f(if(bold) 1f else 0f)
    o(value); o(color)
  }

  /** A texture in a rectangle given by its top left corner. */
  def image(texture: Texture2D, x: Float, y: Float, width: Float, height: Float, color: Color,
      u0: Float, v0: Float, u1: Float, v1: Float): Unit = {
    op(OpImage)
    f(x); f(y); f(width); f(height); f(u0); f(v0); f(u1); f(v1)
    o(texture); o(color)
  }

  /** A rectangle with a color at each corner, blended between them. */
  def gradient(x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color): Unit = {
    op(OpGradient)
    f(x); f(y); f(width); f(height)
    o(topLeft); o(topRight); o(bottomRight); o(bottomLeft)
  }

  /** What is recorded until the matching [[popClip]] shows only inside. */
  def pushClip(x: Float, y: Float, width: Float, height: Float): Unit = {
    op(OpPushClip)
    f(x); f(y); f(width); f(height)
  }

  def popClip(): Unit = op(OpPopClip)

  /** Paints everything recorded, in order. */
  def paint(painter: Painter2D): Unit = {
    opAt = 0
    floatAt = 0
    objectAt = 0
    replay(painter, inClip = false)
  }

  private def nf(): Float = { val v = floats(floatAt); floatAt += 1; v }
  private def no(): AnyRef = { val v = objects(objectAt); objectAt += 1; v }

  private def replay(painter: Painter2D, inClip: Boolean): Unit = {
    var done = false
    while(!done && opAt < opCount) {
      val code = ops(opAt)
      opAt += 1
      code match {
        case OpRect =>
          val x = nf(); val y = nf(); val w = nf(); val h = nf()
          painter.rect(x, y, w, h, no().asInstanceOf[Color])
        case OpLine =>
          val x0 = nf(); val y0 = nf(); val x1 = nf(); val y1 = nf(); val t = nf()
          painter.line(x0, y0, x1, y1, t, no().asInstanceOf[Color])
        case OpTriangle =>
          val a = Vec2(nf(), nf()); val b = Vec2(nf(), nf()); val c = Vec2(nf(), nf())
          painter.triangle(a, b, c, no().asInstanceOf[Color])
        case OpText =>
          val x = nf(); val y = nf(); val size = nf(); val bold = nf() != 0f
          val value = no().asInstanceOf[String]
          painter.text(value, Vec2(x, y), size, no().asInstanceOf[Color], bold)
        case OpImage =>
          val x = nf(); val y = nf(); val w = nf(); val h = nf()
          val u0 = nf(); val v0 = nf(); val u1 = nf(); val v1 = nf()
          val texture = no().asInstanceOf[Texture2D]
          painter.sprite(texture, x + w / 2f, y + h / 2f, w, h, 0f, no().asInstanceOf[Color], u0, v0, u1, v1)
        case OpGradient =>
          val x = nf(); val y = nf(); val w = nf(); val h = nf()
          val tl = no().asInstanceOf[Color]; val tr = no().asInstanceOf[Color]
          val br = no().asInstanceOf[Color]; val bl = no().asInstanceOf[Color]
          painter.shaded(Untextured, x, y, w, h, tl, tr, br, bl)
        case OpPushClip =>
          val x = nf(); val y = nf(); val w = nf(); val h = nf()
          painter.clip(Vec2(x, y), Vec2(w, h))(replay(painter, inClip = true))
        case OpPopClip =>
          if(inClip) done = true
        case _ =>
          throw new IllegalStateException(s"Unknown drawing $code")
      }
    }
  }
}

object DrawList {
  private final val OpRect = 1
  private final val OpLine = 2
  private final val OpTriangle = 3
  private final val OpText = 4
  private final val OpImage = 5
  private final val OpGradient = 6
  private final val OpPushClip = 7
  private final val OpPopClip = 8

  /** A texture that is never loaded. Painters fill what shows it with the
    * colors of its corners alone, which is how gradients are drawn: the
    * painter has no untextured shaded rectangle.
    */
  val Untextured: Texture2D = new Texture2D(-1)
}

/** Widths of text in the built-in font, cached: widgets measure the same
  * labels every frame. The font has no kerning, so the width of a text is the
  * sum of those of its characters, and is proportional to the size.
  */
object TextMetrics {
  private val unitWidths = Array(mutable.HashMap.empty[String, Float], mutable.HashMap.empty[String, Float])
  private val unitAdvances = Array(new Array[Float](0x3000), new Array[Float](0x3000))
  private val otherAdvances = Array(mutable.HashMap.empty[Char, Float], mutable.HashMap.empty[Char, Float])
  private final val MaxCached = 8192

  def width(text: String, size: Float, bold: Boolean = false): Float = {
    if(text.isEmpty) 0f
    else {
      val cache = unitWidths(if(bold) 1 else 0)
      // Without an Option, which a lookup a frame would allocate.
      val known = cache.getOrElse(text, Float.NaN)
      val unit = known match {
        case w if !w.isNaN => w
        case _ =>
          if(cache.size >= MaxCached) cache.clear()
          val w = Text2D.width(text, 1f, bold)
          cache(text) = w
          w
      }
      unit * size
    }
  }

  /** The advance of one character. */
  def advance(c: Char, size: Float, bold: Boolean = false): Float = {
    val face = if(bold) 1 else 0
    val unit =
      if(c < 0x3000) {
        val table = unitAdvances(face)
        var w = table(c.toInt)
        if(w == 0f) {
          w = Text2D.width(String.valueOf(c), 1f, bold)
          // Characters without width are measured again; they are rare.
          table(c.toInt) = w
        }
        w
      } else otherAdvances(face).getOrElseUpdate(c, Text2D.width(String.valueOf(c), 1f, bold))
    unit * size
  }

  def lineHeight(size: Float, bold: Boolean = false): Float = Text2D.lineHeight(size, bold)

  private val pairAdvances = Array(mutable.HashMap.empty[Int, Float], mutable.HashMap.empty[Int, Float])

  /** The advance of the character at `i` of a text: a pair of surrogates is
    * one character, measured on its first half; its second half has none.
    */
  def advanceAt(text: CharSequence, i: Int, size: Float, bold: Boolean = false): Float = {
    val c = text.charAt(i)
    if(Character.isHighSurrogate(c) && i + 1 < text.length && Character.isLowSurrogate(text.charAt(i + 1))) {
      val face = if(bold) 1 else 0
      val code = Character.toCodePoint(c, text.charAt(i + 1))
      pairAdvances(face).getOrElseUpdate(code, Text2D.width(new String(Character.toChars(code)), 1f, bold)) * size
    } else if(Character.isLowSurrogate(c) && i > 0 && Character.isHighSurrogate(text.charAt(i - 1))) 0f
    else advance(c, size, bold)
  }

  /** The width of the first `count` characters of a text. */
  def prefixWidth(text: CharSequence, count: Int, size: Float, bold: Boolean = false): Float = {
    var w = 0f
    var i = 0
    val n = count.min(text.length)
    while(i < n) {
      w += advanceAt(text, i, size, bold)
      i += 1
    }
    w
  }

  /** The index in a text closest to `x` pixels from its start, never between
    * the halves of a pair of surrogates.
    */
  def indexAt(text: CharSequence, x: Float, size: Float, bold: Boolean = false): Int = {
    var w = 0f
    var i = 0
    var found = -1
    while(found < 0 && i < text.length) {
      val a = advanceAt(text, i, size, bold)
      if(a > 0f && x < w + a / 2f) found = i
      w += a
      i += 1
    }
    if(found < 0) text.length else found
  }

  /** The index of the first character that ends after `x` pixels from the
    * start of a text, or its length.
    */
  def indexAfter(text: CharSequence, x: Float, from: Int, size: Float, bold: Boolean = false): Int = {
    var w = 0f
    var i = from
    while(i < text.length && w <= x) {
      w += advanceAt(text, i, size, bold)
      i += 1
    }
    i
  }

  // The last texts cut, by their text and width: the same labels are cut in
  // every frame, so this allocates only when one changes.
  private final val EllipsisSlots = 1024
  private val ellipsisTexts = new Array[String](EllipsisSlots)
  private val ellipsisWidths = new Array[Float](EllipsisSlots)
  private val ellipsisSizes = new Array[Float](EllipsisSlots)
  private val ellipsisBold = new Array[Boolean](EllipsisSlots)
  private val ellipsisResults = new Array[String](EllipsisSlots)

  /** The longest start of a text that fits in `maxWidth`, with "…" when cut. */
  def ellipsize(text: String, maxWidth: Float, size: Float, bold: Boolean = false): String =
    if(text.isEmpty) text
    else {
      val slot = ((text.hashCode * 31 + java.lang.Float.floatToIntBits(maxWidth)) * 31 +
        java.lang.Float.floatToIntBits(size) + (if(bold) 7 else 0)) & (EllipsisSlots - 1)
      val known = ellipsisTexts(slot)
      if(known != null && ellipsisWidths(slot) == maxWidth && ellipsisSizes(slot) == size && ellipsisBold(slot) == bold &&
          ((known eq text) || known == text)) ellipsisResults(slot)
      else {
        val result = cut(text, maxWidth, size, bold)
        ellipsisTexts(slot) = text
        ellipsisWidths(slot) = maxWidth
        ellipsisSizes(slot) = size
        ellipsisBold(slot) = bold
        ellipsisResults(slot) = result
        result
      }
    }

  private def cut(text: String, maxWidth: Float, size: Float, bold: Boolean): String = {
    // A long text is measured only as far as it fits; a short one as a whole,
    // as it is measured to be laid out, so what was given room fits.
    val fits =
      if(text.length <= 256) width(text, size, bold) <= maxWidth + 0.01f
      else indexAfter(text, maxWidth, 0, size, bold) >= text.length && prefixWidth(text, text.length, size, bold) <= maxWidth
    if(fits) text
    else {
      val dots = advance(Ellipsis, size, bold)
      var w = 0f
      var i = 0
      while(i < text.length && w + advanceAt(text, i, size, bold) + dots <= maxWidth) {
        w += advanceAt(text, i, size, bold)
        i += 1
      }
      // Not between the halves of a pair.
      if(i > 0 && i < text.length && Character.isLowSurrogate(text.charAt(i))) i -= 1
      if(i == 0) String.valueOf(Ellipsis) else text.substring(0, i) + Ellipsis
    }
  }

  final val Ellipsis = '…'
}
