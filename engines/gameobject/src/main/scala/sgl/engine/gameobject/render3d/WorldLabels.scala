package sgl.engine.gameobject.render3d

import scala.collection.mutable

import sgl.engine.gameobject.{Color, GameContext, World}
import sgl.engine.gameobject.extras.{UiBox, UiTheme}
import sgl.engine.gameobject.render2d.{Painter2D, Render2D, Text2D}
import sgl.engine.gameobject.spatial3d.GameObject3D
import sgl.geometry.{Vec2, Vec3}
import sgl.util.MathUtils.clamp

/** A group of nameplates for one frame. Submit it during the Render stage.
  * Plates are drawn in screen pixels over the 3D scene, without testing
  * occlusion by meshes. Anchors outside the camera's near/far range are hidden.
  *
  * With `nudgeApart`, higher priority plates get first choice of position.
  * Nearer anchors break ties. Plates move upward to clear overlaps in the
  * group and any `avoid` boxes, and are omitted when there is no room above.
  * Without nudging, plates that overlap `avoid` boxes are omitted.
  */
final class WorldLabels(
    nudgeApart: Boolean = false,
    theme: UiTheme = UiTheme(),
    healthColor: Color = Color(0.34f, 0.83f, 0.52f),
    avoid: Vector[UiBox] = Vector.empty,
    barWidth: Float = 50f,
    barHeight: Float = 4f,
    padding: Float = 6f
) {
  require(theme.textSize.isFinite && theme.textSize > 0f, "World labels need a positive font size")
  require(barWidth.isFinite && barWidth > 0f && barHeight.isFinite && barHeight > 0f &&
    padding.isFinite && padding >= 0f, "World label dimensions must be finite, with a positive bar size")

  import WorldLabels.Placement

  private final case class Label(point: Vec3, shift: Vec2, text: String, health: Option[Float], offset: Vec2,
      barColor: Color, priority: Int, id: Option[String])
  private val labels = mutable.ArrayBuffer.empty[Label]
  private val lineHeight = Text2D.lineHeight(theme.textSize, bold = true)

  /** Anchors the plate's bottom center at a point plus a pixel offset.
    * Text is a single line. Health is a fraction clamped to 0–1; use empty
    * text for a bar on its own. `id` is returned as-is in the placement;
    * use it to associate a plate with an object in your UI.
    */
  def at(point: Vec3, text: String, health: Option[Float] = None, pixelOffset: Vec2 = Vec2(0f, -8f),
      barColor: Color = healthColor, priority: Int = 0, id: Option[String] = None): Unit =
    add(point, Vec2(0f, 0f), text, health, pixelOffset, barColor, priority, id)

  /** As with [[at]], but with an anchor in an object's local coordinates. */
  def on(
      obj: GameObject3D,
      localAnchor: Vec3,
      text: String,
      health: Option[Float] = None,
      pixelOffset: Vec2 = Vec2(0f, -8f),
      barColor: Color = healthColor,
      priority: Int = 0,
      id: Option[String] = None
  ): Unit =
    at(CameraViewport.transformXYZ(obj.globalMatrix.values, localAnchor, 1f), text, health, pixelOffset, barColor, priority, id)

  /** Places a plate above the midpoint of the displayed sprite, including
    * any shift from an off-center pivot. Hidden billboards add no plate.
    */
  def onBillboard(billboard: Billboard, text: String, health: Option[Float] = None,
      pixelOffset: Vec2 = Vec2(0f, -8f), barColor: Color = healthColor, priority: Int = 0, id: Option[String] = None): Unit =
    if(billboard.visible && Billboard.hasArea(billboard.size)) {
      val pivot = billboard.frame.pivot
      val shift = Vec2(billboard.size.x * (0.5f - pivot.x), billboard.size.y * pivot.y)
      add(billboard.anchor, shift, text, health, pixelOffset, barColor, priority, id)
    }

  private def add(point: Vec3, shift: Vec2, text: String, health: Option[Float], offset: Vec2, barColor: Color,
      priority: Int, id: Option[String]): Unit = {
    require(health.forall(!_.isNaN), "A health bar cannot be filled up to NaN")
    if(text.nonEmpty || health.nonEmpty)
      labels += Label(point, shift, text, health.map(clamp(_, 0f, 1f)), offset, barColor, priority, id)
  }

  /** Takes a snapshot of the submitted plates. Use a higher screen order for
    * HUD panels that should go over the plates.
    */
  def submit(context: GameContext, order: Int = 0): Unit = {
    val entries = labels.toVector
    if(entries.nonEmpty)
      context.global[Render2D].screen(order) { painter =>
        paint(painter, layout(context.world, painter.screenSize, entries))
      }
  }

  /** Resolve the same layout as [[submit]] now, for hit testing or custom
    * painters. Use the current framebuffer size after updating the camera.
    */
  def placements(world: World, viewportSize: Vec2): Vector[Placement] =
    layout(world, viewportSize, labels.toVector)

  /** Paint previously resolved placements with this group's theme. */
  def paint(painter: Painter2D, plates: Seq[Placement]): Unit = plates.foreach { plate =>
    val box = plate.box
    painter.rect(box.x, box.y, box.width, box.height, theme.panel)
    val textHeight = if(plate.text.nonEmpty) lineHeight else 0f
    if(plate.text.nonEmpty) {
      val textWidth = Text2D.width(plate.text, theme.textSize, bold = true)
      painter.text(plate.text, Vec2(box.x + (box.width - textWidth) / 2f, box.y + padding), theme.textSize, theme.text, bold = true)
    }
    plate.health.foreach { fraction =>
      val x = box.x + padding
      val y = box.y + padding + textHeight + (if(plate.text.nonEmpty) 3f else 0f)
      val w = box.width - 2f * padding
      painter.rect(x, y, w, barHeight, theme.disabled)
      painter.rect(x, y, w * fraction, barHeight, plate.barColor)
    }
  }

  private def layout(world: World, size: Vec2, entries: Vector[Label]): Vector[Placement] = {
    if(entries.isEmpty || !CameraViewport.validSize(size)) return Vector.empty
    ActiveCamera3D.find(world).toVector.flatMap { camera =>
      val matrix = camera.viewProjection(size)
      val pose = camera.spatial.globalMatrix
      val right = ActiveCamera3D.column(pose, 0).normalized
      val up = ActiveCamera3D.column(pose, 1).normalized
      val screen = UiBox(0f, 0f, size.x, size.y)
      val projected = entries.flatMap { entry =>
        val anchor = entry.point + right * entry.shift.x + up * entry.shift.y
        CameraViewport.project(matrix, size, anchor, clipSides = false).map(point => (entry, point))
      }
      val ordered = if(nudgeApart) projected.sortBy { case (entry, point) => (-entry.priority.toLong, point.depth) }
        else projected
      val placed = mutable.ArrayBuffer.from(avoid)
      ordered.flatMap { case (label, point) =>
        val textWidth = Text2D.width(label.text, theme.textSize, bold = true)
        val innerWidth = scala.math.max(textWidth, if(label.health.nonEmpty) barWidth else 0f)
        val textHeight = if(label.text.nonEmpty) lineHeight else 0f
        val gap = if(label.text.nonEmpty && label.health.nonEmpty) 3f else 0f
        val width = innerWidth + 2f * padding
        val height = textHeight + gap + label.health.fold(0f)(_ => barHeight) + 2f * padding
        val resting = UiBox(point.position.x + label.offset.x - width / 2f,
          point.position.y + label.offset.y - height, width, height)
        var box = resting
        if(nudgeApart && box.overlaps(screen)) {
          var next = aboveOverlaps(box, placed)
          while(next < box.y) {
            box = box.copy(y = next)
            next = aboveOverlaps(box, placed)
          }
        }
        Option.when(resting.overlaps(screen) && box.overlaps(screen) &&
          (if(nudgeApart) box.y >= 0f else !avoid.exists(box.overlaps))) {
          if(nudgeApart) placed += box
          Placement(label.id, label.text, label.health, label.barColor, point.position,
            box, box.intersect(screen), nudged = box.y != resting.y)
        }
      }
    }
  }

  private def aboveOverlaps(box: UiBox, placed: Iterable[UiBox]): Float =
    placed.iterator.filter(_.overlaps(box)).foldLeft(box.y) { (top, other) =>
      scala.math.min(top, other.y - box.height - 4f)
    }
}

object WorldLabels {
  /** A displayed plate in framebuffer pixels. `anchor` is the projected
    * point before its pixel offset and any nudging. Hit-test `clipped`, not `box`.
    */
  final case class Placement(id: Option[String], text: String, health: Option[Float], barColor: Color,
      anchor: Vec2, box: UiBox, clipped: UiBox, nudged: Boolean)
}
