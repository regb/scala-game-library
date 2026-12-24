package sgl.engine.gameobject.render2d

import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}

import sgl.engine.gameobject.{ComponentOf, GameContext, GameSystem, Scope, ScreenSize, SystemId, TypedObject}
import sgl.engine.gameobject.spatial2d.Spatial2D
import sgl.geometry.Vec2

/** Moves the [[Camera2D]] of its object the way a player looks at a map: it
  * glides to where it is told to look and to the zoom it is told, zooms about a
  * point of the screen, follows a drag, and keeps what it shows within bounds.
  *
  * At zoom 1 the camera shows its [[baseView]], which is the viewport the
  * camera had when the rig was attached. A screen of another shape shows all of
  * it and more on one side, never stretched; at zoom 2 everything is twice as
  * large. So a game shows as much of its world on every screen, whatever its
  * size in pixels.
  *
  * The rig is told where to go by the game, at any time, and
  * [[Render2DModule]] moves it once a frame, in the PreRender stage: it glides,
  * moves the object, and sets the viewport of the camera for the screen of
  * that frame. The object must not have a parent. Until the first frame, the
  * screen is taken to have the shape of the base view.
  *
  * @param smoothing how quickly it glides: in `1 / smoothing` seconds, it
  *   covers about two thirds of the way left. `Float.PositiveInfinity` does not
  *   glide.
  */
final class CameraRig2D(
    obj: TypedObject[Spatial2D & Camera2D],
    var minZoom: Float = 0.1f,
    var maxZoom: Float = 10f,
    var smoothing: Float = 9f
) extends ComponentOf(obj) with Rendered2D {
  require(minZoom > 0f && minZoom <= maxZoom, s"Zooms go from more than 0 up, not from $minZoom to $maxZoom")

  private val camera = obj.get[Camera2D]
  private val spatial = obj.get[Spatial2D]

  /** What the camera shows at zoom 1, in world units: all of it is seen on any
    * screen. A game that wants a unit of the world to be as many pixels on
    * every screen sets it to the size of the screen.
    */
  var baseView: Vec2 = camera.viewportSize

  /** Added to where the camera is, and not to where it goes: to shake it. */
  var offset: Vec2 = Vec2(0f, 0f)

  /** The corners of what the camera may show. It never shows past them unless
    * the bounds are smaller than the view, which is then centered on them. A
    * side is open at an infinity, as all are at first.
    */
  var boundsMin: Vec2 = Vec2(Float.NegativeInfinity, Float.NegativeInfinity)
  var boundsMax: Vec2 = Vec2(Float.PositiveInfinity, Float.PositiveInfinity)

  private var screen: Vec2 = baseView
  private var target: Vec2 = spatial.local.position
  private var targetZoom: Float = clampZoom(1f)
  private var shown: Vec2 = target
  // The view glides in size as it does in place: by one over the zoom. A point
  // of the screen that a zoom keeps in place then stays there all the way.
  private var shownSpan: Float = 1f / targetZoom

  /** Where the middle of the screen is in the world, now, without the offset. */
  def position: Vec2 = shown
  /** The zoom now. */
  def zoom: Float = 1f / shownSpan
  /** Where it glides to. */
  def goal: Vec2 = target
  /** The zoom it glides to. */
  def goalZoom: Float = targetZoom
  /** The size of what the camera shows now, in world units. */
  @stainless.annotation.extern // sizes and zooms are far from the smallest and largest numbers
  def view: Vec2 = { screen * unitsPerPixel(shownSpan) }.ensuring(size => size.x > 0f && size.y > 0f)
  /** How many pixels of the screen a unit of the world takes, now. */
  def pixelsPerUnit: Float = 1f / unitsPerPixel(shownSpan)

  def lookAt(point: Vec2): Unit = target = point

  def zoomTo(zoom: Float): Unit = { StaticChecks.require(zoom > 0f); targetZoom = clampZoom(zoom) }

  /** Is where it glides to, at once. */
  def jump(): Unit = {
    settle()
    shown = target
    shownSpan = 1f / targetZoom
  }

  /** Moves where it is and where it goes, at once: for a world that goes around. */
  def shift(by: Vec2): Unit = {
    shown = shown + by
    target = target + by
  }

  /** Moves where it goes by that many pixels of the screen, as arrow keys do. */
  def pan(pixels: Vec2): Unit = target = target + pixels * unitsPerPixel(shownSpan)

  /** Follows a pointer that moved by that many pixels while holding the world,
    * at once: what was under it stays under it.
    */
  def drag(pixels: Vec2): Unit = shift(pixels * -unitsPerPixel(shownSpan))

  /** Zooms in by a factor, or out below 1, about a point of the screen: what
    * is under it stays under it, as with a mouse wheel or a pinch.
    */
  def zoomAbout(factor: Float, screenPoint: Vec2): Unit = {
    StaticChecks.require(factor > 0f)
    val before = unitsPerPixel(1f / targetZoom)
    targetZoom = clampZoom(targetZoom * factor)
    target = target + (screenPoint - screen * 0.5f) * (before - unitsPerPixel(1f / targetZoom))
  }

  /** The point of the world drawn at a pixel of the screen, now. */
  def screenToWorld(pixel: Vec2): Vec2 = (pixel - screen * 0.5f) * unitsPerPixel(shownSpan) + shown + offset

  /** The pixel of the screen where a point of the world is drawn, now. */
  def worldToScreen(point: Vec2): Vec2 = (point - shown - offset) * pixelsPerUnit + screen * 0.5f

  /** Glides for `dt` seconds, then moves the object and sets the viewport of
    * the camera for a screen of that size.
    */
  private[gameobject] def update(dt: Float, screenSize: Vec2): Unit = {
    if(spatial.parent.nonEmpty)
      throw new IllegalStateException(s"The object of a CameraRig2D cannot have a parent, and '${owner.name}' has one")
    if(screenSize.x > 0f && screenSize.y > 0f) screen = screenSize
    settle()
    val k = if(smoothing.isPosInfinity) 1f else 1f - scala.math.exp(-dt.toDouble * smoothing).toFloat
    shownSpan += (1f / targetZoom - shownSpan) * k
    shown = within(shown + (target - shown) * k, shownSpan)
    spatial.local = spatial.local.copy(position = shown + offset)
    camera.viewportSize = view
  }

  // All of the base view fits the screen, at a zoom of one over `span`.
  private def unitsPerPixel(span: Float): Float =
    scala.math.max(baseView.x / screen.x, baseView.y / screen.y) * span

  private def clampZoom(zoom: Float): Float = scala.math.max(minZoom, scala.math.min(maxZoom, zoom))

  // Where it goes is a zoom within the limits, and a view within the bounds at that zoom.
  private def settle(): Unit = {
    targetZoom = clampZoom(targetZoom)
    target = within(target, 1f / targetZoom)
  }

  private def within(center: Vec2, span: Float): Vec2 = {
    val half = screen * (unitsPerPixel(span) / 2f)
    Vec2(within(center.x, half.x, boundsMin.x, boundsMax.x), within(center.y, half.y, boundsMin.y, boundsMax.y))
  }

  private def within(center: Float, half: Float, low: Float, high: Float): Float =
    if(high - low <= 2f * half) (low + high) / 2f
    else scala.math.max(low + half, scala.math.min(high - half, center))
}

/** Moves every [[CameraRig2D]], once the game has told them where to go. */
object CameraRig2DSystem extends GameSystem {
  override val id: SystemId = SystemId("sgl.engine.gameobject.render2d.camera-rigs")

  override def run(context: GameContext)(using Scope): Unit = {
    val screen = context.global[ScreenSize].size
    context.world.index[CameraRig2D].foreach(_.update(context.dt, screen))
  }
}
