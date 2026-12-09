package sgl.engine.gameobject.ui

import sgl.engine.gameobject.{GameContext, GameModule, GameSetup, GameSystem, ScreenSize, Stage}
import sgl.engine.gameobject.render2d.{Render2D, SpriteRenderSystem, TilemapRenderSystem}
import sgl.ui.{Interface, InterfaceInput, Layer, Theme}

/** The interface of a game, made with the widgets of `sgl.ui`: it is kept up
  * with the size of the screen every frame, and drawn over what the game draws.
  *
  * {{{
  * val interface = InterfaceModule() {
  *   Vector(Layer("hud", Anchor(Button(s"Clicks: $clicks")(clicks += 1))))
  * }
  * builder.install(interface)
  * Input.setInputProcessor(new CombinedInputProcessor(interface.input, gameInput))
  * }}}
  *
  * It is installed after the modules that draw, since the systems of a stage
  * run in the order they were added and the interface is to be on top. The
  * [[sgl.ui.Interface]] is also a global of the game, for a system to ask
  * `context.global[Interface].blocked`.
  *
  * The engine does not read the input of a game, so the game gives [[input]]
  * to SGL, before a processor of its own if it has one.
  */
final class InterfaceModule private (val ui: Interface, val surface: PainterSurface) extends GameModule {
  /** Tells the interface of the input of SGL, in the units of the interface. */
  val input: InterfaceInput = new InterfaceInput(ui, () => surface.scale)

  private val update = GameSystem("interface-update") {
    val context = summon[GameContext]
    val screen = context.global[ScreenSize]
    ui.update(context.dt, screen.width / surface.scale, screen.height / surface.scale)
  }

  private val draw = GameSystem("interface-draw") {
    summon[GameContext].global[Render2D].screen()(painter => surface.paint(painter)(ui.draw()))
  }

  override def install(setup: GameSetup): Unit = {
    setup
      .setGlobal[Interface](ui)
      .addSystem(Stage.PreUpdate, update)
      .addSystem(Stage.Render, draw, after = Set(SpriteRenderSystem, TilemapRenderSystem))
  }
}

object InterfaceModule {
  /** @param theme the looks of the interface, which `ui.theme` changes later
    * @param surface what it is drawn on: one with the images and the fonts of
    *   the game, if it has any
    * @param layers what the interface shows, asked again whenever something changed
    */
  def apply(theme: Theme = Theme(), surface: PainterSurface = new PainterSurface())(layers: => Seq[Layer]): InterfaceModule =
    new InterfaceModule(new Interface(theme, surface)(layers), surface)
}
