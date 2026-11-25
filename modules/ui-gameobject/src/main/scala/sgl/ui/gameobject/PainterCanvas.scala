package sgl.ui.gameobject

import sgl.engine.gameobject.render2d.Painter2D
import sgl.ui.{Canvas, Surface}

/** A widget that paints with the painter of the engine, for what a [[Surface]]
  * cannot do: baked drawings, effects, rotations, additive light. It is drawn in
  * its place among other widgets, and cut to its bounds.
  */
object PainterCanvas {
  /** @param paint given the painter, then the bounds in pixels, and how many of them a unit is */
  def apply(width: Float, height: Float, touch: (Float, Float, Float, Float) => Unit = null)(paint: (Painter2D, Float, Float, Float, Float, Float) => Unit): Canvas =
    Canvas(width, height, touch) { (s: Surface, x, y, w, h) =>
      s match {
        case p: PainterSurface => s.clipped(x, y, w, h)(p.direct(paint(_, x * p.scale, y * p.scale, w * p.scale, h * p.scale, p.scale)))
        case _ => ()
      }
    }
}
