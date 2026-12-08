package sgl.examples.gameobject.kit
package core

import sgl.{Input, InputProcessor}
import sgl.engine.gameobject.*
import sgl.engine.gameobject.render2d.{Render2D, Texture2D}
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.render3d.GlbModel.{Fit, MaterialOverride, Pivot}
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Quaternion, Vec2, Vec3}
import sgl.util.Loader

final case class Kit(
    floor: GlbModel.Loaded,
    wall: GlbModel.Loaded,
    pillar: GlbModel.Loaded,
    prop: GlbModel.Loaded,
    brass: Texture2D,
    stone: Texture2D
)

object KitUv {
  // This tile has nonzero extents on all axes. Project X/Z across the top,
  // and run the grain along the vertical face with Y sampling the bottom band.
  val floor: GlbModel.UvMapping = (bounds, p, n, _) => {
    val x = (p.x - bounds.min.x) / bounds.size.x
    val y = (p.y - bounds.min.y) / bounds.size.y
    val z = (p.z - bounds.min.z) / bounds.size.z
    if(math.abs(n.y) > 0.5f) Vec2(x, z * 0.68f)
    else Vec2(if(math.abs(n.x) > math.abs(n.z)) z else x, 0.98f - y * 0.26f)
  }
}

trait AbstractApp extends OpenGLGameObjectApp with AssetsProvider {
  override def configure(builder: GameBuilder): Unit =
    builder
      .install(Render3DModule)
      .setGlobal(ClearColor(0.045f, 0.065f, 0.09f, 1f))
      .setInitialScene(Room)

  private object Room extends AsyncScene[Kit] {
    override def preload(context: GameContext)(using Scope): Loader[Kit] = {
      val floor = context.track(GlbModel.load(context, System, Assets.binary.floor, uvMapping = Some(KitUv.floor)))
      val wall = context.track(GlbModel.load(context, System, Assets.binary.wall))
      val pillar = context.track(GlbModel.load(context, System, Assets.binary.pillar))
      val prop = context.track(GlbModel.load(context, System, Assets.binary.prop, keepHierarchy = true))
      val renderer = context.engine.renderer
      val brass = context.track(renderer.whenReady(renderer.loadTexture2D(Assets.rawImage.texturesBrass)))
      val stone = context.track(renderer.whenReady(renderer.loadTexture2D(Assets.rawImage.texturesStone)))
      for {
        f <- floor
        w <- wall
        p <- pillar
        c <- prop
        b <- brass
        s <- stone
      } yield Kit(f, w, p, c, b, s)
    }

    override def load(context: GameContext, kit: Kit)(using Scope): Unit = placeRoom(context, kit)
  }

  protected def placeRoom(context: GameContext, kit: Kit)(using scope: Scope): Unit = {
    val room = context.spawn3D("Room")
    val floor = kit.floor.fit(Vec3(1f, 0.16f, 1f), Fit.PerAxis, Pivot.BottomCenter)
    val wall = kit.wall.fit(Vec3(1f, 0.95f, 0.22f), Fit.PerAxis, Pivot.BottomCenter)
    val pillar = kit.pillar.fit(Vec3(0.46f, 1.43f, 0.46f), Fit.PerAxis, Pivot.BottomCenter)
    val prop = kit.prop.fit(Vec3(0.95f, 0.70f, 0.78f), pivot = Pivot.BottomCenter)

    // Two swatches from one image. Both materials reuse the same uploaded floor parts.
    val swatches = Vector(0f, 0.5f).map { offset =>
      MaterialOverride(tint = Some(Color.White), texture = Some(kit.stone),
        uv = Some(TextureUvTransform(scale = Vec2(0.5f, 1f), offset = Vec2(offset, 0f))))
    }
    for(x <- 0 until 6; z <- 0 until 5)
      kit.floor.instantiate(room, s"Floor $x,$z", Transform3D(position = Vec3(x - 2.5f, -0.16f, z - 2f)),
        adjustment = floor, material = swatches((x + z) % 2))
    for(x <- 0 until 6) {
      kit.wall.instantiate(room, s"Back wall $x", Transform3D(position = Vec3(x - 2.5f, 0f, -2.39f)), adjustment = wall)
    }
    for(side <- Vector(-1f, 1f); z <- -2 to 1) {
      kit.wall.instantiate(room, "Side wall",
        Transform3D(Vec3(side * 2.89f, 0f, z.toFloat), Quaternion.rotationY(math.Pi.toFloat / 2)), adjustment = wall)
    }
    for(x <- Vector(-2.89f, 2.89f); z <- Vector(-2.39f, 1.55f)) {
      kit.pillar.instantiate(room, "Pillar", Transform3D(position = Vec3(x, 0f, z)), adjustment = pillar)
    }

    kit.prop.instantiate(room, "Wooden chest", Transform3D(position = Vec3(-1.35f, 0f, -0.65f)), adjustment = prop)
    val variant = kit.prop.instantiate(room, "Tinted chest", Transform3D(position = Vec3(1.25f, 0f, 0.4f)),
      adjustment = prop,
      material = MaterialOverride(tint = Some(Color(0.16f, 0.95f, 1f)), emissive = Some(0.2f)),
      partMaterials = Map(3 -> MaterialOverride(tint = Some(Color.White), texture = Some(kit.brass))))
    val hinge = variant.nodes(1)
    hinge.spatial.local = hinge.local.copy(rotation = Quaternion.rotationX(-0.58f))

    context.spawn3D("Ambient").attach(new AmbientLight3D(_, intensity = 0.48f))
    val medium = ShadowMap3D(resolution = 512, halfExtent = 4.8f, bias = 0.035f)
    val sun = context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(0.65f, -1.6f, 0.86f)))
      .attach(new DirectionalLight3D(_, intensity = 0.84f, shadows = Some(medium))).get[DirectionalLight3D]
    Input.setInputProcessor(new InputProcessor {
      override def keyDown(key: Input.Keys.Key): Boolean = key match {
        case Input.Keys.L => sun.shadows = None; true
        case Input.Keys.M => sun.shadows = Some(medium); true
        case _ => false
      }
    })
    scope.onDestroy(() => Input.clearInputProcessor())
    context.addSystem(Stage.Render, GameSystem("kit-placement.quality") {
      val setting = if(sun.shadows.isEmpty) "LOW  /  Shadows off" else "MEDIUM  /  512 px shadows"
      summon[GameContext].global[Render2D].screen() { painter =>
        painter.text("Mixed Kit", Vec2(25f, 20f), 30f, bold = true)
        painter.text(setting + "     (L / M)", Vec2(26f, 63f), 15f)
      }
    })

    context.spawn3D("Camera", Transform3D.lookAt(Vec3(5.8f, 6.4f, 7.5f), Vec3(0f, 0.18f, -0.3f)))
      .attach(new Camera3D(_, 36f.toRadians, near = 0.1f, far = 50f))
  }
}
