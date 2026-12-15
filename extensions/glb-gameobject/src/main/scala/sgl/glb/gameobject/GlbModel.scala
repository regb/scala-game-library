package sgl.glb.gameobject

import java.net.URI

import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.SystemProvider
import sgl.assets.{AssetFactory, BinaryAsset}
import sgl.engine.gameobject.{Color, CompositionError, GameContext, Scope, TypedObject}
import sgl.engine.gameobject.render3d.{Material, Mesh, MeshData, MeshRenderer, TextureSampling}
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Box3, Vec3}
import sgl.util.{DefaultLoader, Loader}

final class GlbException(message: String, cause: Throwable = null)
    extends IllegalArgumentException(message, cause)

/** A static GLB scene, as read from the file. Each primitive is in model
  * space: the transforms of its nodes are already applied to its vertices.
  * `warnings` says what the file has that is not read, such as animations.
  */
final case class GlbModel(primitives: Vector[GlbModel.Primitive], warnings: Vector[String])

object GlbModel {
  sealed trait Image
  final case class ExternalImage(uri: String) extends Image
  final case class EmbeddedPng(bytes: Array[Byte]) extends Image

  /** The base color factor is linear RGBA, as stored in glTF. A positive
    * `alphaCutoff` is that of a material with the MASK alpha mode: where the
    * alpha of the image times that of the factor is below it, nothing is drawn.
    */
  final case class Surface(baseColorFactor: Color, image: Option[Image], alphaCutoff: Float = 0f)
  final case class Primitive(mesh: MeshData, surface: Surface)

  /** A part of a loaded model: a mesh, its material, and its box in model space. */
  final case class Part(mesh: Mesh, material: Material, bounds: Box3)

  /** A model placed in the world. Its parts are children of `root`, in the
    * order of `Loaded.parts`: move, turn or scale `root` to do so to the model,
    * and destroy it to remove the model. The meshes and materials still belong
    * to the scope the model was loaded in.
    */
  final case class Instance(root: GameObject3D, parts: Vector[TypedObject[Spatial3D & MeshRenderer]])

  /** A model on the GPU, to place as many times as needed without uploading it again. */
  final class Loaded private[GlbModel] (owner: Scope, val parts: Vector[Part], val warnings: Vector[String]) {
    /** The box around the model, in its own space: what to scale or center it
      * by. None for a model that draws nothing.
      */
    val bounds: Option[Box3] = parts.map(_.bounds).reduceOption(_.union(_))

    /** Places the model as a child of `parent`, at `transform`. The objects
      * belong to the given scope, which is the one the model was loaded in, or
      * any scope for a model loaded in the global one.
      */
    def instantiate(
        parent: GameObject3D,
        name: String = "GLB instance",
        transform: Transform3D = Transform3D.Identity
    )(using scope: Scope): Instance = {
      val world = parent.gameObject.world
      // Spawning rejects a scope of another world by itself.
      if(!parent.gameObject.isAlive || !scope.isActive || !owner.isActive)
        throw new CompositionError("A GLB instance requires a live parent, model and scope")
      if((owner ne scope) && (owner ne world.globalScope))
        throw new CompositionError("Instantiate a GLB model in its loading scope, or load it in the global scope to share across scenes")

      val root = world.spawn3D(name, transform).childOf(parent)
      try {
        Instance(root, parts.zipWithIndex.map { case (part, i) =>
          world.spawn3D(s"Part $i").childOf(root).attach(new MeshRenderer(_, part.mesh, part.material))
        })
      } catch {
        case NonFatal(cause) =>
          root.destroy()
          throw cause
      }
    }
  }

  /** Reads a GLB 2.0 scene without loading its external images or using a
    * renderer. It is the first scene if none is designated as the default.
    * @throws GlbException if the model is malformed or uses unsupported features
    */
  def parse(bytes: Array[Byte]): GlbModel = {
    val parsed = GlbParser.parse(bytes)
    GlbModel(parsed.parts.map(_.primitive), parsed.warnings)
  }

  /** Loads a static model, then uploads its meshes, materials and textures on
    * the game thread. Call from `AsyncScene.preload`, then place it with
    * `Loaded.instantiate` in `load`, as many times as needed. Textures are ready
    * when the loader succeeds. Everything uploaded belongs to the given scope.
    *
    * Package the GLB with `sgl_binary_assets` and any external images with
    * `sgl_raw_image_assets`, using the same `strip_prefix` for both. URIs must
    * point to bundled images relative to the GLB.
    *
    * The images of the model are read as `sampling` says, whatever samplers
    * the file has: by default each texel is a square and coordinates are
    * clamped to the image.
    */
  def load(
      context: GameContext, system: SystemProvider#System, asset: BinaryAsset,
      sampling: TextureSampling = TextureSampling.Default
  )(using scope: Scope): Loader[Loaded] = {
    val result = new DefaultLoader[Loaded]
    val parsed = system.loadBinary(asset).map(GlbParser.parse)
    def fail(cause: Throwable): Unit = {
      val _ = result.tryFailure(new GlbException(s"${asset.resourceName}: ${cause.getMessage}", cause))
    }

    // Parsing can run on an I/O thread. Renderer and scope mutations cannot.
    scope.onDestroy(() => { val _ = result.tryFailure(new GlbException(s"${asset.resourceName}: model loading cancelled")) })
    context.whenLoaded(parsed, onFailure = fail) { model =>
      try {
        val renderer = context.engine.renderer
        val primitives = model.parts.map(_.primitive)
        val images = primitives.flatMap(_.surface.image).distinct.map { image =>
          val (texture, label) = image match {
            case ExternalImage(uri) =>
              val path = s"raw-image/${resolveImage(asset.resourceName.stripPrefix("binary/"), uri)}"
              (renderer.loadTexture2D(AssetFactory.rawImage(path), sampling), path)
            case EmbeddedPng(bytes) => (renderer.loadTexture2D(bytes, sampling), "embedded PNG")
          }
          image -> (texture, label)
        }.toMap
        // The color is linear in the file, and the renderer takes one as it is shown.
        val materials = primitives.map(_.surface).distinct.map { surface =>
          surface -> renderer.createMaterial(
            surface.image.map(images(_)._1), emissive = 0f, Colors.toSrgb(surface.baseColorFactor), surface.alphaCutoff)
        }.toMap
        val meshes = primitives.map(_.mesh).distinct.map(data => data -> renderer.createMesh(data)).toMap
        val parts = model.parts.map { part =>
          Part(meshes(part.primitive.mesh), materials(part.primitive.surface), part.bounds)
        }
        val loaded = new Loaded(scope, parts, model.warnings)
        val ready = images.valuesIterator.map { case (texture, label) =>
          renderer.whenReady(texture).transform {
            case Failure(cause) => Failure(new GlbException(s"Could not load $label: ${cause.getMessage}", cause))
            case success => success
          }
        }.toVector
        if(ready.isEmpty) {
          val _ = result.trySuccess(loaded)
        } else Loader.combine(ready).onLoad {
          case Success(_) => val _ = result.trySuccess(loaded)
          case Failure(cause) => fail(cause)
        }
      } catch { case NonFatal(cause) => fail(cause) }
    }
    result.loader
  }

  private[gameobject] def resolveImage(modelResource: String, imageUri: String): String = {
    val uri = try new URI(imageUri)
    catch { case _: java.net.URISyntaxException => throw new GlbException(s"Invalid image URI: $imageUri") }
    val path = uri.getPath
    if(uri.isAbsolute || uri.getRawAuthority != null || uri.getRawQuery != null || uri.getRawFragment != null ||
        path == null || path.isEmpty || path.startsWith("/") || path.endsWith("/") || path.contains('\\') ||
        path.exists(_ < ' '))
      throw new GlbException(s"Image URI must name a relative bundled resource: $imageUri")

    val directory = modelResource.split('/').toVector.dropRight(1)
    path.split('/').foldLeft(directory) { (parents, part) =>
      part match {
        case "" | "." => parents
        case ".." =>
          if(parents.isEmpty) throw new GlbException(s"Image URI escapes the resource root: $imageUri")
          parents.init
        case name => parents :+ name
      }
    }.mkString("/")
  }
}

/** What a box and a mesh are measured with. */
private[gameobject] object Bounds {
  // Measure the vertices that are drawn, not accessor min/max.
  def fromMesh(mesh: MeshData, label: String): Box3 = {
    val v = mesh.vertices
    var box: Option[Box3] = None
    // Scan the vertices once even when many faces share the same vertex.
    val used = new Array[Boolean](v.length / 8)
    for(i <- 0 until mesh.indexCount) used(mesh.index(i)) = true
    for(i <- used.indices if used(i)) {
      val j = i * 8
      val p = Vec3(v(j), v(j + 1), v(j + 2))
      if(!finite(p)) throw new GlbException(s"$label: non-finite transformed vertex")
      box = Some(box.fold(Box3(p, p))(_.union(Box3(p, p))))
    }
    box.getOrElse(throw new GlbException(s"$label: no vertex is drawn"))
  }

  def finite(v: Vec3): Boolean = v.x.isFinite && v.y.isFinite && v.z.isFinite
}

/** glTF has colors in linear RGB, and the engine as they are shown. */
private[gameobject] object Colors {
  def toSrgb(color: Color): Color = Color(encode(color.red), encode(color.green), encode(color.blue), color.alpha)

  private def encode(c: Float): Float =
    if(c <= 0.0031308f) 12.92f * c else 1.055f * scala.math.pow(c, 1.0 / 2.4).toFloat - 0.055f
}
