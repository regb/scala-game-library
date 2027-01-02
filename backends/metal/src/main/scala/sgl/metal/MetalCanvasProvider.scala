package sgl
package metal

import _root_.sgl.assets.DrawableAsset
import _root_.sgl.util.Loader

import scala.util.{Failure, Success}
import scalanative.unsafe._

/** Implements the Canvas API with Metal.
  *
  * The application starts and ends the frames that are drawn to: nothing is drawn
  * outside one.
  */
trait MetalCanvasProvider extends BatchedCanvasProvider {
  this: FontProvider with WindowProvider with MetalSystemProvider =>

  object MetalCanvasGraphics extends BatchedGraphics
  override val Graphics: MetalCanvasGraphics.type = MetalCanvasGraphics

  private[sgl] override type CanvasTexture = Ptr[Byte]

  private[sgl] override def loadCanvasImage(asset: DrawableAsset): Loader[CanvasImage] = {
    val name = asset.bestVariantForDpi(Window.logicalPpi).resourceName
    loadFile(name).transformWith {
      case Failure(cause) => Loader.failed(cause)
      case Success(file) =>
        val size = stackalloc[CInt](2)
        val texture = if(file.isEmpty) null else MetalBridge.sgl_metal_load_texture(file.at(0), file.length, 0, size)
        if(texture == null) Loader.failed(ResourceFormatUnsupportedException(assetPath(name)))
        else Loader.successful(new CanvasImage(texture, size(0), size(1)))
    }
  }

  private[sgl] override def releaseCanvasImage(image: CanvasImage): Unit = {
    flushCanvas()
    MetalBridge.sgl_metal_delete_texture(image.texture)
  }

  private[sgl] override def newCanvasGlyphs(): GlyphCache[Ptr[Byte]] = new GlyphCache[Ptr[Byte]](
    size => {
      val page = MetalBridge.sgl_metal_create_texture(size, size, null, 1)
      if(page == null) throw new RuntimeException("Could not make a texture for glyphs: " + MetalText.lastError)
      page
    },
    (page, x, y, width, height, rgba) => MetalBridge.sgl_metal_update_texture(page, x, y, width, height, rgba.at(0)),
    page => MetalBridge.sgl_metal_delete_texture(page),
    MetalBridge.sgl_metal_max_texture_size()
  )

  private[sgl] override def canvasTextureSlots: Int = VertexBatch.MaxSlots

  private[sgl] override def beginCanvas(): Unit = ()

  private[sgl] override def endCanvas(): Unit = setCanvasClip(None)

  private[sgl] override def drawCanvasBatch(batch: VertexBatch[Ptr[Byte]]): Unit = {
    MetalBridge.sgl_metal_canvas_vertices(batch.values.at(0), batch.length)
    val _ = batch.foreachRun((unit, texture) => MetalBridge.sgl_metal_canvas_texture(unit + 1, texture))(
      (first, count) => MetalBridge.sgl_metal_canvas_draw(first, count)
    )
  }

  private[sgl] override def setCanvasClip(clip: Option[ClipRect]): Unit = {
    val area = clip.getOrElse(ClipRect(0f, 0f, Window.width.toFloat, Window.height.toFloat))
    MetalBridge.sgl_metal_canvas_clip(
      scala.math.floor(area.left).toInt,
      scala.math.floor(area.top).toInt,
      scala.math.ceil(area.right).toInt,
      scala.math.ceil(area.bottom).toInt
    )
  }
}
