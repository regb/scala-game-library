package sgl.examples.gameobject.glb

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.desktop.DesktopFrameIO
import sgl.engine.gameobject.*
import sgl.engine.gameobject.render3d.*
import sgl.glb.gameobject.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Vec2, Vec3}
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
