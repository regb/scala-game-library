package sgl.html5.testing.hotreload
package core

import _root_.sgl.assets.LiveAsset
import _root_.sgl.engine.gameobject._
import _root_.sgl.engine.gameobject.render2d._
import _root_.sgl.engine.gameobject.spatial2d._
import _root_.sgl.geometry.Vec2
import _root_.sgl.util.Loader

/** A sprite of the hero image on the left, and on the right a square in the
  * color that the level file names.
  */
trait Game extends OpenGLGameObjectApp with AssetsProvider {

  private final case class Loaded(hero: Texture2D, level: LiveAsset[String])

  private object GameScene extends AsyncScene[Loaded] {
    override def preload(context: GameContext)(using Scope): Loader[Loaded] = {
      val renderer = context.engine.renderer
      val hero = renderer.loadTexture2D(Assets.rawImage.hero)
      val level = liveText(Assets.text.level)(_.mkString.trim)
      for {
        _ <- renderer.whenReady(hero)
        _ <- level.loader
      } yield Loaded(hero, level)
    }

    override def load(context: GameContext, loaded: Loaded)(using Scope): Unit = {
      context.spawn2D("camera").attach(new Camera2D(_, Vec2(300f, 100f)))
      context.spawn2D("hero", Transform2D(Vec2(-110f, 0f)))
        .attach(new SpriteRenderer(_, SpriteVisual.Texture(loaded.hero), 40f, 40f))
      context.addSystem(Stage.Render, GameSystem("level") {
        val color = loaded.level() match {
          case "red" => Color(1f, 0f, 0f)
          case "green" => Color(0f, 1f, 0f)
          case "blue" => Color(0f, 0f, 1f)
          // What a level that was replaced by nothing would look like.
          case _ => Color(1f, 1f, 1f)
        }
        summon[GameContext].global[Render2D].screen() { painter =>
          painter.quad(Vec2(180f, 30f), Vec2(220f, 30f), Vec2(220f, 70f), Vec2(180f, 70f), color)
        }
      })
    }
  }

  override def configure(builder: GameBuilder): Unit =
    builder.install(Render2DModule).setInitialScene(GameScene)
}
