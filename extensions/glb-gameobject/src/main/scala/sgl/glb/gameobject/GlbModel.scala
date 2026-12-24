package sgl.glb.gameobject

import stainless.annotation._
import stainless.lang.StaticChecks
import stainless.lang.StaticChecks.{require => _, assert => _, assume => _, _}
import java.net.URI

import scala.collection.mutable
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.SystemProvider
import sgl.assets.{AssetFactory, BinaryAsset}
import sgl.engine.gameobject.{Color, CompositionError, GameContext, Scope, TypedObject}
import sgl.engine.gameobject.render3d.{Material, Mesh, MeshData, MeshRenderer, TextureSampling}
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Box3, Mat4, Quaternion, Vec3}
import sgl.util.{DefaultLoader, Loader}

final class GlbException(message: String, cause: Throwable = null)
    extends IllegalArgumentException(message, cause)

/** A GLB scene, as read from the file. The transforms of its nodes are
  * already applied to the vertices of its primitives, which are in model
  * space, except for the nodes that the clips of the file move. Those are in
  * `nodes`, parents first, with the ancestors that place them, and a primitive
  * below one is in the space of that node. `warnings` says what the file has
  * that is not read, such as a clip that cannot be played.
  */
final case class GlbModel(
    primitives: Vector[GlbModel.Primitive],
    warnings: Vector[String],
    nodes: Vector[GlbModel.Node] = Vector.empty,
    clips: Vector[GlbModel.Clip] = Vector.empty
)

object GlbModel {
  sealed trait Image
  final case class ExternalImage(uri: String) extends Image
  final case class EmbeddedPng(bytes: Array[Byte]) extends Image

  /** The base color factor is linear RGBA, as stored in glTF. A positive
    * `alphaCutoff` is that of a material with the MASK alpha mode: where the
    * alpha of the image times that of the factor is below it, nothing is drawn.
    */
  final case class Surface(baseColorFactor: Color, image: Option[Image], alphaCutoff: Float = 0f)
  /** `node` is the node of the model the primitive moves with, if any. */
  final case class Primitive(mesh: MeshData, surface: Surface, node: Option[Int] = None)

  /** A node that clips move, or an ancestor of one: its name in the file, its
    * parent among the nodes of the model, and where it is at rest, from its
    * parent or from the model for a node without one.
    */
  final case class Node(name: String, parent: Option[Int], rest: Transform3D)

  private[gameobject] final case class Track(node: Int, property: Int, times: Array[Float], values: Array[Float], step: Boolean)
  private[gameobject] object Track {
    val Translation = 0
    val Rotation = 1
    val Scale = 2
  }

  /** An animation of the file: where it puts the nodes of its model over
    * `duration` seconds. Keys are held, or blended in a straight line, with
    * rotations along the shortest turn.
    */
  final class Clip private[gameobject] (
      val name: String,
      val duration: Float,
      private[gameobject] val tracks: Vector[Track],
      /** Where the nodes are without any clip. */
      val rest: Vector[Transform3D]
  ) {
    /** Where each node of the model is `seconds` into the clip, from its
      * parent: what the clip does not move is at rest. Before the clip it is
      * as at its start, and after it as at its end. Playing it again and
      * again is up to the caller: sample at `seconds % duration`.
      */
    def sample(seconds: Float): Vector[Transform3D] = {
      val pose = rest.toArray
      tracks.foreach { track =>
        val times = track.times
        // The last key at or before the time, and how far to the next one.
        var key = java.util.Arrays.binarySearch(times, seconds)
        if(key < 0) key = -key - 2
        // Of several keys at the same time, the last one.
        while(key + 1 < times.length && times(key + 1) <= seconds) key += 1
        val (from, to, t) =
          if(key < 0) (0, 0, 0f)
          else if(key >= times.length - 1) (times.length - 1, times.length - 1, 0f)
          else if(track.step) (key, key, 0f)
          else (key, key + 1, (seconds - times(key)) / (times(key + 1) - times(key)))
        val v = track.values
        def vec3(at: Int): Vec3 = Vec3(v(at * 3), v(at * 3 + 1), v(at * 3 + 2))
        def blended: Vec3 = if(from == to) vec3(from) else vec3(from) * (1f - t) + vec3(to) * t
        def quaternion(at: Int): Quaternion = Quaternion(v(at * 4), v(at * 4 + 1), v(at * 4 + 2), v(at * 4 + 3))
        val now = pose(track.node)
        pose(track.node) = track.property match {
          case Track.Translation => now.copy(position = blended)
          case Track.Scale => now.copy(scale = blended)
          case _ => now.copy(rotation = if(from == to) quaternion(from) else quaternion(from).slerp(quaternion(to), t))
        }
      }
      pose.toVector
    }

    override def toString: String = s"Clip($name, $duration s)"
  }

  /** A part of a loaded model: a mesh, its material, and its box. The box is
    * in model space, or in the space of `node` for a part that moves with one.
    */
  final case class Part(mesh: Mesh, material: Material, bounds: Box3, node: Option[Int] = None)

  /** A model placed in the world. Its parts are in the order of
    * `Loaded.parts`, and are children of `root`: move, turn or scale `root`
    * to do so to the model, and destroy it to remove the model. The meshes and
    * materials still belong to the scope the model was loaded in.
    *
    * A model with clips also has an object for each of `Loaded.nodes`, in
    * `nodes`. They are below `root` as they are in the file, and the parts
    * that move with one are its children.
    */
  final case class Instance(
      root: GameObject3D,
      parts: Vector[TypedObject[Spatial3D & MeshRenderer]],
      nodes: Vector[GameObject3D] = Vector.empty
  ) {
    /** Puts the nodes where they are `seconds` into a clip of the model. A
      * [[GlbAnimation]] does so every frame.
      */
    def pose(clip: Clip, seconds: Float): Unit = pose(clip.sample(seconds))

    /** Puts each node where `transforms` has it, such as `clip.rest`. */
    def pose(transforms: Vector[Transform3D]): Unit = {
      require(transforms.size == nodes.size, s"A pose of ${transforms.size} nodes is not one of this model, which has ${nodes.size}")
      var i = 0
      while(i < nodes.size) {
        nodes(i).spatial.local = transforms(i)
        i += 1
      }
    }
  }

  /** A model on the GPU, to place as many times as needed without uploading it again. */
  final class Loaded private[GlbModel] (
      owner: Scope,
      val parts: Vector[Part],
      val warnings: Vector[String],
      /** The nodes that clips move, and their ancestors, parents first. */
      val nodes: Vector[Node],
      val clips: Vector[Clip]
  ) {
    /** The clip of that name in the file, the first one if several have it. */
    @extern // each clip of a file is parsed for its nodes
    def clip(name: String): Option[Clip] = {
      clips.find(_.name == name)
    }.ensuring(clip => clip.forall(_.rest.size == nodes.size))

    /** The box around the model, in its own space and with its nodes at rest:
      * what to scale or center it by. None for a model that draws nothing.
      */
    val bounds: Option[Box3] = {
      // Where each node is in the model at rest: parents come first.
      val placed = new Array[Mat4](nodes.size)
      for(i <- nodes.indices) {
        val local = nodes(i).rest.matrix
        placed(i) = nodes(i).parent.fold(local)(placed(_) * local)
      }
      parts.map(part => part.node.fold(part.bounds)(node => Bounds.placed(part.bounds, placed(node)))).reduceOption(_.union(_))
    }

    /** Places the model as a child of `parent`, at `transform`. The objects
      * belong to the given scope, which is the one the model was loaded in, or
      * any scope for a model loaded in the global one.
      */
    @extern // that the loop adds an object for each node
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
        val placed = mutable.ArrayBuffer.empty[GameObject3D]
        nodes.foreach(node => placed += world.spawn3D(node.name, node.rest).childOf(node.parent.fold(root)(placed(_))))
        Instance(root, parts.zipWithIndex.map { case (part, i) =>
          world.spawn3D(s"Part $i").childOf(part.node.fold(root)(placed(_))).attach(new MeshRenderer(_, part.mesh, part.material))
        }, placed.toVector)
      } catch {
        case NonFatal(cause) =>
          root.destroy()
          throw cause
      }
    }.ensuring(res => res.nodes.size == nodes.size)
  }

  /** Reads a GLB 2.0 scene without loading its external images or using a
    * renderer. It is the first scene if none is designated as the default.
    * @throws GlbException if the model is malformed or uses unsupported features
    */
  def parse(bytes: Array[Byte]): GlbModel = {
    val parsed = GlbParser.parse(bytes)
    GlbModel(parsed.parts.map(_.primitive), parsed.warnings, parsed.nodes, parsed.clips)
  }

  /** Loads a model, then uploads its meshes, materials and textures on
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
          Part(meshes(part.primitive.mesh), materials(part.primitive.surface), part.bounds, part.primitive.node)
        }
        val loaded = new Loaded(scope, parts, model.warnings, model.nodes, model.clips)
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

  /** The box around a box placed by a matrix. */
  def placed(box: Box3, matrix: Mat4): Box3 = {
    val m = matrix.values
    val corners = for(x <- Seq(box.min.x, box.max.x); y <- Seq(box.min.y, box.max.y); z <- Seq(box.min.z, box.max.z)) yield
      Vec3(m(0) * x + m(4) * y + m(8) * z + m(12), m(1) * x + m(5) * y + m(9) * z + m(13), m(2) * x + m(6) * y + m(10) * z + m(14))
    corners.map(p => Box3(p, p)).reduce(_.union(_))
  }

  def finite(v: Vec3): Boolean = v.x.isFinite && v.y.isFinite && v.z.isFinite
}

/** glTF has colors in linear RGB, and the engine as they are shown. */
private[gameobject] object Colors {
  def toSrgb(color: Color): Color = Color(encode(color.red), encode(color.green), encode(color.blue), color.alpha)

  private def encode(c: Float): Float =
    if(c <= 0.0031308f) 12.92f * c else 1.055f * scala.math.pow(c, 1.0 / 2.4).toFloat - 0.055f
}
