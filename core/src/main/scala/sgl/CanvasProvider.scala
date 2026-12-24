package sgl

import stainless.annotation._
import stainless.annotation.contracts.immediate
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._
import sgl.assets.{DrawableAsset, FontAsset}
import util.Loader

trait CanvasProvider extends GraphicsHelpersComponent {
  this: SystemProvider =>

  trait Graphics extends GraphicsExtension {

    /** Load a bitmap identified by a resource path.
      *
      * Note that this automatically adapts the bitmap to the screen density.
      * You can provide several version of the same resources, for targeting
      * multiple screen densities (mdpi, hdpi, xhdpi, etc, following Android conventions).
      * This function will automatically choose the most appropriate resource and load it.
      *
      * In addition, it will then scale the bitmap to be the expected size given the provided
      * density and the actual density. So, for example, if you provide the asset only
      * in `drawable-mdpi`, and the platform where you are running has a `xhdpi` density,
      * then the bitmap returned will be loaded from the `mdpi` resource and then scaled 2x
      * (mdpi is 160ppi, xhdpi is 320ppi, so 320/160 = 2). The returned Bitmap will be
      * bigger than the asset provided on disk.
      *
      * There's no guarantee that the screen density (Window.logicalPpi) will be exactly
      * one of the buckets (mdpi, hdpi, etc), instead it could land in between two buckets
      * (value could be 420, while xhdpi is 320 and xxhdpi is 480). However, it is guaranteed
      * that the bitmap will have a scale that is consistent with the existing resource at
      * the specified density, mapped into the actual screen density as returned by
      * Window.logicalPpi. It's important that if you provide multiple resolutions for one image,
      * you respect the relative sizes between each bucket (these are the Android official specs,
      * from ldpi -> xxxhdpi).
      *
      * A game cannot assume the loaded bitmap will have a specific width and height, because
      * there's no way to know what is the screen density. However, the bitmap will be in a
      * consistent size, which will depend on its expected size in mdpi divided by the logicalPpi.
      */
    def loadImage(asset: DrawableAsset): Loader[Bitmap]
    // We fundamentally need to abstract this multi-dpi interface, because it then enables
    // optimization on various platforms (at least Android is taking advantage of it today).
    // When a game runs in a low density screen, you do not need the higher density assets, and
    // you can thus ship a smaller game to the user.
    // It seems like in a lot of game engine, there is a single type of texture and it gets
    // loaded exactly as it is in memory (and then all the scaling happens during rendering).
    // This is a bit easier to use, but this means that if you want to provide higher resolution
    // assets, you need to add some logic on top. Additionally, if your logic is fully dynamic,
    // there's no way to do a build-time optimization of the assets and automatically build
    // games with different resolutions (which is what Android does so that App bundles
    // are able to ship games with different assets resolutions to different devices).
    //
    // As we want to preserve Android behavior, we need to auto-scale the bitmap, and potentially
    // introduce artifacts or lose details. This is because that's the behavior of Android, it
    // will find the closest asset and then scale it into the right density bucket.
    // In particular, this means we can't assume the loaded bitmap will have the same size
    // as it had on disk. This can be a problem for external tools that rely on the
    // image data (for example, tiled, will use original pixels for various things, so these
    // would need to be translated).
    //
    // There's also optimization that can be done when drawing bitmaps close to their actual
    // native resolution. If instead of projecting the game directly into the screen, by just
    // using a full-screen mapping, we instead draw all the assets at their natural resolution
    // (except some background), we can get higher quality by avoiding any scaling artifacts.
    // This might be more tricky to program, because the usual game engine approach to this is
    // to define a camera and map everything into that camera, which might in the end require
    // a 1.07 scaling factor for each bitmap, which could introduce small artifacts. If instead
    // we keep all these to their native size (as loaded) and draw them without scaling, we avoid
    // some artifacts. This requires to have more dynamic logic on where to render elements.
    // Using the multiple dpi buckets we can roughly get assets on a size that will make sense
    // for the given screen, and we can take advantage of this directly.
    //
    // TODO: Android can disable the autoscaling, so we could have a mode where there's no auto-scaling
    // but the engine still load the most appropriate image.


    abstract class AbstractBitmap {

      /** The width in pixel of the bitmap, in memory.
        *
        * Note that this is not necessary the width of the
        * resource on file, it is scaled automatically by SGL
        * depending on the screen density (see Window.LogicalPpi).
        *
        * Typically you will provide several resolutions for the same
        * game assets, one per screen density (in the `drawable-?dpi` folders),
        * and the system will load the most appropriate one. In addition the
        * system could scale up or down whatever it has loaded, to adapt it
        * to the actual screen dpi (mdpi -> 160, hdpi -> 240, xhdpi -> 320, etc).
        *
        * In general, if you want consistent look across platforms, you probably
        * don't want to rely on the width of the bitmap but instead use a world
        * coordinates system and draw the bitmap into that system.
        */
      @pure
      def width: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)

      /** The height in pixel of the bitmap, in memory.
        *
        * Same notes as for width.
        */
      @pure
      def height: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)

      /** Release the bitmap resources.
        *
        * Once you no longer need the bitmap, you should explicitly
        * release it. This will free up resources that you might need
        * later. In some platforms, the garbage collector might
        * take care of freeing up the resources, so it might not be
        * strictly necessary. But you have no guarantee about that and
        * generally this will be more efficient and quick in releasing
        * the resources. You should also try to invalidate any reference
        * to the bitmap in conjunction to calling this.
        *
        * Even when the platform takes care of releasing by doing garbage
        * collection, it's safe to call. It's unsafe to use the bitmaps
        * after calling release().
        */
      def release(): Unit
      // One idea, based on above comment, is that we could have a strict
      // mode on the desktop platform, in which we would detect the use of
      // the bitmap following a call to release, and throw an exception.
      // That would be very helpful for development, because there's a
      // risk that the call to release does nothing in one environment and then
      // you access the bitmap and things look like they're working, but when
      // you go on a different platform it would crash at runtime when you
      // access it, leading to confusion on the source of the problem.
    }
    type Bitmap <: AbstractBitmap

    abstract class AbstractFont {
      /** Return the same font family and style but with a new point size. */
      @pure
      def withSize(size: Int): Font = {
        require(0 < size && size <= 1048576)
        AbstractMethodBody[Font]()
      }.ensuring(res => res.size == size)
      @pure
      def withStyle(style: Font.Style): Font

      /** The point size specified by withSize. */
      @pure
      def size: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 < res && res <= 1048576)

      @pure
      def isBold: Boolean
      @pure
      def isItalic: Boolean
    }
    /** A typeface represents the typeface (font family) and style of a font 
      *
      * It does not contain element such as the font size, which can be set
      * independently from it.
      **/
    type Font <: AbstractFont

    abstract class FontCompanion {
      @pure
      def create(family: String, style: Style, size: Int): Font = {
        require(0 < size && size <= 1048576)
        AbstractMethodBody[Font]()
      }.ensuring(res => res.size == size)

      /** Load a font from a typed font asset.
        *
        * This supports TrueType (.ttf), OpenType (.otf), and web font formats
        * where supported by the backend.
        *
        * The Font has an arbitrary size, so you should use Font.withSize
        * to set the size that you want and not rely to the default which might
        * not be consistent across platforms.
        */
      def load(asset: FontAsset): Loader[Font]

      @pure
      def Default: Font
      @pure
      def DefaultBold: Font
      @pure
      def Monospace: Font
      @pure
      def SansSerif: Font
      @pure
      def Serif: Font

      sealed trait Style
      case object Bold extends Style
      case object BoldItalic extends Style
      case object Italic extends Style
      case object Normal extends Style
    }
    val Font: FontCompanion

    type Color
    abstract class ColorCompanion {

      /** RGB color code, each value from 0 to 255 */
      @pure
      def rgb(r: Int, g: Int, b: Int): Color = {
        require(0 <= r && r <= 255 && 0 <= g && g <= 255 && 0 <= b && b <= 255)
        AbstractMethodBody[Color]()
      }

      /** RGBA color code, each value from 0 to 255
        *
        * Alpha is also in the range 0-255, with 0 being fully
        * transparent, and 255 fully opaque
        */
      @pure
      def rgba(r: Int, g: Int, b: Int, a: Int): Color = {
        require(0 <= r && r <= 255 && 0 <= g && g <= 255 && 0 <= b && b <= 255 && 0 <= a && a <= 255)
        AbstractMethodBody[Color]()
      }

      @pure
      def Black: Color = rgb(0, 0, 0)
      @pure
      def Blue: Color = rgb(0, 0, 255)
      @pure
      def Cyan: Color = rgb(0, 255, 255)
      @pure
      def DarkGray: Color = rgb(68, 68, 68)
      @pure
      def Gray: Color = rgb(136, 136, 136)
      @pure
      def Green: Color = rgb(0, 255, 0)
      @pure
      def LightGray: Color = rgb(204, 204, 204)
      @pure
      def Magenta: Color = rgb(255, 0, 255)
      @pure
      def Red: Color = rgb(255, 0, 0)
      @pure
      def White: Color = rgb(255, 255, 255)
      @pure
      def Yellow: Color = rgb(255, 255, 0)

      @pure
      def Transparent: Color = rgba(0, 0, 0, 0)
    }
    val Color: ColorCompanion


    object Alignments {
      sealed trait Alignment
      case object Center extends Alignment
      case object Left extends Alignment
      case object Right extends Alignment
    }

    trait AbstractPaint {
      @pure
      def font: Font
      @pure
      def withFont(font: Font): Paint = { AbstractMethodBody[Paint]() }.ensuring(res => res.font.size == font.size)

      @pure
      def color: Color
      @pure
      def withColor(color: Color): Paint = { AbstractMethodBody[Paint]() }.ensuring(res => res.font.size == font.size)

      @pure
      def alignment: Alignments.Alignment
      @pure
      def withAlignment(alignment: Alignments.Alignment): Paint = {
        AbstractMethodBody[Paint]()
      }.ensuring(res => res.font.size == font.size)
    }

    type Paint <: AbstractPaint
    @pure
    def defaultPaint: Paint

    /** A reusable, width-constrained block of text.
      *
      * Metrics use positive distances. `width` is the widest rendered line,
      * while `layoutWidth` is the width supplied to [[AbstractCanvas.renderText]].
      * Explicit empty lines are included in `lines` and `lineCount`.
      */
    trait AbstractTextLayout {
      @pure
      def width: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
      @pure
      def layoutWidth: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 < res)
      @pure
      def height: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
      @pure
      def lineCount: Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
      @pure
      def lineHeight: Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
      @pure
      def ascent: Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
      @pure
      def descent: Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
      @pure
      def lines: Seq[String]

      /** True when even a single character could not fit in `layoutWidth`. */
      @pure
      def overflowed: Boolean
    }
    type TextLayout <: AbstractTextLayout

    /** A canvas to draw things on.
      *
      * A canvas is a drawing area that provides drawing primitives. It is
      * a virtual screen to which you can render, but it does not necessarily
      * map to the physical screen. It can be transformed through translation
      * or scaling, which might make drawing more convenient. Eventually it can
      * be rendered on the physical screen.
      *
      * The Canvas is one of the lower-level abstraction and would be backed by
      * either a similar concept on the platform (think Canvas on HTML5) or directly
      * by OpenGL.
      */
    trait AbstractCanvas extends RichCanvas {

      // TODO: Figure out and document what happens if we draw outside the current
      //       visible rectangle (say we draw at (-10,-10). It's clear that it should
      //       be valid as we would see the result from (0,0), but the question is can
      //       we then translate the canvas to (-10, -10) and see the whole picture
      //       or was the part drawn outside the visible area culled and thus nothing would
      //       be seen?

      ///** The width of the drawing area.
      //  *
      //  * This is the available width that one can draw in. It depends on the
      //  * current transformation of the canvas, it could start as the Window.width
      //  * but then through scaling of the canvas it might become smaller/larger.
      //  * Note that when canvas.scale is called, the width is essentially scaled
      //  * inversely because the scaling applies to the drawing and not the Canvas
      //  * itself.
      //  *
      //  * The width remains stable with translations and rotation (a rotation means that
      //  * the canvas is still the same rectangle from the drawing point of view, just
      //  * rendered rotated).
      //  */
      //def width: Float
      ///** The height of the drawing area.
      //  *
      //  * Refer to width doc. Same comments apply here.
      //  */
      //def height: Float
      
      /*
       * The canvas contains a concept of current transformation matrix, and provide
       * methods to modify it. Each draw methods are done in the context of that
       * transformation matrix, which result in translation/rotation/scaling. All 
       * of the transformation methods are relative to
       * the current transformation, so they stack well, and enables to setup a
       * canvas before invoking a render procedure that can then draw without any
       * concern of the current transformation.
       *
       * To cancel a transformation, it's always possible to apply the opposing
       * transformation, however it is often simpler to use the save()/restore()
       * state from the canvas, that lets you manage a stack of transformation.
       *
       * There is also a current clipping area, which is part of that state. Successive
       * clipping always refine the current one, and the only way to cancel a clip is
       * to use the save/restore.
       * TODO: not clear this is the best choice. Seems like being able to arbitrary clip
       *       some area could make sense.
       *
       * TODO: should we only export a withSave { => Unit } method that automatically
       * wraps the body with save()/restore() and never let the user rely on calling
       * save()/restore() on its own. This would force always having a matching restore(),
       * but maybe there are usecases where we need more flexibility?
       */

      /** Execute body on a local canvas.
        *
        * Save the current canvas state (transformation), execute
        * the body, then restore the previous canvas. Any transformations
        * that happen to the canvas inside the body will be dropped.
        *
        * The body will still apply mutations to the same canvas, so any
        * draw calls will be visible.
        */
      @immediate
      def withSave[A](body: => A): A

      /** translate the origin by (x, y).
        *
        * Mutliple translate are additive, meaning that to cancel a translation by (x,y)
        * you must translate by (-x,-y). translate (x,y) does not simply move the origin
        * to (x,y) but adds x and y to the current origin. If origin was (0,0) new origin
        * will indeed be at (x,y)
        */
      def translate(x: Float, y: Float): Unit

      /** rotate the canvas.
        *
        * The angle theta is given in radian. The rotation follows the mathematical conventions,
        * which is to rotate towards the positive axises. In SGL, since origin is top-left
        * and x-axis points to the right and y-axis points to the bottom, a positive value
        * of theta will rotate in clockwise order.
        */
      // TODO: check that all backends respect the right rotation direction.
      def rotate(theta: Float): Unit

      /** Scale the canvas. */
      def scale(sx: Float, sy: Float): Unit

      // one reason to have the clipRect additive, is that this seems to be a feature mostly
      // relevant when recursively setting up sub element in their own local coordinates, and
      // in that case it makes sense anyway to wrap everything in a save/restore cycle
      /** clip rendering area with the rectangle.
        *
        * A call to clip is always additive with previous clips, and part of the current
        * canvas state. Only way to undo a clip is to restore the previous state.
        *
        * The clip also does not impact the canvas dimensions, it's more of a
        * transparent layer that filters out draw calls outside of it.
        */
      def clipRect(x: Float, y: Float, width: Float, height: Float): Unit = {
        require(width >= 0f && height >= 0f)
        AbstractMethodBody[Unit]()
      }

      /*
       * Then the canvas provide standard drawing methods
       *
       * We favor a simple but limited drawing API rather than a generic
       * and complex with arbitrary signature (such as a drawBitmap from Rect to Rect,
       * or with a transformation matrix). The rational is that there are
       * not many use cases where you need that much flexibility, while there are a
       * lot where you need a simple and clear interface. For the rare cases where you still
       * need that, you can always use the translate/scale function on the canvas before
       * drawing, to achieve the same result.
       *
       * The only scaled drawing function that we have is justified because it is
       * common in low-memory environment (such as mobile) to use lower resolution
       * bitmaps and to scale while drawing (such as background image). We don't want
       * to offer scaling in both axis as we don't believe it is good design to break
       * the aspect ratio in general (so one should go out of their way by using Canvas.scale
       * to do so).
       *
       * The drawBitmap with arbitrary dx/dy and sx/sy is to support spritesheets, another
       * fairly common tools of game development.
       */

      /** draw the whole bitmap at x and y. */
      def drawBitmap(bitmap: Bitmap, x: Float, y: Float): Unit =
        drawBitmap(bitmap, x, y, 0, 0, bitmap.width, bitmap.height, 1f, 1f)

      /** draw the bitmap at x and y with a scaling factor. */
      def drawBitmap(bitmap: Bitmap, x: Float, y: Float, s: Float): Unit = {
        require(s >= 0f)
        drawBitmap(bitmap, x, y, 0, 0, bitmap.width, bitmap.height, s, 1f)
      }

      /** draw the bitmap at x and y with a scaling factor and alpha transparency. */
      def drawBitmap(bitmap: Bitmap, x: Float, y: Float, s: Float, alpha: Float): Unit = {
        require(s >= 0f && 0f <= alpha && alpha <= 1f)
        drawBitmap(bitmap, x, y, 0, 0, bitmap.width, bitmap.height, s, alpha)
      }

      /** draw a selected rectangle from the bitmap at canvas position dx and dy.
        *
        * The dx and dy are the destination coordinates to draw in the canvas,
        * the sx and sy are the source coordinates in the bitmap (in bitmap
        * coordinates) and the width and height are the (non-scaled) width and
        * height that we want to draw out of the bitmap. The rendered graphics
        * will have width and height s*width and h*width. s is the scaling
        * factor between 0 and 1 factor and alpha is the transparency between 0
        * and 1 (with 1 being fully opaque).
        */
      def drawBitmap(bitmap: Bitmap, dx: Float, dy: Float, sx: Int, sy: Int, width: Int, height: Int, s: Float = 1f, alpha: Float = 1f): Unit = {
        require(0 <= sx && 0 <= sy && 0 <= width && 0 <= height && s >= 0f && 0f <= alpha && alpha <= 1f)
        drawBitmap(bitmap, dx, dy, s*width, s*height, sx, sy, width, height, alpha)
      }

      /** draw a rectangle from the bitmap to a rectangle in the canvas.
        *
        * The dx and dy are the destination coordinates to draw in the canvas,
        * the dw and dh are the width and height to draw into the canvas. So
        * (dx, dy, dw, dh) forms the destination rectangle in the canvas. The
        * next 4 parameters, (sx, sy, sw, sh) forms the source rectangle in the
        * bitmap (hence why these are integers, they are pixel coordinates).
        *
        * The source rectangle of the bitmap is drawned and scaled to fit the
        * destination rectangle in the canvas.
        */
      def drawBitmap(bitmap: Bitmap, dx: Float, dy: Float, dw: Float, dh: Float, sx: Int, sy: Int, sw: Int, sh: Int, alpha: Float): Unit = {
        require(dw >= 0f && dh >= 0f && 0 <= sx && 0 <= sy && 0 <= sw && 0 <= sh && 0f <= alpha && alpha <= 1f)
        AbstractMethodBody[Unit]()
      }

      // TODO: provide a way to control pencil thickness. Probably in Paint? Could also be just one extra argument, since it might not
      // be used in two many other places (although, font size feels slightly similar).
      def drawLine(x1: Float, y1: Float, x2: Float, y2: Float, paint: Paint): Unit

      def drawRect(x: Float, y: Float, width: Float, height: Float, paint: Paint): Unit = {
        require(width >= 0f && height >= 0f)
        AbstractMethodBody[Unit]()
      }

      //only supported by Android API 21+
      //it would be nice to have a typesafe way to add those features with
      //consumers that could opt-in/out if they target lower API, or platform
      //without proper support
      //maybe look at implicit parameters with some sort of capabilities ?
      //def drawRoundRect(x: Int, y: Int, width: Int, height: Int, rx: Float, ry: Float, paint: Paint): Unit

      /** draw an oval at center (x,y).
        *
        * x and y are the center coordinates.
        * width is the full width of the oval to be drawn, and height
        * is the full height.
        */
      def drawOval(x: Float, y: Float, width: Float, height: Float, paint: Paint): Unit = {
        require(width >= 0f && height >= 0f)
        AbstractMethodBody[Unit]()
      }

      /** Draw a circle centered at (x,y).
        * 
        * kx and y are the center coordinates.
        */
      def drawCircle(x: Float, y: Float, radius: Float, paint: Paint): Unit = {
        require(radius >= 0f)
        drawOval(x, y, 2*radius, 2*radius, paint)
      }

      /** Draw one string with `y` as its baseline. */
      def drawString(str: String, x: Float, y: Float, paint: Paint): Unit

      /** Draw a text layout with `(x, y)` as the top-left of its layout box.
        *
        * The paint alignment captured by the layout aligns each line inside
        * `layoutWidth`.
        */
      def drawText(text: TextLayout, x: Float, y: Float): Unit

      /** Lay out text in a positive-width box.
        *
        * Explicit newlines and empty lines are preserved. Backends split words
        * wider than the box at character boundaries.
        */
      @pure
      def renderText(text: String, width: Int, paint: Paint): TextLayout = {
        require(0 < width)
        AbstractMethodBody[TextLayout]()
      }.ensuring(res => res.layoutWidth == width)
    }
    type Canvas <: AbstractCanvas

  }
  val Graphics: Graphics

  /** Provides access to the Canvas for the current frame.
    *
    * The canvas is only valid inside the dynamic scope of this call. Game code
    * must not store it and use it after `withFrameCanvas` returns.
    */
  @immediate
  def withFrameCanvas[A](f: Graphics.Canvas => A): A

}
