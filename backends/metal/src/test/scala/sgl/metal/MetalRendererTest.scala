package sgl
package metal

import _root_.sgl.assets.AssetFactory
import _root_.sgl.engine.gameobject._
import _root_.sgl.engine.gameobject.render2d._
import _root_.sgl.engine.gameobject.render3d._
import _root_.sgl.engine.gameobject.spatial2d._
import _root_.sgl.engine.gameobject.spatial3d._
import _root_.sgl.geometry.{Mat4, Quaternion, Vec2, Vec3}

import java.nio.file.{Files, Paths}
import scala.util.Try

/** Draws scenes of the GameObject engine without a window, and looks at their
  * pixels. They are the ones that the headless tests of OpenGL have.
  */
object MetalRendererTest extends PixelTest {

  /** A game with that scene. */
  private final class TestApp(size: (Int, Int), scene: Scene) extends MetalAppBase
      with MetalGameObjectApp with WindowProvider with SystemLogProvider {
    final class TestWindow extends AbstractWindow {
      override def width: Int = size._1
      override def height: Int = size._2
      override def logicalPpi: Float = 160f
      override def xppi: Float = 160f
      override def yppi: Float = 160f
    }
    override type Window = TestWindow
    override val Window = new TestWindow
    override protected val MetalAssetsRoot: String = "."

    override def configure(builder: GameBuilder): Unit =
      builder.install(Render2DModule).install(Render3DModule).setGlobal(ClearColor(0f, 0f, 0f, 1f)).setInitialScene(scene)

    def start(): Unit = {
      startMetal()
      MetalBridge.sgl_metal_resize(size._1, size._2)
      create()
    }

    def capture(): CapturedFrame = {
      val captured = captureNextFrame()
      renderFrame(1.0 / 60.0)
      captured.value.get.get
    }

    def stop(): Unit =
      try dispose()
      finally stopMetal()
  }

  def main(args: Array[String]): Unit = {
    shapeTests()
    imageTests()
    meshTests()
    shadowTests()
    fogTests()
    finish()
  }

  private val Red2D = Color(1f, 0f, 0f)
  private val Green2D = Color(0f, 1f, 0f)
  private val Blue2D = Color(0f, 0f, 1f)

  /** A test that paints in units that are the pixels of a screen of 64x64. */
  private def paintTest(name: String)(setup: GameContext => Scope ?=> Painter2D => Unit)(body: TestApp => Unit): Unit = {
    val scene = new Scene {
      override def load(context: GameContext)(using Scope): Unit = {
        context.spawn2D("Camera", Transform2D(Vec2(32f, 32f))).attach(new Camera2D(_, Vec2(64f, 64f)))
        val paint = setup(context)
        context.addSystem(Stage.Render, GameSystem("paint")(summon[GameContext].global[Render2D].world(0f)(paint)))
      }
    }
    test(name) {
      val app = new TestApp((64, 64), scene)
      app.start()
      try body(app)
      finally app.stop()
    }
  }

  private def shapeTests(): Unit = {
    paintTest("rectangles and lines") { _ => painter =>
      painter.rect(0f, 0f, 10f, 10f, Red2D)
      painter.line(20f, 5f, 40f, 5f, 4f, Green2D)
    } { app =>
      val frame = app.capture()
      checkPixel(frame, 5, 5, Red)
      checkPixel(frame, 11, 5, Black)
      checkPixel(frame, 30, 5, Green)
      checkPixel(frame, 30, 8, Black)
      checkPixel(frame, 41, 5, Black)
    }

    paintTest("additive drawings add, others cover, and the frame is opaque") { _ => painter =>
      painter.rect(0f, 0f, 20f, 20f, Red2D)
      painter.additive { painter.rect(0f, 0f, 20f, 10f, Color(0f, 0f, 1f, 0.5f)) }
      painter.rect(10f, 0f, 10f, 10f, Color(0f, 1f, 0f, 0.5f))
    } { app =>
      val frame = app.capture()
      checkPixel(frame, 5, 15, Red)
      checkPixel(frame, 5, 5, (255, 0, 128))
      checkPixel(frame, 15, 5, (128, 128, 64))
      check((frame.rgba(3) & 0xff) == 255, "It is not")
    }

    var paintings = 0
    paintTest("baked drawings are placed, tinted, clipped, and painted once") { context =>
      val baked = context.engine.renderer.bake2D { painter =>
        paintings += 1
        painter.rect(0f, 0f, 10f, 10f, Red2D)
        painter.rect(0f, 10f, 10f, 10f, Color.White)
      }
      val empty = context.engine.renderer.bake2D(_ => ())
      painter => {
        painter.rect(0f, 0f, 64f, 64f, Blue2D)
        painter.baked(empty)
        painter.baked(baked, 20f, 20f)
        painter.baked(baked, 40f, 20f, scale = 2f, tint = Color(0f, 1f, 1f, 1f))
        painter.clip(Vec2(0f, 0f), Vec2(5f, 64f)) { painter.baked(baked) }
        painter.rect(25f, 20f, 5f, 5f, Green2D)
      }
    } { app =>
      for(_ <- 0 until 3) {
        val frame = app.capture()
        checkPixel(frame, 15, 5, Blue)
        checkPixel(frame, 22, 22, Red)
        checkPixel(frame, 27, 22, Green)
        checkPixel(frame, 22, 35, (255, 255, 255))
        checkPixel(frame, 42, 22, Black)
        checkPixel(frame, 58, 50, (0, 255, 255))
        checkPixel(frame, 4, 5, Red)
        checkPixel(frame, 5, 5, Blue)
      }
      check(paintings == 1, s"It is painted $paintings times")
    }

    paintTest("text, in a clip") { _ => painter =>
      painter.text("MMM", Vec2(0f, 0f), 40f, Green2D)
      // The same text, in red over the green one.
      painter.clip(Vec2(30f, 0f), Vec2(10f, 64f)) { painter.text("MMM", Vec2(0f, 0f), 40f, Red2D) }
    } { app =>
      val frame = app.capture()
      def in(columns: Range, color: (Int, Int, Int)): Int = columns.map(x => (0 until 64).count(y => pixel(frame, x, y) == color)).sum
      check(in(30 until 40, Red) > 20 && in(30 until 40, Green) == 0, "There is no red text in the clip")
      for(columns <- Vector(0 until 30, 40 until 64))
        check(in(columns, Green) > 20 && in(columns, Red) == 0, s"There is no green text in $columns")
    }

    paintTest("what is bright in the world glows, the right way up") { context =>
      context.setGlobal(Bloom(intensity = 1f, threshold = 0.5f))
      context.setGlobal(ClearColor(0f, 0f, 0.2f, 1f))
      context.addSystem(Stage.Render, GameSystem("screen") {
        summon[GameContext].global[Render2D].screen(0)(_.rect(0f, 0f, 4f, 4f, Color.White))
      })
      painter => {
        painter.rect(0f, 0f, 64f, 32f, Color(0.1f, 0f, 0f))
        painter.rect(28f, 8f, 8f, 8f, Color.White)
      }
    } { app =>
      for(_ <- 0 until 2) {
        val frame = app.capture()
        checkPixel(frame, 32, 12, (255, 255, 255))
        // A glow around it, none far away nor around what is on the screen.
        check(pixel(frame, 24, 12)._2 > 2, "It does not glow")
        checkPixel(frame, 32, 60, (0, 0, 51))
        checkPixel(frame, 3, 3, (255, 255, 255))
        check(pixel(frame, 5, 5) == pixel(frame, 58, 5), s"${pixel(frame, 5, 5)} near what is on the screen, and ${pixel(frame, 58, 5)} as far from the glow")
      }
    }

    var effect: Try[Effect2D] = null
    paintTest("effects are refused") { context =>
      effect = Try(context.engine.renderer.createEffect2D("vec4 effect(vec4 color, vec2 uv, vec2 position, vec4 params) { return color; }"))
      _ => ()
    } { app =>
      app.capture()
      checkFails[UnsupportedOperationException](effect)
    }
  }

  private def image(name: String): Array[Byte] = Files.readAllBytes(Paths.get(Assets + name))

  private def imageTests(): Unit = {
    var renderer: Renderer = null
    var pixels: Texture2D = null
    var broken: Texture2D = null
    var release = false
    paintTest("images, that can be released in a frame") { context =>
      renderer = context.engine.renderer
      pixels = renderer.loadTexture2D(AssetFactory.drawable(Assets + "pixels.png"))
      val copies = Vector.fill(20)(renderer.loadTexture2D(image("pixels.png")))
      broken = renderer.loadTexture2D(image("broken.png"))
      painter => {
        painter.sprite(pixels, 20f, 10f, 40f, 20f)
        // More than a draw can have.
        for((copy, i) <- copies.zipWithIndex) painter.sprite(copy, i + 0.5f, 40.5f, 1f, 1f, u0 = 0.25f, u1 = 0.5f, v1 = 0.5f)
        if(release) renderer.releaseTexture(pixels)
      }
    } { app =>
      for(i <- 0 until 2) {
        release = i == 1
        val frame = app.capture()
        checkPixel(frame, 5, 5, Red)
        checkPixel(frame, 15, 5, Green)
        checkPixel(frame, 25, 5, Blue)
        checkPixel(frame, 35, 5, (64, 32, 0))
        checkPixel(frame, 5, 15, (255, 255, 255))
        checkPixel(frame, 25, 15, Black)
        for(x <- 0 until 20) checkPixel(frame, x, 40, Green)
        checkPixel(frame, 20, 40, Black)
      }
      checkFails[RuntimeException](renderer.whenReady(broken).value.get)
      checkFails[IllegalStateException](renderer.whenReady(pixels).value.get)
    }
  }

  private val Size = 128
  private val FieldOfView = 60f.toRadians

  // A square of side 1 in the XZ plane, facing +Y.
  private val square = MeshData(Array(
    -0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 0f,
    0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 0f,
    0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f,
    -0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, 1f
  ), Array[Short](0, 1, 2, 0, 2, 3))

  // A square of side 2 facing +Z, with texture coordinates from 0 to `tiles`.
  private def facing(tiles: Float): Array[Float] = Array(
    -1f, 1f, 0f, 0f, 0f, 1f, 0f, 0f,
    1f, 1f, 0f, 0f, 0f, 1f, tiles, 0f,
    1f, -1f, 0f, 0f, 0f, 1f, tiles, tiles,
    -1f, -1f, 0f, 0f, 0f, 1f, 0f, tiles
  )
  private val towardCamera = Quaternion.rotationX(scala.math.Pi.toFloat / 2f)

  // A sun shining down, along -Y.
  private val overhead = Transform3D(rotation = Quaternion.rotationX(-scala.math.Pi.toFloat / 2f))

  private final class Seen(app: TestApp, camera: Transform3D) {
    def capture(): CapturedFrame = app.capture()

    /** The average color of the 5x5 pixels where a point of the world is seen. */
    def at(frame: CapturedFrame, p: Vec3): (Int, Int, Int) = {
      val m = (Mat4.perspective(FieldOfView, 1f, 0.1f, 50f) * camera.matrix.inverse).values
      def clip(i: Int): Float = m(i) * p.x + m(i + 4) * p.y + m(i + 8) * p.z + m(i + 12)
      val x = ((clip(0) / clip(3) + 1f) * 0.5f * frame.width).toInt
      val y = ((1f - clip(1) / clip(3)) * 0.5f * frame.height).toInt
      val around = for(dy <- -2 to 2; dx <- -2 to 2) yield pixel(frame, x + dx, y + dy)
      (around.map(_._1).sum / 25, around.map(_._2).sum / 25, around.map(_._3).sum / 25)
    }
  }

  /** A test that sees a scene from a camera. The scene is given a white material. */
  private def sceneTest(name: String, camera: Transform3D)(populate: GameContext => Material => Scope ?=> Unit)(body: Seen => Unit): Unit = {
    val scene = new Scene {
      override def load(context: GameContext)(using Scope): Unit = {
        context.spawn3D("Camera", camera).attach(new Camera3D(_, FieldOfView, near = 0.1f, far = 50f))
        populate(context)(context.engine.renderer.createMaterial(None, 0f, Color.White))
      }
    }
    test(name) {
      val app = new TestApp((Size, Size), scene)
      app.start()
      try body(new Seen(app, camera))
      finally app.stop()
    }
  }

  private def place(context: GameContext, mesh: Mesh, material: Material, transform: Transform3D)(using Scope): GameObject3D =
    context.spawn3D("Mesh", transform).attach(new MeshRenderer(_, mesh, material))

  private def brightness(color: (Int, Int, Int)): Int = color._1 + color._2 + color._3
  private def gray(value: Float): (Int, Int, Int) = { val c = (value * 255f).round; (c, c, c) }

  private def meshTests(): Unit = {
    sceneTest("a mesh without lights has the fixed shading, whichever way its transform mirrors it", Transform3D.lookAt(Vec3(0f, 0f, 4f), Vec3.Zero)) {
      context => material =>
        val mesh = context.engine.renderer.createMesh(square)
        place(context, mesh, material, Transform3D(position = Vec3(-1f, 0f, 0f), rotation = towardCamera))
        place(context, mesh, material, Transform3D(position = Vec3(1f, 0f, 0f), rotation = towardCamera, scale = Vec3(-1f, 2f, 1f)))
    } { seen =>
      val frame = seen.capture()
      val shade = gray(0.18f + 0.9f / Vec3(-0.5f, 0.4f, 1f).length)
      for(x <- Vector(-1f, 1f)) {
        val color = seen.at(frame, Vec3(x, 0f, 0f))
        check(near(color, shade), s"$color instead of $shade at $x")
      }
      checkPixel(frame, 0, 0, Black)
    }

    sceneTest("meshes hide what is behind them, and drawings in 2D are over them", Transform3D.lookAt(Vec3(0f, 0f, 4f), Vec3.Zero)) {
      context => _ =>
        val renderer = context.engine.renderer
        val mesh = renderer.createMesh(square)
        def color(color: Color): Material = renderer.createMaterial(None, 1f, color)
        // The near one first, so that the far one has to be hidden.
        place(context, mesh, color(Red2D), Transform3D(position = Vec3(0f, 0f, 1f), rotation = towardCamera))
        place(context, mesh, color(Green2D), Transform3D(rotation = towardCamera, scale = Vec3(3f, 1f, 3f)))
        context.addSystem(Stage.Render, GameSystem("paint") {
          summon[GameContext].global[Render2D].screen(0)(_.rect(60f, 60f, 4f, 4f, Color(0f, 0f, 1f, 0.5f)))
          // One behind the red mesh, and one before.
          val draw = summon[GameContext].global[Render3D]
          for((at, color) <- Vector((Vec3(0f, 0f, 0.5f), Blue2D), (Vec3(0f, 0.2f, 1.5f), Color(1f, 1f, 1f, 0.5f))))
            draw.painted(at) { painter =>
              val (r, u) = (painter.right * 0.1f, painter.up * 0.1f)
              painter.quad(at - r + u, at + r + u, at + r - u, at - r - u, color)
            }
        })
    } { seen =>
      val frame = seen.capture()
      checkPixel(frame, 66, 66, Red)
      checkPixel(frame, 62, 62, (128, 0, 128))
      check(near(seen.at(frame, Vec3(1f, 0f, 0f)), Green), s"${seen.at(frame, Vec3(1f, 0f, 0f))} beside it")
      check(near(seen.at(frame, Vec3(0f, 0.2f, 1.5f)), (255, 128, 128)), s"${seen.at(frame, Vec3(0f, 0.2f, 1.5f))} before it")
    }

    sceneTest("the sun and the ambient light", Transform3D.lookAt(Vec3(0f, 0f, 5f), Vec3.Zero)) { context => material =>
      place(context, context.engine.renderer.createMesh(MeshPrimitives.sphere(32, 16)), material, Transform3D.Identity)
      context.setGlobal(AmbientLight3D(intensity = 0.1f))
      // Shining along +X, onto the left of the sphere.
      context.spawn3D("Sun", Transform3D(rotation = Quaternion.rotationY(-scala.math.Pi.toFloat / 2f)))
        .attach(new DirectionalLight3D(_))
    } { seen =>
      val frame = seen.capture()
      val lit = seen.at(frame, Vec3(-0.7f, 0f, 0.7f))
      val away = seen.at(frame, Vec3(0.7f, 0f, 0.7f))
      check(brightness(lit) > brightness(away) + 3 * 100, s"$lit facing it, and $away away")
      // The ambient 0.1 in sRGB.
      check(near(away, (89, 89, 89), by = 3), s"$away away")
    }

    sceneTest("lights that have a place", Transform3D.lookAt(Vec3(0f, 8f, 6f), Vec3.Zero)) { context => material =>
      place(context, context.engine.renderer.createMesh(square), material, Transform3D(scale = Vec3(12f, 1f, 12f)))
      for((x, color) <- Vector(-2f -> Red2D, 2f -> Green2D))
        context.spawn3D("Lamp", Transform3D(position = Vec3(x, 0.5f, 0f))).attach(new PointLight3D(_, range = 1.5f, color = color))
    } { seen =>
      val frame = seen.capture()
      val (left, middle, right) = (seen.at(frame, Vec3(-2f, 0f, 0f)), seen.at(frame, Vec3.Zero), seen.at(frame, Vec3(2f, 0f, 0f)))
      check(left._1 > 100 && left._2 == 0, s"$left under the red one")
      check(right._2 > 100 && right._1 == 0, s"$right under the green one")
      check(middle == Black, s"$middle between them")
    }

    var card: MeshRenderer = null
    var materials = Vector.empty[Material]
    sceneTest("an image repeats, or is stretched from its edge", Transform3D(position = Vec3(0f, 0f, 2f))) { context => _ =>
      val renderer = context.engine.renderer
      val pixels = AssetFactory.rawImage(Assets + "pixels.png")
      val textures = Vector(renderer.loadTexture2D(pixels), renderer.loadTexture2D(pixels, TextureSampling(repeat = true)))
      materials = textures.map(renderer.createMaterial(_, emissive = 1f))
      // Twice the image across, with indices of 32 bits.
      val mesh = renderer.createMesh(MeshData.wide(facing(tiles = 2f), Array(0, 1, 2, 0, 2, 3)))
      card = place(context, mesh, materials(0), Transform3D.Identity).require[MeshRenderer]
    } { seen =>
      // In the first and second texels of the second image, from its first row.
      val at = Vector(Vec3(0.125f, 0.9f, 0f), Vec3(0.375f, 0.9f, 0f))
      // The last texel of the row, which is not opaque: a mesh is.
      val edge = seen.capture()
      check(at.map(seen.at(edge, _)).distinct.size == 1, s"${at.map(seen.at(edge, _))} past the edge")
      card.material = materials(1)
      val repeated = seen.capture()
      check(at.map(seen.at(repeated, _)) == Vector(Red, Green), s"${at.map(seen.at(repeated, _))} when it repeats")
    }

    sceneTest("an image seen small is averaged from its mipmaps", Transform3D(position = Vec3(0f, 0f, 12f))) { context => _ =>
      val renderer = context.engine.renderer
      val samplings = Vector(TextureSampling(), TextureSampling(mipmaps = true), TextureSampling(smooth = true, mipmaps = true))
      materials = samplings.map(s => renderer.createMaterial(renderer.loadTexture2D(image("checkerboard.png"), s), emissive = 1f))
      card = place(context, renderer.createMesh(MeshData(facing(tiles = 1f), Array[Short](0, 1, 2, 0, 2, 3))), materials(0),
        Transform3D.Identity).require[MeshRenderer]
    } { seen =>
      def middle(material: Material): Seq[Int] = {
        card.material = material
        val frame = seen.capture()
        for(dy <- -3 to 3; dx <- -3 to 3) yield pixel(frame, Size / 2 + dx, Size / 2 + dy)._1
      }
      val texels = middle(materials(0))
      check(texels.forall(c => c == 0 || c == 255) && texels.distinct.size == 2, s"$texels without")
      for(material <- materials.drop(1)) {
        val averaged = middle(material)
        check(averaged.forall(c => scala.math.abs(c - 128) <= 8), s"$averaged with")
      }
    }
  }

  private def shadowTests(): Unit = {
    var sun: DirectionalLight3D = null
    sceneTest("a mesh casts a shadow, and none on itself", Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero)) { context => material =>
      val renderer = context.engine.renderer
      val flat = renderer.createMesh(square)
      place(context, flat, material, Transform3D(scale = Vec3(6f, 1f, 6f)))
      // Its shadow is toward the camera from the middle of the floor.
      place(context, renderer.createMesh(MeshPrimitives.sphere(24, 12)), material,
        Transform3D(position = Vec3(0f, 1f, 1f), scale = Vec3(0.5f, 0.5f, 0.5f)))
      // Tilted by 80 degrees from the floor, toward +X.
      place(context, flat, material,
        Transform3D(position = Vec3(-2.5f, 0.6f, 0f), rotation = Quaternion.rotationZ(-80f.toRadians), scale = Vec3(1.2f, 1f, 1.2f)))
      context.setGlobal(AmbientLight3D(intensity = 0.2f))
      sun = context.spawn3D("Sun", overhead)
        .attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 4f, bias = 0.02f))))
        .require[DirectionalLight3D]
    } { seen =>
      val shadowed = seen.capture()
      sun.shadows = None
      val open = seen.capture()
      def both(p: Vec3) = (seen.at(shadowed, p), seen.at(open, p))
      val (dark, bright) = both(Vec3(0f, 0f, 1f))
      check(brightness(bright) - brightness(dark) > 3 * 100, s"$dark in the shadow, and $bright without")
      // Where it would be if the map were upside down.
      val (other, otherOpen) = both(Vec3(0f, 0f, -1f))
      check(other == otherOpen, s"$other away from it, and $otherOpen without")
      val (grazing, grazingOpen) = both(Vec3(-2.5f, 0.6f, 0f))
      check(near(grazing, grazingOpen, by = 2), s"$grazing at a grazing angle, and $grazingOpen without")
      // It is made again.
      sun.shadows = Some(ShadowMap3D(resolution = 1024, halfExtent = 4f, bias = 0.02f))
      val again = seen.at(seen.capture(), Vec3(0f, 0f, 1f))
      check(near(again, dark, by = 2), s"$again in another shadow map, and $dark before")
    }

    var card: MeshRenderer = null
    var cut: Material = null
    sceneTest("a cutout draws and shadows where its image is opaque", Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero)) { context => material =>
      val renderer = context.engine.renderer
      val flat = renderer.createMesh(square)
      val texture = renderer.loadTexture2D(image("cutout.png"))
      cut = renderer.createMaterial(Some(texture), 0f, Color.White, alphaCutoff = 0.5f)
      place(context, flat, material, Transform3D(scale = Vec3(8f, 1f, 8f)))
      // A unit above the floor, from -1 to 1: its left half is red.
      card = place(context, flat, renderer.createMaterial(Some(texture), 0f, Color.White),
        Transform3D(position = Vec3(0f, 1f, 0f), scale = Vec3(2f, 1f, 2f))).require[MeshRenderer]
      context.setGlobal(AmbientLight3D(intensity = 0.2f))
      // Shining down and toward +X: shadows fall a unit to the right.
      context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(1f, -1f, 0f)))
        .attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 1024, halfExtent = 5f, bias = 0.02f))))
    } { seen =>
      // On the floor, under the shadow of each half, and seen past the card.
      val underLeft = Vec3(0.5f, 0f, 0.5f)
      val underRight = Vec3(1.5f, 0f, 0.5f)
      val whole = seen.capture()
      val lit = brightness(seen.at(whole, Vec3(-3f, 0f, 0.5f)))
      check(lit - brightness(seen.at(whole, underLeft)) > 3 * 100 && lit - brightness(seen.at(whole, underRight)) > 3 * 100,
        s"${seen.at(whole, underLeft)} and ${seen.at(whole, underRight)} under it, and $lit elsewhere")

      card.material = cut
      val masked = seen.capture()
      val left = seen.at(masked, Vec3(-0.5f, 1f, 0f))
      check(left._1 > left._2 + 100, s"$left on the left")
      check(brightness(seen.at(masked, Vec3(0.5f, 1f, 0f))) == lit, "The floor is not seen through its right half")
      check(seen.at(masked, underLeft) == seen.at(whole, underLeft), "The left half has no shadow")
      check(brightness(seen.at(masked, underRight)) == lit, "The right half has a shadow")
    }
  }

  private def fogTests(): Unit = {
    val fog = Color(0.2f, 0.6f, 1f)
    // Before the fog, halfway into it, and beyond its end, then a translucent one beyond too.
    val quads = Vector((Vec3(-0.5f, 0f, -2f), Color(1f, 0f, 0f)), (Vec3(0f, 0f, -8f), Color(1f, 0f, 0f)),
      (Vec3(3f, 0f, -14f), Color(1f, 0f, 0f)), (Vec3(-6.5f, 0f, -14f), Color(1f, 1f, 1f, 0.5f)))
    var world: World = null
    sceneTest("the fog takes over what is far away", Transform3D.Identity) { context => _ =>
      world = context.world
      val renderer = context.engine.renderer
      val mesh = renderer.createMesh(square)
      // Under the painted ones.
      for((center, _) <- quads.take(3))
        place(context, mesh, renderer.createMaterial(None, 1f, Red2D),
          Transform3D(position = center * 0.98f + Vec3(0f, center.z * 0.25f, 0f), rotation = towardCamera, scale = Vec3.One * (-0.2f * center.z)))
      context.addSystem(Stage.Render, GameSystem("paint") {
        val draw = summon[GameContext].global[Render3D]
        for((center, color) <- quads) draw.painted(center) { painter =>
          val size = 0.1f * -center.z
          val (r, u) = (painter.right * size, painter.up * size)
          painter.quad(center - r + u, center + r + u, center + r - u, center - r - u, color)
        }
      })
    } { seen =>
      def painted(): Vector[(Int, Int, Int)] = {
        val frame = seen.capture()
        quads.map(quad => seen.at(frame, quad._1))
      }
      val clear = painted()
      check(clear.zip(Vector(Red, Red, Red, (128, 128, 128))).forall { case (a, b) => near(a, b) }, s"$clear without")
      world.globals.set(Fog3D(fog, start = 4f, end = 12f))
      val fogged = painted()
      // Half of the color of the fog over the black behind the last one.
      check(fogged.zip(Vector(Red, (153, 77, 128), (51, 153, 255), (26, 77, 128))).forall { case (a, b) => near(a, b, by = 3) }, s"$fogged")
      val frame = seen.capture()
      val meshes = quads.take(3).map { case (center, _) => seen.at(frame, center * 0.98f + Vec3(0f, center.z * 0.25f, 0f)) }
      check(meshes(0) == Red && near(meshes(2), (51, 153, 255), by = 3), s"$meshes of the meshes")
      check(meshes(1)._1 > 130 && meshes(1)._1 < 175 && meshes(1)._3 > 100 && meshes(1)._3 < 160, s"$meshes of the meshes")
    }
  }
}
