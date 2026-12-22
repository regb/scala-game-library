package sgl

import stainless.lang.StaticChecks._

/** Immutable distances from the edges of a region, in pixels.
  *
  * Unlike the mutable geometry types in sgl.geometry, Insets never change after
  * construction, so passing an instance across the provider boundary or
  * caching it is always safe.
  *
  * Each distance is between 0 and [[Insets.Max]]. Stainless checks it in the
  * verified code; the platform backends are trusted to respect it.
  */
final case class Insets(left: Int, top: Int, right: Int, bottom: Int) {
  require(
    0 <= left && left <= Insets.Max && 0 <= top && top <= Insets.Max &&
    0 <= right && right <= Insets.Max && 0 <= bottom && bottom <= Insets.Max
  )

  /** Total space reserved along the horizontal axis. */
  def horizontal: Int = {
    left + right
  }.ensuring(res => left <= res && right <= res && res <= 2 * Insets.Max)

  /** Total space reserved along the vertical axis. */
  def vertical: Int = {
    top + bottom
  }.ensuring(res => top <= res && bottom <= res && res <= 2 * Insets.Max)
}

object Insets {

  /** The largest distance, in pixels: far beyond any screen, and small enough
    * that sums of distances do not overflow. */
  final val Max = 1048576

  /** Insets reserving no space at all. */
  val Zero: Insets = Insets(0, 0, 0, 0)
}
