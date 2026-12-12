package sgl.engine.gameobject.render3d

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.gameobject.World
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Box3, Quaternion, Vec2, Vec3}

class CameraView3DSuite extends AnyFunSuite {
  private val size = Vec2(800f, 400f)
  private val center = size * 0.5f

  private def near(a: Vec2, b: Vec2, tolerance: Float = 1e-3f): Boolean = (a - b).norm < tolerance
  private def near(a: Vec3, b: Vec3): Boolean = (a - b).length < 1e-4f

  // At the origin, looking down -Z, with a field of view of 90 degrees: at a
  // distance d it sees from -d to d up, and twice that across on this screen.
  private def makeCamera(): Camera3D = {
    val world = new World
    import world.given
    world.globals.set[Render3DModule.type](Render3DModule)
    world.spawn3D("Camera").attach(new Camera3D(_, 90f.toRadians, near = 1f, far = 3f)).get[Camera3D]
  }

  test("points of the world are shown at pixels from the top left, with their distance in front of the camera") {
    val view = makeCamera().view(size)
    assert(view.worldToScreen(Vec3(0f, 0f, -1f)).contains(ScreenPoint(center, 1f)))
    assert(view.worldToScreen(Vec3(0f, 0f, -3f)).contains(ScreenPoint(center, 3f)))
    val p = view.worldToScreen(Vec3(2f, 1f, -2f)).get
    assert(near(p.position, Vec2(600f, 100f)) && p.depth == 2f)

    val tall = makeCamera().view(Vec2(400f, 800f)).worldToScreen(Vec3(0.5f, 0f, -2f)).get
    assert(near(tall.position, Vec2(300f, 400f)))
  }

  test("only points between the near and far planes are shown, beside the screen included") {
    val view = makeCamera().view(size)
    val hidden = Seq(Vec3.Zero, Vec3.UnitZ, Vec3(0f, 0f, -0.5f), Vec3(0f, 0f, -4f), Vec3(5f, 0f, -4f))
    hidden.foreach(p => assert(view.worldToScreen(p).isEmpty, s"$p is not shown"))
    val beside = view.worldToScreen(Vec3(5f, 0f, -2f)).get
    assert(beside.position.x > size.x && near(beside.position, Vec2(900f, 200f)))
  }

  test("rays start on the near plane and come back to the point they were made from") {
    val view = makeCamera().view(size)
    val middle = view.screenRay(center)
    assert(near(middle.origin, Vec3(0f, 0f, -1f)) && near(middle.direction, Vec3(0f, 0f, -1f)))
    val corner = view.screenRay(Vec2(0f, 0f))
    assert(near(corner.origin, Vec3(-2f, 1f, -1f)))
    assert(scala.math.abs(corner.direction.length - 1f) < 1e-5f)
    for(point <- Seq(Vec2(0.5f, 0.5f), Vec2(799.5f, 399.5f), Vec2(175f, 290f), Vec2(-20f, 200f)))
      assert(near(view.worldToScreen(view.screenRay(point).at(1.5f)).get.position, point), s"at $point")
    intercept[IllegalArgumentException](view.screenRay(Vec2(Float.NaN, 0f)))
  }

  test("distances along a ray are from the near plane, not from the camera") {
    val ray = makeCamera().view(size).screenRay(center)
    assert(ray.intersectPlane(Vec3(0f, 0f, -2f), Vec3.UnitZ).contains(1f))
  }

  test("a box the near plane cuts is hit at the start of the ray, and one before it is missed") {
    val ray = makeCamera().view(size).screenRay(center)
    assert(ray.intersectAabb(Box3(Vec3(-1f, -1f, -1.5f), Vec3(1f, 1f, -0.5f))).contains(0f))
    assert(ray.intersectAabb(Box3(Vec3(-1f, -1f, -0.9f), Vec3(1f, 1f, 0.5f))).isEmpty)
  }

  test("a view keeps the camera as it was, and a new one follows it") {
    val camera = makeCamera()
    val before = camera.view(size)
    camera.spatial.local = Transform3D(position = Vec3(1f, 0f, 0f))
    camera.fovRadians = 60f.toRadians
    assert(before.worldToScreen(Vec3(0f, 0f, -2f)).get.position == center)
    assert(near(camera.view(size).worldToScreen(Vec3(1f, 0f, -2f)).get.position, center))
  }

  test("a parented and scaled camera projects and casts rays as it is drawn") {
    val world = new World
    import world.given
    world.globals.set[Render3DModule.type](Render3DModule)
    val rig = world.spawn3D("Rig", Transform3D(
      position = Vec3(4f, 2f, 3f), rotation = Quaternion.rotationY(90f.toRadians), scale = Vec3.One * 2f
    ))
    // Two units in front of the rig, which turns it to look down -X.
    val camera = world.spawn3D("Camera", Transform3D(position = Vec3(0f, 0f, 1f)))
      .attach(new Camera3D(_, 90f.toRadians, near = 1f, far = 20f)).childOf(rig).get[Camera3D]
    val view = camera.view(size)
    val middle = view.screenRay(center)
    // The camera is at (6, 2, 3), and its near plane is scaled with it.
    assert(near(middle.origin, Vec3(4f, 2f, 3f)) && near(middle.direction, Vec3(-1f, 0f, 0f)))
    assert(near(view.worldToScreen(Vec3(1f, 2f, 3f)).get.position, center))
    // A scale does not change where things are seen, only how far the camera sees.
    assert(view.worldToScreen(Vec3(-36f, 2f, 3f)).isEmpty && view.worldToScreen(Vec3(-32f, 2f, 3f)).nonEmpty)

    // The renderer draws with the same projection, a stretched one included.
    camera.spatial.local = camera.local.copy(scale = Vec3(1f, 3f, 0.5f))
    val stretched = camera.view(size)
    for(point <- Seq(Vec2(10.5f, 20.5f), center, Vec2(790f, 300f))) {
      val hit = stretched.screenRay(point).at(3f)
      assert(near(stretched.worldToScreen(hit).get.position, point), s"at $point")
      val clip = stretched.viewProjection.values
      def row(i: Int) = clip(i) * hit.x + clip(4 + i) * hit.y + clip(8 + i) * hit.z + clip(12 + i)
      val drawnAt = Vec2((1f + row(0) / row(3)) * 0.5f * size.x, (1f - row(1) / row(3)) * 0.5f * size.y)
      assert(near(drawnAt, point), s"drawn at $drawnAt instead of $point")
    }
  }

  test("a screen without area shows nothing, and its rays are the one the camera looks along") {
    for(size <- Seq(Vec2(800f, 0f), Vec2(0f, 0f), Vec2(Float.NaN, 400f))) {
      val view = makeCamera().view(size)
      assert(view.worldToScreen(Vec3(0f, 0f, -2f)).isEmpty)
      val ray = view.screenRay(Vec2(120f, 40f))
      assert(near(ray.origin, Vec3(0f, 0f, -1f)) && near(ray.direction, Vec3(0f, 0f, -1f)), s"$ray for $size")
    }
  }
}
