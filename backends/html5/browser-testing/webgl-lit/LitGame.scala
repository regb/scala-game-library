package sgl.html5.testing.webgl
package lit

import _root_.sgl.engine.gameobject._
import _root_.sgl.engine.gameobject.render2d.Texture2D
import _root_.sgl.engine.gameobject.render3d._
import _root_.sgl.engine.gameobject.spatial3d._
import _root_.sgl.geometry.{Quaternion, Vec2, Vec3}
import _root_.sgl.util.Loader

/** A floor under a tilted sun, seen from above. Over it, a card whose right
  * half is cut out of its image, and a strip that tiles its image twice.
  * Far behind, a wall and a painted quad that are all in the fog.
  *
  * Once drawn, it writes to the console where the points of `Points` are on
  * the canvas, then what the frame drew.
  */
trait LitGame extends OpenGLGameObjectApp {
  // Two texels: red then nothing, and red then green.
  private val Cutout = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAAD0lEQVR4nGP4z8DwH4gZABD4Av6s6Ub4AAAAAElFTkSuQmCC"
  private val Stripes = "iVBORw0KGgoAAAANSUhEUgAAAAIAAAABCAYAAAD0In+KAAAADklEQVR4nGP4z8DwHwQBEPgD/U6VwW8AAAAASUVORK5CYII="

  private val Points = Vector(
    "card-left" -> Vec3(-0.5f, 1f, 0f),
    "card-right" -> Vec3(0.5f, 1f, 0f),
    // On the floor, where the shadow of each half of the card would be.
    "under-left" -> Vec3(0.5f, 0f, 0.5f),
    "under-right" -> Vec3(1.5f, 0f, 0.5f),
    "floor" -> Vec3(-3f, 0f, 1.5f),
    // The first texel of the strip, then both texels of its second tile.
    "tile-0" -> Vec3(-2.875f, 1f, 0f),
    "tile-1-red" -> Vec3(-2.375f, 1f, 0f),
    "tile-1-green" -> Vec3(-2.125f, 1f, 0f),
    "wall" -> Vec3(0f, -11.9f, -31.2f),
    "painted" -> Vec3(9f, -11.9f, -31.2f)
  )

  // A square in the XZ plane facing +Y, with texture coordinates up to `tiles`.
  private def square(tiles: Float): Array[Float] = Array(
    -0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 0f,
    0.5f, 0f, -0.5f, 0f, 1f, 0f, tiles, 0f,
    0.5f, 0f, 0.5f, 0f, 1f, 0f, tiles, tiles,
    -0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, tiles
  )

  private object GameScene extends AsyncScene[(Texture2D, Texture2D)] {
    override def preload(context: GameContext)(using Scope): Loader[(Texture2D, Texture2D)] = {
      val renderer = context.engine.renderer
      val decoder = java.util.Base64.getDecoder
      val cutout = renderer.loadTexture2D(decoder.decode(Cutout))
      val stripes = renderer.loadTexture2D(decoder.decode(Stripes), TextureSampling(mipmaps = true, repeat = true))
      renderer.whenReady(cutout).zip(renderer.whenReady(stripes)).map(_ => (cutout, stripes))
    }

    override def load(context: GameContext, images: (Texture2D, Texture2D))(using Scope): Unit = {
      val renderer = context.engine.renderer
      val camera = context.spawn3D("camera", Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero))
        .attach(new Camera3D(_, 60f.toRadians, near = 0.1f, far = 50f)).get[Camera3D]
      val flat = renderer.createMesh(MeshData(square(tiles = 1f), Array[Short](0, 1, 2, 0, 2, 3)))
      val tiled = renderer.createMesh(MeshData.wide(square(tiles = 2f), Array(0, 1, 2, 0, 2, 3)))
      val white = renderer.createMaterial(None, 0f, Color.White)
      def place(mesh: Mesh, material: Material, transform: Transform3D, castsShadow: Boolean): Unit = {
        val _ = context.spawn3D("mesh", transform).attach(new MeshRenderer(_, mesh, material, castsShadow))
      }
      place(flat, white, Transform3D(scale = Vec3(8f, 1f, 8f)), castsShadow = false)
      place(flat, renderer.createMaterial(Some(images._1), 0f, Color.White, alphaCutoff = 0.5f),
        Transform3D(position = Vec3(0f, 1f, 0f), scale = Vec3(2f, 1f, 2f)), castsShadow = true)
      place(tiled, renderer.createMaterial(images._2, emissive = 1f),
        Transform3D(position = Vec3(-2.5f, 1f, 0f)), castsShadow = false)
      // Facing the camera, beyond where the fog ends.
      place(flat, white, Transform3D(position = Vec3(0f, -11.9f, -31.2f),
        rotation = Quaternion.rotationX(scala.math.Pi.toFloat / 2f), scale = Vec3(6f, 1f, 6f)), castsShadow = false)
      // Behind the camera, and outside of the shadow volume: never drawn.
      place(flat, white, Transform3D(position = Vec3(0f, 9f, 9f)), castsShadow = true)

      context.setGlobal(ClearColor(0f, 0f, 0f, 1f))
      context.setGlobal(AmbientLight3D(intensity = 0.2f))
      context.setGlobal(Fog3D(Color(0.2f, 0.6f, 1f), start = 20f, end = 30f))
      // Shining down and toward +X: shadows fall a unit to the right.
      context.spawn3D("sun", Transform3D.lookAt(Vec3.Zero, Vec3(1f, -1f, 0f)))
        .attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 1024, halfExtent = 5f, bias = 0.02f))))

      var frames = 0
      context.addSystem(Stage.Render, GameSystem("report") {
        // A red quad facing the screen, as far in the fog as the wall beside it.
        val center = Vec3(9f, -11.9f, -31.2f)
        summon[GameContext].global[Render3D].painted(center) { painter =>
          val (r, u) = (painter.right * 3f, painter.up * 3f)
          painter.quad(center - r + u, center + r + u, center + r - u, center - r - u, Color(1f, 0f, 0f))
        }
        frames += 1
        if(frames == 3) {
          val view = camera.view(summon[GameContext].global[ScreenSize].size)
          for((name, point) <- Points) {
            val at = view.worldToScreen(point).fold(Vec2(-1f, -1f))(_.position)
            println(s"point $name ${at.x.round} ${at.y.round}")
          }
          val stats = renderer.stats3D
          println(s"stats ${stats.shadows.draws} ${stats.shadows.triangles} ${stats.meshes.draws} ${stats.meshes.triangles}")
        }
      })
    }
  }

  override def configure(builder: GameBuilder): Unit =
    builder.install(Render3DModule).setInitialScene(GameScene)
}
