package sgl.examples.gameobject.worldlabels

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.desktop.DesktopFrameIO
import sgl.engine.gameobject.*
import sgl.engine.gameobject.extras.UiTheme
import sgl.engine.gameobject.render2d.Texture2D
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Vec2, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.{Loader, NoLoggingProvider}

final class WorldLabelsHeadlessSuite extends AnyFunSuite {
  test("the outpost reserves the dispatch area and keeps clicks on the terminal off the board") {
    val app = new HeadlessOpenGLApp with core.AbstractApp
        with core.GeneratedAssetsProvider with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (1280, 720)
    }
    app.start()
    try {
      awaitReady(app)(app.ready)
      save(capture(app), "beacon-watch")
      val layout = app.hudLayout
      val notice = layout.notice.get
      assert(notice.width > 0 && notice.height > 0)
      assert(layout.panels.forall(panel => !panel.overlaps(notice)))

      // Hits both Scout and Pilot. Scout is nearer and is drawn on top.
      click(app, 497, 354)
      assert(app.selectedName.contains("Scout"))
      save(capture(app), "beacon-watch-selected")

      val side = layout.panels.head
      val panelPoint = Vec2(side.x + 20f, side.y + 20f)
      assert(layout.overPanel(panelPoint))
      click(app, panelPoint.x.toInt, panelPoint.y.toInt)
      assert(app.selectedName.contains("Scout"), "a click on the terminal must not clear the selection")

      click(app, 270, 469)
      assert(app.selectedName.isEmpty, "an empty point on the board should clear the selection")
    } finally app.stop()
  }

  test("billboards sort by view depth, keep equal-depth order, and test against opaque meshes") {
    val app = new Probe
    app.start()
    try {
      awaitReady(app)(app.ready)
      val frame = capture(app)
      // The red billboard is off-axis and farther by radial distance, but is
      // closer along the camera axis than the blue billboard at this pixel.
      assert(red(pixel(frame, 720, 350)))
      val covered = pixel(frame, 755, 350)
      assert(green(covered), s"the opaque mesh hides both sprites here, got $covered")
      assert(app.picked(Vec2(720f, 350f)).contains(app.near))

      app.near.visible = false
      assert(blue(pixel(capture(app), 720, 350)), "the far sprite shows when the near one is hidden")

      app.near.visible = true
      app.tie.visible = true
      assert(yellow(pixel(capture(app), 720, 350)), "the last submitted sprite draws over an equal-depth sprite")
      assert(app.picked(Vec2(720f, 350f)).contains(app.tie))
    } finally app.stop()
  }

  test("billboard crops and pivots agree with picking, and plates can avoid the HUD") {
    val app = new Probe(cropTest = true)
    app.start()
    try {
      awaitReady(app)(app.ready)
      app.near.color = Color.White
      app.near.frame = Billboard.Frame(1f, 0f, 0.5f, 1f, pivot = Vec2(0f, 1f))
      val cropped = capture(app)
      assert(blue(pixel(cropped, 900, 350)), "the crop samples only the blue half")
      assert(app.picked(Vec2(900f, 350f)).contains(app.near))
      assert(!app.picked(Vec2(720f, 350f)).contains(app.near), "the quad starts at the custom pivot")
      assert(yellow(pixel(cropped, 962, 266)), "the bar sits above the midpoint of the displayed crop")
      assert(!yellow(pixel(cropped, 806, 266)), "the crop's foot pivot is not the plate center")
      app.reserveHud = true
      val nudged = capture(app)
      assert(!yellow(pixel(nudged, 962, 266)))
      assert(yellow(pixel(nudged, 962, 248)), "the label should move just above the reserved HUD rectangle")
    } finally app.stop()
  }

  test("projected bounds match a clipped drawn quad and its rectangular hit target") {
    val app = new Probe(cropTest = true)
    app.start()
    try {
      awaitReady(app)(app.ready)
      app.near.color = Color.White
      app.near.frame = Billboard.Frame(1f, 0f, 0.5f, 1f, pivot = Vec2(-1f, 1f))
      val area = app.near.projectedBounds(app.camera, Vec2(1280f, 720f)).get
      assert(area.bounds.width > area.clipped.width)
      assert(area.clipped.x + area.clipped.width == 1280f)
      val point = Vec2(1200f, 350f)
      assert(area.clipped.contains(point) && app.picked(point).contains(app.near))
      assert(blue(pixel(capture(app), 1200, 350)))
      assert(!app.picked(Vec2(1280f, 350f)).contains(app.near))
      app.near.visible = false
      assert(app.near.projectedBounds(app.camera, Vec2(1280f, 720f)).isEmpty)
    } finally app.stop()
  }

  test("world plates are nudged apart and a label behind the camera paints no pixels") {
    val app = new Probe
    app.start()
    try {
      awaitReady(app)(app.ready)
      val unnudged = capture(app)
      assert(plateBands(unnudged) == 1)
      app.nudge = true
      val nudged = capture(app)
      assert(plateBands(nudged) == 2, "both labels show with a clear gap between them")
      assert(app.placements.map(_.id.get) == Vector("near", "far"))
      app.favorFar = true
      val prioritized = capture(app)
      assert(app.placements.size == 2)
      val far = app.placements(0)
      val near = app.placements(1)
      assert(far.id.contains("far") && !far.nudged)
      assert(near.id.contains("near") && near.nudged && !near.clipped.overlaps(far.clipped))
      assert(near.clipped.contains(Vec2(near.box.x + 1f, near.box.y + 1f)))
      app.behind = false
      assert(java.util.Arrays.equals(prioritized.rgba, capture(app).rgba))
    } finally app.stop()
  }

  // A straight-on camera makes exact overlap and mesh boundaries easy to
  // specify independently of the outpost's art and camera composition.
  private final class Probe(cropTest: Boolean = false) extends HeadlessOpenGLApp with OpenGLGameObjectApp
      with core.GeneratedAssetsProvider with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 720)
    var nudge = false
    var favorFar = false
    var placements = Vector.empty[WorldLabels.Placement]
    var behind = true
    var reserveHud = false
    var near: Billboard = _
    var tie: Billboard = _
    var camera: Camera3D = _
    private var activeWorld: Option[World] = None
    def ready: Boolean = activeWorld.nonEmpty

    def picked(point: Vec2): Option[Billboard] =
      activeWorld.flatMap(Billboard.pick(_, Vec2(1280f, 720f), point))

    override def configure(builder: GameBuilder): Unit =
      builder.install(Render3DModule).setInitialScene(Setup)

    private object Setup extends AsyncScene[Texture2D] {
      override def preload(context: GameContext)(using Scope): Loader[Texture2D] = {
        val renderer = context.engine.renderer
        // A crop test samples a red texel on the left and a blue one on the right.
        val texture = if(cropTest) renderer.loadTexture2D(Assets.rawImage.crop)
        else renderer.loadTexture2D(Assets.rawImage.pixel)
        context.track(renderer.whenReady(texture))
      }

      override def load(context: GameContext, pixel: Texture2D)(using Scope): Unit = {
        camera = context.spawn3D("camera").attach(new Camera3D(_, 60f.toRadians, near = 0.1f, far = 30f)).get[Camera3D]
        val position = Vec3(1.6f, -0.75f, -6f)
        def sprite(name: String, at: Vec3, color: Color): Billboard =
          context.spawn3D(name, Transform3D(position = at))
            .attach(new Billboard(_, pixel, Vec2(3f, 1.5f), color)).get[Billboard]
        near = sprite("near", position, Color(0.94f, 0.12f, 0.12f))
        sprite("far", Vec3(0f, -0.75f, -6.12f), Color(0.12f, 0.20f, 0.94f))
        tie = sprite("tie", position, Color(0.94f, 0.90f, 0.1f))
        tie.visible = false

        val data = MeshData(Array(
          0.6f, -0.6f, -4f, 0f, 0f, 1f, 0f, 0f,
          1.05f, -0.6f, -4f, 0f, 0f, 1f, 1f, 0f,
          1.05f, 0.6f, -4f, 0f, 0f, 1f, 1f, 1f,
          0.6f, 0.6f, -4f, 0f, 0f, 1f, 0f, 1f
        ), Array[Short](0, 1, 2, 0, 2, 3))
        val renderer = context.engine.renderer
        val mesh = renderer.createMesh(data)
        val material = renderer.createMaterial(None, emissive = 1f, baseColor = Color(0.1f, 0.8f, 0.2f))
        context.spawn3D("foreground mesh").attach(new MeshRenderer(_, mesh, material))
        context.addSystem(Stage.Render, Labels)
        activeWorld = Some(context.world)
      }
    }

    private object Labels extends GameSystem {
      override val id: SystemId = SystemId("world-labels.probe")
      override def run(context: GameContext)(using Scope): Unit = {
        val avoid = if(reserveHud) Vector(sgl.engine.gameobject.extras.UiBox(930f, 260f, 70f, 16f)) else Vector.empty
        val labels = new WorldLabels(nudgeApart = nudge || reserveHud,
          theme = UiTheme(panel = Color(0.82f, 0.16f, 0.8f)), avoid = avoid)
        if(cropTest) labels.onBillboard(near, "", health = Some(1f), barColor = Color(1f, 1f, 0f))
        labels.at(Vec3(0f, 1.65f, -6f), "A", health = Some(0.5f), id = Some("near"))
        labels.at(Vec3(0f, 1.65f * 6.12f / 6f, -6.12f), "B", health = Some(0.75f),
          priority = if(favorFar) 1 else 0, id = Some("far"))
        if(behind) labels.at(Vec3(-1f, -0.45f, 4f), "Behind", id = Some("hidden"))
        placements = labels.placements(context.world, Vec2(1280f, 720f))
        labels.submit(context)
      }
    }
  }

  private def awaitReady(app: HeadlessOpenGLApp)(ready: => Boolean): Unit = {
    val deadline = System.nanoTime() + 10_000_000_000L
    while(!ready && System.nanoTime() < deadline) {
      app.step(1.0 / 60.0)
      Thread.sleep(10)
    }
    assert(ready, "timed out waiting for the scene textures")
  }

  private def click(app: HeadlessOpenGLApp, x: Int, y: Int): Unit = {
    app.Controller.mouseDown(x, y, Input.MouseButtons.Left)
    app.Controller.mouseUp(x, y, Input.MouseButtons.Left)
    app.step(1.0 / 60.0)
  }

  private def capture(app: HeadlessOpenGLApp): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    pending.value.get.get
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
      DesktopFrameIO.writePng(frame, Paths.get(directory, s"$name.png"))
    }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val offset = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(offset) & 255, frame.rgba(offset + 1) & 255, frame.rgba(offset + 2) & 255)
  }

  private def red(rgb: (Int, Int, Int)): Boolean = rgb._1 > 200 && rgb._2 < 70 && rgb._3 < 70
  private def green(rgb: (Int, Int, Int)): Boolean = rgb._1 < 120 && rgb._2 > 200 && rgb._3 < 150
  private def blue(rgb: (Int, Int, Int)): Boolean = rgb._1 < 70 && rgb._2 < 70 && rgb._3 > 200
  private def yellow(rgb: (Int, Int, Int)): Boolean = rgb._1 > 200 && rgb._2 > 200 && rgb._3 < 70

  private def plateBands(frame: CapturedFrame): Int = {
    def plateAt(y: Int): Boolean = {
      val (r, g, b) = pixel(frame, 612, y)
      r > 180 && g < 70 && b > 180
    }
    (61 until 200).count(y => plateAt(y) && !plateAt(y - 1))
  }
}
