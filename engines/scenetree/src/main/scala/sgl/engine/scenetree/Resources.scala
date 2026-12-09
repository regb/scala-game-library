package sgl.engine.scenetree

import scala.collection.mutable

/** Loads resources by kind and asset path: the seam through which scenes, and
  * later textures, sounds and fonts, reach the engine.
  *
  * The engine knows the `Scene` kind ([[SceneLoader]]). A module that adds a
  * kind provides a loader for it, and they are combined with [[orElse]] or
  * [[ResourceLoader.byKind]].
  */
trait ResourceLoader {
  /** The resource, or a message saying why it cannot be loaded. */
  def load(kind: String, path: String): Either[String, Any]

  /** Tries this loader, then `other` for what this one cannot load. */
  def orElse(other: ResourceLoader): ResourceLoader = {
    val first = this
    new ResourceLoader {
      def load(kind: String, path: String): Either[String, Any] =
        first.load(kind, path) match {
          case Left(_) => other.load(kind, path)
          case found => found
        }
    }
  }
}

object ResourceLoader {
  /** Loads nothing. */
  val none: ResourceLoader = new ResourceLoader {
    def load(kind: String, path: String): Either[String, Any] = Left(s"no loader for $kind resources")
  }

  /** One loader per kind. */
  def byKind(loaders: (String, String => Either[String, Any])*): ResourceLoader = {
    val table = loaders.toMap
    new ResourceLoader {
      def load(kind: String, path: String): Either[String, Any] = table.get(kind) match {
        case Some(loader) => loader(path)
        case None => Left(s"no loader for $kind resources")
      }
    }
  }

  /** A loader that keeps what `loader` returns, so that the same path gives
    * the same value. `forget` drops a path, for hot reload.
    */
  final class Cached(loader: ResourceLoader) extends ResourceLoader {
    private val cache = mutable.HashMap.empty[(String, String), Any]
    def load(kind: String, path: String): Either[String, Any] =
      cache.get((kind, path)) match {
        case Some(value) => Right(value)
        case None =>
          val result = loader.load(kind, path)
          result.foreach(cache((kind, path)) = _)
          result
      }
    def forget(path: String): Unit = cache.filterInPlace((key, _) => key._2 != path)
    def clear(): Unit = cache.clear()
  }
}

/** Loads, parses, instantiates and packs scenes: everything a scene needs
  * that is not in its file.
  *
  * @param registry the node types scene files may name.
  * @param readText the text of an asset by path, None if there is none. A
  *        game reads its packaged assets; the editor reads the project.
  * @param resources the loader of the other kinds of resources.
  */
final class SceneLoader(
  val registry: NodeRegistry,
  readText: String => Option[String],
  val resources: ResourceLoader = ResourceLoader.none
) extends ResourceLoader {

  private val scenes = mutable.HashMap.empty[String, PackedScene]

  /** What `instantiate` does with the problems it skips, such as a property
    * the type of its node does not have: nothing by default. A game logs
    * them ([[SceneTreeApp]] does); the editor shows them.
    */
  var onWarning: SceneError => Unit = _ => ()

  /** Whether a value that its property cannot read (the property changed
    * type since the scene was saved, an enum case was renamed) is skipped
    * with a warning, as a property the type does not have is, rather than
    * failing the scene: what an editor needs to open a scene after such a
    * change. A game keeps the default, and fails.
    */
  var lenientValues: Boolean = false

  /** A scene by kind `Scene`, anything else through `resources`. */
  def load(kind: String, path: String): Either[String, Any] =
    if(kind == ResourceKinds.Scene) {
      try Right(loadScene(path))
      catch { case e: SceneError => Left(e.getMessage) }
    } else resources.load(kind, path)

  /** The scene at `path`, parsed once and then kept.
    *
    * @throws SceneError if it is missing or malformed.
    */
  def loadScene(path: String): PackedScene = scenes.get(path) match {
    case Some(scene) => scene
    case None =>
      val text = readText(path).getOrElse(throw new SceneError(path, None, None, "no such scene file"))
      val scene = parse(text, path)
      scenes(path) = scene
      scene
  }

  /** Parses a scene text. `path` names it in errors and becomes the
    * `sceneFilePath` of its instances.
    */
  def parse(text: String, path: String = ""): PackedScene = new PackedScene(SceneData.parse(text, path), path, this)

  /** A scene from its data. */
  def scene(data: SceneData, path: String = ""): PackedScene = new PackedScene(data, path, this)

  /** Forgets a parsed scene, so that the next load reads the file again. */
  def forget(path: String): Unit = scenes.remove(path)

  def clear(): Unit = scenes.clear()

  /** Saves a tree as a scene, Godot's `PackedScene.pack`. See
    * [[PackedScene.pack]].
    */
  def pack(root: Node, path: String = ""): PackedScene = scene(ScenePacker.pack(root, path, this), path)

  /** [[pack]], the resources of `keep` (those of the file the scene was
    * read from) keeping their ids, as Godot keeps them: saving a scene
    * changes only what changed.
    */
  def pack(root: Node, path: String, keep: Vector[SceneResource]): PackedScene =
    scene(ScenePacker.pack(root, path, this, keep), path)
}

object SceneLoader {
  /** A loader of scenes kept in memory by path, for tests and tools. */
  def inMemory(registry: NodeRegistry, files: Map[String, String], resources: ResourceLoader = ResourceLoader.none): SceneLoader =
    new SceneLoader(registry, files.get, resources)

  /** An asset path without `.` segments, `..` segments that can be
    * resolved, nor empty segments: `./scenes//a.json` and `scenes/x/../a.json`
    * are `scenes/a.json`. Two paths of the same file are equal once
    * normalized.
    */
  def normalizePath(path: String): String = {
    val segments = mutable.ArrayBuffer.empty[String]
    path.split('/').foreach {
      case "" | "." => ()
      case ".." if segments.nonEmpty && segments.last != ".." => segments.remove(segments.size - 1)
      case segment => segments += segment
    }
    val joined = segments.mkString("/")
    if(path.startsWith("/")) "/" + joined else joined
  }
}
