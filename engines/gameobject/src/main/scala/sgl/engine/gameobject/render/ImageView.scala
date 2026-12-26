package sgl.engine.gameobject.render

import sgl.assets.TextureFilter
import sgl.engine.gameobject.Color

/** One uploaded image: a standalone asset, a texture-atlas page, or an image held in memory. */
private[gameobject] sealed trait PageKey {
  def filter: TextureFilter
  /** Whether the image is drawn from its mipmaps when seen small. */
  def mipmaps: Boolean
  /** Whether the image tiles beyond its edges. */
  def repeat: Boolean
}
private[gameobject] final case class ResourcePage(
    resourceName: String, filter: TextureFilter, atlasPage: Boolean, mipmaps: Boolean = false, repeat: Boolean = false
) extends PageKey
// Arrays compare by identity: loading the same array again shares its upload.
private[gameobject] final case class EmbeddedPage(
    image: Array[Byte], filter: TextureFilter = TextureFilter.Nearest, mipmaps: Boolean = false, repeat: Boolean = false
) extends PageKey

/** Where an image lives inside its page: `pageU = uOffset + u * uScale`, kept
  * between the minimum and maximum, which are the middles of its edge texels
  * in an atlas.
  *
  * An image that is a page of its own uses the identity. Texture coordinates
  * stay relative to the image, so crops and flips compose unchanged.
  */
private[gameobject] final case class ImageView(
    page: PageKey,
    uOffset: Float = 0f, vOffset: Float = 0f, uScale: Float = 1f, vScale: Float = 1f,
    uMin: Float = 0f, vMin: Float = 0f, uMax: Float = 1f, vMax: Float = 1f
) {
  def u(local: Float): Float = uOffset + local * uScale
  def v(local: Float): Float = vOffset + local * vScale

  def materialPlacement(baseColor: Color): Array[Float] = {
    val placement = ImageView.meshPlacement(baseColor, uOffset, vOffset, uScale, vScale, uMin, vMin, uMax, vMax)
    if(page.repeat) placement(13) = 1f
    placement
  }
}

private[gameobject] object ImageView {
  /** Where the image is in its texture and how to tint it, for the mesh
    * shader: offset and scale, the bounds coordinates are clamped to, then
    * the linear RGB base color with its alpha, then the alpha below which a
    * cutout material draws nothing, 0 for the others, and 1 for an image that
    * repeats instead of being clamped.
    */
  def meshPlacement(
      color: Color,
      uOffset: Float = 0f, vOffset: Float = 0f, uScale: Float = 1f, vScale: Float = 1f,
      uMin: Float = 0f, vMin: Float = 0f, uMax: Float = 1f, vMax: Float = 1f
  ): Array[Float] = Array(
    uOffset, vOffset, uScale, vScale,
    uMin, vMin, uMax, vMax,
    color.red, color.green, color.blue, color.alpha,
    0f, 0f, 0f, 0f
  )
}
