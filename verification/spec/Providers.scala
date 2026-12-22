/** The provider traits of SGL as Stainless sees them, with contracts on their abstract methods.
  *
  * For verification only: the games compile against the real providers. Only the methods that the
  * verified games use are here. Each `type T <: AbstractT` of SGL is the class `T` itself, as
  * Stainless does not support calls on values whose type is an abstract member: what is proved for
  * any subclass of the bound holds for the type that a backend picks.
  *
  * The methods of Window are @pure: they are assumed not to change while a frame is drawn.
  */
package sgl

import stainless.annotation._
import stainless.lang._

trait SystemProvider

trait WindowProvider {
  abstract class Window {
    @pure def width: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= Insets.Max)
    @pure def height: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= Insets.Max)
    @pure def safeArea: Insets
  }
  val Window: Window
}

trait CanvasProvider {
  trait Graphics {
    abstract class Color
    abstract class ColorCompanion {
      @pure def rgb(r: Int, g: Int, b: Int): Color = {
        require(0 <= r && r <= 255 && 0 <= g && g <= 255 && 0 <= b && b <= 255)
        AbstractMethodBody[Color]()
      }
      @pure def Black: Color
      @pure def Blue: Color
      @pure def Green: Color
      @pure def Red: Color
      @pure def White: Color
    }
    val Color: ColorCompanion

    abstract class Paint {
      @pure def withColor(color: Color): Paint
    }
    @pure def defaultPaint: Paint

    abstract class TextLayout {
      @pure def width: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= Insets.Max)
      @pure def height: Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= Insets.Max)
    }

    abstract class Canvas {
      def drawRect(x: Float, y: Float, width: Float, height: Float, paint: Paint): Unit
      def drawText(text: TextLayout, x: Float, y: Float): Unit
      def renderText(text: String, width: Int, paint: Paint): TextLayout = {
        require(0 <= width)
        AbstractMethodBody[TextLayout]()
      }
    }
  }
  val Graphics: Graphics
}
