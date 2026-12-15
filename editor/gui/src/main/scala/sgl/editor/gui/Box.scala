package sgl.editor.gui

import sgl.geometry.Vec2

/** A rectangle of the screen, in pixels from the top left, along its axes.
  *
  * Every widget occupies one. It is a plain value, made anew each frame.
  */
final case class Box(x: Float, y: Float, width: Float, height: Float) {
  def right: Float = x + width
  def bottom: Float = y + height
  def centerX: Float = x + width / 2f
  def centerY: Float = y + height / 2f

  def isEmpty: Boolean = width <= 0f || height <= 0f

  /** Whether a point is inside; the right and bottom edges are outside, so
    * boxes side by side never both contain a point.
    */
  def contains(px: Float, py: Float): Boolean = px >= x && py >= y && px < x + width && py < y + height
  def contains(p: Vec2): Boolean = contains(p.x, p.y)

  /** What is left without a border of that width on every side. */
  def inset(by: Float): Box = inset(by, by)

  def inset(horizontal: Float, vertical: Float): Box =
    Box(x + horizontal, y + vertical, (width - 2 * horizontal).max(0f), (height - 2 * vertical).max(0f))

  /** The part of this box that is also in `other`, empty if none. */
  def intersect(other: Box): Box = {
    val left = x.max(other.x)
    val top = y.max(other.y)
    val r = right.min(other.right)
    val b = bottom.min(other.bottom)
    Box(left, top, (r - left).max(0f), (b - top).max(0f))
  }

  def overlaps(other: Box): Boolean =
    x < other.right && other.x < right && y < other.bottom && other.y < bottom

  /** The leftmost `w` pixels, and what is right of them. */
  def leftPart(w: Float): Box = Box(x, y, w.min(width).max(0f), height)
  def rightPart(w: Float): Box = Box(right - w.min(width).max(0f), y, w.min(width).max(0f), height)
  def topPart(h: Float): Box = Box(x, y, width, h.min(height).max(0f))
  def bottomPart(h: Float): Box = Box(x, bottom - h.min(height).max(0f), width, h.min(height).max(0f))
  def withoutLeft(w: Float): Box = Box(x + w.min(width), y, (width - w).max(0f), height)
  def withoutRight(w: Float): Box = Box(x, y, (width - w).max(0f), height)
  def withoutTop(h: Float): Box = Box(x, y + h.min(height), width, (height - h).max(0f))
  def withoutBottom(h: Float): Box = Box(x, y, width, (height - h).max(0f))

  def translate(dx: Float, dy: Float): Box = Box(x + dx, y + dy, width, height)

  def position: Vec2 = Vec2(x, y)
  def size: Vec2 = Vec2(width, height)
}

object Box {
  val Empty: Box = Box(0f, 0f, 0f, 0f)
}
