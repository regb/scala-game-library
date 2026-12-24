package sgl.examples.gameobject.tabletop
package core

import stainless.lang.StaticChecks._
import sgl.Input
import sgl.engine.gameobject._
import sgl.engine.gameobject.render3d._
import sgl.engine.gameobject.spatial3d._
import sgl.geometry.Vec3

/** A table top lit by a sun with shadows, two lamps and an ambient light.
  * S toggles the shadows, L the lamps and D the sun.
  */
trait AbstractApp extends OpenGLGameObjectApp {
  override def configure(builder: GameBuilder): Unit =
    builder
      .install(Render3DModule)
      .setGlobal(ClearColor(0.065f, 0.082f, 0.11f, 1f))
      .setInitialScene(Tabletop)

  protected val cameraPose: Transform3D = Transform3D.lookAt(Vec3(3.3f, 7.4f, 11.5f), Vec3(0f, -0.7f, 0.15f))
  protected val fieldOfView: Float = 43f.toRadians
  require(0f < fieldOfView && fieldOfView < 3f)

  private object Tabletop extends Scene {
    override def load(context: GameContext)(using Scope): Unit = {
      val renderer = context.engine.renderer
      val box = renderer.createMesh(unitBox)
      val bulb = renderer.createMesh(MeshPrimitives.sphere(20, 12))
      def solid(color: Color, emissive: Float = 0f): Material = renderer.createMaterial(None, emissive, color)

      val stone = solid(Color(0.28f, 0.32f, 0.39f))
      val trim = solid(Color(0.12f, 0.16f, 0.23f))
      def block(name: String, position: Vec3, size: Vec3, material: Material): Unit =
        context.spawn3D(name, Transform3D(position = position, scale = size)).attach(new MeshRenderer(_, box, material))
      block("Table edge", Vec3(0f, -0.35f, 0f), Vec3(10.2f, 0.5f, 7.7f), trim)
      block("Tabletop", Vec3(0f, -0.1f, 0f), Vec3(10f, 0.2f, 7.5f), stone)
      block("Tall pillar", Vec3(0f, 1.05f, 0.35f), Vec3(1.05f, 2.1f, 1.05f), stone)
      block("Pillar cap", Vec3(0f, 2.12f, 0.35f), Vec3(1.2f, 0.18f, 1.2f), trim)
      block("Short pillar", Vec3(1.9f, 0.68f, -0.9f), Vec3(0.78f, 1.36f, 0.78f), stone)

      // A lamp is a pedestal, a glowing bulb and a point light above it.
      def lamp(name: String, base: Vec3, color: Color, range: Float, intensity: Float): PointLight3D = {
        require(range >= 0f && intensity >= 0f)
        val stand = context.spawn3D(name, Transform3D(position = base))
        context.spawn3D(s"$name pedestal", Transform3D(position = Vec3(0f, 0.29f, 0f), scale = Vec3(0.55f, 0.58f, 0.55f)))
          .attach(new MeshRenderer(_, box, trim)).childOf(stand)
        context.spawn3D(s"$name bulb", Transform3D(position = Vec3(0f, 0.78f, 0f), scale = Vec3(0.15f, 0.24f, 0.15f)))
          .attach(new MeshRenderer(_, bulb, solid(color, emissive = 1.3f))).childOf(stand)
        context.spawn3D(s"$name light", Transform3D(position = Vec3(0f, 0.88f, 0f)))
          .attach(new PointLight3D(_, range, color, intensity)).childOf(stand).get[PointLight3D]
      }
      val torch = lamp("Torch", Vec3(-3.1f, 0f, 1.4f), Color(1f, 0.23f, 0.035f), range = 3.2f, intensity = 5f)
      val crystal = lamp("Crystal", Vec3(3.1f, 0f, 0.4f), Color(0.025f, 0.68f, 1f), range = 3.6f, intensity = 4f)

      // Set for this scene only, it goes away with it.
      context.setGlobal(AmbientLight3D(Color(0.82f, 0.9f, 1f), intensity = 0.15f))

      // Local -Z points down across the table. The sun's position, the middle
      // of the table, is the middle of the shadow cube, which holds the table.
      val shadows = ShadowMap3D(resolution = 1024, halfExtent = 7f, bias = 0.02f)
      val sun = context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(0.55f, -1f, 0.9f)))
        .attach(new DirectionalLight3D(_, Color(1f, 0.95f, 0.86f), intensity = 1.15f, shadows = Some(shadows)))
        .get[DirectionalLight3D]

      context.spawn3D("Camera", cameraPose).attach(new Camera3D(_, fieldOfView, near = 0.1f, far = 50f))

      context.addSystem(Stage.Update, new GameSystem {
        override val id: SystemId = SystemId("lit-tabletop.toggles")
        private var held = Set.empty[Input.Keys.Key]
        private def pressed(key: Input.Keys.Key): Boolean = {
          val down = Input.isKeyPressed(key)
          val wasDown = held(key)
          held = if(down) held + key else held - key
          down && !wasDown
        }

        override def run(context: GameContext)(using Scope): Unit = {
          if(pressed(Input.Keys.S)) sun.shadows = if(sun.shadows.isDefined) None else Some(shadows)
          if(pressed(Input.Keys.L)) {
            torch.active = !torch.active
            crystal.active = torch.active
          }
          if(pressed(Input.Keys.D)) sun.active = !sun.active
        }
      })
    }
  }

  // A cube of side 1 around the origin, a face of four vertices per side.
  private def unitBox: MeshData = {
    // The two axes along each face have a cross product equal to its normal.
    val faces = Vector(
      (Vec3.UnitX, Vec3.UnitY, Vec3.UnitZ),
      (Vec3.UnitY, Vec3.UnitZ, Vec3.UnitX),
      (Vec3.UnitZ, Vec3.UnitX, Vec3.UnitY)
    ).flatMap { case (normal, u, v) => Vector((normal, u, v), (normal * -1f, v, u)) }
    val corners = Vector((0f, 0f), (1f, 0f), (1f, 1f), (0f, 1f))
    val vertices = faces.flatMap { case (n, u, v) =>
      corners.flatMap { case (s, t) =>
        val p = n * 0.5f + u * (s - 0.5f) + v * (t - 0.5f)
        Vector(p.x, p.y, p.z, n.x, n.y, n.z, s, t)
      }
    }
    val indices = faces.indices.flatMap(face => Vector(0, 1, 2, 0, 2, 3).map(i => (face * 4 + i).toShort))
    MeshData(vertices.toArray, indices.toArray)
  }
}
