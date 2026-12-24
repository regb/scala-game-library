package sgl.examples.gameobject.helloui
package core

import stainless.lang.StaticChecks
import sgl._
import sgl.engine.gameobject._
import sgl.engine.gameobject.render2d._
import sgl.ui._
import sgl.engine.gameobject.ui.InterfaceModule

/** What the interface shows, and changes. */
final class Settings {
  var open = false
  var name = "Ada"
  var volume = 7f
  var sound = true
  var mark = 0
  StaticChecks.require(0 <= mark && mark < 4)
  var clicks = 0
  var saved = 0f
}

/** A widget of the game's own: a square that is pressed to go through colors.
  * It says how large it is, draws itself, and is told when it is pressed.
  */
final class Swatch(colors: Vector[Ink], chosen: Int)(choose: Int => Unit) extends Widget {
  require(0 <= chosen && chosen < colors.size)

  override def catches: Boolean = true
  override def focusable: Boolean = true
  override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(28f, 28f)
  override def draw(ui: Interface, s: Surface): Unit = {
    s.rect(x, y, w, h, if(ui.hovers(this)) ui.theme.accent else ui.theme.dim)
    s.rect(x + 2f, y + 2f, w - 4f, h - 4f, colors(chosen))
    if(ui.focuses(this)) ui.drawFocus(this, s)
  }
  private def next(ui: Interface): Unit = {
    choose((chosen + 1) % colors.size)
    ui.changed()
  }
  override def released(ui: Interface, px: Float, py: Float, inside: Boolean): Unit = if(inside) next(ui)
  override def keyed(ui: Interface, key: Input.Keys.Key): Boolean =
    if(key == Input.Keys.Enter || key == Input.Keys.Space) { next(ui); true } else false
}

trait AbstractApp extends OpenGLGameObjectApp {
  val settings = new Settings
  private val marks = Vector(Ink.rgb(0xf0705f), Ink.rgb(0x7fd67a), Ink.rgb(0x6cb4ff), Ink.rgb(0xf2c14e))
  StaticChecks.require(marks.size == 4)

  /** The interface is described from the settings, again whenever a control was used. */
  val interface: InterfaceModule = InterfaceModule() {
    Vector(Layer("hud", hud)) ++
      Option.when(settings.saved > 0f)(Layer("toast", toast, level = Level.Notice)) ++
      Option.when(settings.open)(Layer("settings", screen, modal = true, level = Level.Screen, close = Some(() => close())))
  }
  def ui: Interface = interface.ui

  private def close(): Unit = {
    settings.open = false
    settings.saved = 2f
  }

  private def hud: Widget = Anchor(
    Row(
      Button(s"Clicks: ${settings.clicks}")(settings.clicks += 1).tooltip("Counts how often it was pressed."),
      Button("Settings")(settings.open = true).key("open")
    ),
    horizontal = 0f, vertical = 0f, margin = 16f
  )

  private def toast: Widget =
    Anchor(Box(Label.rich(s"{+Saved} for ${RichText.escape(settings.name)}"), Theme().tooltip, 10f), vertical = 1f, margin = 24f)

  private def screen: Widget = Anchor(
    Box(
      Column(
        Label.title("Settings"),
        Rule(),
        Grid(2, Seq(
          Label("Name"), TextField("name", settings.name, hint = "Who plays")(settings.name = _),
          Label("Volume"), Row(Slider(settings.volume, 0f, 10f, 1f)(settings.volume = _).key("volume"), Label(settings.volume.toInt.toString)),
          Label("Mark"), new Swatch(marks, settings.mark)({ mark =>
            assume(0 <= mark && mark < marks.size) // the widget chooses one of its colors
            settings.mark = mark
          }).key("mark").align(0f)
        ), growing = Set(1)),
        Check("Sound", settings.sound)(settings.sound = _).key("sound"),
        Label("Players").bold,
        Scroll("players")(Column.of((1 to 30).map(i => Label(s"Player $i")), gap = 4f)).height(120f),
        Row.of(Seq(Button("Close")(close()).key("close")), justify = 1f)
      ),
      Theme().panel, pad = 18f
    ).width(360f)
  )

  override def configure(builder: GameBuilder): Unit =
    builder
      .install(Render2DModule)
      .install(interface)
      .setGlobal(ClearColor(0.07f, 0.08f, 0.1f, 1f))
      .addSystem(Stage.Startup, GameSystem("input") {
        // The interface gets the input first. A game puts its own processor after it,
        // with a CombinedInputProcessor, and gets what the interface did not use.
        Input.setInputProcessor(interface.input)
      })
      .addSystem(Stage.Update, GameSystem("toast") {
        val context = summon[GameContext]
        if(settings.saved > 0f) {
          settings.saved -= context.dt
          if(settings.saved <= 0f) context.global[Interface].changed()
        }
      })
}

object Wiring {
  def wire(platform: sgl.proxy.OpenGLPlatformProxy): sgl.proxy.ProxiedGameApp =
    new sgl.proxy.WiredOpenGLPlatform(platform) with AbstractApp
}
