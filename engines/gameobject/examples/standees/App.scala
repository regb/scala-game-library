package sgl.examples.gameobject.standees
package core

import scala.collection.mutable

import sgl.{CombinedInputProcessor, Input, InputProcessor, PointerInputProcessor}
import sgl.engine.gameobject.*
import sgl.engine.gameobject.render2d.{Render2DModule, Texture2D}
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.spatial3d.*
import sgl.engine.gameobject.ui.InterfaceModule
import sgl.geometry.{Box3, Rect, Vec2, Vec3}
import sgl.ui.{Absolute, Box, Interface, Label, Layer, Theme}
import sgl.util.Loader

/** Three standees on a board. A click selects the one under the pointer, and
  * its name is shown over its head. A click on a tile moves it there, and one
  * beside the board selects nothing.
  */
trait AbstractApp extends OpenGLGameObjectApp with AssetsProvider {
  private final case class Standee(name: String, obj: GameObject3D, billboard: Billboard)

  private var camera: Option[Camera3D] = None
  private var standees = Vector.empty[Standee]
  private var tiles = Vector.empty[Vec3]
  private var selected: Option[Standee] = None
  // Where the name of the selected standee goes, and on what screen, in pixels.
  private var tag: Option[Vec2] = None
  private var screen = Vec2(0f, 0f)
  private val taps = mutable.ArrayBuffer.empty[Vec2]

  def ready: Boolean = standees.nonEmpty
  def selectedName: Option[String] = selected.map(_.name)

  /** The pixel where a point of the world is shown now. */
  def screenOf(point: Vec3): Option[(Int, Int)] =
    view.flatMap(_.worldToScreen(point)).map(shown => (shown.position.x.toInt, shown.position.y.toInt))

  /** Where a standee is drawn on the screen now. */
  def boundsOf(name: String): Option[Rect] = for {
    v <- view
    standee <- standees.find(_.name == name)
    bounds <- standee.billboard.screenBounds(v)
  } yield bounds

  private def view: Option[CameraView3D] =
    camera.map(_.view(Vec2(Window.width.toFloat, Window.height.toFloat)))

  // The interface is in units of `surface.scale` pixels.
  val interface: InterfaceModule = InterfaceModule() {
    (for(standee <- selected; at <- tag) yield {
      val scale = interface.surface.scale
      val name = Box(Label(standee.name).justify(0.5f), Theme().panel, pad = 4f).size(96f, 30f)
      Layer("tag", Absolute(screen.x / scale, screen.y / scale, Vector((at.x / scale - 48f, at.y / scale - 36f, name))))
    }).toVector
  }

  override def configure(builder: GameBuilder): Unit =
    builder.install(Render3DModule)
      .install(Render2DModule)
      .install(interface)
      .setGlobal(ClearColor(0.20f, 0.33f, 0.45f, 1f))
      .setInitialScene(Board)

  private object Board extends AsyncScene[Vector[Texture2D]] {
    override def preload(context: GameContext)(using Scope): Loader[Vector[Texture2D]] = {
      val renderer = context.engine.renderer
      val images = Vector(Assets.rawImage.scout, Assets.rawImage.pilot, Assets.rawImage.tech)
      images.map(image => context.track(renderer.whenReady(renderer.loadTexture2D(image))))
        .foldLeft(Loader.successful(Vector.empty[Texture2D])) { (loaded, next) =>
          for(previous <- loaded; texture <- next) yield previous :+ texture
        }
    }

    override def load(context: GameContext, textures: Vector[Texture2D])(using scope: Scope): Unit = {
      camera = Some(context.spawn3D("Camera", Transform3D.lookAt(Vec3(0f, 4f, 7f), Vec3(0f, 0.6f, 0f)))
        .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 50f)).get[Camera3D])

      val renderer = context.engine.renderer
      val tile = renderer.createMesh(AbstractApp.tile)
      val light = renderer.createMaterial(None, emissive = 1f, baseColor = Color(0.42f, 0.55f, 0.36f))
      val dark = renderer.createMaterial(None, emissive = 1f, baseColor = Color(0.34f, 0.46f, 0.29f))
      tiles = (for(x <- -2 to 2; z <- -2 to 2) yield Vec3(x.toFloat, 0f, z.toFloat)).toVector
      for(at <- tiles)
        context.spawn3D("Tile", Transform3D(position = at, scale = Vec3(0.96f, 1f, 0.96f)))
          .attach(new MeshRenderer(_, tile, if((at.x + at.z) % 2 == 0) light else dark))

      // The Pilot stands in front of the Scout, partly hiding it.
      val places = Vector(("Scout", Vec3(-1.3f, 0f, 0.2f)), ("Pilot", Vec3(-0.8f, 0f, 1.3f)), ("Tech", Vec3(1.4f, 0f, -0.8f)))
      standees = places.zip(textures).map { case ((name, at), texture) =>
        val obj = context.spawn3D(name, Transform3D(position = at)).attach(new Billboard(_, texture, Vec2(1.1f, 1.42f)))
        Standee(name, obj, obj.get[Billboard])
      }
      context.addSystem(Stage.Update, Select)

      // The interface gets the pointer first; it lets through what its widgets do not use.
      Input.setInputProcessor(new CombinedInputProcessor(interface.input, new InputProcessor with PointerInputProcessor {
        override def pointerDown(x: Int, y: Int, pointer: Int, button: Input.MouseButtons.MouseButton): Boolean =
          button == Input.MouseButtons.Left && {
            // Through the middle of the pixel.
            taps += Vec2(x + 0.5f, y + 0.5f)
            true
          }
      }))
      scope.onDestroy(() => {
        Input.clearInputProcessor()
        taps.clear()
        camera = None
        standees = Vector.empty
        tiles = Vector.empty
        selected = None
        tag = None
      })
    }
  }

  private object Select extends GameSystem {
    override val id: SystemId = SystemId("standees.select")

    override def run(context: GameContext)(using Scope): Unit = camera.foreach { camera =>
      val size = context.global[ScreenSize].size
      val view = camera.view(size)
      taps.foreach(point => tap(view, point))
      taps.clear()
      // A little over the head of the selected standee, if it is shown.
      val over = selected.flatMap { standee =>
        view.worldToScreen(standee.billboard.anchor + Vec3(0f, standee.billboard.size.y, 0f)).map(_.position)
      }
      if(over != tag || size != screen) {
        tag = over
        screen = size
        context.global[Interface].changed()
      }
    }
  }

  private def tap(view: CameraView3D, point: Vec2): Unit = {
    // The tiles are flat, and so are their boxes.
    val tile = view.pickBoxes(point, tiles)(at => Box3(at - Vec3(0.5f, 0f, 0.5f), at + Vec3(0.5f, 0f, 0.5f)))
    (standeeAt(view, point), tile) match {
      case (None, Some(hit)) => selected.foreach(_.obj.spatial.local = Transform3D(position = hit.value))
      case (standee, _) => selected = standee
    }
  }

  // The nearest standee whose rectangle is under the point. Transparent parts
  // of the images count.
  private def standeeAt(view: CameraView3D, point: Vec2): Option[Standee] =
    standees.filter(_.billboard.screenBounds(view).exists(_.intersect(point)))
      .minByOption(standee => view.worldToScreen(standee.billboard.anchor).fold(Float.PositiveInfinity)(_.depth))
}

private object AbstractApp {
  // A square of the floor, one unit wide, facing up.
  val tile: MeshData = MeshData(Array(
    -0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 0f,
    -0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, 1f,
    0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 1f,
    0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 0f
  ), Array[Short](0, 1, 2, 0, 2, 3))
}
