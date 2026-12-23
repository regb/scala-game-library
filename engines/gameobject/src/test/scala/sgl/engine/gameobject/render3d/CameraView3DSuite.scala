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

  // A box in front of the camera of `makeCamera`, with its near side at a distance.
  private def boxAt(distance: Float): Box3 = Box3(Vec3(-0.5f, -0.5f, -distance - 0.2f), Vec3(0.5f, 0.5f, -distance))

  test("the nearest box under a point is picked, the first of those at the same distance") {
    val view = makeCamera().view(size)
    val boxes = Vector("far" -> boxAt(2.5f), "near" -> boxAt(2f), "same" -> boxAt(2f))
    val hit = view.pickBoxes(center, boxes)(_._2).get
    assert(hit.value._1 == "near" && hit.distance == 1f && near(hit.point, Vec3(0f, 0f, -2f)))
    assert(view.pickBoxes(center, boxes.reverse)(_._2).get.value._1 == "same")
    assert(view.pickBoxes(center, boxes.iterator)(_._2).contains(hit), "candidates that can be read once")
    assert(view.pickBoxes(Vec2(20.5f, 20.5f), boxes)(_._2).isEmpty, "beside the boxes")
    assert(view.pickBoxes(center, Vector.empty[Box3])(identity).isEmpty)
  }

  test("only what is between the near and far planes is picked") {
    val view = makeCamera().view(size)
    def picked(box: Box3) = view.pickBoxes(center, Vector(box))(identity).map(_.distance)
    assert(picked(boxAt(0.5f)).isEmpty, "before the near plane")
    assert(picked(Box3(Vec3(-1f, -1f, 1f), Vec3(1f, 1f, 2f))).isEmpty, "behind the camera")
    assert(picked(boxAt(0.9f)).contains(0f), "cut by the near plane")
    assert(picked(boxAt(2.9f)).exists(d => scala.math.abs(d - 1.9f) < 1e-5f), "cut by the far plane")
    assert(picked(boxAt(3.1f)).isEmpty, "past the far plane")

    // The far plane is flat: at the side of the screen a ray meets it further away.
    val wall = Box3(Vec3(-9f, -9f, -2.95f), Vec3(9f, 9f, -2.9f))
    val side = view.pickBoxes(Vec2(0.5f, 0.5f), Vector(wall))(identity).get
    assert(side.distance > 3f && scala.math.abs(side.point.z + 2.9f) < 1e-4f)
  }

  test("nothing is picked off the screen, or on one without area") {
    val view = makeCamera().view(size)
    val everywhere = Box3(Vec3.One * -9f, Vec3.One * 9f)
    def picks(view: CameraView3D, point: Vec2) = view.pickBoxes(point, Vector(everywhere))(identity).nonEmpty
    for(point <- Seq(Vec2(0f, 0f), Vec2(799.5f, 399.5f))) assert(picks(view, point), s"at $point")
    for(point <- Seq(Vec2(-0.5f, 200f), Vec2(800f, 200f), Vec2(400f, -0.5f), Vec2(400f, 400f), Vec2(Float.NaN, 200f)))
      assert(!picks(view, point), s"at $point")
    assert(!picks(makeCamera().view(Vec2(0f, 0f)), Vec2(0f, 0f)))
  }

  test("the caller can tell what a ray hits, as for a turned box") {
    val view = makeCamera().view(size)
    // A thin plank turned by 45 degrees around the direction of the camera.
    val placed = Transform3D(Vec3(0f, 0f, -2f), Quaternion.rotationZ(45f.toRadians), Vec3(2f, 0.2f, 0.2f))
    val box = Box3(Vec3.One * -0.5f, Vec3.One * 0.5f)
    def pick(point: Vec3) = view.pick(view.worldToScreen(point).get.position, Vector("plank" -> placed)) { (ray, plank) =>
      ray.transformed(plank._2.matrix.inverse).intersectAabb(box)
    }
    val hit = pick(Vec3(0.5f, 0.5f, -1.9f)).get
    assert(hit.value._1 == "plank" && near(hit.point, Vec3(0.5f, 0.5f, -1.9f)))
    assert(pick(Vec3(0.5f, 0f, -1.9f)).isEmpty && pick(Vec3(0.5f, -0.5f, -1.9f)).isEmpty)

    val ts = Vector(Float.NaN, -1f, Float.PositiveInfinity, 1f)
    assert(view.pick(center, ts)((_, t) => Some(t)).map(_.value).contains(1f), "hits that are not on the ray are left out")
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
