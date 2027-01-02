package sgl

import sgl.assets.{DrawableAsset, FontAsset}
import sgl.util.Loader

/** The Canvas API on a GPU, whichever graphics API drives it.
  *
  * Everything is turned into triangles here: shapes, images and text are
  * transformed to top-left pixel coordinates on the CPU, and batched to be drawn
  * in as few calls as possible. A backend only gives what is at the bottom of
  * this file: how to make textures, how to draw a batch, and how to clip it.
  */
private[sgl] trait BatchedCanvasProvider extends CanvasProvider {
  this: FontProvider with WindowProvider with SystemProvider =>

  abstract class BatchedGraphics private[sgl] extends Graphics {
    class CanvasBitmap private[sgl] (image: CanvasImage) extends AbstractBitmap {
      private var released = false
      private val some = Some(image.texture)

      override val width: Int = image.width
      override val height: Int = image.height

      private[BatchedCanvasProvider] def texture: Option[CanvasTexture] = {
        if(released) throw new IllegalStateException("Trying to use a released bitmap")
        some
      }

      override def release(): Unit = if(!released) {
        released = true
        releaseCanvasImage(image)
      }
    }
    override type Bitmap = CanvasBitmap

    override def loadImage(asset: DrawableAsset): Loader[Bitmap] =
      loadCanvasImage(asset).map(new CanvasBitmap(_))

    final case class CanvasFont(family: String, style: Font.Style, size: Int, loaded: Option[FontFace] = None) extends AbstractFont {
      require(size > 0, "Font size must be positive")
      /** What measures and draws it: the font it was loaded from, or the one
        * built into SGL. A loaded font has the one style of its file.
        */
      private[sgl] def face: FontFace = loaded.getOrElse(FontFace.default(isBold))
      override def withSize(newSize: Int): Font = copy(size = newSize)
      override def withStyle(newStyle: Font.Style): Font = copy(style = newStyle)
      override def isBold: Boolean = style == Font.Bold || style == Font.BoldItalic
      override def isItalic: Boolean = style == Font.Italic || style == Font.BoldItalic
    }
    override type Font = CanvasFont

    object CanvasFontCompanion extends FontCompanion {
      override def create(family: String, style: Style, size: Int): Font = CanvasFont(family, style, size)
      override def load(asset: FontAsset): Loader[Font] =
        loadFontFace(asset).map(face => CanvasFont("", Normal, Default.size, Some(face)))
      override val Default: Font = CanvasFont("Noto Sans", Normal, 14)
      override val DefaultBold: Font = CanvasFont("Noto Sans", Bold, 14)
      override val Monospace: Font = CanvasFont("Noto Sans", Normal, 14)
      override val SansSerif: Font = CanvasFont("Noto Sans", Normal, 14)
      override val Serif: Font = CanvasFont("Noto Sans", Normal, 14)
    }
    override val Font: CanvasFontCompanion.type = CanvasFontCompanion

    final case class CanvasColor(red: Int, green: Int, blue: Int, alpha: Int)
    override type Color = CanvasColor

    object CanvasColorCompanion extends ColorCompanion {
      private def channel(value: Int): Int = {
        require(value >= 0 && value <= 255, "Color channels must be between 0 and 255")
        value
      }
      override def rgb(red: Int, green: Int, blue: Int): Color =
        CanvasColor(channel(red), channel(green), channel(blue), 255)
      override def rgba(red: Int, green: Int, blue: Int, alpha: Int): Color =
        CanvasColor(channel(red), channel(green), channel(blue), channel(alpha))
    }
    override val Color: CanvasColorCompanion.type = CanvasColorCompanion

    final case class CanvasPaint(font: Font, color: Color, alignment: Alignments.Alignment) extends AbstractPaint {
      override def withFont(newFont: Font): Paint = copy(font = newFont)
      override def withColor(newColor: Color): Paint = copy(color = newColor)
      override def withAlignment(newAlignment: Alignments.Alignment): Paint = copy(alignment = newAlignment)
    }
    override type Paint = CanvasPaint
    override val defaultPaint: Paint = CanvasPaint(Font.Default, Color.Black, Alignments.Left)

    final class CanvasTextLayout(
        override val lines: Vector[String],
        override val layoutWidth: Int,
        val paint: Paint,
        override val overflowed: Boolean
    ) extends AbstractTextLayout {
      private val face = paint.font.face
      private val fontSize = paint.font.size.toFloat
      private[BatchedCanvasProvider] val lineWidths: Vector[Float] = lines.map(measure(_, paint.font))
      override val lineCount: Int = lines.length
      override val lineHeight: Int = scala.math.ceil(face.lineHeight(fontSize)).toInt
      override val ascent: Int = scala.math.ceil(face.ascent(fontSize)).toInt
      override val descent: Int = scala.math.ceil(face.descent(fontSize)).toInt
      override val width: Int = scala.math.ceil(lineWidths.foldLeft(0f)(scala.math.max(_, _))).toInt
      override val height: Int = if(lineCount == 0) 0 else ascent + descent + (lineCount - 1) * lineHeight
    }
    override type TextLayout = CanvasTextLayout

    final class BatchedCanvas private[BatchedCanvasProvider] extends AbstractCanvas {
      private var transform = Transform.Identity
      private var clip: Option[ClipRect] = None

      private[BatchedCanvasProvider] def reset(): Unit = {
        transform = Transform.Identity
        clip = None
      }

      override def withSave[A](body: => A): A = {
        val savedTransform = transform
        val savedClip = clip
        try body
        finally {
          transform = savedTransform
          if(clip != savedClip) {
            // What was drawn so far was drawn in the other clip.
            flushCanvas()
            clip = savedClip
            setCanvasClip(savedClip)
          }
        }
      }

      override def translate(x: Float, y: Float): Unit = transform = transform.translate(x, y)
      override def rotate(theta: Float): Unit = transform = transform.rotate(theta)
      override def scale(x: Float, y: Float): Unit = transform = transform.scale(x, y)

      override def clipRect(x: Float, y: Float, width: Float, height: Float): Unit = {
        val xs = Array(transform.x(x, y), transform.x(x + width, y), transform.x(x + width, y + height), transform.x(x, y + height))
        val ys = Array(transform.y(x, y), transform.y(x + width, y), transform.y(x + width, y + height), transform.y(x, y + height))
        val requested = ClipRect(xs.min, ys.min, xs.max, ys.max)
        flushCanvas()
        clip = Some(clip.fold(requested)(_.intersect(requested)))
        setCanvasClip(clip)
      }

      override def drawBitmap(
          bitmap: Bitmap,
          destinationX: Float,
          destinationY: Float,
          destinationWidth: Float,
          destinationHeight: Float,
          sourceX: Int,
          sourceY: Int,
          sourceWidth: Int,
          sourceHeight: Int,
          alpha: Float
      ): Unit = {
        require(alpha >= 0f && alpha <= 1f, "Bitmap alpha must be between 0 and 1")
        require(sourceWidth >= 0 && sourceHeight >= 0, "Bitmap source dimensions must not be negative")
        val u0 = sourceX.toFloat / bitmap.width
        val v0 = sourceY.toFloat / bitmap.height
        val u1 = (sourceX + sourceWidth).toFloat / bitmap.width
        val v1 = (sourceY + sourceHeight).toFloat / bitmap.height
        addQuad(bitmap.texture, destinationX, destinationY, destinationWidth, destinationHeight, u0, v0, u1, v1,
          CanvasColor(255, 255, 255, scala.math.round(alpha * 255f)))
      }

      override def drawRect(x: Float, y: Float, width: Float, height: Float, paint: Paint): Unit = {
        addQuad(None, x, y, width, height, 0f, 0f, 0f, 0f, paint.color)
      }

      override def drawOval(x: Float, y: Float, width: Float, height: Float, paint: Paint): Unit = {
        val segments = 40
        var segment = 0
        while(segment < segments) {
          val angle0 = segment.toDouble * scala.math.Pi * 2.0 / segments
          val angle1 = (segment + 1).toDouble * scala.math.Pi * 2.0 / segments
          addTriangle(
            x, y,
            x + scala.math.cos(angle0).toFloat * width / 2f, y + scala.math.sin(angle0).toFloat * height / 2f,
            x + scala.math.cos(angle1).toFloat * width / 2f, y + scala.math.sin(angle1).toFloat * height / 2f,
            paint.color
          )
          segment += 1
        }
      }

      override def drawLine(x1: Float, y1: Float, x2: Float, y2: Float, paint: Paint): Unit = {
        val dx = x2 - x1
        val dy = y2 - y1
        val length = scala.math.sqrt(dx * dx + dy * dy).toFloat
        if(length > 0f) {
          val nx = -dy / length * 0.5f
          val ny = dx / length * 0.5f
          addTriangle(x1 + nx, y1 + ny, x1 - nx, y1 - ny, x2 - nx, y2 - ny, paint.color)
          addTriangle(x1 + nx, y1 + ny, x2 - nx, y2 - ny, x2 + nx, y2 + ny, paint.color)
        }
      }

      override def drawString(value: String, x: Float, baselineY: Float, paint: Paint): Unit = {
        val startX = paint.alignment match {
          case Alignments.Left => x
          case Alignments.Center => x - measure(value, paint.font) / 2f
          case Alignments.Right => x - measure(value, paint.font)
        }
        drawGlyphs(value, startX, baselineY, paint)
      }

      override def drawText(text: TextLayout, x: Float, y: Float): Unit = {
        var line = 0
        while(line < text.lineCount) {
          val lineX = text.paint.alignment match {
            case Alignments.Left => x
            case Alignments.Center => x + (text.layoutWidth - text.lineWidths(line)) / 2f
            case Alignments.Right => x + text.layoutWidth - text.lineWidths(line)
          }
          drawGlyphs(text.lines(line), lineX, y + text.ascent + line * text.lineHeight, text.paint)
          line += 1
        }
      }

      override def renderText(text: String, width: Int, paint: Paint): TextLayout = {
        require(width > 0, "Text layout width must be positive")
        val wrapped = TextWrapping.wrap(text, width.toFloat, value => measure(value, paint.font))
        new CanvasTextLayout(wrapped.lines, width, paint, wrapped.overflowed)
      }

      private def drawGlyphs(value: String, x: Float, baselineY: Float, paint: Paint): Unit = {
        val font = paint.font.face
        val size = paint.font.size.toFloat
        val glyphs = glyphCache.face(font)
        // Glyphs are made for the pixels they cover, which the transform decides.
        val pixelSize = size * transform.scaleFactor
        var advanced = 0f
        var index = 0
        while(index < value.length) {
          val codePoint = FontFace.codePointAt(value, index)
          val glyph = glyphs.glyph(codePoint, pixelSize)
          if(glyph.width > 0) {
            val scale = size / glyph.size
            addQuad(
              glyph.texture,
              x + advanced * size + glyph.left * scale,
              baselineY + glyph.top * scale,
              glyph.width * scale,
              glyph.height * scale,
              glyph.u0, glyph.v0, glyph.u1, glyph.v1,
              paint.color
            )
          }
          advanced += font.unitAdvance(codePoint)
          index += FontFace.codePointLength(codePoint)
        }
      }

      private def addQuad(
          texture: Option[CanvasTexture],
          x: Float,
          y: Float,
          width: Float,
          height: Float,
          u0: Float,
          v0: Float,
          u1: Float,
          v1: Float,
          color: Color
      ): Unit = {
        batch.begin(texture, 6)
        addVertex(x, y, u0, v0, color)
        addVertex(x, y + height, u0, v1, color)
        addVertex(x + width, y + height, u1, v1, color)
        addVertex(x, y, u0, v0, color)
        addVertex(x + width, y + height, u1, v1, color)
        addVertex(x + width, y, u1, v0, color)
      }

      private def addTriangle(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float, color: Color): Unit = {
        batch.begin(None, 3)
        addVertex(x0, y0, 0f, 0f, color)
        addVertex(x1, y1, 0f, 0f, color)
        addVertex(x2, y2, 0f, 0f, color)
      }

      private def addVertex(x: Float, y: Float, u: Float, v: Float, color: Color): Unit = {
        val out = batch.values
        val offset = batch.next()
        out(offset) = transform.x(x, y) / frameWidth * 2f - 1f
        out(offset + 1) = 1f - transform.y(x, y) / frameHeight * 2f
        out(offset + 2) = u
        out(offset + 3) = v
        out(offset + 4) = color.red / 255f
        out(offset + 5) = color.green / 255f
        out(offset + 6) = color.blue / 255f
        out(offset + 7) = color.alpha / 255f
        out(offset + 8) = batch.slot
      }
    }
    override type Canvas = BatchedCanvas
    private[BatchedCanvasProvider] val canvas = new BatchedCanvas

    private def measure(value: String, font: Font): Float = font.face.width(value, font.size.toFloat)
  }
  override val Graphics: BatchedGraphics

  // Made in the first frame, as a graphics API may have nothing to say before.
  private var batch: VertexBatch[CanvasTexture] = null
  // Glyphs are packed into textures as text draws them.
  private var glyphPages: Option[GlyphCache[CanvasTexture]] = None
  private def glyphCache: GlyphCache[CanvasTexture] = glyphPages.getOrElse {
    val made = newCanvasGlyphs()
    glyphPages = Some(made)
    made
  }
  private var frameWidth = 1f
  private var frameHeight = 1f
  private var active = false

  final override def withFrameCanvas[A](f: Graphics.Canvas => A): A = {
    if(active) throw new IllegalStateException("Canvas frame is already active")
    beginCanvas()
    active = true
    frameWidth = Window.width.toFloat
    frameHeight = Window.height.toFloat
    if(batch == null) batch = new VertexBatch[CanvasTexture](BatchedCanvasProvider.VertexFloats, canvasTextureSlots)
    batch.clear()
    glyphPages.foreach(_.releaseClosed())
    Graphics.canvas.reset()

    try f(Graphics.canvas)
    finally {
      try flushCanvas()
      finally {
        try endCanvas()
        finally active = false
      }
    }
  }

  /** Draws what is batched, if a frame is being drawn. Has to be done before
    * something it uses changes.
    */
  private[sgl] final def flushCanvas(): Unit = if(active && !batch.isEmpty) {
    drawCanvasBatch(batch)
    batch.clear()
  }

  /** Frees the textures of the glyphs. */
  private[sgl] final def disposeCanvasGlyphs(): Unit = glyphPages.foreach(_.dispose())

  private final case class Transform(a: Float, b: Float, c: Float, d: Float, tx: Float, ty: Float) {
    def x(px: Float, py: Float): Float = a * px + c * py + tx
    def y(px: Float, py: Float): Float = b * px + d * py + ty
    def translate(dx: Float, dy: Float): Transform = copy(tx = x(dx, dy), ty = y(dx, dy))
    def scale(sx: Float, sy: Float): Transform = Transform(a * sx, b * sx, c * sy, d * sy, tx, ty)
    /** By how much lengths grow, whatever the rotation. */
    def scaleFactor: Float = scala.math.sqrt(scala.math.abs(a * d - b * c).toDouble).toFloat
    def rotate(theta: Float): Transform = {
      val cosine = scala.math.cos(theta).toFloat
      val sine = scala.math.sin(theta).toFloat
      Transform(a * cosine + c * sine, b * cosine + d * sine, c * cosine - a * sine, d * cosine - b * sine, tx, ty)
    }
  }
  private object Transform {
    val Identity: Transform = Transform(1f, 0f, 0f, 1f, 0f, 0f)
  }

  // What a backend gives.

  /** A texture of the graphics API. */
  private[sgl] type CanvasTexture

  /** The texture of an image, and its size in pixels. */
  private[sgl] final class CanvasImage(val texture: CanvasTexture, val width: Int, val height: Int)

  private[sgl] def loadCanvasImage(asset: DrawableAsset): Loader[CanvasImage]

  /** Frees the texture of an image, after `flushCanvas`: it may have been drawn in
    * this frame already.
    */
  private[sgl] def releaseCanvasImage(image: CanvasImage): Unit

  /** Called once, when text is first drawn. */
  private[sgl] def newCanvasGlyphs(): GlyphCache[CanvasTexture]

  /** How many textures a draw call can use. Asked once a frame has begun. */
  private[sgl] def canvasTextureSlots: Int

  /** Gets ready to draw a frame, which is not clipped. */
  private[sgl] def beginCanvas(): Unit

  /** Leaves things as they were before the frame, whatever the clip is. */
  private[sgl] def endCanvas(): Unit

  /** Uploads the vertices, laid out as `BatchedCanvasProvider` says, and draws them. */
  private[sgl] def drawCanvasBatch(batch: VertexBatch[CanvasTexture]): Unit

  /** Limits what is drawn from now on, or nothing with `None`. */
  private[sgl] def setCanvasClip(clip: Option[ClipRect]): Unit
}

private[sgl] object BatchedCanvasProvider {
  /** Each vertex has its position from -1 to 1 with y up, its position in the
    * texture, its color, and its slot in the batch.
    */
  val VertexFloats: Int = 9
}
