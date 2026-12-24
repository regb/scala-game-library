package sgl.html5.testing.model
package core

import _root_.sgl.{Application, CanvasProvider, SystemProvider}
import _root_.sgl.assets.DrawableAsset

/** Loads images that only come in one density, draws them, and writes what it got. */
trait Game extends Application {
  this: CanvasProvider & SystemProvider =>

  private val drawables = Vector("xxhdpi" -> "large.png", "xxxhdpi" -> "large.png", "ldpi" -> "large.png", "xhdpi" -> "pixel.png")
  private var bitmaps = Vector.empty[Graphics.Bitmap]
  private var frames = 0

  override def create(): Unit =
    for((density, file) <- drawables)
      Graphics.loadImage(new DrawableAsset(Vector(DrawableAsset.Variant(density, file)))).foreach { bitmap =>
        bitmaps = bitmaps :+ bitmap
        println(s"$density ${bitmap.width}x${bitmap.height}")
      }

  override def frame(dt: Double): Unit = {
    if(dt < 0) println("the time went back")
    withFrameCanvas { canvas => for(bitmap <- bitmaps) canvas.drawBitmap(bitmap, 0f, 0f) }
    frames += 1
    if(bitmaps.length == drawables.length && frames % 5 == 0) println("drawn")
  }
}
