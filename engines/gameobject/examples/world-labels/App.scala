package sgl.examples.gameobject.worldlabels
package core

import scala.collection.mutable

import sgl.{Input, InputProcessor, PointerInputProcessor}
import sgl.engine.gameobject.*
import sgl.engine.gameobject.extras.{HudLayout, Ui, UiBox, UiInput, UiTheme}
import sgl.engine.gameobject.render2d.{Render2D, Texture2D}
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Mat4, Vec2, Vec3}
import sgl.util.Loader

trait AbstractApp extends OpenGLGameObjectApp with AssetsProvider {
  private final case class Crew(name: String, role: String, hp: Int, obj: GameObject3D, billboard: Billboard)

  private val mint = Color(0.39f, 0.88f, 0.75f)
  private val theme = UiTheme(
    panel = Color(0.064f, 0.11f, 0.16f), border = Color(0.15f, 0.27f, 0.33f),
    disabled = Color(0.11f, 0.20f, 0.25f), text = Color(0.91f, 0.96f, 0.97f),
    dim = Color(0.59f, 0.73f, 0.77f)
  )
  private var crew = Vector.empty[Crew]
  private var selected: Option[Crew] = None
  private val taps = mutable.ArrayBuffer.empty[Vec2]

  def ready: Boolean = crew.nonEmpty
  def selectedName: Option[String] = selected.map(_.name)

  private def viewportSize: Vec2 = Vec2(Window.width.toFloat, Window.height.toFloat)

  def hudLayout: HudLayout = {
    val size = viewportSize
    val margin = 36f
    val panelWidth = scala.math.min(294f, size.x * 0.28f)
    val panel = UiBox(size.x - margin - panelWidth, margin, panelWidth, scala.math.max(0f, size.y - 2f * margin))
    val notice = UiBox(margin, size.y - margin - 72f, scala.math.min(570f, scala.math.max(0f, panel.x - 2f * margin)), 72f)
    HudLayout(Vector(panel), notice = Some(notice))
  }

  override def configure(builder: GameBuilder): Unit =
    builder.install(Render3DModule)
      .setGlobal(ClearColor(0.032f, 0.066f, 0.10f, 1f))
      .setInitialScene(Outpost)

  private object Outpost extends AsyncScene[Vector[Texture2D]] {
    override def preload(context: GameContext)(using Scope): Loader[Vector[Texture2D]] = {
      val renderer = context.engine.renderer
      val images = Vector(Assets.rawImage.scout, Assets.rawImage.pilot, Assets.rawImage.tech, Assets.rawImage.medic, Assets.rawImage.ranger)
      val loads = images.map(asset => context.track(renderer.whenReady(renderer.loadTexture2D(asset))))
      loads.foldLeft(Loader.successful(Vector.empty[Texture2D])) { (loaded, next) =>
        for(previous <- loaded; texture <- next) yield previous :+ texture
      }
    }

    override def load(context: GameContext, textures: Vector[Texture2D])(using scope: Scope): Unit = {
      context.spawn3D("Camera", Transform3D.lookAt(Vec3(2.9f, 6.8f, 11.5f), Vec3(1.65f, 0.22f, 0f)))
        .attach(new Camera3D(_, 39f.toRadians, near = 0.1f, far = 40f))
      val board = new Board(context)
      val standees = Vector(
        ("Scout", "Terrain survey", 8, Vec3(0.15f, 0f, 2f)),
        ("Pilot", "Shuttle operations", 6, Vec3(0.18f, 0f, 1.22f)),
        ("Tech", "Relay maintenance", 5, Vec3(-2.4f, 0f, 1.2f)),
        ("Medic", "Field support", 9, Vec3(-1.8f, 0f, -1.6f)),
        ("Ranger", "Perimeter watch", 7, Vec3(2.6f, 0f, -1.5f))
      )
      crew = standees.zip(textures).map { case ((name, role, hp, position), texture) =>
        val actor = context.spawn3D(name, Transform3D(position = position))
          .attach(new Billboard(_, texture, Vec2(1.36f, 1.76f)))
        Crew(name, role, hp, actor, actor.get[Billboard])
      }
      context.addSystem(Stage.Render, new OutpostRender(board))

      Input.setInputProcessor(new InputProcessor with PointerInputProcessor {
        override def pointerDown(x: Int, y: Int, pointer: Int, button: Input.MouseButtons.MouseButton): Boolean = {
          if(button != Input.MouseButtons.Left) false
          else {
            taps += Vec2(x.toFloat, y.toFloat)
            true
          }
        }
      })
      scope.onDestroy(() => {
        Input.clearInputProcessor()
        taps.clear()
        selected = None
        crew = Vector.empty
      })
    }
  }

  private final class OutpostRender(board: Board) extends GameSystem {
    override val id: SystemId = SystemId("beacon-watch.render")

    override def run(context: GameContext)(using Scope): Unit = {
      val hud = hudLayout
      val input = new UiInput(taps.toVector)
      taps.clear()
      // Draw and hit-test the same boxes. Any widgets would take their taps
      // before blockPanels keeps the remaining panel taps off the board.
      hud.blockPanels(input)
      input.remainingTaps.foreach { point =>
        selected = Billboard.pick(context.world, viewportSize, point)
          .flatMap(sprite => crew.find(_.billboard == sprite))
      }

      val scene = context.global[Render3D]
      board.submit(scene)
      selected.foreach { member =>
        val p = member.billboard.anchor
        scene.painted(p) { painter =>
          val y = p.y + 0.012f
          def stripe(x: Float, z: Float, w: Float, d: Float): Unit =
            painter.quad(Vec3(x, y, z), Vec3(x + w, y, z), Vec3(x + w, y, z + d), Vec3(x, y, z + d), mint)
          stripe(p.x - 0.45f, p.z - 0.34f, 0.9f, 0.055f)
          stripe(p.x - 0.45f, p.z + 0.34f, 0.9f, 0.055f)
          stripe(p.x - 0.45f, p.z - 0.34f, 0.055f, 0.72f)
          stripe(p.x + 0.395f, p.z - 0.34f, 0.055f, 0.72f)
        }
      }

      val labels = new WorldLabels(nudgeApart = true, theme = theme.copy(textSize = 17f), healthColor = mint)
      crew.foreach { member =>
        labels.on(member.obj, Vec3(0f, 1.81f, 0f), member.name, health = Some(member.hp / 10f))
      }
      labels.submit(context)

      val ui = new Ui(input, theme)
      drawHud(ui, hud)
      ui.submit(context.global[Render2D], order = 10)
    }
  }

  private def drawHud(ui: Ui, hud: HudLayout): Unit = {
    ui.text("FIELD STATION  /  07", 36f, 37f, size = 15f, color = mint, bold = true)
    ui.text("Beacon Watch", 36f, 60f, size = 40f, bold = true)
    ui.text("MORNING SHIFT   /   SURVEY GRID", 38f, 114f, size = 14f, color = theme.dim)

    val side = hud.panels.head
    val body = side.inset(18f)
    ui.panel(side)
    ui.text("FIELD TERMINAL", body.x, body.y + 3f, color = mint, bold = true)
    ui.fill(UiBox(body.x, body.y + 33f, body.width, 1f), theme.border)
    ui.text("ACTIVE SELECTION", body.x, body.y + 55f, size = 13f, color = theme.dim)
    ui.text(selectedName.getOrElse("No selection"), body.x, body.y + 77f, size = 29f, bold = true)
    ui.textBox(selected.map(_.role).getOrElse("Click a surveyor on the board."),
      UiBox(body.x, body.y + 118f, body.width, 44f))
    selected.foreach { member =>
      ui.bar(UiBox(body.x, body.y + 157f, body.width, 7f), member.hp / 10f, mint)
      ui.text(s"${member.hp} / 10 SIGNAL", body.x, body.y + 172f, size = 13f, color = theme.dim)
    }

    ui.text("SHIFT ROSTER  /  05", body.x, body.y + 225f, size = 14f, color = mint, bold = true)
    crew.zipWithIndex.foreach { case (member, i) =>
      val y = body.y + 257f + i * 42f
      ui.fill(UiBox(body.x, y, body.width, 1f), theme.border)
      ui.text(f"${i + 1}%02d", body.x, y + 12f, size = 13f, color = theme.dim)
      ui.text(member.name, body.x + 34f, y + 10f, bold = selected.contains(member))
      ui.bar(UiBox(body.x + body.width * 0.76f, y + 19f, body.width * 0.24f, 4f), member.hp / 10f, mint)
    }
    if(body.height > 540f) {
      ui.fill(UiBox(body.x, body.y + body.height - 29f, body.width, 1f), theme.border)
      ui.text("01  /  LIVE BOARD", body.x, body.y + body.height - 18f, size = 13f, color = theme.dim)
    }

    hud.notice.foreach { notice =>
      val inner = notice.inset(12f)
      ui.panel(notice)
      ui.fill(UiBox(notice.x + 2f, notice.y + 2f, 3f, notice.height - 4f), mint)
      ui.text("DISPATCH", inner.x + 6f, inner.y - 1f, size = 13f, color = mint, bold = true)
      val message = selected.fold("Outpost online. Pick a surveyor to inspect their signal.")(m => s"${m.name} selected. Signal ${m.hp} of 10.")
      ui.textBox(message, UiBox(inner.x + 6f, inner.y + 20f, scala.math.max(0f, inner.width - 6f), inner.height - 20f))
    }
  }
}

/** The board is static, so prepare all its mesh placements once. */
private final class Board(context: GameContext)(using Scope) {
  private val renderer = context.engine.renderer
  private val cube = renderer.createMesh(Board.cube)
  private val floorA = solid(Color(0.19f, 0.32f, 0.36f))
  private val floorB = solid(Color(0.15f, 0.27f, 0.31f))
  private val base = solid(Color(0.11f, 0.20f, 0.28f))
  private val edge = solid(Color(0.27f, 0.47f, 0.54f))
  private val bulb = solid(Color(0.42f, 0.84f, 0.78f))

  private def solid(color: Color): Material = renderer.createMaterial(None, emissive = 0.56f, baseColor = color)
  private def block(x: Float, y: Float, z: Float, w: Float, h: Float, d: Float, material: Material): (Mat4, Material) =
    (Mat4.translation(x, y, z) * Mat4.scale(w, h, d), material)

  private val blocks = (for(row <- 0 until 6; col <- 0 until 8) yield
    block(col - 3.5f, -0.07f, row - 2.5f, 0.97f, 0.13f, 0.97f, if((row + col) % 2 == 0) floorA else floorB)
  ).toVector ++ Vector(
    block(0f, -0.27f, 0f, 8.14f, 0.33f, 6.14f, base),
    block(0f, 0.045f, -3.05f, 8.14f, 0.13f, 0.12f, edge),
    block(-4.01f, 0.045f, 0f, 0.12f, 0.13f, 6.14f, edge),
    block(4.01f, 0.045f, 0f, 0.12f, 0.13f, 6.14f, edge),
    block(0f, -0.17f, 3.05f, 8.08f, 0.085f, 0.10f, edge),
    // Relay housing and mast.
    block(2.58f, 0.10f, 0.55f, 0.85f, 0.20f, 0.67f, base),
    block(2.58f, 0.38f, 0.55f, 0.63f, 0.37f, 0.51f, edge),
    block(2.58f, 0.70f, 0.55f, 0.15f, 0.32f, 0.15f, base),
    block(2.58f, 0.92f, 0.55f, 0.24f, 0.14f, 0.24f, bulb),
    block(-3.17f, 0.20f, -1.57f, 0.50f, 0.40f, 0.48f, base),
    block(-3.17f, 0.42f, -1.57f, 0.54f, 0.06f, 0.52f, edge)
  )

  def submit(draw: Render3D): Unit = blocks.foreach { case (matrix, material) =>
    draw.mesh(cube, material, matrix)
  }
}

private object Board {
  def cube: MeshData = {
    val faces = Vector(
      (Vec3.UnitX, Vec3.UnitZ * -1f, Vec3.UnitY),
      (Vec3.UnitX * -1f, Vec3.UnitZ, Vec3.UnitY),
      (Vec3.UnitY, Vec3.UnitX, Vec3.UnitZ * -1f),
      (Vec3.UnitY * -1f, Vec3.UnitX, Vec3.UnitZ),
      (Vec3.UnitZ, Vec3.UnitX, Vec3.UnitY),
      (Vec3.UnitZ * -1f, Vec3.UnitX * -1f, Vec3.UnitY)
    )
    val vertices = faces.flatMap { case (normal, right, up) =>
      val center = normal * 0.5f
      val r = right * 0.5f
      val u = up * 0.5f
      Vector(center - r - u, center + r - u, center + r + u, center - r + u).flatMap { point =>
        Vector(point.x, point.y, point.z, normal.x, normal.y, normal.z, 0f, 0f)
      }
    }
    val indices = faces.indices.flatMap(i => Vector(0, 1, 2, 0, 2, 3).map(j => (4 * i + j).toShort))
    MeshData(vertices.toArray, indices.toArray)
  }
}
