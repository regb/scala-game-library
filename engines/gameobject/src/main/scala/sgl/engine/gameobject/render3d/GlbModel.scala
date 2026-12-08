package sgl.engine.gameobject.render3d

import java.net.URI

import scala.collection.mutable
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.SystemProvider
import sgl.assets.{AssetFactory, BinaryAsset}
import sgl.engine.gameobject.{Color, CompositionError, GameContext, Scope, TypedObject}
import sgl.engine.gameobject.render2d.Texture2D
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.{Vec2, Vec3}
import sgl.util.{DefaultLoader, Loader}

final class GlbException(message: String, cause: Throwable = null)
    extends IllegalArgumentException(message, cause)

/** A static GLB scene. Each primitive is in model space: node transforms are
  * already baked into its vertices. All parts of an instance can share a
  * single parent Spatial3D to place the model in a game.
  */
final case class GlbModel(primitives: Vector[GlbModel.Primitive])

object GlbModel {
  sealed trait Image
  final case class ExternalImage(uri: String) extends Image
  final case class EmbeddedPng(bytes: Array[Byte]) extends Image

  /** The base color factor is linear RGBA, as stored in glTF. */
  final case class Surface(baseColorFactor: Color, image: Option[Image])
  final case class Primitive(mesh: MeshData, surface: Surface)

  /** Model-space bounds in the imported pose. The mesh is in node-local space
    * with `keepHierarchy` and in model space otherwise.
    */
  final case class PartInfo(mesh: Mesh, material: Material, bounds: Bounds3D)

  enum Fit {
    /** Largest uniform scale that fits inside all non-flat target dimensions. */
    case Uniform
    /** Match each non-flat axis to its target dimension independently. */
    case PerAxis
  }

  enum Pivot {
    case Origin, Center, BottomCenter
  }

  /** A baked model's bounds, vertex position, normal and imported UV, in that
    * order. Return the new UV. Input position and normal are in model space.
    */
  type UvMapping = (Bounds3D, Vec3, Vec3, Vec2) => Vec2

  /** Tint multiplies the imported linear RGB base color. `uv` scales and
    * offsets the mesh's UVs without reuploading it. Unspecified fields inherit,
    * and the result still draws opaque.
    */
  final case class MaterialOverride(
      tint: Option[Color] = None,
      emissive: Option[Float] = None,
      texture: Option[Texture2D] = None,
      uv: Option[TextureUvTransform] = None
  ) {
    private[GlbModel] def over(base: MaterialOverride): MaterialOverride =
      MaterialOverride(tint.orElse(base.tint), emissive.orElse(base.emissive), texture.orElse(base.texture), uv.orElse(base.uv))
  }

  /** Parts follow the order in `Loaded.parts`. `nodes` is keyed by glTF node
    * index and is empty with the default baked import. Destroy `root` to remove
    * the whole instance; the shared assets still belong to their scopes.
    */
  final case class Instance(
      root: GameObject3D,
      parts: Vector[TypedObject[Spatial3D & MeshRenderer]],
      nodes: Map[Int, GameObject3D]
  )

  private final case class Appearance(color: Color, texture: Option[Texture2D], emissive: Float,
      uv: TextureUvTransform = TextureUvTransform.Identity) {
    def overriddenBy(settings: MaterialOverride): Appearance = Appearance(
      settings.tint.fold(color)(color * _), settings.texture.orElse(texture), settings.emissive.getOrElse(emissive),
      settings.uv.getOrElse(uv)
    )

    def upload(renderer: Renderer)(using Scope): Material = renderer.createMaterial(texture, emissive, color, uv)
  }

  private final case class ReadyPart(info: PartInfo, appearance: Appearance, node: Int)

  /** A scope-owned model to place more than once without reuploading meshes. */
  final class Loaded private[GlbModel] (
      renderer: Renderer,
      owner: Scope,
      geometry: Vector[ReadyPart],
      hierarchy: Vector[GlbParser.Node],
      val warnings: Vector[String]
  ) {
    val parts: Vector[PartInfo] = geometry.map(_.info)
    val bounds: Option[Bounds3D] = parts.map(_.bounds).reduceOption(_.union(_))

    private val originals = geometry.iterator.map(p => p.appearance -> p.info.material).toMap
    private val variants = mutable.HashMap.empty[Scope, mutable.HashMap[Appearance, Material]]

    /** Create an adjustment that puts `pivot` at the instance origin. Center
      * and bottom-center need a model with at least one part.
      */
    def repivot(pivot: Pivot): Transform3D = adjustment(Vec3.One, pivot)

    /** Fit a nonempty model in its own axes before the placement transform.
      * Target dimensions must be finite and positive. Flat axes do not constrain a
      * uniform fit and keep scale 1 in a per-axis fit.
      */
    def fit(targetSize: Vec3, mode: Fit = Fit.Uniform, pivot: Pivot = Pivot.Origin): Transform3D = {
      require(Bounds3D.finite(targetSize) && targetSize.x > 0f && targetSize.y > 0f && targetSize.z > 0f,
        "GLB fit target dimensions must be finite and positive")
      val size = nonEmptyBounds.size
      val ratios = Vector((targetSize.x, size.x), (targetSize.y, size.y), (targetSize.z, size.z))
      val scale = mode match {
        case Fit.Uniform => Vec3.One * ratios.collect { case (target, extent) if extent > 0f => target / extent }.minOption.getOrElse(1f)
        case Fit.PerAxis =>
          def axis(target: Float, extent: Float): Float = if(extent == 0f) 1f else target / extent
          Vec3(axis(targetSize.x, size.x), axis(targetSize.y, size.y), axis(targetSize.z, size.z))
      }
      require(Bounds3D.finite(scale) && scale.x > 0f && scale.y > 0f && scale.z > 0f, "GLB fit scale is out of range")
      adjustment(scale, pivot)
    }

    private def nonEmptyBounds: Bounds3D = bounds.getOrElse(throw new IllegalArgumentException("GLB model has no parts"))

    private def adjustment(scale: Vec3, pivot: Pivot): Transform3D = {
      val point = pivot match {
        case Pivot.Origin => Vec3.Zero
        case Pivot.Center => nonEmptyBounds.center
        case Pivot.BottomCenter => nonEmptyBounds.bottomCenter
      }
      val position = Vec3(-point.x * scale.x, -point.y * scale.y, -point.z * scale.z)
      require(Bounds3D.finite(position), "GLB pivot offset is out of range")
      Transform3D(position = position, scale = scale)
    }

    /** Place this model under `parent`. Pass `fit(...)` or `repivot(...)` as
      * `adjustment`; the instance root's `transform` is then applied on top.
      * `partMaterials` overrides the supplied fields of `material` by part
      * index. Objects and material variants belong to the spawning scope.
      * Supply replacement textures that live at least as long as that scope.
      */
    def instantiate(
        parent: GameObject3D,
        name: String = "GLB instance",
        transform: Transform3D = Transform3D.Identity,
        adjustment: Transform3D = Transform3D.Identity,
        material: MaterialOverride = MaterialOverride(),
        partMaterials: Map[Int, MaterialOverride] = Map.empty
    )(using scope: Scope): Instance = {
      val world = parent.gameObject.world
      if(!parent.gameObject.isAlive || !scope.isActive || !owner.isActive || (scope.world ne world) || (owner.world ne world))
        throw new CompositionError("A GLB instance requires a live parent, model and scope in the same world")
      if((owner ne scope) && (owner ne world.globalScope))
        throw new CompositionError("Instantiate a GLB model in its loading scope, or load it in the global scope to share across scenes")
      require(partMaterials.keysIterator.forall(i => i >= 0 && i < parts.size), "GLB override refers to a missing part")

      val materials = geometry.zipWithIndex.map { case (part, i) =>
        val settings = partMaterials.get(i).fold(material)(_.over(material))
        val appearance = part.appearance.overriddenBy(settings)
        originals.getOrElse(appearance, {
          val cache = variants.getOrElseUpdate(scope, {
            scope.onDestroy(() => { val _ = variants.remove(scope) })
            mutable.HashMap.empty[Appearance, Material]
          })
          cache.getOrElseUpdate(appearance, appearance.upload(renderer))
        })
      }
      val root = world.spawn3D(name, transform).childOf(parent)
      try {
        val anchor = if(adjustment == Transform3D.Identity) root else world.spawn3D("Model space", adjustment).childOf(root)
        val placedNodes = mutable.Map.empty[Int, GameObject3D]
        hierarchy.foreach { node =>
          val placed = world.spawn3D(node.name, node.local).childOf(node.parent.fold(anchor)(placedNodes(_)))
          placed.spatial.importedMatrix = node.matrix
          placedNodes(node.index) = placed
        }
        val placedParts = geometry.zipWithIndex.map { case (part, i) =>
          world.spawn3D(s"Part $i").childOf(placedNodes.getOrElse(part.node, anchor))
            .attach(new MeshRenderer(_, part.info.mesh, materials(i)))
        }
        Instance(root, placedParts, placedNodes.toMap)
      } catch {
        case NonFatal(cause) =>
          root.destroy()
          throw cause
      }
    }
  }

  /** Reads the baked GLB 2.0 scene without loading external images or using a
    * renderer. Uses the first scene if none is designated as default.
    * @throws GlbException if the model is malformed or uses unsupported features
    */
  def parse(bytes: Array[Byte]): GlbModel = parse(bytes, _ => ())

  def parse(bytes: Array[Byte], onWarning: String => Unit): GlbModel = {
    val parsed = GlbParser.parse(bytes, keepHierarchy = false)
    parsed.warnings.foreach(onWarning)
    GlbModel(parsed.parts.map(_.primitive))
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
    * By default the geometry is baked into model space. Set `keepHierarchy`
    * to instantiate editable nodes and retain their transforms. Warnings go
    * to the game logger and `Loaded.warnings`.
    *
    * `uvMapping` replaces baked UVs before upload, after glTF texture transforms
    * and normal generation. It may run on the loading thread. It requires the
    * default baked geometry; for retained nodes use a material UV transform.
    */
  def load(
      context: GameContext,
      system: SystemProvider#System,
      asset: BinaryAsset,
      keepHierarchy: Boolean = false,
      uvMapping: Option[UvMapping] = None
  )(using scope: Scope): Loader[Loaded] = {
    require(!keepHierarchy || uvMapping.isEmpty, "GLB UV remapping requires baked model geometry")
    val result = new DefaultLoader[Loaded]
    val parsed = system.loadBinary(asset).map { bytes =>
      val model = GlbParser.parse(bytes, keepHierarchy)
      uvMapping.fold(model)(mapping => remapUvs(model, mapping))
    }
    def fail(cause: Throwable): Unit = {
      val _ = result.tryFailure(new GlbException(s"${asset.resourceName}: ${cause.getMessage}", cause))
    }

    // Parsing can run on an I/O thread. Renderer and scope mutations cannot.
    scope.onDestroy(() => { val _ = result.tryFailure(new GlbException(s"${asset.resourceName}: model loading cancelled")) })
    context.whenLoaded(parsed, onFailure = fail) { model =>
      try {
        model.warnings.foreach(message => context.engine.warn("GlbModel", s"${asset.resourceName}: $message"))
        val renderer = context.engine.renderer
        val primitives = model.parts.map(_.primitive)
        val images = primitives.flatMap(_.surface.image).distinct.map { image =>
          val (texture, label) = image match {
            case ExternalImage(uri) =>
              val path = s"raw-image/${resolveImage(asset.resourceName.stripPrefix("binary/"), uri)}"
              (renderer.loadTexture2D(AssetFactory.rawImage(path)), path)
            case EmbeddedPng(bytes) => (renderer.loadTexture2D(bytes), "embedded PNG")
          }
          image -> (texture, label)
        }.toMap
        val appearances = primitives.map(_.surface).distinct.map { surface =>
          surface -> Appearance(surface.baseColorFactor, surface.image.map(images(_)._1), emissive = 0f)
        }.toMap
        val materials = appearances.values.toVector.distinct.map(a => a -> a.upload(renderer)).toMap
        val meshes = primitives.map(_.mesh).distinct.map(data => data -> renderer.createMesh(data)).toMap
        val geometry = model.parts.map { part =>
          val appearance = appearances(part.primitive.surface)
          val info = PartInfo(meshes(part.primitive.mesh), materials(appearance), part.bounds)
          ReadyPart(info, appearance, part.node)
        }
        val loaded = new Loaded(renderer, scope, geometry, model.nodes, model.warnings)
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

  private[render3d] def remapUvs(model: GlbParser.Parsed, mapping: UvMapping): GlbParser.Parsed = {
    model.parts.map(_.bounds).reduceOption(_.union(_)).fold(model) { bounds =>
      val parts = model.parts.map { part =>
        val mesh = part.primitive.mesh
        val vertices = mesh.vertices.clone()
        for(i <- vertices.indices by 8) {
          val position = Vec3(vertices(i), vertices(i + 1), vertices(i + 2))
          val normal = Vec3(vertices(i + 3), vertices(i + 4), vertices(i + 5))
          val mapped = mapping(bounds, position, normal, Vec2(vertices(i + 6), vertices(i + 7)))
          if(!mapped.x.isFinite || !mapped.y.isFinite) throw new GlbException("Non-finite mapped GLB UV")
          vertices(i + 6) = mapped.x
          vertices(i + 7) = mapped.y
        }
        part.copy(primitive = part.primitive.copy(mesh = MeshData(vertices, mesh.indices)))
      }
      model.copy(parts = parts)
    }
  }

  private[render3d] def resolveImage(modelResource: String, imageUri: String): String = {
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
