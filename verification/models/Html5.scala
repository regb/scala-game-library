/** What is trusted of the browser, to verify the html5 backend. Only Stainless reads this file, as `Awt.scala`.
  *
  * No trait can override what a JavaScript class has, so the contracts are in the companion objects: `f(self, x)` for a
  * method, `width(self)` for reading a property and `width_=(self, value)` for assigning it. Reading a property that is
  * not here may give anything at each time, whatever was assigned to it.
  * `ModelTest`, in `backends/html5/browser-testing/model`, tries these contracts in a real browser.
  */
package sgl.verification.models

import org.scalajs.dom
import scala.scalajs.js
import scala.scalajs.js.typedarray.{TypedArray, Uint8Array, Uint8ClampedArray}

import stainless.annotation.pure
import stainless.annotation.contracts.{model, stable}
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._

/** It only changes between the tasks of the browser, and a frame is one. */
@model trait WindowModel extends dom.Window
object WindowModel {
  // The scale of the screen times the zoom of the page: 16 is more than zooming to 500% on a screen of scale 3.
  @stable def devicePixelRatio(self: dom.Window): Double = { AbstractMethodBody[Double]() }.ensuring(res => 0.01 <= res && res <= 16.0)
  @stable def innerWidth(self: dom.Window): Double = { AbstractMethodBody[Double]() }.ensuring(res => 0.0 <= res && res <= 32768.0)
  @stable def innerHeight(self: dom.Window): Double = { AbstractMethodBody[Double]() }.ensuring(res => 0.0 <= res && res <= 32768.0)
}

@model trait ElementModel extends dom.Element
object ElementModel {
  def clientWidth(self: dom.Element): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 32768)
  def clientHeight(self: dom.Element): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 32768)
}

/** Another size than these makes the canvas 300 pixels wide or 150 high, or is more than browsers draw. */
@model trait HTMLCanvasElementModel extends dom.HTMLCanvasElement
object HTMLCanvasElementModel {
  def width(self: dom.HTMLCanvasElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
  def width_=(self: dom.HTMLCanvasElement, value: Int): Unit = { require(0 <= value && value <= 1048576); AbstractMethodBody[Unit]() }
  def height(self: dom.HTMLCanvasElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
  def height_=(self: dom.HTMLCanvasElement, value: Int): Unit = { require(0 <= value && value <= 1048576); AbstractMethodBody[Unit]() }
}

/** Browsers load no larger image. That of an SVG that does not tell its size may be 0. */
@model trait HTMLImageElementModel extends dom.HTMLImageElement
object HTMLImageElementModel {
  def width(self: dom.HTMLImageElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 32768)
  def height(self: dom.HTMLImageElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 32768)
  def naturalWidth(self: dom.HTMLImageElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 32768)
  def naturalHeight(self: dom.HTMLImageElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 32768)
}

/** Any other value throws an exception. */
@model trait HTMLMediaElementModel extends dom.HTMLMediaElement
object HTMLMediaElementModel {
  def volume_=(self: dom.HTMLMediaElement, value: Double): Unit = { require(0.0 <= value && value <= 1.0); AbstractMethodBody[Unit]() }
  def playbackRate_=(self: dom.HTMLMediaElement, value: Double): Unit = { require(0.0625 <= value && value <= 16.0); AbstractMethodBody[Unit]() }
}

@model trait CanvasRenderingContext2DModel extends dom.CanvasRenderingContext2D
object CanvasRenderingContext2DModel {
  // It throws an exception for an empty rectangle.
  def getImageData(self: dom.CanvasRenderingContext2D, sx: Double, sy: Double, sw: Double, sh: Double): dom.ImageData = {
    require(sw >= 1.0 && sh >= 1.0)
    AbstractMethodBody[dom.ImageData]()
  }.ensuring(res => res.width == sw.toInt && res.height == sh.toInt)
}
@model trait ImageDataModel extends dom.ImageData
object ImageDataModel {
  @pure def width(self: dom.ImageData): Int = { AbstractMethodBody[Int]() }.ensuring(res => res > 0)
  @pure def height(self: dom.ImageData): Int = { AbstractMethodBody[Int]() }.ensuring(res => res > 0)
  // Four bytes for each pixel
  @pure def data(self: dom.ImageData): Uint8ClampedArray = {
    AbstractMethodBody[Uint8ClampedArray]()
  }.ensuring(res => !(self.width <= 16384 && self.height <= 16384) || res.length == self.width * self.height * 4)
}

/** Outside of its bounds, an array gives `undefined`, which is not a number, and ignores what is written. */
@js.native @model trait TypedArrayModel[T, Repr] extends TypedArray[T, Repr]
object TypedArrayModel {
  def apply[T, Repr](self: TypedArray[T, Repr], index: Int): T = { require(0 <= index && index < self.length); AbstractMethodBody[T]() }
  def update[T, Repr](self: TypedArray[T, Repr], index: Int, value: T): Unit = { require(0 <= index && index < self.length); AbstractMethodBody[Unit]() }
  @pure def length[T, Repr](self: TypedArray[T, Repr]): Int = { AbstractMethodBody[Int]() }.ensuring(res => res >= 0)
}
@model trait Uint8ArrayModel extends Uint8Array
object Uint8ArrayModel {
  def apply(length: Int): Uint8Array = { require(length >= 0); AbstractMethodBody[Uint8Array]() }.ensuring(res => res.length == length)
}

@model trait DateModel extends js.Date
object DateModel {
  // Milliseconds since 1970, by the clock of the computer, which may be set back.
  def now(): Double = { AbstractMethodBody[Double]() }.ensuring(res => 0.0 <= res && res <= 8.64e15)
}
