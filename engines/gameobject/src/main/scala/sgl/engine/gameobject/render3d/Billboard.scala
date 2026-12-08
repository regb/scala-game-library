package sgl.engine.gameobject.render3d

import sgl.engine.gameobject.{Color, ComponentOf, World}
import sgl.engine.gameobject.extras.UiBox
import sgl.engine.gameobject.render2d.Texture2D
import sgl.engine.gameobject.spatial3d.GameObject3D
import sgl.geometry.{Mat4, Vec2, Vec3}

/** A camera-facing image anchored at the object's world position. By default
  * the anchor is its bottom center. The object and its parents move the anchor,
  * but do not turn or scale the
  * image. `size` is width and height in world units. Billboards draw their
  * texture and tint without shading. Opaque meshes can hide them.
  * Needs [[Render3DModule]].
  */
final class Billboard(
    obj: GameObject3D,
    var texture: Texture2D,
    var size: Vec2,
    var color: Color = Color.White,
    var visible: Boolean = true,
    var frame: Billboard.Frame = Billboard.Frame.Full
) extends ComponentOf(obj) with Rendered3D {
  def anchor: Vec3 = ActiveCamera3D.column(obj.globalMatrix, 3)

  /** The displayed quad and its viewport intersection, in framebuffer pixels.
    * Returns None if hidden, empty or outside the camera frustum. The bounds
    * use the same crop pivot and camera axes as drawing and picking. They do
    * not account for transparent texels, mesh occlusion or the HUD. Pass the
    * camera and viewport used to draw this frame.
    */
  def projectedBounds(camera: Camera3D, viewportSize: Vec2): Option[Billboard.ProjectedBounds] =
    Billboard.View(camera, viewportSize).flatMap(_.project(this))
}

object Billboard {
  /** A crop in normalized coordinates of the Texture2D, not its atlas page.
    * Swap u0 and u1 to mirror it. The pivot is in the displayed rectangle
    * after cropping/flipping, measured from top left. (0.5, 1) is bottom center.
    */
  final case class Frame(u0: Float, v0: Float, u1: Float, v1: Float, pivot: Vec2 = Vec2(0.5f, 1f)) {
    require(Vector(u0, v0, u1, v1).forall(v => v >= 0f && v <= 1f) && u0 != u1 && v0 != v1,
      "Billboard UVs must enclose a nonempty region of the texture")
    require(pivot.x.isFinite && pivot.y.isFinite, "Billboard pivot must be finite")

    private[render3d] def top(at: Vec3, up: Vec3, height: Float): Vec3 =
      at + up * (height * pivot.y)

    private[render3d] def topLeft(at: Vec3, right: Vec3, up: Vec3, size: Vec2): Vec3 =
      top(at, up, size.y) - right * (size.x * pivot.x)
  }

  object Frame {
    val Full: Frame = Frame(0f, 0f, 1f, 1f)
  }

  /** The whole quad, its viewport intersection and camera depth (0 near, 1 far). */
  final case class ProjectedBounds(bounds: UiBox, clipped: UiBox, depth: Float)

  private final class View(matrix: Mat4, size: Vec2, right: Vec3, up: Vec3) {
    private val screen = UiBox(0f, 0f, size.x, size.y)

    def project(billboard: Billboard): Option[ProjectedBounds] = {
      if(!billboard.visible || !hasArea(billboard.size)) return None
      val at = billboard.anchor
      val a = billboard.frame.topLeft(at, right, up, billboard.size)
      val c = a + right * billboard.size.x - up * billboard.size.y
      for {
        anchor <- CameraViewport.project(matrix, size, at, clipSides = false)
        topLeft <- CameraViewport.project(matrix, size, a, clipSides = false)
        bottomRight <- CameraViewport.project(matrix, size, c, clipSides = false)
        width = bottomRight.position.x - topLeft.position.x
        height = bottomRight.position.y - topLeft.position.y
        if width.isFinite && height.isFinite && width > 0f && height > 0f
        box = UiBox(topLeft.position.x, topLeft.position.y, width, height)
        if box.overlaps(screen)
      } yield ProjectedBounds(box, box.intersect(screen), anchor.depth)
    }

    def sortDepth(billboard: Billboard): Float = ActiveCamera3D.depth(matrix, billboard.anchor)
  }

  private object View {
    def apply(camera: Camera3D, size: Vec2): Option[View] = Option.when(CameraViewport.validSize(size)) {
      val placed = camera.spatial.globalMatrix
      new View(camera.viewProjection(size), size, ActiveCamera3D.column(placed, 0).normalized,
        ActiveCamera3D.column(placed, 1).normalized)
    }
  }

  /** The frontmost visible component whose projected quad contains the screen
    * point. At equal depth the last attached billboard wins. This is a bounds
    * test; it does not check texture alpha or occlusion by meshes. Test the
    * HUD first if it can cover the board.
    */
  def pick(world: World, viewportSize: Vec2, point: Vec2): Option[Billboard] = {
    if(!(point.x >= 0f && point.x < viewportSize.x && point.y >= 0f && point.y < viewportSize.y)) return None

    ActiveCamera3D.find(world).flatMap(View(_, viewportSize)).flatMap { view =>
      var bestDepth = Float.PositiveInfinity
      var best: Option[Billboard] = None
      world.index[Billboard].foreach { billboard =>
        view.project(billboard).foreach { projected =>
          if(projected.clipped.contains(point)) {
            val depth = view.sortDepth(billboard)
            if(depth <= bestDepth) {
              bestDepth = depth
              best = Some(billboard)
            }
          }
        }
      }
      best
    }
  }

  private[gameobject] def hasArea(size: Vec2): Boolean =
    size.x > 0f && size.y > 0f && size.x.isFinite && size.y.isFinite

  private[gameobject] def paint(at: Vec3, texture: Texture2D, size: Vec2, color: Color, frame: Frame)
      (painter: Painter3D): Unit = {
    val a = frame.topLeft(at, painter.right, painter.up, size)
    val r = painter.right * size.x
    val d = a - painter.up * size.y
    painter.image(texture, a, a + r, d + r, d, frame.u0, frame.v0, frame.u1, frame.v1, color)
  }
}
