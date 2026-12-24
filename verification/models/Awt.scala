/** What is trusted of AWT, to verify the desktop-awt backend. Only Stainless reads this file.
  *
  * Each trait has the contracts of the class that it extends, and its companion object those of the constructors, as
  * `apply`, and of the static methods. The compiler and Stainless check that the methods exist, and nothing checks that the
  * contracts are true: `AwtModelSuite` tries them on the real AWT. What is not here is not known: any value, at each call.
  */
package sgl.verification.models

import stainless.annotation.pure
import stainless.annotation.contracts.{model, stable}
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._

/** AWT changes the size on its own thread, at any time: it is not `@stable`. */
@model trait ComponentModel extends java.awt.Component {
  // The size of a canvas that a window lays out is not negative. Windows are at most 32767 pixels wide on X11 and Windows.
  override def getWidth(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
  override def getHeight(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
}

@model trait ToolkitModel extends java.awt.Toolkit {
  // It only changes with the configuration of the screens.
  @stable override def getScreenResolution(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 < res && res <= 100000)
}
object ToolkitModel {
  @pure def getDefaultToolkit(): java.awt.Toolkit = AbstractMethodBody[java.awt.Toolkit]()
}

/** Fonts do not change once they are made. */
@model trait FontModel extends java.awt.Font {
  @pure override def getSize(): Int = AbstractMethodBody[Int]()
  @pure override def getStyle(): Int = AbstractMethodBody[Int]()
  // The size of a font is rounded: this is about the whole ones.
  @pure override def deriveFont(style: Int, size: Float): java.awt.Font = {
    AbstractMethodBody[java.awt.Font]()
  }.ensuring(res => !(1f <= size && size <= 1048576f) || res.getSize() == (size + 0.5).toInt)
  @pure override def deriveFont(style: Int): java.awt.Font = {
    AbstractMethodBody[java.awt.Font]()
  }.ensuring(res => res.getSize() == this.getSize())
  @pure override def deriveFont(size: Float): java.awt.Font = {
    AbstractMethodBody[java.awt.Font]()
  }.ensuring(res => !(1f <= size && size <= 1048576f) || res.getSize() == (size + 0.5).toInt)
}
object FontModel {
  @pure def apply(name: String, style: Int, size: Int): java.awt.Font = {
    AbstractMethodBody[java.awt.Font]()
  }.ensuring(res => res.getSize() == size)
}

@model trait FontMetricsModel extends java.awt.FontMetrics {
  override def stringWidth(text: String): Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
  override def getHeight(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
  override def getAscent(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
  override def getDescent(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
}

@model trait ColorModel extends java.awt.Color {
  @pure override def getAlpha(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 255)
}
object ColorModel {
  // The others throw an exception.
  @pure def apply(r: Int, g: Int, b: Int): java.awt.Color = {
    require(0 <= r && r <= 255 && 0 <= g && g <= 255 && 0 <= b && b <= 255)
    AbstractMethodBody[java.awt.Color]()
  }
  @pure def apply(r: Int, g: Int, b: Int, a: Int): java.awt.Color = {
    require(0 <= r && r <= 255 && 0 <= g && g <= 255 && 0 <= b && b <= 255 && 0 <= a && a <= 255)
    AbstractMethodBody[java.awt.Color]()
  }
}

/** The size of an image does not change, unlike its pixels. */
@model trait BufferedImageModel extends java.awt.image.BufferedImage {
  @pure override def getWidth(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 < res && res <= 1048576)
  @pure override def getHeight(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 < res && res <= 1048576)
  @pure override def getWidth(observer: java.awt.image.ImageObserver): Int = { AbstractMethodBody[Int]() }.ensuring(res => res == this.getWidth())
  @pure override def getHeight(observer: java.awt.image.ImageObserver): Int = { AbstractMethodBody[Int]() }.ensuring(res => res == this.getHeight())
  // It makes the array when there is none.
  override def getRGB(x: Int, y: Int, width: Int, height: Int, pixels: Array[Int], offset: Int, rowLength: Int): Array[Int] = {
    AbstractMethodBody[Array[Int]]()
  }.ensuring(res => pixels != null || offset != 0 || rowLength != width || res.length == width * height)
}
