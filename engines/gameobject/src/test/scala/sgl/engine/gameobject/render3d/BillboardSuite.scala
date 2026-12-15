package sgl.engine.gameobject.render3d

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.gameobject.{Color, World}
import sgl.engine.gameobject.render2d.Texture2D
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Mat4, Quaternion, Rect, Vec2, Vec3}

class BillboardSuite extends AnyFunSuite {
  private val size = Vec2(800f, 400f)
  private val texture = new Texture2D(1)

  // A camera at the origin, looking down -Z, with a field of view of 90
  // degrees: at a distance d it sees from -d to d up, and twice that across.
  private final class Scene {
    val world = new World
    import world.given
    world.globals.set[Render3DModule.type](Render3DModule)
    val camera: Camera3D = world.spawn3D("Camera").attach(new Camera3D(_, 90f.toRadians, near = 1f, far = 10f)).get[Camera3D]

    def billboard(at: Vec3, extent: Vec2, frame: Billboard.Frame = Billboard.Frame.Full): Billboard =
      world.spawn3D("Standee", Transform3D(position = at)).attach(new Billboard(_, texture, extent, frame = frame)).get[Billboard]
  }

  private def same(a: Rect, b: Rect): Boolean =
    Seq(a.left - b.left, a.top - b.top, a.width - b.width, a.height - b.height).forall(d => scala.math.abs(d) < 1e-3f)

  test("a billboard is drawn in the rectangle of the screen its frame gives, from its pivot") {
    val scene = new Scene
    val view = scene.camera.view(size)
    // Two units wide and high, standing on its anchor two units away.
    val standee = scene.billboard(Vec3(0f, 0f, -2f), Vec2(2f, 2f))
    assert(same(standee.screenBounds(view).get, Rect(300f, 0f, 200f, 200f)))
    standee.frame = Billboard.Frame(1f, 0f, 0.5f, 1f, pivot = Vec2(0f, 0.5f))
    assert(same(standee.screenBounds(view).get, Rect(400f, 100f, 200f, 200f)))
    // Off the screen, it is still somewhere; out of the near and far planes, nowhere.
    assert(same(scene.billboard(Vec3(6f, 0f, -2f), Vec2(2f, 2f)).screenBounds(view).get, Rect(900f, 0f, 200f, 200f)))
    assert(scene.billboard(Vec3(0f, 0f, 2f), Vec2(2f, 2f)).screenBounds(view).isEmpty)
    assert(scene.billboard(Vec3(0f, 0f, -11f), Vec2(2f, 2f)).screenBounds(view).isEmpty)
  }

  test("a billboard follows its object and parents, which do not turn or scale it") {
    val scene = new Scene
    import scene.world.given
    val parent = scene.world.spawn3D("Parent", Transform3D(
      position = Vec3(1f, 0f, -2f), rotation = Quaternion.rotationY(90f.toRadians), scale = Vec3.One * 3f))
    val standee = scene.world.spawn3D("Standee", Transform3D(position = Vec3(0f, 0f, 1f)))
      .attach(new Billboard(_, texture, Vec2(2f, 2f))).childOf(parent).get[Billboard]
    assert((standee.anchor - Vec3(4f, 0f, -2f)).length < 1e-5f)
    val bounds = standee.screenBounds(scene.camera.view(size)).get
    assert(scala.math.abs(bounds.width - 200f) < 1e-3f && scala.math.abs(bounds.height - 200f) < 1e-3f)
  }

  test("billboards lie along the screen of a turned camera") {
    val scene = new Scene
    scene.camera.spatial.local = Transform3D.lookAt(Vec3(0f, 5f, 5f), Vec3.Zero)
    val view = scene.camera.view(size)
    val standee = scene.billboard(Vec3.Zero, Vec2(1f, 1f))
    val bounds = standee.screenBounds(view).get
    // Its foot is at the middle of the screen, and it is as tall as it is wide.
    assert(scala.math.abs(bounds.centerX - 400f) < 1e-3f && scala.math.abs(bounds.bottom - 200f) < 1e-3f)
    assert(scala.math.abs(bounds.width - bounds.height) < 1e-3f)
  }

  test("the module submits every billboard as it is") {
    val scene = new Scene
    val frame = Billboard.Frame(0f, 0.5f, 0.5f, 1f)
    val standee = scene.billboard(Vec3(1f, 2f, 3f), Vec2(4f, 5f), frame)
    standee.color = Color(1f, 0f, 0f)
    var submitted = Vector.empty[(Vec3, Texture2D, Vec2, Color, Billboard.Frame)]
    BillboardRenderSystem.submit(scene.world, new Render3D {
      override def mesh(mesh: Mesh, material: Material, transform: Mat4, castsShadow: Boolean): Unit = ()
      override def painted(at: Vec3)(draw: Painter3D => Unit): Unit = ()
      override def billboard(at: Vec3, texture: Texture2D, size: Vec2, color: Color, frame: Billboard.Frame): Unit =
        submitted :+= ((at, texture, size, color, frame))
    })
    assert(submitted == Vector((Vec3(1f, 2f, 3f), texture, Vec2(4f, 5f), Color(1f, 0f, 0f), frame)))
  }

  test("a frame is a part of the texture with a finite pivot") {
    Billboard.Frame(1f, 0f, 0f, 1f, pivot = Vec2(-1f, 2f))
    intercept[IllegalArgumentException](Billboard.Frame(0f, 0f, 1.5f, 1f))
    intercept[IllegalArgumentException](Billboard.Frame(0.5f, 0f, 0.5f, 1f))
    intercept[IllegalArgumentException](Billboard.Frame(0f, 0f, 1f, 1f, pivot = Vec2(Float.NaN, 0f)))
  }
}
