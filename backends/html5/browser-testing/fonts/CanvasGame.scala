package sgl.html5.testing.fonts.canvas
package core

import _root_.sgl._

/** A line in a font loaded from a file, drawn at once by the 2D canvas of the
  * browser, and below it the same line drawn one character at a time, each
  * where the measures of the file put it. A red mark is where the line ends by
  * its measures.
  */
trait CanvasGame extends Application with AssetsProvider {
  this: CanvasProvider with FontProvider with SystemProvider =>

  // Pairs that a font kerns, which would make the line narrower than its measures.
  private val Line = "AVATAR Toy Wave, Éé!"

  private lazy val font = Graphics.Font.load(Assets.font.noto)
  private lazy val face = loadFontFace(Assets.font.noto)

  override def frame(dt: Double): Unit = withFrameCanvas { canvas =>
    canvas.drawRect(0f, 0f, 640f, 240f, Graphics.defaultPaint.withColor(Graphics.Color.Black))
    for(loaded <- font.value.flatMap(_.toOption); measures <- face.value.flatMap(_.toOption)) {
      val white = Graphics.defaultPaint.withColor(Graphics.Color.White).withFont(loaded.withSize(40))
      val ascent = measures.ascent(40f)
      canvas.drawString(Line, 10f, 10f + ascent, white)
      for(index <- Line.indices)
        canvas.drawString(Line.substring(index, index + 1), 10f + measures.width(Line.take(index), 40f), 130f + ascent, white)
      canvas.drawRect(10f + measures.width(Line, 40f), 100f, 2f, 10f, Graphics.defaultPaint.withColor(Graphics.Color.Red))
    }
  }
}
