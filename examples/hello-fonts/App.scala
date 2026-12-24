package sgl.examples.hello.fonts
package core

import stainless.lang.StaticChecks
import _root_.sgl.FontFace
import _root_.sgl.engine.gameobject._
import _root_.sgl.engine.gameobject.render2d.{Render2D, Render2DModule, Text2D}
import _root_.sgl.geometry.Vec2
import _root_.sgl.util.Loader

/** Writes with a font loaded from a file, next to the font built into SGL.
  *
  * The loaded font is drawn by the font renderer of the platform at the size
  * it is shown, so it stays sharp when large. Its measures are read from the
  * file, so the boxes around the text are the same on every platform.
  */
trait AbstractApp extends OpenGLGameObjectApp with AssetsProvider {

  override def configure(builder: GameBuilder): Unit =
    builder
      .install(Render2DModule)
      .setGlobal(ClearColor(0.08f, 0.09f, 0.12f, 1f))
      .setInitialScene(FontScene)

  private object FontScene extends AsyncScene[FontFace] {
    // The font is released with the scene.
    override def preload(context: GameContext)(using Scope): Loader[FontFace] =
      context.engine.renderer.loadFont(Assets.font.title)

    override def load(context: GameContext, title: FontFace)(using Scope): Unit = {
      var time = 0f
      StaticChecks.require(0f <= time && time <= Float.MaxValue)
      context.addSystem(Stage.Render, GameSystem("text") {
        val game = summon[GameContext]
        val next = time + game.dt
        assume(next.isFinite) // it stops growing long before
        time = next
        game.global[Render2D].screen() { painter =>
          val white = Color(1f, 1f, 1f)
          val dim = Color(0.6f, 0.65f, 0.75f)
          val box = Color(0.2f, 0.3f, 0.5f)

          // A line at a few sizes, each in the box its measures give.
          var y = 16f
          for(size <- Vector(12f, 18f, 28f, 44f)) {
            val line = s"${size.toInt} px: Voilà, a font file! 0123"
            painter.rect(16f, y, Text2D.width(line, size, title), Text2D.lineHeight(size, title), box)
            painter.text(line, Vec2(16f, y), size, white, title)
            y += Text2D.lineHeight(size, title) + 6f
          }

          // Large, the built-in font is its one size stretched.
          painter.text("Loaded", Vec2(16f, y), 96f, white, title)
          painter.text("Built in", Vec2(410f, y), 96f, dim, FontFace.default(bold = true))
          y += Text2D.lineHeight(96f, title)

          // A size that changes all the time uses a few sizes of glyphs, scaled.
          val size = 40f + 30f * math.sin(time.toDouble).toFloat
          painter.text("Any size, as it changes", Vec2(16f, y), size, Color(1f, 0.85f, 0.4f), title)
        }
      })
    }
  }
}
