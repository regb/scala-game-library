package sgl.engine.gameobject.ui

import sgl.engine.gameobject.render2d.Painter2D
import sgl.ui.{Bounds, Drawing, Surface}

/** A widget that paints with the painter of the engine, for what a [[Surface]]
  * cannot do: baked drawings, effects, rotations, additive light. It is drawn in
  * its place among other widgets, and cut to its bounds.
  */
object PainterDrawing {
  /** @param paint given the painter, its bounds in pixels, and how many pixels a unit of the interface is */
  def apply(width: Float, height: Float)(paint: (Painter2D, Bounds, Float) => Unit): Drawing =
    Drawing(width, height) { (s: Surface, b: Bounds) =>
      s match {
        case p: PainterSurface =>
          val pixels = Bounds(b.x * p.scale, b.y * p.scale, b.width * p.scale, b.height * p.scale)
          s.clipped(b.x, b.y, b.width, b.height)(p.direct(paint(_, pixels, p.scale)))
        case other =>
          throw new IllegalStateException(s"A PainterDrawing is drawn on a PainterSurface, not on a ${other.getClass.getSimpleName}")
      }
    }
}
