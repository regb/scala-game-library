package sgl.html5.testing.fonts
package core

import _root_.sgl.FontFace
import _root_.sgl.engine.gameobject._
import _root_.sgl.engine.gameobject.render2d._
import _root_.sgl.geometry.Vec2
import _root_.sgl.util.Loader

/** A line in a font loaded from a file, and below it the same line in the font
  * built into SGL, which is the same typeface. A red mark is where the first
  * line ends by its measures.
  */
trait Game extends OpenGLGameObjectApp with AssetsProvider {
  private val Line = "Hamburgefonstiv 0123, Éé!"

  private object GameScene extends AsyncScene[FontFace] {
    override def preload(context: GameContext)(using Scope): Loader[FontFace] =
      context.engine.renderer.loadFont(Assets.font.noto)

    override def load(context: GameContext, font: FontFace)(using Scope): Unit = {
      context.addSystem(Stage.Render, GameSystem("text") {
        summon[GameContext].global[Render2D].screen() { painter =>
          painter.text(Line, Vec2(10f, 10f), 40f, Color.White, font)
          painter.text(Line, Vec2(10f, 130f), 40f)
          // Where the line ends by its measures, for the test to compare with the JVM.
          painter.rect(10f + Text2D.width(Line, 40f, font), 100f, 2f, 10f, Color(1f, 0f, 0f))
        }
      })
    }
  }

  override def configure(builder: GameBuilder): Unit =
    builder.install(Render2DModule).setGlobal(ClearColor(0f, 0f, 0f, 1f)).setInitialScene(GameScene)
}
