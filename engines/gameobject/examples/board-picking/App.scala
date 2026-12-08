package sgl.examples.gameobject.boardpicking
package core

import sgl.{Input, InputProcessor}
import sgl.engine.gameobject._
import sgl.engine.gameobject.render2d.Render2D
import sgl.engine.gameobject.render3d._
import sgl.engine.gameobject.spatial3d._
import sgl.geometry.{Mat4, Vec2, Vec3}

trait AbstractApp extends OpenGLGameObjectApp {
  private val board = new Board

  private[boardpicking] def camera: Camera3D = board.camera
  private[boardpicking] def hovered: Option[(Int, Int)] = board.hovered.map(_.cell)
  private[boardpicking] def selected: Option[(Int, Int)] = board.selected.map(_.cell)

  override def configure(game: GameBuilder): Unit = {
    game.install(Render3DModule)
      .setGlobal(ClearColor(0.035f, 0.055f, 0.09f, 1f))
      .setInitialScene(board)
  }

  private def viewportSize: Vec2 = Vec2(Window.width.toFloat, Window.height.toFloat)

  private case class Tile(column: Int, row: Int, top: Float) {
    val cell: (Int, Int) = (column, row)
    val center: Vec3 = Vec3(column - 5.5f, top, row - 4f)
    val min: Vec3 = Vec3(center.x - 0.47f, -0.22f, center.z - 0.47f)
    val max: Vec3 = center + Vec3(0.47f, 0f, 0.47f)
    val bounds: Bounds3D = Bounds3D(min, max)
    val transform: Mat4 = Mat4.translation((min + max) * 0.5f) *
      Mat4.scale(max.x - min.x, max.y - min.y, max.z - min.z)
  }

  private final class Board extends Scene {
    private val raised = Map((2, 2) -> 0.78f, (6, 4) -> 1.8f, (7, 4) -> 1.05f, (9, 6) -> 0.7f)
    private val signs = Map((2, 2) -> "A", (6, 4) -> "B", (9, 6) -> "C")
    private val tiles = (for(row <- 0 until 9; column <- 0 until 12) yield {
      Tile(column, row, raised.getOrElse((column, row), 0f))
    }).toVector

    var camera: Camera3D = _
    var hovered: Option[Tile] = None
    var selected: Option[Tile] = None
    private var click: Option[Vec2] = None
    private var dragAnchor: Option[Vec3] = None

    override def load(context: GameContext)(using scope: Scope): Unit = {
      camera = context.spawn3D("Board camera", Transform3D.lookAt(Vec3(7.6f, 12f, 12.2f), Vec3(0f, 0f, -0.25f)))
        .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 80f))
        .get[Camera3D]

      val renderer = context.engine.renderer
      val cube = renderer.createMesh(unitCube)
      def material(r: Float, g: Float, b: Float): Material =
        renderer.createMaterial(None, emissive = 0.39f, baseColor = Color(r, g, b, 1f))

      val dark = material(0.24f, 0.41f, 0.56f)
      val light = material(0.29f, 0.51f, 0.67f)
      val high = material(0.50f, 0.54f, 0.72f)
      val hover = material(0.24f, 1f, 0.77f)
      val selection = material(1f, 0.67f, 0.23f)

      val leftClick = new InputProcessor {
        // Keep quick clicks even if press and release are between frames.
        override def mouseDown(x: Int, y: Int, button: Input.MouseButtons.MouseButton): Boolean = {
          if(button != Input.MouseButtons.Left) false
          else {
            click = Some(Vec2(x.toFloat, y.toFloat))
            true
          }
        }
      }
      Input.setInputProcessor(leftClick)
      scope.onDestroy(() => Input.clearInputProcessor())

      context.addSystem(Stage.Update, new GameSystem {
        override val id: SystemId = SystemId("board-picking.input")
        override def run(context: GameContext)(using Scope): Unit = update(context.dt)
      })

      context.addSystem(Stage.Render, new GameSystem {
        override val id: SystemId = SystemId("board-picking.draw")
        override def run(context: GameContext)(using Scope): Unit = {
          val draw = context.global[Render3D]
          tiles.foreach { tile =>
            val color =
              if(selected.contains(tile)) selection
              else if(hovered.contains(tile)) hover
              else if(tile.top > 0f) high
              else if((tile.column + tile.row) % 2 == 0) light
              else dark
            draw.mesh(cube, color, tile.transform)
          }
          drawOverlay(context.global[Render2D])
        }
      })
    }

    private def moveCamera(delta: Vec3): Unit = {
      val pose = camera.spatial.local
      camera.spatial.local = pose.copy(position = pose.position + delta)
    }

    private def update(dt: Float): Unit = {
      val size = viewportSize
      if(size.x <= 0f || size.y <= 0f) return
      val mouse = Vec2(Input.mouseX.toFloat, Input.mouseY.toFloat)

      if(Input.isMousePressed(Input.MouseButtons.Middle)) {
        val ray = camera.viewportRay(mouse.x, mouse.y, size)
        val ground = ray.intersectPlane(Vec3.Zero, Vec3.UnitY).map(ray.at)
        // Keep the same point on the board under the cursor during a drag.
        for(anchor <- dragAnchor; underMouse <- ground) moveCamera(anchor - underMouse)
        dragAnchor = ground.map(hit => dragAnchor.getOrElse(hit))
      } else {
        dragAnchor = None
        import Input.Keys.*
        def pressed(a: Key, b: Key): Int = if(Input.isKeyPressed(a) || Input.isKeyPressed(b)) 1 else 0
        val horizontal = pressed(D, Right) - pressed(A, Left)
        val vertical = pressed(S, Down) - pressed(W, Up)
        if(horizontal != 0 || vertical != 0) {
          // Keep keyboard panning screen-relative, with no change in camera height.
          val m = camera.spatial.globalMatrix.values
          val right = Vec3(m(0), 0f, m(2)).normalized
          val back = Vec3(m(8), 0f, m(10)).normalized
          moveCamera((right * horizontal.toFloat + back * vertical.toFloat).normalized * (4f * dt))
        }
      }

      hovered = pick(mouse, size)
      click.foreach(position => selected = pick(position, size))
      click = None
    }

    private def pick(mouse: Vec2, size: Vec2): Option[Tile] =
      camera.pickBoxes(mouse, size, tiles)(_.bounds).map(_.value)

    private def drawOverlay(draw: Render2D): Unit = {
      val size = viewportSize
      val markers = tiles.flatMap { tile =>
        for {
          name <- signs.get(tile.cell)
          anchor <- camera.worldToViewport(tile.center + Vec3(0f, 0.8f, 0f), size)
        } yield (name, anchor.position)
      }

      draw.screen() { painter =>
        val ink = Color(0.06f, 0.1f, 0.15f, 1f)
        val pale = Color(0.85f, 0.95f, 1f, 1f)
        markers.foreach { case (name, p) =>
          painter.triangle(Vec2(p.x - 5f, p.y + 8f), Vec2(p.x + 5f, p.y + 8f), Vec2(p.x, p.y + 15f), pale)
          painter.rect(p.x - 10f, p.y - 11f, 20f, 20f, pale)
          painter.text(name, Vec2(p.x - 4f, p.y - 9f), 15f, ink, bold = true)
        }

        painter.rect(24f, 24f, 358f, 90f, ink)
        painter.text("Board picking", Vec2(38f, 32f), 24f, pale, bold = true)
        painter.text("Click to select   |   WASD / arrows to pan", Vec2(38f, 66f), 14f, pale)
        painter.text("Middle-drag to move the board", Vec2(38f, 87f), 14f, pale)

        def describe(tile: Option[Tile]): String = tile.map(t => s"${t.column}, ${t.row}").getOrElse("none")
        painter.rect(24f, size.y - 65f, 358f, 41f, ink)
        painter.text(s"Hover: ${describe(hovered)}", Vec2(38f, size.y - 54f), 17f, Color(0.4f, 1f, 0.82f, 1f))
        painter.text(s"Selected: ${describe(selected)}", Vec2(202f, size.y - 54f), 17f, Color(1f, 0.78f, 0.39f, 1f))
      }
    }
  }

  private def unitCube: MeshData = {
    val x = Vec3.UnitX
    val y = Vec3.UnitY
    val z = Vec3.UnitZ
    val faces = Vector((x, y, z), (x * -1f, z, y), (y, z, x),
      (y * -1f, x, z), (z, x, y), (z * -1f, y, x))
    val vertices = for {
      (normal, right, up) <- faces
      (u, v) <- Vector((0f, 0f), (1f, 0f), (1f, 1f), (0f, 1f))
      p = normal * 0.5f + right * (u - 0.5f) + up * (v - 0.5f)
      value <- Vector(p.x, p.y, p.z, normal.x, normal.y, normal.z, u, v)
    } yield value
    val indices = faces.indices.flatMap(face => Vector(0, 1, 2, 0, 2, 3).map(i => (4 * face + i).toShort))
    MeshData(vertices.toArray, indices.toArray)
  }
}
