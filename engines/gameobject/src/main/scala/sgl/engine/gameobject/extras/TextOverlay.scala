package sgl.engine.gameobject.extras

import stainless.lang.StaticChecks._
import sgl.FontFace
import sgl.engine.gameobject.{Color, ComponentOf, GameSetup, GameContext, GameModule, Globals, RequiresGlobals, Scope, Stage, GameSystem, SystemId, TypedObject, World}
import sgl.engine.gameobject.render2d.{Painter2D, Render2D}
import sgl.geometry.Vec2

// A drawable written the way a game would write its own: a component, a
// system in the Render stage submitting to Render2D, and a module. Nothing
// here uses more of the engine than a game can.

/** Lines of text in a box, in screen pixels: enough for a score or a debug
  * readout. Each line is drawn as it is, on one line, in the font built into
  * SGL unless it is given another one. Needs [[TextOverlayModule]].
  *
  * For text that wraps, is aligned, or reacts to the pointer, use `sgl.ui`.
  *
  * @param x the left of the box
  * @param y the top of the box
  * @param size the font size, in pixels
  */
final class TextOverlay(
    obj: TypedObject[Any],
    var lines: Vector[String],
    var visible: Boolean = true,
    var x: Float = 32f,
    var y: Float = 32f,
    var size: Float = 32f,
    var background: Color = Color(0f, 0f, 0f, 0.78f),
    var color: Color = Color(1f, 1f, 1f, 1f),
    var order: Int = 0,
    var font: FontFace = FontFace.default()
) extends ComponentOf(obj) with RequiresGlobals {
  require(0f <= size && size <= 10000f)
  override def requiredGlobals: Vector[Class[?]] =
    super.requiredGlobals :+ Globals.keyOf[TextOverlayModule.type]

  /** The space between the box and its text, on every side. */
  def padding: Float = { size / 2f }.ensuring(padding => 0f <= padding && padding <= 5000f)

  /** The width of the box, for the lines it has now. */
  @stainless.annotation.extern // the widest of the lines
  def width: Float = {
    lines.foldLeft(0f)((widest, line) => scala.math.max(widest, font.width(line, size))) + padding * 2f
  }.ensuring(width => width >= 0f)

  /** The height of the box, for the lines it has now. */
  @stainless.annotation.extern // the font size is far from the largest number
  def height: Float = { lines.size.toFloat * font.lineHeight(size) + padding * 2f }.ensuring(height => height >= 0f)
}

object TextOverlaySystem extends GameSystem {
  override val id: SystemId = SystemId("sgl.engine.gameobject.extras.text-overlay")

  override def run(context: GameContext)(using Scope): Unit =
    submit(context.world, context.global[Render2D])

  def submit(world: World, draw: Render2D): Unit =
    world.index[TextOverlay].foreach { overlay =>
      if(overlay.visible && overlay.lines.nonEmpty) draw.screen(overlay.order)(paint(overlay, _))
    }

  private def paint(overlay: TextOverlay, painter: Painter2D): Unit = {
    val padding = overlay.padding
    val lineHeight = overlay.font.lineHeight(overlay.size)
    painter.rect(overlay.x, overlay.y, overlay.width, overlay.height, overlay.background)
    var row = 0
    while(row < overlay.lines.size) {
      val line = overlay.lines(row)
      if(line.nonEmpty)
        painter.text(line, Vec2(overlay.x + padding, overlay.y + padding + row * lineHeight), overlay.size, overlay.color, overlay.font)
      row += 1
    }
  }
}

/** Draws [[TextOverlay]] components over the frame. */
object TextOverlayModule extends GameModule {
  override def install(setup: GameSetup): Unit = {
    setup
      .setGlobal[TextOverlayModule.type](this)
      .addSystem(Stage.Render, TextOverlaySystem)
  }
}
