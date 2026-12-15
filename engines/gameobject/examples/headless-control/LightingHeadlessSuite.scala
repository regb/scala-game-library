package sgl.examples.gameobject.headlesscontrol

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.engine.gameobject._
import sgl.engine.gameobject.render3d._
import sgl.engine.gameobject.spatial3d._
import sgl.geometry.{Mat4, Quaternion, Vec3}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

/** Meshes lit by the lights of the scene, read back from the screen. */
class LightingHeadlessSuite extends AnyFunSuite {
  private val Size = 128
  private val FieldOfView = 60f.toRadians

  // A square of side 1 in the XZ plane, facing +Y.
  private val square = MeshData(Array(
    -0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 0f,
    0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 0f,
    0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f,
    -0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, 1f
  ), Array[Short](0, 1, 2, 0, 2, 3))

  // A sun shining down, along -Y.
  private val overhead = Transform3D(rotation = Quaternion.rotationX(-scala.math.Pi.toFloat / 2f))

  private final class Lit(val app: HeadlessOpenGLApp, val camera: Transform3D) {
    def capture(): CapturedFrame = {
      val pending = app.captureNextFrame()
      app.step(1.0 / 60.0)
      pending.value.flatMap(_.toOption).get
    }

    /** The average color of the 5x5 pixels where a point of the world is seen. */
    def at(frame: CapturedFrame, p: Vec3): (Int, Int, Int) = {
      val m = (Mat4.perspective(FieldOfView, 1f, 0.1f, 50f) * camera.matrix.inverse).values
      def clip(i: Int): Float = m(i) * p.x + m(i + 4) * p.y + m(i + 8) * p.z + m(i + 12)
      val x = ((clip(0) / clip(3) + 1f) * 0.5f * frame.width).toInt
      val y = ((1f - clip(1) / clip(3)) * 0.5f * frame.height).toInt
      def channel(c: Int): Int = {
        val samples = for(dy <- -2 to 2; dx <- -2 to 2) yield
          frame.rgba(((y + dy) * frame.width + x + dx) * CapturedFrame.BytesPerPixel + c) & 0xff
        samples.sum / samples.size
      }
      (channel(0), channel(1), channel(2))
    }
  }

  /** Starts a scene seen from `camera`, populated by `populate` with the white
    * material it is given.
    */
  private def lit(camera: Transform3D)(populate: GameContext => Material => Scope ?=> Unit): Lit = {
    val scene = new Scene {
      override def load(context: GameContext)(using Scope): Unit = {
        context.spawn3D("Camera", camera).attach(new Camera3D(_, FieldOfView, near = 0.1f, far = 50f))
        populate(context)(context.engine.renderer.createMaterial(None, 0f, Color.White))
      }
    }
    object app extends HeadlessOpenGLApp with OpenGLGameObjectApp with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension: (Int, Int) = (Size, Size)
      override def configure(builder: GameBuilder): Unit =
        builder.install(Render3DModule).setGlobal(ClearColor(0f, 0f, 0f, 1f)).setInitialScene(scene)
    }
    app.start()
    new Lit(app, camera)
  }

  private def place(context: GameContext, mesh: Mesh, material: Material, transform: Transform3D)(using Scope): GameObject3D =
    context.spawn3D("Mesh", transform).attach(new MeshRenderer(_, mesh, material))

  private def brightness(color: (Int, Int, Int)): Int = color._1 + color._2 + color._3

  test("without an active light, meshes have the fixed shading they always had") {
    var lights = Vector.empty[GameObject3D]
    val scene = lit(Transform3D.lookAt(Vec3(0f, 0f, 4f), Vec3.Zero)) { context => material =>
      val mesh = context.engine.renderer.createMesh(square)
      // Facing the camera, along +Z.
      place(context, mesh, material, Transform3D(rotation = Quaternion.rotationX(scala.math.Pi.toFloat / 2f), scale = Vec3(2f, 2f, 2f)))
      lights = Vector(context.spawn3D("Sun", overhead), context.spawn3D("Lamp", Transform3D(position = Vec3(0f, 0f, 1f))))
    }
    try {
      val unlit = scene.capture()
      // The fixed light: 0.18 + 0.9 * the facing to (-0.5, 0.4, 1), of the white material.
      val expected = ((0.18f + 0.9f / Vec3(-0.5f, 0.4f, 1f).length) * 255f).toInt
      val (r, g, b) = scene.at(unlit, Vec3.Zero)
      assert(Vector(r, g, b).forall(c => (c - expected).abs <= 1), s"($r, $g, $b) instead of $expected")

      lights(0).attach(new DirectionalLight3D(_, active = false, shadows = Some(ShadowMap3D())))
      lights(1).attach(new PointLight3D(_, range = 5f, active = false))
      assert(scene.capture().rgba.sameElements(unlit.rgba), "inactive lights should leave the fixed shading")

      lights(1).require[PointLight3D].active = true
      assert(!scene.capture().rgba.sameElements(unlit.rgba))
      lights(1).require[PointLight3D].active = false
      assert(scene.capture().rgba.sameElements(unlit.rgba), "switching the last light off should bring the fixed shading back")
    } finally scene.app.stop()
  }

  test("a surface facing the light is lit by it, one facing away only by the ambient light") {
    val scene = lit(Transform3D.lookAt(Vec3(0f, 0f, 5f), Vec3.Zero)) { context => material =>
      place(context, context.engine.renderer.createMesh(MeshPrimitives.sphere(32, 16)), material, Transform3D.Identity)
      context.setGlobal(AmbientLight3D(intensity = 0.1f))
      // Shining along +X, onto the left of the sphere.
      context.spawn3D("Sun", Transform3D(rotation = Quaternion.rotationY(-scala.math.Pi.toFloat / 2f)))
        .attach(new DirectionalLight3D(_))
    }
    try {
      val frame = scene.capture()
      val facing = scene.at(frame, Vec3(-0.7f, 0f, 0.7f))
      val away = scene.at(frame, Vec3(0.7f, 0f, 0.7f))
      assert(brightness(facing) > brightness(away) + 3 * 100, s"facing $facing, away $away")
      // The ambient 0.1 in sRGB.
      assert(Vector(away._1, away._2, away._3).forall(c => (c - 89).abs <= 3), s"away $away")
    } finally scene.app.stop()
  }

  test("a mesh casts a still shadow on what is below it, and a surface at a grazing angle does not shadow itself") {
    var sun: DirectionalLight3D = null
    val scene = lit(Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero)) { context => material =>
      val renderer = context.engine.renderer
      val flat = renderer.createMesh(square)
      place(context, flat, material, Transform3D(scale = Vec3(6f, 1f, 6f)))
      place(context, renderer.createMesh(MeshPrimitives.sphere(24, 12)), material,
        Transform3D(position = Vec3(0f, 1f, 0f), scale = Vec3(0.5f, 0.5f, 0.5f)))
      // Tilted by 80 degrees from the floor, toward +X.
      place(context, flat, material,
        Transform3D(position = Vec3(-2.5f, 0.6f, 0f), rotation = Quaternion.rotationZ(-80f.toRadians), scale = Vec3(1.2f, 1f, 1.2f)))
      context.setGlobal(AmbientLight3D(intensity = 0.2f))
      sun = context.spawn3D("Sun", overhead)
        .attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 4f, bias = 0.02f))))
        .get[DirectionalLight3D]
    }
    try {
      val shadowed = scene.capture()
      // Moved by less than a texel of the map, 8 / 512 units: the map is drawn
      // from where it was, and the shadows are where they were.
      sun.spatial.local = overhead.copy(position = Vec3(0.005f, 0f, 0.005f))
      assert(scene.capture().rgba.sameElements(shadowed.rgba), "shadows should stay still while the light moves within a texel")
      sun.shadows = None
      val unshadowed = scene.capture()
      val below = Vec3(0f, 0f, 0f)
      val aside = Vec3(2f, 0f, 0f)
      val grazing = Vec3(-2.5f, 0.6f, 0f)
      assert(brightness(scene.at(unshadowed, below)) - brightness(scene.at(shadowed, below)) > 3 * 100,
        s"${scene.at(shadowed, below)} in the shadow, ${scene.at(unshadowed, below)} without")
      assert(scene.at(shadowed, aside) == scene.at(unshadowed, aside))
      assert(brightness(scene.at(unshadowed, grazing)) > brightness(scene.at(unshadowed, aside)) / 2)
      val (r, g, b) = scene.at(shadowed, grazing)
      val (r0, g0, b0) = scene.at(unshadowed, grazing)
      assert((r - r0).abs <= 2 && (g - g0).abs <= 2 && (b - b0).abs <= 2, s"($r, $g, $b) with shadows, ($r0, $g0, $b0) without")
    } finally scene.app.stop()
  }

  test("fog takes meshes over with their distance from the camera, with and without lights") {
    val fog = Color(0.2f, 0.6f, 1f)
    val depths = Vector(2f, 6f, 10f, 14f)
    var world: World = null
    val scene = lit(Transform3D.Identity) { context => material =>
      world = context.world
      val mesh = context.engine.renderer.createMesh(square)
      // Facing the camera, side by side around its axis, farther and farther.
      depths.zipWithIndex.foreach { case (depth, i) =>
        val x = (i - 1.5f) * 0.25f * depth
        place(context, mesh, material, Transform3D(position = Vec3(x, 0f, -depth),
          rotation = Quaternion.rotationX(scala.math.Pi.toFloat / 2f), scale = Vec3.One * (0.2f * depth)))
      }
    }
    try {
      def colors(): Vector[(Int, Int, Int)] = {
        val frame = scene.capture()
        depths.zipWithIndex.map { case (depth, i) => scene.at(frame, Vec3((i - 1.5f) * 0.25f * depth, 0f, -depth)) }
      }
      def near(a: (Int, Int, Int), b: (Int, Int, Int), by: Int = 3): Boolean =
        (a._1 - b._1).abs <= by && (a._2 - b._2).abs <= by && (a._3 - b._3).abs <= by
      val shown = (51, 153, 255)
      def check(): Unit = {
        world.globals.remove[Fog3D]
        val clear = colors()
        world.globals.set(Fog3D(fog, start = 4f, end = 12f))
        val fogged = colors()
        // Before the start as without fog, and past the end the fog alone.
        assert(near(fogged(0), clear(0), by = 0), s"${fogged(0)} instead of ${clear(0)}")
        assert(near(fogged(3), shown), s"${fogged(3)}")
        // A quarter and three quarters of the way between the two.
        def mixed(color: (Int, Int, Int), amount: Float): (Int, Int, Int) = {
          def channel(from: Int, to: Int): Int = (from + (to - from) * amount).round
          (channel(color._1, shown._1), channel(color._2, shown._2), channel(color._3, shown._3))
        }
        // The squares are off the camera's axis, a little farther than deep.
        def amount(i: Int): Float = {
          val depth = depths(i)
          val away = Vec3((i - 1.5f) * 0.25f * depth, 0f, -depth).length
          scala.math.min(1f, scala.math.max(0f, (away - 4f) / 8f))
        }
        assert(near(fogged(1), mixed(clear(1), amount(1))), s"${fogged(1)} from ${clear(1)}")
        assert(near(fogged(2), mixed(clear(2), amount(2))), s"${fogged(2)} from ${clear(2)}")
      }
      check()
      world.globals.set(AmbientLight3D(Color(1f, 0.8f, 0.6f), intensity = 0.5f))
      check()
    } finally scene.app.stop()
  }

  test("painted drawings and billboards fade into the fog too, as translucent as they are") {
    val fog = Color(0.2f, 0.6f, 1f)
    // Before the fog, halfway into it, and beyond its end, then a translucent one beyond too.
    val quads = Vector((Vec3(-0.5f, 0f, -2f), Color(1f, 0f, 0f)), (Vec3(0f, 0f, -8f), Color(1f, 0f, 0f)),
      (Vec3(3f, 0f, -14f), Color(1f, 0f, 0f)), (Vec3(-6.5f, 0f, -14f), Color(1f, 1f, 1f, 0.5f)))
    var world: World = null
    val scene = lit(Transform3D.Identity) { context => _ =>
      world = context.world
      context.addSystem(Stage.Render, GameSystem("paint") {
        val draw = summon[GameContext].global[Render3D]
        for((center, color) <- quads) draw.painted(center) { painter =>
          val size = 0.1f * -center.z
          val (r, u) = (painter.right * size, painter.up * size)
          painter.quad(center - r + u, center + r + u, center + r - u, center - r - u, color)
        }
      })
    }
    try {
      def colors(): Vector[(Int, Int, Int)] = {
        val frame = scene.capture()
        quads.map(quad => scene.at(frame, quad._1))
      }
      def near(a: (Int, Int, Int), b: (Int, Int, Int)): Boolean =
        (a._1 - b._1).abs <= 3 && (a._2 - b._2).abs <= 3 && (a._3 - b._3).abs <= 3
      val clear = colors()
      assert(clear == Vector((255, 0, 0), (255, 0, 0), (255, 0, 0), (128, 128, 128)), clear)
      world.globals.set(Fog3D(fog, start = 4f, end = 12f))
      val fogged = colors()
      assert(fogged(0) == (255, 0, 0), fogged(0))
      assert(near(fogged(1), (153, 77, 128)), fogged(1))
      assert(near(fogged(2), (51, 153, 255)), fogged(2))
      // Half of the fog's color over the black behind it.
      assert(near(fogged(3), (26, 77, 128)), fogged(3))
      world.globals.remove[Fog3D]
      assert(colors() == clear, "the fog should go with its global")
    } finally scene.app.stop()
  }

  test("a mesh that casts no shadow still receives the shadows of the others") {
    var ball: MeshRenderer = null
    var floor: MeshRenderer = null
    val scene = lit(Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero)) { context => material =>
      val renderer = context.engine.renderer
      floor = place(context, renderer.createMesh(square), material, Transform3D(scale = Vec3(6f, 1f, 6f))).require[MeshRenderer]
      ball = place(context, renderer.createMesh(MeshPrimitives.sphere(24, 12)), material,
        Transform3D(position = Vec3(0f, 1f, 0f), scale = Vec3(0.5f, 0.5f, 0.5f))).require[MeshRenderer]
      context.setGlobal(AmbientLight3D(intensity = 0.2f))
      context.spawn3D("Sun", overhead)
        .attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 4f, bias = 0.02f))))
    }
    try {
      val below = Vec3.Zero
      val shadowed = scene.capture()
      // The floor shadows nothing seen: without it in the map, the frame is the same.
      floor.castsShadow = false
      assert(scene.capture().rgba.sameElements(shadowed.rgba), "a floor that casts no shadow should still receive the ball's")
      ball.castsShadow = false
      val open = scene.capture()
      assert(brightness(scene.at(open, below)) - brightness(scene.at(shadowed, below)) > 3 * 100,
        s"${scene.at(shadowed, below)} in the shadow, ${scene.at(open, below)} without")
    } finally scene.app.stop()
  }

  /** A PNG of the ARGB colors `color` gives for each texel. */
  private def png(width: Int, height: Int)(color: (Int, Int) => Int): Array[Byte] = {
    val pixels = new java.awt.image.BufferedImage(width, height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
    for(y <- 0 until height; x <- 0 until width) pixels.setRGB(x, y, color(x, y))
    val out = new java.io.ByteArrayOutputStream
    javax.imageio.ImageIO.write(pixels, "png", out)
    out.toByteArray
  }

  /** Steps the scene until the loader is done. */
  private def await(scene: Lit, loader: sgl.util.Loader[?]): Unit = {
    var waited = 0
    while(!loader.isLoaded && waited < 2000) { scene.app.step(1.0 / 60.0); Thread.sleep(2); waited += 1 }
    assert(loader.value.exists(_.isSuccess), "the image should load")
  }

  /** The color of the pixel `dx` and `dy` away from the middle of the frame. */
  private def pixel(frame: CapturedFrame, dx: Int, dy: Int): (Int, Int, Int) = {
    val i = ((frame.height / 2 + dy) * frame.width + frame.width / 2 + dx) * CapturedFrame.BytesPerPixel
    (frame.rgba(i) & 0xff, frame.rgba(i + 1) & 0xff, frame.rgba(i + 2) & 0xff)
  }

  // A square of side 2 facing +Z, with texture coordinates from 0 to `tiles`.
  private def facing(tiles: Float): Array[Float] = Array(
    -1f, 1f, 0f, 0f, 0f, 1f, 0f, 0f,
    1f, 1f, 0f, 0f, 0f, 1f, tiles, 0f,
    1f, -1f, 0f, 0f, 0f, 1f, tiles, tiles,
    -1f, -1f, 0f, 0f, 0f, 1f, 0f, tiles
  )

  test("an image is tiled by a texture that repeats, and stretched from its edge by the others") {
    // Two texels: red, then green.
    val image = png(2, 1)((x, _) => if(x == 0) 0xffff0000 else 0xff00ff00)
    var card: MeshRenderer = null
    var materials = Vector.empty[Material]
    var ready = Vector.empty[sgl.util.Loader[?]]
    var renderer: Renderer = null
    val scene = lit(Transform3D(position = Vec3(0f, 0f, 2f))) { context => _ =>
      renderer = context.engine.renderer
      val textures = Vector(renderer.loadTexture2D(image), renderer.loadTexture2D(image, TextureSampling(repeat = true)))
      ready = textures.map(renderer.whenReady)
      materials = textures.map(renderer.createMaterial(_, emissive = 1f))
      // Four times the image across: with 32-bit indices, which draw the same.
      val mesh = renderer.createMesh(MeshData.wide(facing(tiles = 4f), Array(0, 1, 2, 0, 2, 3)))
      card = place(context, mesh, materials(0), Transform3D.Identity).require[MeshRenderer]
      // Behind the camera, and so not drawn.
      place(context, mesh, materials(0), Transform3D(position = Vec3(0f, 0f, 8f)))
    }
    try {
      ready.foreach(await(scene, _))
      val (red, green) = ((255, 0, 0), (0, 255, 0))
      // In the middle of the first and second texels of the third tile, then
      // of the first texel of all.
      val at = Vector(Vec3(0.125f, 0f, 0f), Vec3(0.375f, 0f, 0f), Vec3(-0.875f, 0f, 0f))
      val clamped = scene.capture()
      assert(at.map(scene.at(clamped, _)) == Vector(green, green, red))
      assert(renderer.stats3D.meshes == PassStats3D(1, 2))
      card.material = materials(1)
      val tiled = scene.capture()
      assert(at.map(scene.at(tiled, _)) == Vector(red, green, red))
    } finally scene.app.stop()
  }

  test("an image seen small is averaged from its mipmaps, by a texture that reads them") {
    // A checkerboard of black and white texels.
    val image = png(64, 64)((x, y) => if((x + y) % 2 == 0) 0xffffffff else 0xff000000)
    var card: MeshRenderer = null
    var materials = Vector.empty[Material]
    var ready = Vector.empty[sgl.util.Loader[?]]
    // The square is about 18 pixels across: more than three texels to a pixel.
    val scene = lit(Transform3D(position = Vec3(0f, 0f, 12f))) { context => _ =>
      val renderer = context.engine.renderer
      val textures = Vector(
        renderer.loadTexture2D(image),
        renderer.loadTexture2D(image, TextureSampling(mipmaps = true)),
        renderer.loadTexture2D(image, TextureSampling(smooth = true, mipmaps = true)))
      ready = textures.map(renderer.whenReady)
      materials = textures.map(renderer.createMaterial(_, emissive = 1f))
      card = place(context, renderer.createMesh(MeshData(facing(tiles = 1f), Array[Short](0, 1, 2, 0, 2, 3))), materials(0),
        Transform3D.Identity).require[MeshRenderer]
    }
    try {
      ready.foreach(await(scene, _))
      def middle(material: Material): Seq[Int] = {
        card.material = material
        val frame = scene.capture()
        for(dy <- -3 to 3; dx <- -3 to 3) yield pixel(frame, dx, dy)._1
      }
      val texels = middle(materials(0))
      assert(texels.forall(c => c == 0 || c == 255) && texels.distinct.size == 2, texels)
      for(material <- materials.drop(1)) {
        val averaged = middle(material)
        assert(averaged.forall(c => (c - 128).abs <= 8), averaged)
      }
    } finally scene.app.stop()
  }

  test("a cutout material draws and shadows only where its image is opaque enough") {
    // Two texels: red on the left, and nothing on the right.
    val image = png(2, 1)((x, _) => if(x == 0) 0xffff0000 else 0x00ff0000)
    var card: MeshRenderer = null
    var floor: MeshRenderer = null
    var whole: Material = null
    var cut: Material = null
    var renderer: Renderer = null
    var ready: sgl.util.Loader[?] = null
    val scene = lit(Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero)) { context => material =>
      renderer = context.engine.renderer
      val flat = renderer.createMesh(square)
      val texture = renderer.loadTexture2D(image)
      ready = renderer.whenReady(texture)
      whole = renderer.createMaterial(Some(texture), 0f, Color.White)
      cut = renderer.createMaterial(Some(texture), 0f, Color.White, alphaCutoff = 0.5f)
      floor = place(context, flat, material, Transform3D(scale = Vec3(8f, 1f, 8f))).require[MeshRenderer]
      // A unit above the floor, from -1 to 1: its left half is red.
      card = place(context, flat, whole, Transform3D(position = Vec3(0f, 1f, 0f), scale = Vec3(2f, 1f, 2f))).require[MeshRenderer]
      context.setGlobal(AmbientLight3D(intensity = 0.2f))
      // Shining down and toward +X: shadows fall a unit to the right.
      context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(1f, -1f, 0f)))
        .attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 1024, halfExtent = 5f, bias = 0.02f))))
    }
    try {
      await(scene, ready)
      val onLeft = Vec3(-0.5f, 1f, 0f)
      val onRight = Vec3(0.5f, 1f, 0f)
      // On the floor, under the shadow of each half, and seen past the card.
      val underLeft = Vec3(0.5f, 0f, 0.5f)
      val underRight = Vec3(1.5f, 0f, 0.5f)
      def red(color: (Int, Int, Int)): Boolean = color._1 > color._2 + 100 && color._1 > color._3 + 100

      val opaque = scene.capture()
      assert(red(scene.at(opaque, onLeft)) && red(scene.at(opaque, onRight)), s"${scene.at(opaque, onLeft)}, ${scene.at(opaque, onRight)}")
      val lit = brightness(scene.at(opaque, Vec3(-3f, 0f, 0.5f)))
      assert(lit - brightness(scene.at(opaque, underLeft)) > 3 * 100 && lit - brightness(scene.at(opaque, underRight)) > 3 * 100)
      assert(renderer.stats3D == RenderStats3D(PassStats3D(2, 4), PassStats3D(2, 4)))

      card.material = cut
      val masked = scene.capture()
      assert(red(scene.at(masked, onLeft)), s"${scene.at(masked, onLeft)}")
      // The floor shows through the right half, and the sun reaches under it.
      assert(!red(scene.at(masked, onRight)) && brightness(scene.at(masked, onRight)) == lit, s"${scene.at(masked, onRight)}")
      assert(scene.at(masked, underLeft) == scene.at(opaque, underLeft))
      assert(brightness(scene.at(masked, underRight)) == lit, s"${scene.at(masked, underRight)}")
      assert(renderer.stats3D == RenderStats3D(PassStats3D(2, 4), PassStats3D(2, 4)))

      // Out of the shadow cube, a mesh is drawn on the screen alone.
      floor.castsShadow = false
      card.spatial.local = Transform3D(position = Vec3(0f, 1f, -7f), scale = Vec3(2f, 1f, 2f))
      val _ = scene.capture()
      assert(renderer.stats3D == RenderStats3D(PassStats3D(0, 0), PassStats3D(2, 4)))
    } finally scene.app.stop()
  }

  test("of more point lights than a frame uses, the ones closest to the camera light it") {
    val xs = Vector(-4f, -2f, 0f, 2f, 4f)
    var lamps = Vector.empty[PointLight3D]
    val scene = lit(Transform3D.lookAt(Vec3(-3f, 8f, 6f), Vec3.Zero)) { context => material =>
      place(context, context.engine.renderer.createMesh(square), material, Transform3D(scale = Vec3(12f, 1f, 12f)))
      lamps = xs.map { x =>
        context.spawn3D("Lamp", Transform3D(position = Vec3(x, 0.5f, 0f)))
          .attach(new PointLight3D(_, range = 1.5f)).get[PointLight3D]
      }
    }
    try {
      assert(PointLight3D.MaxActive == 4)
      def litBelow(frame: CapturedFrame): Vector[Boolean] = xs.map(x => brightness(scene.at(frame, Vec3(x, 0f, 0f))) > 3 * 100)
      // The lamp at 4 is the farthest from the camera.
      assert(litBelow(scene.capture()) == Vector(true, true, true, true, false))
      // An inactive lamp takes no place.
      lamps(0).active = false
      assert(litBelow(scene.capture()) == Vector(false, true, true, true, true))
    } finally scene.app.stop()
  }
}
