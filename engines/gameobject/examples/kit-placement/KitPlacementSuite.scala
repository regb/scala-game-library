package sgl.engine.gameobject.kit

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.desktop.DesktopFrameIO
import sgl.engine.gameobject.*
import sgl.engine.gameobject.opengl.OpenGLRenderer
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.render3d.GlbModel.{Fit, MaterialOverride, Pivot}
import sgl.engine.gameobject.spatial3d.*
import sgl.examples.gameobject.kit.core
import sgl.geometry.{Mat4, Quaternion, Vec2, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

class KitPlacementSuite extends AnyFunSuite {
  private class App extends HeadlessOpenGLApp
      with core.AbstractApp
      with core.GeneratedAssetsProvider
      with DesktopSystemProvider
      with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 720)
    var roomReady = false
    private var roomCamera: Camera3D = _
    def roomPixel(p: Vec3): Vec2 = roomCamera.worldToViewport(p, Vec2(1280f, 720f)).get.position

    override protected def placeRoom(context: GameContext, kit: core.Kit)(using Scope): Unit = {
      val renderer = context.engine.renderer.asInstanceOf[OpenGLRenderer]
      val uploads = renderer.uploadedMeshCount
      assert(uploads == 10, "two parts per room piece and four per prop")
      super.placeRoom(context, kit)
      roomCamera = context.world.index[Camera3D].iterator.next()
      val renderers = context.world.index[MeshRenderer].iterator.toVector
      assert(renderers.size == (30 + 14 + 4) * 2 + 2 * 4)
      assert(renderers.map(_.mesh).distinct.size == uploads)
      assert(renderer.uploadedMeshCount == uploads, "placing the room must not upload any mesh")
      checkPlacement(context, kit)
      assert(renderer.uploadedMeshCount == uploads, "repeated instances must not upload any mesh either")
      roomReady = true
    }
  }

  test("fits a modular room, reuses its uploads, and renders the placed kit") {
    val app = new App
    app.start()
    try {
      awaitRoom(app)
      val medium = capture(app)
      assert((medium.width, medium.height) == (1280, 720))
      save(medium, "kit-room")
      app.Controller.keyDown(Input.Keys.L)
      app.Controller.keyUp(Input.Keys.L)
      val frame = capture(app)
      save(frame, "kit-room-low")
      val swatchCool = rgb(frame, app.roomPixel(Vec3(-2.5f, 0f, 2.2f)))
      val swatchWarm = rgb(frame, app.roomPixel(Vec3(-1.5f, 0f, 2.2f)))
      val side = rgb(frame, app.roomPixel(Vec3(-1.5f, -0.07f, 2.46333f)))
      assert(swatchCool(2) > swatchCool(0) + 25 && swatchWarm(0) > swatchWarm(2) + 25,
        s"expected two swatches on one uploaded floor, got $swatchCool and $swatchWarm")
      assert(side(0) > side(2) + 12 && side.sum < swatchWarm.sum, s"expected the textured side band, got $side")
      val shadowPixels = frame.rgba.indices.by(4).count(i => i > frame.width * 110 * 4 &&
        (frame.rgba(i) & 255) - (medium.rgba(i) & 255) > 24)
      assert(shadowPixels > 500, s"expected visible cast shadows, got $shadowPixels darker pixels")
      app.Controller.keyDown(Input.Keys.M)
      app.Controller.keyUp(Input.Keys.M)
      assert(java.util.Arrays.equals(medium.rgba, capture(app).rgba), "Medium restores the original render")
      var warm = 0
      var green = 0
      var brass = 0
      for(i <- frame.rgba.indices by 4) {
        val r = frame.rgba(i) & 255
        val g = frame.rgba(i + 1) & 255
        val b = frame.rgba(i + 2) & 255
        if(r > 90 && r > 1.25 * g && g > 1.22 * b) warm += 1
        if(g > 70 && g > 1.25 * r && g > 1.17 * b) green += 1
        val x = (i / 4) % frame.width
        if(x > frame.width / 2 && r > 150 && g > 2 * b && r > 1.1 * g) brass += 1
      }
      assert(warm > 500, s"expected the wooden chest, saw $warm warm pixels")
      assert(green > 500, s"expected the tinted chest, saw $green green pixels")
      assert(brass > 20, s"expected the textured brass latch on the right, saw $brass pixels")
    } finally app.stop()
  }

  test("fitted instances cast and receive shadows") {
    val app = new LitRoom
    app.start()
    try {
      awaitRoom(app)
      val shadow = app.sun.shadows
      val lit = capture(app)
      app.sun.shadows = None
      val noShadow = capture(app)
      val underShadow = app.project(Vec3(0f, 0f, 0.9f))
      val outsideShadow = app.project(Vec3(-1.2f, 0f, 0.9f))
      assert(rgb(noShadow, underShadow).sum - rgb(lit, underShadow).sum > 90,
        "the instanced pillar should cast a shadow on the instanced floor")
      assert(rgb(noShadow, outsideShadow) == rgb(lit, outsideShadow))
      app.sun.shadows = shadow
      assert(rgb(capture(app), underShadow) == rgb(lit, underShadow))
      app.sun.active = false
      assert(rgb(lit, outsideShadow).sum - rgb(capture(app), outsideShadow).sum > 90,
        "the sun should light the instanced floor outside the shadow")

    } finally app.stop()
  }

  private final class LitRoom extends App {
    private var camera: Camera3D = _
    var sun: DirectionalLight3D = _

    def project(p: Vec3): Vec2 = camera.worldToViewport(p, Vec2(1280f, 720f)).get.position

    override protected def placeRoom(context: GameContext, kit: core.Kit)(using Scope): Unit = {
      // The fitted floor's top is y=0. The pillar stands at the world origin.
      val room = context.spawn3D("Room", Transform3D(position = Vec3(0f, -0.16f, 0f)))
      kit.floor.instantiate(room, adjustment = kit.floor.fit(Vec3(6f, 0.16f, 5f), Fit.PerAxis, Pivot.BottomCenter))
      kit.pillar.instantiate(room, transform = Transform3D(position = Vec3(0f, 0.16f, 0f)),
        adjustment = kit.pillar.fit(Vec3(0.6f, 1.25f, 0.6f), Fit.PerAxis, Pivot.BottomCenter))
      kit.prop.instantiate(room, transform = Transform3D(position = Vec3(1.4f, 0.16f, -0.7f)),
        adjustment = kit.prop.repivot(Pivot.BottomCenter))
      context.spawn3D("Ambient").attach(new AmbientLight3D(_, intensity = 0.18f))
      sun = context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(0f, -1f, 1f)))
        .attach(new DirectionalLight3D(_, intensity = 1.2f, shadows = Some(ShadowMap3D(512, 4f))))
        .get[DirectionalLight3D]
      camera = context.spawn3D("Camera", Transform3D.lookAt(Vec3(4f, 4f, 6f), Vec3.Zero))
        .attach(new Camera3D(_, 45f.toRadians, near = 0.1f, far = 30f))
        .get[Camera3D]
      roomReady = true
    }
  }

  private def awaitRoom(app: App): Unit = {
    val deadline = System.nanoTime() + 10_000_000_000L
    while(!app.roomReady && System.nanoTime() < deadline) {
      app.step(1.0 / 60.0)
      if(!app.roomReady) Thread.sleep(10)
    }
    assert(app.roomReady, "room did not finish preloading")
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.get.get
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    sys.env.get("TEST_UNDECLARED_OUTPUTS_DIR").foreach(path => DesktopFrameIO.writePng(frame, Paths.get(path, s"$name.png")))

  private def rgb(frame: CapturedFrame, p: Vec2): Vector[Int] = {
    val i = (p.y.toInt * frame.width + p.x.toInt) * CapturedFrame.BytesPerPixel
    Vector.tabulate(3)(channel => frame.rgba(i + channel) & 255)
  }


  private def checkPlacement(context: GameContext, kit: core.Kit)(using Scope): Unit = {
    val floor = kit.floor
    val bounds = floor.bounds.get
    close(bounds.min, Vec3(2f, 0.92f, -2.75f))
    close(bounds.max, Vec3(4f, 1.17f, -1.25f))
    close(floor.parts(0).bounds.size, Vec3(2f, 0.16f, 1.5f))
    close(floor.parts(1).bounds.size, Vec3(1.89f, 0.18f, 1.39f))

    val fitted = floor.fit(Vec3(1f, 0.16f, 1f), Fit.PerAxis, Pivot.BottomCenter)
    close(fitted.scale, Vec3(0.5f, 0.64f, 2f / 3f))
    close(floor.fit(Vec3.One).scale, Vec3.One * 0.5f)
    close(point(floor.repivot(Pivot.Center).matrix, bounds.center), Vec3.Zero)
    intercept[IllegalArgumentException](floor.fit(Vec3(1f, 0f, 1f)))
    intercept[IllegalArgumentException](floor.fit(Vec3(Float.NaN, 1f, 1f)))

    val parent = context.spawn3D("Fit checks", Transform3D(position = Vec3(4f, 2f, 7f)))
    val tile = floor.instantiate(parent, transform = Transform3D(position = Vec3(1f, 0f, 2f)), adjustment = fitted)
    assert(tile.nodes.isEmpty)
    close(point(tile.parts.head.globalMatrix, bounds.bottomCenter), Vec3(5f, 2f, 9f))
    close(point(tile.parts.head.globalMatrix, bounds.min), Vec3(4.5f, 2f, 8.5f))
    close(point(tile.parts.head.globalMatrix, bounds.max), Vec3(5.5f, 2.16f, 9.5f))
    val turned = floor.instantiate(parent,
      transform = Transform3D(rotation = Quaternion.rotationY(math.Pi.toFloat / 2)), adjustment = fitted)
    close(point(turned.parts.head.globalMatrix, bounds.bottomCenter), parent.local.position)
    close(point(turned.parts.head.globalMatrix, bounds.min), Vec3(3.5f, 2f, 7.5f))

    val prop = kit.prop
    close(prop.bounds.get.min, Vec3(0.675f, -0.25f, 0.13f))
    close(prop.bounds.get.max, Vec3(2.325f, 0.726f, 1.45f))
    close(prop.parts(2).bounds.max, Vec3(2.325f, 0.726f, 1.365f))
    val normal = prop.instantiate(parent)
    val tint = MaterialOverride(tint = Some(Color(0.16f, 0.95f, 1f)), emissive = Some(0.2f))
    val brass = Map(3 -> MaterialOverride(tint = Some(Color.White), texture = Some(kit.brass)))
    val tinted = prop.instantiate(parent, material = tint, partMaterials = brass)
    val duplicate = prop.instantiate(parent, material = tint, partMaterials = brass)
    for(i <- prop.parts.indices) {
      val original = normal.parts(i).get[MeshRenderer]
      val changed = tinted.parts(i).get[MeshRenderer]
      val sameVariant = duplicate.parts(i).get[MeshRenderer]
      assert(original.mesh eq prop.parts(i).mesh)
      assert(changed.mesh eq original.mesh)
      assert(original.material eq prop.parts(i).material)
      assert(changed.material ne original.material)
      assert(changed.material eq sameVariant.material)
    }
    val untextured = prop.instantiate(parent, material = tint, partMaterials = Map(3 -> MaterialOverride(tint = Some(Color.White))))
    assert(untextured.parts(3).get[MeshRenderer].material ne tinted.parts(3).get[MeshRenderer].material)
    intercept[IllegalArgumentException](prop.instantiate(parent, partMaterials = Map(4 -> tint)))

    val hinge = tinted.nodes(1)
    assert(hinge.gameObject.name == "Lid hinge")
    assert(hinge.parent.contains(tinted.nodes(0).spatial))
    assert(tinted.parts(2).parent.contains(hinge.spatial))
    close(point(hinge.spatial.localMatrix, Vec3.Zero), Vec3(0f, 1f, -0.6f))
    close(tinted.nodes(0).local.scale, Vec3(1f, 0.8f, 1f))
    val lidBefore = point(normal.parts(2).globalMatrix, Vec3.UnitZ)
    close(point(tinted.parts(2).globalMatrix, Vec3.UnitZ), lidBefore)
    hinge.spatial.local = hinge.local.copy(rotation = Quaternion.rotationX(-0.58f))
    assert(point(tinted.parts(2).globalMatrix, Vec3.UnitZ).y > lidBefore.y)
    close(point(normal.parts(2).globalMatrix, Vec3.UnitZ), lidBefore)
    tinted.root.destroy()
    assert(tinted.nodes.values.forall(!_.gameObject.isAlive))
    assert(tinted.parts.forall(!_.gameObject.isAlive))
    assert(normal.parts.forall(_.gameObject.isAlive))
    parent.destroy()
  }

  private def point(matrix: Mat4, p: Vec3): Vec3 = {
    val t = (matrix * Mat4.translation(p)).values
    Vec3(t(12), t(13), t(14))
  }

  private def close(actual: Vec3, expected: Vec3): Unit =
    assert((actual - expected).length < 1e-5f, s"$actual != $expected")
}
