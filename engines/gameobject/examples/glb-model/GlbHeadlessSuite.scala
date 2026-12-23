package sgl.examples.gameobject.glb

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.desktop.DesktopFrameIO
import sgl.engine.gameobject.*
import sgl.engine.gameobject.render3d.*
import sgl.glb.gameobject.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Box3, Quaternion, Vec2, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.{Loader, NoLoggingProvider}

class GlbHeadlessSuite extends AnyFunSuite {
  private class App extends HeadlessOpenGLApp
      with core.AbstractApp
      with core.GeneratedAssetsProvider
      with DesktopSystemProvider
      with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 720)
  }

  test("preloads and renders both GLB texture sources and a solid base color") {
    val app = new App
    app.start()
    try {
      val deadline = System.nanoTime() + 10_000_000_000L
      var frame = capture(app)
      def solidCenter = colorAt(frame, 640, 360)((r, g, b) => b > 80 && r > 80 && g < b)
      while(!solidCenter && System.nanoTime() < deadline) {
        Thread.sleep(10)
        frame = capture(app)
      }
      Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
        DesktopFrameIO.writePng(frame, Paths.get(directory, "boxes.png"))
      }
      assert(solidCenter, "missing solid purple center")
      assert(colorAt(frame, 400, 345)((r, g, b) => r > 145 && r > 2 * g && r > 2 * b), "missing bright red texel at top left")
      assert(colorAt(frame, 400, 413)((r, g, b) => r > 60 && r < 130 && r > 2 * g && r > 2 * b), "missing dark red texel below it")
      assert(colorAt(frame, 865, 345)((r, g, b) => b > 90 && b > 2 * r && g > r), "missing cool embedded texture on the right")
    } finally app.stop()
  }

  test("a model placed twice is drawn twice, from the same meshes") {
    val app = new TwiceApp
    app.start()
    try {
      val deadline = System.nanoTime() + 10_000_000_000L
      while(app.samples.isEmpty && System.nanoTime() < deadline) {
        app.step(1.0 / 60.0)
        Thread.sleep(10)
      }
      assert(app.samples.size == 2, "the model did not load")
      val frame = capture(app)
      for(sample <- app.samples)
        assert(colorAt(frame, sample.x.toInt, sample.y.toInt)((r, g, b) => r + g + b > 60), s"nothing drawn at $sample")
      assert(colorAt(frame, 640, 360)((r, g, b) => r + g + b == 0), "nothing between the two")
    } finally app.stop()
  }

  private final class TwiceApp extends App {
    var samples = Vector.empty[Vec2]

    override def configure(builder: GameBuilder): Unit =
      builder.install(Render3DModule).setInitialScene(Setup)

    private object Setup extends AsyncScene[GlbModel.Loaded] {
      override def preload(context: GameContext)(using Scope): Loader[GlbModel.Loaded] =
        context.track(GlbModel.load(context, System, Assets.binary.boxes))

      override def load(context: GameContext, model: GlbModel.Loaded)(using Scope): Unit = {
        val parent = context.spawn3D("Twice")
        context.spawn3D("Camera", Transform3D(position = Vec3(0f, 0f, 10f)))
          .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 30f))
        // Where that camera, which looks down -Z from 10 units away, shows a point.
        def shown(point: Vec3): Vec2 = {
          val halfHeight = (10f - point.z) * scala.math.tan(20.0.toRadians).toFloat
          Vec2((1f + point.x / (halfHeight * 1280f / 720f)) * 640f, (1f - point.y / halfHeight) * 360f)
        }
        // Each far enough to the side that nothing of the model is in the middle.
        val width = model.bounds.get.size.x
        val offsets = Vector(Vec3(-width, 0f, 0f), Vec3(width, 0f, 0f))
        val placed = offsets.map(offset => model.instantiate(parent, transform = Transform3D(position = offset)))
        assert(placed(0).parts.head.get[MeshRenderer].mesh eq placed(1).parts.head.get[MeshRenderer].mesh)
        assert(placed(0).root ne placed(1).root)
        samples = offsets.map(offset => shown(model.parts.head.bounds.center + offset))
      }
    }
  }

  test("a clip moves the nodes of an instance, and what hangs from them") {
    val app = new SwingApp
    app.start()
    try {
      val deadline = System.nanoTime() + 10_000_000_000L
      while(app.instance.isEmpty && System.nanoTime() < deadline) {
        app.step(1.0 / 60.0)
        Thread.sleep(10)
      }
      val model = app.model.get
      val instance = app.instance.get
      assert(model.warnings.isEmpty, model.warnings)
      assert(model.nodes.map(node => (node.name, node.parent)) == Vector(("Pivot", None), ("Arm", Some(0))))
      assert(model.clips.map(clip => (clip.name, clip.duration)) == Vector(("Swing", 2f), ("Drop", 0.5f)))
      // The rod and the weight both hang from the arm.
      assert(model.parts.map(_.node) == Vector(Some(1), Some(1)) && instance.nodes.size == 2)
      // At rest the arm is 30 degrees to the left, below a pivot 1.2 up.
      val box = model.bounds.get
      assert(box.max.y > 1.15f && box.max.y < 1.3f && box.min.x < -0.3f && box.max.x < 0.1f, box)

      val animation = instance.root.attach(new GlbAnimation(_, instance)).get[GlbAnimation]
      val swing = model.clip("Swing").get
      // Where the middle of the weight is in the world, and on the screen.
      def weight: Vec3 = {
        val m = instance.parts(1).get[MeshRenderer].spatial.globalMatrix.values
        val c = model.parts(1).bounds.center
        Vec3(m(0) * c.x + m(4) * c.y + m(8) * c.z + m(12), m(1) * c.x + m(5) * c.y + m(9) * c.z + m(13), m(2) * c.x + m(6) * c.y + m(10) * c.z + m(14))
      }
      def near(a: Vec3, b: Vec3): Boolean = (a - b).length < 1e-3f
      def yellow(frame: CapturedFrame, at: Vec3): Boolean = {
        val halfHeight = (10f - at.z) * scala.math.tan(20.0.toRadians).toFloat
        val x = ((1f + at.x / (halfHeight * 1280f / 720f)) * 640f).toInt
        val y = ((1f - at.y / halfHeight) * 360f).toInt
        colorAt(frame, x, y)((r, g, b) => r > 150 && g > 130 && r > b + 80)
      }
      val left = Vec3(-0.3f, 1.2f - 0.6f * scala.math.cos(30.0.toRadians).toFloat, 0f)
      val right = left.copy(x = 0.3f)

      assert(animation.clip.isEmpty && !animation.isDone)
      animation.play(swing)
      assert(near(weight, left), weight)
      val start = capture(app)
      assert(yellow(start, left) && !yellow(start, right))
      // A frame was played by the capture: the clip is under way.
      assert(animation.seconds > 0f && animation.seconds < 0.1f)

      // Halfway, the arm hangs straight down. A second in, it is to the right.
      animation.paused = true
      animation.seek(0.5f)
      assert(near(weight, Vec3(0f, 0.6f, 0f)), weight)
      animation.seek(1f)
      assert(near(weight, right), weight)
      val swung = capture(app)
      assert(animation.seconds == 1f, "a paused clip should stay where it is")
      assert(yellow(swung, right) && !yellow(swung, left))
      // The clip comes back to where it started, and goes on from there.
      animation.seek(2f)
      assert(animation.seconds == 0f && near(weight, left), weight)
      animation.seek(3.5f)
      assert(scala.math.abs(animation.seconds - 1.5f) < 1e-5f && near(weight, Vec3(0f, 0.6f, 0f)), weight)

      // Played once, a clip stays at its end. It leaves the arm at rest.
      animation.paused = false
      animation.play(model.clip("Drop").get, loop = false)
      var steps = 0
      while(!animation.isDone && steps < 120) { app.step(1.0 / 60.0); steps += 1 }
      assert(animation.isDone && steps >= 29 && steps <= 31, steps)
      assert(near(weight, left.copy(y = left.y - 0.3f)), weight)
      app.step(1.0 / 60.0)
      assert(animation.seconds == 0.5f)

      animation.stop()
      assert(animation.clip.isEmpty && near(weight, left), weight)
      // A game that keeps its own time poses the instance itself.
      instance.pose(swing, 1f)
      assert(near(weight, right), weight)
      intercept[IllegalArgumentException](instance.pose(Vector.empty))
    } finally app.stop()
  }

  private final class SwingApp extends App {
    var model = Option.empty[GlbModel.Loaded]
    var instance = Option.empty[GlbModel.Instance]

    override def configure(builder: GameBuilder): Unit =
      builder.install(Render3DModule).install(GlbAnimationModule).setInitialScene(Setup)

    private object Setup extends AsyncScene[GlbModel.Loaded] {
      override def preload(context: GameContext)(using Scope): Loader[GlbModel.Loaded] =
        context.track(GlbModel.load(context, System, Assets.binary.pendulum))

      override def load(context: GameContext, loaded: GlbModel.Loaded)(using Scope): Unit = {
        // As in TwiceApp: looking down -Z from 10 units away.
        context.spawn3D("Camera", Transform3D(position = Vec3(0f, 0f, 10f)))
          .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 30f))
        model = Some(loaded)
        instance = Some(loaded.instantiate(context.spawn3D("Swing")))
      }
    }
  }

  test("instances have a size and materials of their own, from the same meshes") {
    val app = new VariedApp
    app.start()
    try {
      val deadline = System.nanoTime() + 10_000_000_000L
      while(app.boxes.isEmpty && System.nanoTime() < deadline) {
        app.step(1.0 / 60.0)
        Thread.sleep(10)
      }
      val model = app.model.get
      val Vector(plain, glowing, tinted, textured) = app.boxes: @unchecked
      // The solid part of an instance, in the middle of the model.
      def middle(frame: CapturedFrame, instance: GlbModel.Instance): (Int, Int, Int) = {
        val at = app.view.worldToScreen(worldBox(instance.parts(1), model.parts(1).bounds).center).get.position
        val i = (at.y.toInt * frame.width + at.x.toInt) * CapturedFrame.BytesPerPixel
        (frame.rgba(i) & 255, frame.rgba(i + 1) & 255, frame.rgba(i + 2) & 255)
      }
      def close(a: Int, b: Int): Boolean = scala.math.abs(a - b) <= 2

      val before = capture(app)
      val purple = middle(before, plain)
      assert(app.boxes.forall(instance => middle(before, instance)._3 > 100), "all have the materials of the file at first")
      glowing.setMaterials(app.glow)
      tinted.setMaterials(app.tint)
      textured.setMaterials(app.warm)
      val after = capture(app)
      Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
        DesktopFrameIO.writePng(after, Paths.get(directory, "varied.png"))
      }
      assert(middle(after, plain) == purple, "the other instances stay as they were")
      val (r, g, b) = middle(after, glowing)
      assert(r + g + b >= purple._1 + purple._2 + purple._3 && r >= 200 && b >= 225, s"not at full light: ${(r, g, b)}")
      val (tr, tg, tb) = middle(after, tinted)
      assert(tr < r * 0.6 && close(tg, g) && close(tb, b), s"${(tr, tg, tb)} is not ${(r, g, b)} with less red")
      val (wr, wg, wb) = middle(after, textured)
      assert(wr > 2 * wb, s"the image of the first part is not on the second: ${(wr, wg, wb)}")
      assert(app.boxes.forall(instance => instance.parts.zip(model.parts).forall { case (part, of) => part.get[MeshRenderer].mesh eq of.mesh }))

      tinted.setMaterials(model.parts.map(_.material))
      assert(close(middle(capture(app), tinted)._1, middle(before, tinted)._1), "back to the materials of the file")
      intercept[IllegalArgumentException](plain.setMaterials(Vector.empty))

      // A model with a clip has the size it was given at rest, on a parent that is turned and moved.
      val pendulum = app.pendulum.get
      val instance = app.swinging.get
      val placed = instance.parts.zip(pendulum.parts).map { case (part, of) => worldBox(part, of.bounds) }.reduce(_.union(_))
      assert(near(placed.min.y, -2.8f) && near(placed.size.y, 2f), placed)
      // The parent is turned by 90 degrees: the sides of the model along X and Z are swapped.
      assert(near(placed.center.x, 3f) && near(placed.center.z, 0f), placed)
      assert(near(placed.size.z, pendulum.bounds.get.size.x * 2f / pendulum.bounds.get.size.y), placed)
      instance.pose(pendulum.clip("Swing").get, 1f)
      assert(instance.root.local == pendulum.fit(Vec3(Float.PositiveInfinity, 2f, Float.PositiveInfinity)), "a clip leaves the fit alone")
    } finally app.stop()
  }

  private def near(a: Float, b: Float): Boolean = scala.math.abs(a - b) < 1e-3f

  // The box around the box of a part, where the part is in the world.
  private def worldBox(part: TypedObject[Spatial3D & MeshRenderer], box: Box3): Box3 = {
    val m = part.globalMatrix.values
    val corners = for(x <- Seq(box.min.x, box.max.x); y <- Seq(box.min.y, box.max.y); z <- Seq(box.min.z, box.max.z)) yield
      Vec3(m(0) * x + m(4) * y + m(8) * z + m(12), m(1) * x + m(5) * y + m(9) * z + m(13), m(2) * x + m(6) * y + m(10) * z + m(14))
    corners.map(p => Box3(p, p)).reduce(_.union(_))
  }

  private final class VariedApp extends App {
    var model = Option.empty[GlbModel.Loaded]
    var pendulum = Option.empty[GlbModel.Loaded]
    var boxes = Vector.empty[GlbModel.Instance]
    var swinging = Option.empty[GlbModel.Instance]
    var glow, tint, warm = Vector.empty[Material]
    private var camera = Option.empty[Camera3D]

    def view: CameraView3D = camera.get.view(Vec2(1280f, 720f))

    override def configure(builder: GameBuilder): Unit =
      builder.install(Render3DModule).install(GlbAnimationModule).setInitialScene(Setup)

    private object Setup extends AsyncScene[(GlbModel.Loaded, GlbModel.Loaded)] {
      override def preload(context: GameContext)(using Scope): Loader[(GlbModel.Loaded, GlbModel.Loaded)] =
        context.track(GlbModel.load(context, System, Assets.binary.boxes))
          .zip(context.track(GlbModel.load(context, System, Assets.binary.pendulum)))

      override def load(context: GameContext, models: (GlbModel.Loaded, GlbModel.Loaded))(using Scope): Unit = {
        val (loaded, swing) = models
        camera = Some(context.spawn3D("Camera", Transform3D(position = Vec3(0f, 0f, 10f)))
          .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 30f)).get[Camera3D])
        val any = Float.PositiveInfinity
        // Four in two rows, each on a parent that says where.
        val places = Vector(Vec3(-3f, 1.2f, 0f), Vec3(3f, 1.2f, 0f), Vec3(-3f, -0.6f, 0f), Vec3(3f, -0.6f, 0f))
        boxes = places.map(at => loaded.instantiate(context.spawn3D("Place", Transform3D(at)), transform = loaded.fit(Vec3(4f, any, any))))
        glow = loaded.materials(emissive = 1f)
        tint = loaded.materials(tint = Color(0.5f, 1f, 1f), emissive = 1f)
        warm = loaded.materials(emissive = 1f, texture = loaded.parts(0).texture)

        val turned = context.spawn3D("Turned", Transform3D(Vec3(3f, -2.8f, 0f), Quaternion.rotationY(90f.toRadians)))
        swinging = Some(swing.instantiate(turned, transform = swing.fit(Vec3(any, 2f, any))))
        model = Some(loaded)
        pendulum = Some(swing)
      }
    }
  }

  test("reports a missing relative texture through the scene loader") {
    val app = new App {
      override protected[sgl] def openDesktopResource(name: String): java.io.InputStream =
        if(name == "raw-image/textures/warm.png") null else super.openDesktopResource(name)
    }
    app.start()
    try {
      val deadline = System.nanoTime() + 10_000_000_000L
      val error = intercept[GlbException] {
        while(System.nanoTime() < deadline) {
          app.step(1.0 / 60.0)
          Thread.sleep(10)
        }
      }
      assert(error.getMessage.contains("binary/boxes.glb"))
      assert(error.getMessage.contains("raw-image/textures/warm.png"))
    } finally app.stop()
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.get.get
  }

  private def colorAt(frame: CapturedFrame, x: Int, y: Int)(predicate: (Int, Int, Int) => Boolean): Boolean = {
    val i = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    predicate(frame.rgba(i) & 255, frame.rgba(i + 1) & 255, frame.rgba(i + 2) & 255)
  }
}
