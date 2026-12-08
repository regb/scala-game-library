package sgl.engine.gameobject.render3d

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.gameobject.World
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Quaternion, Vec2, Vec3}

class CameraViewportSuite extends AnyFunSuite {
  private val size = Vec2(800f, 400f)
  private val center = size * 0.5f

  private def makeCamera(): Camera3D = {
    val world = new World
    import world.given
    world.globals.set[Render3DModule.type](Render3DModule)
    world.spawn3D("Camera").attach(new Camera3D(_, 90f.toRadians, near = 1f, far = 3f)).get[Camera3D]
  }

  test("perspective projection uses top-left viewport pixels and normalized depth") {
    val camera = makeCamera()
    assert(camera.worldToViewport(Vec3(0f, 0f, -1f), size).contains(ViewportPoint(center, 0f)))
    assert(camera.worldToViewport(Vec3(0f, 0f, -3f), size).contains(ViewportPoint(center, 1f)))
    val p = camera.worldToViewport(Vec3(2f, 1f, -2f), size).get
    assert((p.position - Vec2(600f, 100f)).norm < 1e-4f)
    assert(scala.math.abs(p.depth - 0.75f) < 1e-5f)

    val tall = camera.worldToViewport(Vec3(0.5f, 0f, -2f), Vec2(400f, 800f)).get
    assert((tall.position - Vec2(300f, 400f)).norm < 1e-4f)
  }

  test("projection rejects points behind the eye or outside any clip plane") {
    val camera = makeCamera()
    val clipped = Seq(
      Vec3.Zero, Vec3.UnitZ,
      Vec3(0f, 0f, -0.5f), Vec3(0f, 0f, -4f),
      Vec3(5f, 0f, -2f), Vec3(-5f, 0f, -2f),
      Vec3(0f, 3f, -2f), Vec3(0f, -3f, -2f)
    )
    clipped.foreach(p => assert(camera.worldToViewport(p, size).isEmpty, s"$p should be clipped"))
    assert(camera.worldToViewport(Vec3(0f, 0f, -2f), Vec2(0f, 400f)).isEmpty)

    val matrix = camera.viewProjection(size)
    assert(CameraViewport.project(matrix, size, Vec3(5f, 0f, -2f), clipSides = false).get.position.x > size.x)
    assert(CameraViewport.project(matrix, size, Vec3(5f, 0f, -4f), clipSides = false).isEmpty)
  }

  test("rays start on the near plane and point into the scene") {
    val camera = makeCamera()
    val centerRay = camera.viewportRay(center.x, center.y, size)
    assert((centerRay.origin - Vec3(0f, 0f, -1f)).length < 1e-5f)
    assert((centerRay.direction - Vec3(0f, 0f, -1f)).length < 1e-5f)
    val cornerRay = camera.viewportRay(0f, 0f, size)
    assert((cornerRay.origin - Vec3(-2f, 1f, -1f)).length < 1e-5f)
    assert(scala.math.abs(cornerRay.direction.length - 1f) < 1e-5f)
    val offscreenRay = camera.viewportRay(-20f, center.y, size)
    assert(offscreenRay.direction.x < cornerRay.direction.x)
    intercept[IllegalArgumentException] {
      camera.viewportRay(0f, 0f, Vec2(800f, 0f))
    }
  }

  test("box picking returns the nearest in-range hit and keeps candidate order on ties") {
    val camera = makeCamera()
    def at(z: Float): Bounds3D = Bounds3D(Vec3(-1f, -1f, z - 0.2f), Vec3(1f, 1f, z))
    val boxes = Vector("back" -> at(-2.5f), "front" -> at(-2f), "tied" -> at(-2f))
    assert(camera.pickBoxes(center, size, boxes)(_._2).contains(BoxHit(boxes(1), Vec3(0f, 0f, -2f), 1f)))
    assert(camera.pickBoxes(center, size, Vector(at(-4f)))(identity).isEmpty)
    assert(camera.pickBoxes(Vec2(0f, 0f), size, boxes)(_._2).isEmpty)
    assert(camera.pickBoxes(Vec2(-1f, center.y), size, boxes)(_._2).isEmpty)
    assert(camera.pickBoxes(center, Vec2(800f, 0f), boxes)(_._2).isEmpty)
  }

  test("projection and rays use the camera's current FOV and parent transform") {
    val world = new World
    import world.given
    world.globals.set[Render3DModule.type](Render3DModule)
    val rig = world.spawn3D("Rig", Transform3D(
      position = Vec3(4f, 2f, 3f), rotation = Quaternion.rotationY(90f.toRadians)
    ))
    val camera = world.spawn3D("Camera", Transform3D(position = Vec3(0f, 0f, 2f)))
      .attach(new Camera3D(_, 90f.toRadians, near = 1f, far = 20f)).childOf(rig).get[Camera3D]
    val ray = camera.viewportRay(center.x, center.y, size)
    assert((ray.origin - Vec3(5f, 2f, 3f)).length < 1e-5f)
    assert((ray.direction - Vec3(-1f, 0f, 0f)).length < 1e-5f)
    val target = Vec3(1f, 2f, 3f)
    assert((camera.worldToViewport(target, size).get.position - center).norm < 1e-4f)

    camera.fovRadians = 55f.toRadians
    rig.spatial.local = rig.local.copy(position = Vec3(8f, 2f, 4f))
    val p = Vec2(175f, 290f)
    val moved = camera.viewportRay(p.x, p.y, size)
    assert((camera.worldToViewport(moved.at(5f), size).get.position - p).norm < 1e-3f)
    assert((camera.worldToViewport(target, size).get.position - center).norm > 10f)
  }
}
