package sgl.engine.gameobject.render3d

import sgl.geometry.{Box3, Mat4, Ray3, Vec2, Vec3}

/** A point of the screen, and how far in front of the camera the point of the
  * world shown there is: its distance along the direction the camera looks,
  * from `near` to `far`.
  */
final case class ScreenPoint(position: Vec2, depth: Float)

/** What `CameraView3D.pick` found under a point of the screen: the `value`
  * that was hit, the `point` of the world where it was, and the `distance` of
  * that point from the start of the ray, on the near plane.
  */
final case class PickHit[+A](value: A, point: Vec3, distance: Float)

/** What a [[Camera3D]] shows on a screen of a given size, made by
  * `camera.view(screenSize)`. It goes between points of the world and points
  * of the screen, with the same projection the renderer draws with.
  *
  * It keeps the camera as it was when it was made: make one after the camera
  * moved, usually once a frame, and project with it as many points as needed.
  *
  * Points of the screen are in the pixels of
  * [[sgl.engine.gameobject.ScreenSize]], those of the framebuffer, from (0, 0)
  * at the top left corner of the screen to (width, height) at its bottom right
  * corner, with Y down. The middle of the pixel in column `i` and row `j` is
  * at (i + 0.5, j + 0.5).
  *
  * A screen without area, as a minimized window has, shows nothing:
  * `worldToScreen` is None, and every `screenRay` is the one the camera looks
  * along.
  */
final class CameraView3D private[render3d] (camera: Camera3D, val screenSize: Vec2) {
  private val near = camera.near
  private val far = camera.far
  // The camera's transform takes its own space, where it looks down -Z, to the world.
  private val placed = camera.spatial.globalMatrix.values
  // Half the height and half the width of what is seen at a distance of 1.
  private val halfHeight = scala.math.tan(camera.fovRadians / 2.0).toFloat
  // Whether the screen has an area. One that has none is as wide as high in
  // what follows, which nothing is asked of.
  private val shown = screenSize.x > 0f && screenSize.y > 0f && screenSize.x.isFinite && screenSize.y.isFinite
  private val aspect = if(shown) screenSize.x / screenSize.y else 1f
  private val halfWidth = halfHeight * aspect

  private[gameobject] val viewProjection: Mat4 =
    Mat4.perspective(camera.fovRadians, aspect, near, far) * camera.viewMatrix

  // The directions of the screen in the world, along which billboards lie.
  private[gameobject] val right: Vec3 = Vec3(placed(0), placed(1), placed(2)).normalized
  private[gameobject] val up: Vec3 = Vec3(placed(4), placed(5), placed(6)).normalized

  // How far in front of the camera a point is, behind it below 0. Painted
  // drawings are sorted by it.
  private[gameobject] def depth(point: Vec3): Float = CameraView3D.row(viewProjection.values, 3, point)

  /** Where a point of the world is shown on the screen, or None if it is not
    * between the near and far planes, behind the camera included. The
    * position is off the screen for a point beside what the camera shows.
    * Whether something hides the point is not taken into account.
    */
  def worldToScreen(point: Vec3): Option[ScreenPoint] = {
    val m = viewProjection.values
    val w = CameraView3D.row(m, 3, point)
    if(!shown || !(w >= near && w <= far)) None
    else {
      val x = CameraView3D.row(m, 0, point) / w
      val y = CameraView3D.row(m, 1, point) / w
      Some(ScreenPoint(Vec2((1f + x) * 0.5f * screenSize.x, (1f - y) * 0.5f * screenSize.y), w))
    }
  }

  /** The ray through a point of the screen, which may be off the screen. It
    * starts on the near plane, where nothing is hidden, and goes on past the
    * far plane. Its direction has unit length, so the hits of `Ray3` are
    * distances in the world from that start, not from the camera.
    */
  def screenRay(point: Vec2): Ray3 = {
    require(point.x.isFinite && point.y.isFinite, s"A point of the screen cannot be at $point")
    // Under the point, in the space of the camera, at a distance of 1.
    val x = if(shown) (2f * point.x / screenSize.x - 1f) * halfWidth else 0f
    val y = if(shown) (1f - 2f * point.y / screenSize.y) * halfHeight else 0f
    // Turned to the world, without the camera's position.
    def turned(row: Int): Float = placed(row) * x + placed(4 + row) * y - placed(8 + row)
    val direction = Vec3(turned(0), turned(1), turned(2))
    val eye = Vec3(placed(12), placed(13), placed(14))
    Ray3(eye + direction * near, direction.normalized)
  }

  /** The nearest of the candidates under a point of the screen, or None.
    *
    * `hit` tells where a ray meets a candidate, if it does, as the parameter
    * `t` of `ray.at(t)`, like the `intersect` methods of `Ray3`. The ray is
    * the `screenRay` of the point. For boxes along the axes of the world, use
    * [[pickBoxes]]. For a box in the space of an object, which may be turned:
    * {{{
    * view.pick(point, crates)((ray, crate) => ray.transformed(crate.globalMatrix.inverse).intersectAabb(box))
    * }}}
    *
    * Only what the camera can show is found: nothing under a point off the
    * screen, nor hits past the far plane. Of candidates hit at the same
    * distance, the first is taken. Only the candidates are looked at, so
    * another object may hide the one that is found.
    */
  def pick[A](point: Vec2, candidates: IterableOnce[A])(hit: (Ray3, A) => Option[Float]): Option[PickHit[A]] = {
    val onScreen = shown && point.x >= 0f && point.y >= 0f && point.x < screenSize.x && point.y < screenSize.y
    if(!onScreen) None
    else {
      val ray = screenRay(point)
      candidates.iterator.foldLeft(Option.empty[PickHit[A]]) { (nearest, candidate) =>
        hit(ray, candidate)
          .filter(t => t >= 0f && nearest.forall(t < _.distance))
          .map(t => PickHit(candidate, ray.at(t), t))
          .filter(found => depth(found.point) <= far)
          .orElse(nearest)
      }
    }
  }

  /** The nearest of the candidates whose `box`, along the axes of the world,
    * is under a point of the screen, or None. See [[pick]].
    */
  def pickBoxes[A](point: Vec2, candidates: IterableOnce[A])(box: A => Box3): Option[PickHit[A]] =
    pick(point, candidates)((ray, candidate) => ray.intersectAabb(box(candidate)))
}

private object CameraView3D {
  def row(m: Array[Float], row: Int, p: Vec3): Float =
    m(row) * p.x + m(4 + row) * p.y + m(8 + row) * p.z + m(12 + row)
}
