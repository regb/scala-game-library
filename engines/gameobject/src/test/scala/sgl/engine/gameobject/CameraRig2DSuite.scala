package sgl.engine.gameobject

import org.scalatest.funsuite.AnyFunSuite
import sgl.engine.gameobject.render2d.{Camera2D, CameraRig2D, Render2DModule}
import sgl.engine.gameobject.spatial2d._
import sgl.geometry.Vec2

class CameraRig2DSuite extends AnyFunSuite {
  private val Screen = Vec2(800f, 600f)

  private def rig(
      smoothing: Float = Float.PositiveInfinity,
      at: Vec2 = Vec2(0f, 0f),
      minZoom: Float = 0.5f,
      maxZoom: Float = 4f
  ): (CameraRig2D, Camera2D, GameObject2D) = {
    val world = new World
    world.globals.set[Render2DModule.type](Render2DModule)
    val obj = world.spawn2D("camera", Transform2D(at))(using world.globalScope)
      .attach(new Camera2D(_, Vec2(800f, 600f)))
      .attach(new CameraRig2D(_, minZoom = minZoom, maxZoom = maxZoom, smoothing = smoothing))
    (obj.get[CameraRig2D], obj.get[Camera2D], obj)
  }

  private def near(a: Vec2, b: Vec2, by: Float = 1e-3f): Boolean = scala.math.abs(a.x - b.x) < by && scala.math.abs(a.y - b.y) < by

  test("it moves its object and sets the viewport of its camera") {
    val (r, camera, obj) = rig(at = Vec2(5f, 6f))
    assert(r.position == Vec2(5f, 6f) && r.zoom == 1f)
    r.lookAt(Vec2(100f, 50f))
    r.zoomTo(2f)
    r.update(1f / 60f, Screen)
    assert(obj.local.position == Vec2(100f, 50f))
    assert(camera.viewportSize == Vec2(400f, 300f) && r.view == Vec2(400f, 300f))
    assert(r.pixelsPerUnit == 2f)
    // The camera and the rig agree on what is where.
    val pixel = Vec2(600f, 100f)
    assert(near(camera.screenToWorld(pixel, Screen), r.screenToWorld(pixel)))
    assert(near(r.worldToScreen(r.screenToWorld(pixel)), pixel))
  }

  test("every screen shows all of the base view, and more on one side if it has another shape") {
    val (r, camera, _) = rig()
    r.update(0f, Vec2(1600f, 1200f))
    assert(camera.viewportSize == Vec2(800f, 600f), "as much of the world with four times the pixels")
    assert(r.pixelsPerUnit == 2f)
    r.update(0f, Vec2(1600f, 600f))
    assert(camera.viewportSize == Vec2(1600f, 600f), "wider: more on the sides")
    r.update(0f, Vec2(400f, 600f))
    assert(camera.viewportSize == Vec2(800f, 1200f), "narrower: more above and below")
    assert(r.pixelsPerUnit == 0.5f)

    // A unit of the world as many pixels on every screen, for a game that wants it.
    r.baseView = Vec2(400f, 600f)
    r.update(0f, Vec2(400f, 600f))
    assert(camera.viewportSize == Vec2(400f, 600f) && r.pixelsPerUnit == 1f)
    r.update(0f, Vec2(0f, 0f))
    assert(camera.viewportSize == Vec2(400f, 600f), "a window of no size, when minimized, changes nothing")
  }

  test("it starts where its object is, at the zoom nearest to 1 that it may have") {
    val (r, camera, _) = rig(smoothing = 2f, minZoom = 2f)
    assert(r.zoom == 2f && r.goalZoom == 2f)
    r.update(0.1f, Screen)
    assert(camera.viewportSize == Vec2(400f, 300f), "without gliding there")
  }

  test("it glides to where it goes, faster with more smoothing") {
    val (slow, _, _) = rig(smoothing = 2f)
    val (fast, _, _) = rig(smoothing = 20f)
    for(r <- Seq(slow, fast)) {
      r.lookAt(Vec2(100f, 0f))
      r.zoomTo(3f)
      r.update(0.1f, Screen)
    }
    assert(slow.position.x > 0f && slow.position.x < fast.position.x && fast.position.x < 100f)
    assert(slow.zoom > 1f && slow.zoom < fast.zoom && fast.zoom < 3f)
    // The part of the way left that it covers is 1 - e^(-smoothing * dt), for
    // the place and for the size of the view alike.
    val covered = 1f - scala.math.exp(-0.2).toFloat
    assert(scala.math.abs(slow.position.x - 100f * covered) < 1e-3f)
    assert(scala.math.abs(slow.view.x - (800f + (800f / 3f - 800f) * covered)) < 1e-2f)
    for(_ <- 0 until 600) slow.update(1f / 60f, Screen)
    assert(near(slow.position, Vec2(100f, 0f)) && scala.math.abs(slow.zoom - 3f) < 1e-3f)

    val (r, _, obj) = rig(smoothing = 2f)
    r.lookAt(Vec2(40f, 30f))
    r.jump()
    assert(r.position == Vec2(40f, 30f))
    r.update(1f / 60f, Screen)
    assert(obj.local.position == Vec2(40f, 30f))
  }

  test("zooming about a point of the screen keeps what is under it, all the way there") {
    val (r, _, _) = rig(smoothing = 9f)
    r.update(0f, Screen)
    val pointer = Vec2(700f, 150f)
    val under = r.screenToWorld(pointer)
    r.zoomAbout(2f, pointer)
    for(frame <- 0 until 120) {
      r.update(1f / 60f, Screen)
      // Another notch of the wheel while it glides.
      if(frame == 5) r.zoomAbout(1.5f, pointer)
      assert(near(r.screenToWorld(pointer), under, by = 0.05f), s"at frame $frame, zoom ${r.zoom}")
    }
    assert(scala.math.abs(r.zoom - 3f) < 1e-3f)
    r.zoomAbout(100f, pointer)
    assert(r.goalZoom == 4f, "no further than the largest zoom")
    r.zoomTo(0.01f)
    assert(r.goalZoom == 0.5f)
  }

  test("a drag keeps what was held under the pointer, a pan moves by pixels of the screen") {
    val (r, _, _) = rig(smoothing = 2f)
    r.zoomTo(2f)
    r.jump()
    r.update(0f, Screen)
    val held = r.screenToWorld(Vec2(300f, 300f))
    r.drag(Vec2(50f, -20f))
    assert(near(r.screenToWorld(Vec2(350f, 280f)), held), "at once, without gliding")
    assert(r.goal == r.position)
    r.pan(Vec2(100f, 0f))
    assert(near(r.goal, r.position + Vec2(50f, 0f)))
  }

  test("what it shows stays within its bounds, and is centered on bounds smaller than it") {
    val (r, _, _) = rig()
    r.boundsMin = Vec2(0f, 0f)
    r.boundsMax = Vec2(2000f, 1000f)
    r.lookAt(Vec2(-500f, 900f))
    r.update(0f, Screen)
    assert(r.position == Vec2(400f, 700f))
    r.drag(Vec2(300f, 0f))
    r.update(0f, Screen)
    assert(r.position == Vec2(400f, 700f), "a drag stops at the edge")
    r.zoomTo(0.5f)
    r.update(0f, Screen)
    assert(r.position == Vec2(800f, 500f), "taller than the bounds: in their middle")
    r.boundsMax = Vec2(Float.PositiveInfinity, 1000f)
    r.lookAt(Vec2(1e6f, 500f))
    r.update(0f, Screen)
    assert(r.position == Vec2(1e6f, 500f), "a side at an infinity is open")
  }

  test("it does not show past its bounds while it glides out of a corner") {
    val (r, camera, obj) = rig(smoothing = 4f)
    r.boundsMin = Vec2(0f, 0f)
    r.boundsMax = Vec2(2000f, 1500f)
    r.zoomTo(4f)
    r.lookAt(Vec2(0f, 0f))
    r.jump()
    r.update(0f, Screen)
    assert(r.position == Vec2(100f, 75f))
    r.zoomTo(1f)
    for(frame <- 0 until 120) {
      r.update(1f / 60f, Screen)
      val corner = obj.local.position - camera.viewportSize * 0.5f
      assert(corner.x >= -1e-3f && corner.y >= -1e-3f, s"at frame $frame")
    }
    assert(near(r.position, Vec2(400f, 300f), by = 0.5f))
  }

  test("an offset shakes the camera without moving where it goes, and a shift moves both") {
    val (r, camera, obj) = rig()
    r.lookAt(Vec2(10f, 10f))
    r.offset = Vec2(3f, -2f)
    r.update(0f, Screen)
    assert(obj.local.position == Vec2(13f, 8f) && r.position == Vec2(10f, 10f))
    assert(near(camera.screenToWorld(Vec2(0f, 0f), Screen), r.screenToWorld(Vec2(0f, 0f))), "what is drawn at a pixel, shaken")
    r.shift(Vec2(1000f, 0f))
    assert(r.position == Vec2(1010f, 10f) && r.goal == Vec2(1010f, 10f))
  }

  test("its object cannot have a parent") {
    val world = new World
    world.globals.set[Render2DModule.type](Render2DModule)
    val parent = world.spawn2D("parent")(using world.globalScope)
    val obj = world.spawn2D("camera")(using world.globalScope)
      .attach(new Camera2D(_, Vec2(800f, 600f)))
      .attach(new CameraRig2D(_))
    obj.setParent(parent)
    val r = obj.get[CameraRig2D]
    assert(intercept[IllegalStateException](r.update(0f, Screen)).getMessage.contains("parent"))
  }
}
