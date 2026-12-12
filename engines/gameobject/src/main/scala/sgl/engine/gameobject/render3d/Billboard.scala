package sgl.engine.gameobject.render3d

import sgl.engine.gameobject.{Color, ComponentOf}
import sgl.engine.gameobject.render2d.Texture2D
import sgl.engine.gameobject.spatial3d.{GameObject3D, Spatial3D}
import sgl.geometry.{Rect, Vec2, Vec3}

/** An image that faces the screen, anchored at the position of its object in
  * the world: a standee on a board, a tree far away, a marker. Needs
  * [[Render3DModule]].
  *
  * `size` is its width and height in world units. The object and its parents
  * move it, but do not turn or scale it. Its texture is multiplied by `color`
  * and is not lit. It is one of the painted drawings of [[Render3D]]: meshes in
  * front of it hide it, and what is translucent in it blends.
  *
  * A billboard lies in a plane parallel to the screen, along the right and up
  * directions of the camera. So it leans back when the camera looks down
  * instead of standing upright on the ground: for that, a game draws its own
  * quads with `Render3D.painted`.
  */
final class Billboard(
    obj: GameObject3D,
    var texture: Texture2D,
    var size: Vec2,
    var color: Color = Color.White,
    var frame: Billboard.Frame = Billboard.Frame.Full
) extends ComponentOf(obj) with Rendered3D {
  val spatial: Spatial3D = obj.spatial

  /** Where it is anchored: the position of its object in the world. */
  def anchor: Vec3 = {
    val m = spatial.globalMatrix.values
    Vec3(m(12), m(13), m(14))
  }

  /** The rectangle of the screen it is drawn in, in the pixels of the view,
    * or None if it is not between the near and far planes. It may be partly
    * or wholly off the screen. It holds the transparent parts of the image too,
    * and whether something hides the billboard is not taken into account.
    */
  def screenBounds(view: CameraView3D): Option[Rect] = {
    val topLeft = frame.topLeft(anchor, view.right, view.up, size)
    val bottomRight = topLeft + view.right * size.x - view.up * size.y
    for(a <- view.worldToScreen(topLeft); b <- view.worldToScreen(bottomRight)) yield {
      val (p, q) = (a.position, b.position)
      Rect.fromBoundingBox(p.x min q.x, p.y min q.y, p.x max q.x, p.y max q.y)
    }
  }
}

object Billboard {
  /** The part of the texture a billboard shows, and the point of it that is
    * at the anchor.
    *
    * The corners are in coordinates of the texture, from (0, 0) at its top
    * left to (1, 1) at its bottom right, also when it is part of an atlas.
    * With `u0` greater than `u1` the image is mirrored. The pivot is in the
    * rectangle that is shown, from (0, 0) at its top left to (1, 1) at its
    * bottom right: the default is the middle of its bottom side, the feet of
    * a standee.
    */
  final case class Frame(u0: Float, v0: Float, u1: Float, v1: Float, pivot: Vec2 = Vec2(0.5f, 1f)) {
    require(Frame.within(u0) && Frame.within(v0) && Frame.within(u1) && Frame.within(v1) && u0 != u1 && v0 != v1,
      s"A frame from ($u0, $v0) to ($u1, $v1) is not a part of a texture")
    require(pivot.x.isFinite && pivot.y.isFinite, s"A frame cannot have its pivot at $pivot")

    private[render3d] def topLeft(at: Vec3, right: Vec3, up: Vec3, size: Vec2): Vec3 =
      at + up * (size.y * pivot.y) - right * (size.x * pivot.x)
  }

  object Frame {
    /** All of the texture, anchored at the middle of its bottom side. */
    val Full: Frame = Frame(0f, 0f, 1f, 1f)

    private def within(c: Float): Boolean = c >= 0f && c <= 1f
  }

  private[render3d] def paint(at: Vec3, texture: Texture2D, size: Vec2, color: Color, frame: Frame)
      (painter: Painter3D): Unit = {
    val a = frame.topLeft(at, painter.right, painter.up, size)
    val across = painter.right * size.x
    val d = a - painter.up * size.y
    painter.image(texture, a, a + across, d + across, d, frame.u0, frame.v0, frame.u1, frame.v1, color)
  }
}
