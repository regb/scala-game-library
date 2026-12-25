package sgl
package metal

import _root_.sgl.assets.{DrawableAsset, FontAsset}
import _root_.sgl.util.Loader

import scala.util.{Failure, Success}
import scalanative.unsafe._

/** Implements the Canvas API with Metal.
  *
  * As with [[OpenGLCanvasProvider]], shapes are transformed here and batched, to
  * be drawn as triangles in as few calls as possible. The application starts and
  * ends the frames that are drawn to: nothing is drawn outside one.
  */
trait MetalCanvasProvider extends CanvasProvider {
  this: FontProvider with WindowProvider with MetalSystemProvider =>

  object MetalCanvasGraphics extends Graphics {
    final class MetalBitmap private[MetalCanvasProvider] (
        texture: Ptr[Byte],
        override val width: Int,
        override val height: Int
    ) extends AbstractBitmap {
      private var released = false
      private val some = Some(texture)

      private[MetalCanvasProvider] def batched: Option[Ptr[Byte]] = {
        if(released) throw new IllegalStateException("Trying to use a released bitmap")
        some
      }

      override def release(): Unit = if(!released) {
        released = true
        // It may have been drawn in this frame already.
        if(active) flush()
        MetalBridge.sgl_metal_delete_texture(texture)
      }
    }
    override type Bitmap = MetalBitmap

    override def loadImage(asset: DrawableAsset): Loader[Bitmap] = {
      val name = asset.bestVariantForDpi(Window.logicalPpi).resourceName
      loadFile(name).transformWith {
        case Failure(cause) => Loader.failed(cause)
        case Success(file) =>
          val size = stackalloc[CInt](2)
          val texture = if(file.isEmpty) null else MetalBridge.sgl_metal_load_texture(file.at(0), file.length, 0, size)
          if(texture == null) Loader.failed(ResourceFormatUnsupportedException(assetPath(name)))
          else Loader.successful(new MetalBitmap(texture, size(0), size(1)))
      }
    }

    final case class MetalFont(family: String, style: Font.Style, size: Int, loaded: Option[FontFace] = None) extends AbstractFont {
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
    override type Font = MetalFont

    object MetalFontCompanion extends FontCompanion {
      override def create(family: String, style: Style, size: Int): Font = MetalFont(family, style, size)
      override def load(asset: FontAsset): Loader[Font] =
        loadFontFace(asset).map(face => MetalFont("", Normal, Default.size, Some(face)))
      override val Default: Font = MetalFont("Noto Sans", Normal, 14)
      override val DefaultBold: Font = MetalFont("Noto Sans", Bold, 14)
      override val Monospace: Font = MetalFont("Noto Sans", Normal, 14)
      override val SansSerif: Font = MetalFont("Noto Sans", Normal, 14)
      override val Serif: Font = MetalFont("Noto Sans", Normal, 14)
    }
    override val Font: MetalFontCompanion.type = MetalFontCompanion

    final case class MetalColor(red: Int, green: Int, blue: Int, alpha: Int)
    override type Color = MetalColor

    object MetalColorCompanion extends ColorCompanion {
      private def channel(value: Int): Int = {
        require(value >= 0 && value <= 255, "Color channels must be between 0 and 255")
        value
      }
      override def rgb(red: Int, green: Int, blue: Int): Color = rgba(red, green, blue, 255)
      override def rgba(red: Int, green: Int, blue: Int, alpha: Int): Color =
        MetalColor(channel(red), channel(green), channel(blue), channel(alpha))
    }
    override val Color: MetalColorCompanion.type = MetalColorCompanion

    final case class MetalPaint(font: Font, color: Color, alignment: Alignments.Alignment) extends AbstractPaint {
      override def withFont(newFont: Font): Paint = copy(font = newFont)
      override def withColor(newColor: Color): Paint = copy(color = newColor)
      override def withAlignment(newAlignment: Alignments.Alignment): Paint = copy(alignment = newAlignment)
    }
    override type Paint = MetalPaint
    override val defaultPaint: Paint = MetalPaint(Font.Default, Color.Black, Alignments.Left)

    final class MetalTextLayout(
        override val lines: Vector[String],
        override val layoutWidth: Int,
        val paint: Paint,
        override val overflowed: Boolean
    ) extends AbstractTextLayout {
      private val face = paint.font.face
      private val fontSize = paint.font.size.toFloat
      private[MetalCanvasProvider] val lineWidths: Vector[Float] = lines.map(measure(_, paint.font))
      override val lineCount: Int = lines.length
      override val lineHeight: Int = scala.math.ceil(face.lineHeight(fontSize)).toInt
      override val ascent: Int = scala.math.ceil(face.ascent(fontSize)).toInt
      override val descent: Int = scala.math.ceil(face.descent(fontSize)).toInt
      override val width: Int = scala.math.ceil(lineWidths.foldLeft(0f)(scala.math.max(_, _))).toInt
      override val height: Int = if(lineCount == 0) 0 else ascent + descent + (lineCount - 1) * lineHeight
    }
    override type TextLayout = MetalTextLayout

    final class MetalCanvas private[MetalCanvasProvider] extends AbstractCanvas {
      private var transform = Transform.Identity
      private var clip: Option[ClipRect] = None

      private[MetalCanvasProvider] def reset(): Unit = {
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
            flush()
            clip = savedClip
            applyClip(savedClip)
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
        flush()
        clip = Some(clip.fold(requested)(_.intersect(requested)))
        applyClip(clip)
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
        addQuad(
          bitmap.batched,
          destinationX, destinationY, destinationWidth, destinationHeight,
          sourceX.toFloat / bitmap.width,
          sourceY.toFloat / bitmap.height,
          (sourceX + sourceWidth).toFloat / bitmap.width,
          (sourceY + sourceHeight).toFloat / bitmap.height,
          MetalColor(255, 255, 255, scala.math.round(alpha * 255f))
        )
      }

      override def drawRect(x: Float, y: Float, width: Float, height: Float, paint: Paint): Unit =
        addQuad(None, x, y, width, height, 0f, 0f, 0f, 0f, paint.color)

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
        new MetalTextLayout(wrapped.lines, width, paint, wrapped.overflowed)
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
          texture: Option[Ptr[Byte]],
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
    override type Canvas = MetalCanvas
    private[MetalCanvasProvider] val canvas = new MetalCanvas

    private def measure(value: String, font: Font): Float = font.face.width(value, font.size.toFloat)
  }
  override val Graphics: MetalCanvasGraphics.type = MetalCanvasGraphics

  // Position, position in the texture, color and slot, as the shader reads them.
  private val VertexFloats = 9
  private val batch = new VertexBatch[Ptr[Byte]](VertexFloats, VertexBatch.MaxSlots)
  private var frameWidth = 1f
  private var frameHeight = 1f
  private var active = false
  private var glyphPages = false
  // Glyphs are packed into textures as text draws them.
  private lazy val glyphCache = {
    glyphPages = true
    new GlyphCache[Ptr[Byte]](
      size => {
        val page = MetalBridge.sgl_metal_create_texture(size, size, null, 1)
        if(page == null) throw new RuntimeException("Could not make a texture for glyphs: " + MetalText.lastError)
        page
      },
      (page, x, y, width, height, rgba) => MetalBridge.sgl_metal_update_texture(page, x, y, width, height, rgba.at(0)),
      page => MetalBridge.sgl_metal_delete_texture(page),
      MetalBridge.sgl_metal_max_texture_size()
    )
  }

  final override def withFrameCanvas[A](f: Graphics.Canvas => A): A = {
    if(active) throw new IllegalStateException("Canvas frame is already active")
    active = true
    frameWidth = Window.width.toFloat
    frameHeight = Window.height.toFloat
    batch.clear()
    if(glyphPages) glyphCache.releaseClosed()
    Graphics.canvas.reset()

    try f(Graphics.canvas)
    finally {
      try {
        flush()
        applyClip(None)
      } finally active = false
    }
  }

  /** Frees the textures of the glyphs. */
  private[metal] def disposeCanvas(): Unit = if(glyphPages) glyphCache.dispose()

  private def flush(): Unit = if(!batch.isEmpty) {
    MetalBridge.sgl_metal_canvas_vertices(batch.values.at(0), batch.length)
    val _ = batch.foreachRun((unit, texture) => MetalBridge.sgl_metal_canvas_texture(unit + 1, texture))(
      (first, count) => MetalBridge.sgl_metal_canvas_draw(first, count)
    )
    batch.clear()
  }

  private def applyClip(clip: Option[ClipRect]): Unit = {
    val area = clip.getOrElse(ClipRect(0f, 0f, frameWidth, frameHeight))
    MetalBridge.sgl_metal_canvas_clip(
      scala.math.floor(area.left).toInt,
      scala.math.floor(area.top).toInt,
      scala.math.ceil(area.right).toInt,
      scala.math.ceil(area.bottom).toInt
    )
  }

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
}
