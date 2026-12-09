package sgl.editor.code

import java.net.{URL, URLClassLoader}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths, StandardCopyOption}

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

import sgl.assets.{AssetRuntime, DrawableAsset}
import sgl.engine.scenetree.{Json, NodeTypes, SceneTreeProject}

/** One version of the game's code, as the editor uses it: the project, and
  * what loaded it.
  *
  * @param generation 1 for the code the editor started with, then one more
  *   for each load.
  * @param classLoader the loader of the game's classes, None for code linked
  *   into the editor.
  * @param assets the game's generated assets provider, for its drawables.
  * @param stamps the jars as they were when loaded: size and time.
  * @param classNames the classes of the jars.
  */
final class LoadedCode(
  val generation: Int,
  val project: SceneTreeProject,
  val classLoader: Option[ClassLoader],
  val assets: Option[AssetRuntime],
  val stamps: Map[Path, (Long, Long)],
  release: () => Unit,
  val classNames: Set[String] = Set.empty,
  val warnings: Vector[String] = Vector.empty
) {
  private var released = false

  /** Lets go of the classes: the loader is closed and its copies of the
    * jars deleted. Nothing may use the code after.
    */
  def close(): Unit = if(!released) {
    released = true
    release()
  }

  def isClosed: Boolean = released

  /** A drawable of the game's generated assets, as `GeneratedAssetsProvider`
    * names it.
    */
  def drawable(uri: String): Option[DrawableAsset] =
    assets.flatMap(a => try Some(a.drawableAssetFromUri(uri)) catch { case _: NoSuchElementException => None })
}

object LoadedCode {
  /** What the editor runs on when the game's code cannot be loaded at all:
    * the engine's node types, and no main scene.
    */
  def none(generation: Int): LoadedCode = new LoadedCode(generation, NoProject, None, None, Map.empty, () => ())

  object NoProject extends SceneTreeProject {
    override def nodeTypes = NodeTypes.builtin
    def mainScene: String = ""
  }
}

/** Where the game's code comes from. */
trait CodeSource {
  /** What it is, for the Output panel. */
  def describe: String

  /** Loads the code, as a new generation. On failure nothing is kept. */
  def load(generation: Int): Either[String, LoadedCode]

  /** The files whose change means new code: the jars, and what lists them.
    * Empty when the code cannot change while the editor runs.
    */
  def watched(): Vector[Path]

  /** The Bazel targets that build the code. Empty when it cannot be built
    * from the editor.
    */
  def buildLabels: Vector[String]

  /** What the build says of the code: its flags and sources. None when it
    * does not come from a build.
    */
  def manifest: Option[CodeJars] = None

  /** Forgets what it read of the build, which changed it. */
  def refresh(): Unit = ()
}

object CodeSource {
  /** Code linked into the editor: the game's app trait mixed in, as tests
    * do. It never changes.
    */
  def linked(project: SceneTreeProject, assets: Option[AssetRuntime] = None): CodeSource = new CodeSource {
    def describe: String = s"the game's code linked into the editor (${project.getClass.getName.stripSuffix("$")})"
    def load(generation: Int): Either[String, LoadedCode] =
      Right(new LoadedCode(generation, project, None, assets, Map.empty, () => ()))
    def watched(): Vector[Path] = Vector.empty
    def buildLabels: Vector[String] = Vector.empty
  }
}

/** What `sgl_editor` says about the game's code, in a JSON manifest made by
  * the build: the class of the project, the jars of the game that the editor
  * does not have, and the target that builds them.
  *
  * @param project the fully qualified name of the game's [[SceneTreeProject]]
  *   object (or class with a constructor without parameters).
  * @param assetsBridge a class of the game's code that is the game's
  *   generated assets provider, if it has one.
  * @param jars the jars, in their order on the class path.
  * @param labels the Bazel targets to build.
  * @param flags what the jars were built with that decides where Bazel
  *   writes them.
  * @param sources the files of the workspace the jars are made from; None
  *   when the manifest does not say (the editor then always builds before
  *   Play).
  * @param execroot Bazel's execution root, where the manifest really is.
  * @param jarPaths the jars as the manifest names them, relative to the
  *   execution root (`bazel-out/k8-fastbuild/bin/game/core.jar`).
  */
final case class CodeJars(project: String, assetsBridge: Option[String], jars: Vector[Path], labels: Vector[String],
  manifest: Option[Path] = None, flags: BuildFlags = BuildFlags.Unknown, sources: Option[SourceList] = None,
  execroot: Option[Path] = None, jarPaths: Vector[String] = Vector.empty)

object CodeManifest {
  /** Reads a manifest found in the runfiles of the editor.
    *
    * The runfiles of a program are symbolic links into the output folder of
    * Bazel, where a later build writes new files: through them the editor
    * sees the jars built after it started. A jar that the manifest lists but
    * that the runfiles do not have (a dependency added since) is found in
    * the execution root, where the manifest itself really is.
    */
  def read(manifest: Path): Either[String, CodeJars] =
    try {
      val json = Json.parse(new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8))
      def str(key: String): Option[String] = json.field(key).collect { case Json.Str(s) => s }
      val project = str("project").filter(_.nonEmpty).toRight(s"$manifest names no project")
      // <runfiles>/_main/<short path of the manifest> is where it was found.
      val runfilesMain = str("self_short").flatMap { short =>
        val depth = short.split('/').count(_.nonEmpty)
        Option(manifest.toAbsolutePath.normalize()).flatMap(p => (0 until depth).foldLeft(Option(p))((q, _) => q.flatMap(x => Option(x.getParent))))
      }
      val execroot = str("self").flatMap { self =>
        val real = manifest.toRealPath().toString.replace('\\', '/')
        if(real.endsWith("/" + self)) Some(Paths.get(real.substring(0, real.length - self.length - 1))) else None
      }
      val entries = json.field("jars") match {
        case Some(Json.Arr(values)) => values.map(v => (v.field("path"), v.field("short")) match {
          case (Some(Json.Str(p)), Some(Json.Str(s))) => (p, s)
          case _ => throw new IllegalArgumentException(s"$manifest: a jar without path or short path")
        })
        case _ => Vector.empty
      }
      val jars = entries.map { (path, short) =>
        val inExecroot = execroot.map(_.resolve(path)).filter(Files.isRegularFile(_))
        val inRunfiles = runfilesMain.map(_.resolve(short).normalize()).filter(Files.isRegularFile(_))
        inExecroot.orElse(inRunfiles).getOrElse(throw new IllegalArgumentException(s"$path, listed by $manifest, is not built"))
      }
      def strings(of: Option[Json]): Vector[String] = of match {
        case Some(Json.Arr(values)) => values.collect { case Json.Str(l) => l }
        case _ => Vector.empty
      }
      val labels = strings(json.field("labels"))
      val build = json.field("build")
      def buildStr(key: String): Option[String] = build.flatMap(_.field(key)).collect { case Json.Str(s) if s.nonEmpty => s }
      val flags = BuildFlags(buildStr("compilation_mode"), buildStr("bin_dir"))
      val sources = json.field("sources").map { s =>
        SourceList(strings(s.field("files")), strings(s.field("game_files")).toSet, strings(s.field("packages")),
          strings(s.field("unwatched")))
      }
      project.map(p => CodeJars(p, str("assets_bridge").filter(_.nonEmpty), jars, labels, Some(manifest), flags, sources,
        execroot, entries.map(_._1)))
    } catch { case NonFatal(e) => Left(s"Cannot read the code manifest $manifest: ${e.getMessage}") }

  /** Where a file of the runfiles is: under `JAVA_RUNFILES`, `RUNFILES_DIR`
    * or the current folder (`bazel run` starts a program in its runfiles).
    */
  def findInRunfiles(shortPath: String, env: String => Option[String] = sys.env.get): Option[Path] = {
    val roots = Vector(env("JAVA_RUNFILES"), env("RUNFILES_DIR")).flatten.filter(_.nonEmpty).map(r => Paths.get(r, "_main")) :+
      Paths.get("").toAbsolutePath
    roots.map(_.resolve(shortPath).normalize()).find(Files.isRegularFile(_))
  }
}

/** The game's code in jars, loaded in a class loader of its own whose parent
  * is the editor's: the engine and core are the editor's own classes, shared,
  * and the game's classes can be loaded again from new jars, in a new loader,
  * when the old one is dropped.
  *
  * The jars are copied first (into `shadowRoot`), so that a build writing new
  * ones while the editor reads them is no harm, and the copies of a dropped
  * generation are deleted.
  *
  * @param jars what to load, read again at each load (the manifest).
  */
final class JarCodeSource(jars: () => Either[String, CodeJars], parent: ClassLoader, shadowRoot: Path) extends CodeSource {

  // The manifest, read again at most every quarter of a second: the
  // interface asks for the labels at every frame.
  private var recent: Option[(Long, Either[String, CodeJars])] = None
  override def manifest: Option[CodeJars] = cached().toOption
  private def cached(): Either[String, CodeJars] = {
    val now = java.lang.System.nanoTime()
    recent match {
      case Some((at, j)) if now - at < 250000000L => j
      case _ =>
        val j = jars()
        recent = Some((now, j))
        j
    }
  }

  def describe: String = cached() match {
    case Right(j) => s"the game's code in ${j.jars.size} jar(s), project ${j.project}"
    case Left(e) => e
  }

  def watched(): Vector[Path] = cached() match {
    case Right(j) => j.jars ++ j.manifest.toVector
    case Left(_) => Vector.empty
  }

  def buildLabels: Vector[String] = cached().map(_.labels).getOrElse(Vector.empty)

  override def refresh(): Unit = recent = None

  def load(generation: Int): Either[String, LoadedCode] = { refresh(); jars() }.flatMap { j =>
    val stamps = j.jars.map(p => p -> JarCodeSource.stamp(p)).toMap
    val dir = shadowRoot.resolve(s"gen-$generation-${java.lang.System.nanoTime()}")
    var loader: URLClassLoader | Null = null
    def release(): Unit = {
      if(loader != null) try loader.nn.close() catch { case NonFatal(_) => () }
      JarCodeSource.deleteTree(dir)
    }
    try {
      Files.createDirectories(dir)
      val copies = j.jars.zipWithIndex.map { (jar, i) =>
        val copy = dir.resolve(s"$i-${jar.getFileName}")
        Files.copy(jar, copy, StandardCopyOption.REPLACE_EXISTING)
        copy
      }
      val l = new URLClassLoader(copies.map(_.toUri.toURL).toArray[URL], parent)
      loader = l
      val project = JarCodeSource.instance(j.project, l) match {
        case p: SceneTreeProject => p
        case other => throw new IllegalArgumentException(s"${j.project} is not a SceneTreeProject but a ${other.getClass.getName}")
      }
      // What the editor asks of a project, asked now: an error in it is an
      // error of this load, and the old code stays.
      val registry = project.nodeTypes
      if(registry == null) throw new IllegalArgumentException(s"${j.project}.nodeTypes is null")
      registry.types.foreach(_.name)
      val _ = (project.mainScene, project.stretch, project.clearColor)
      val assets = j.assetsBridge.map(b => JarCodeSource.instance(b, l) match {
        case a: AssetRuntime => a
        case other => throw new IllegalArgumentException(s"$b is not an assets provider but a ${other.getClass.getName}")
      })
      val classes = copies.map(JarCodeSource.classesOf)
      Right(new LoadedCode(generation, project, Some(l), assets, stamps, () => release(), classes.flatten.toSet,
        j.jars.zip(classes).flatMap((jar, names) => JarCodeSource.shadowed(jar, names, parent))))
    } catch {
      // An object that throws when made is an ExceptionInInitializerError, a
      // LinkageError as a class missing from the jars is.
      case e: LinkageError =>
        release()
        Left(s"Cannot load ${j.project}: ${JarCodeSource.rootCause(e)}")
      case NonFatal(e) =>
        release()
        Left(s"Cannot load ${j.project}: ${JarCodeSource.rootCause(e)}")
    }
  }
}

object JarCodeSource {
  /** The object named `name` (a Scala `object`), or a new instance of the
    * class, loaded by `loader`.
    */
  def instance(name: String, loader: ClassLoader): Any = {
    val module =
      try Some(Class.forName(name + "$", true, loader))
      catch { case _: ClassNotFoundException => None }
    module match {
      case Some(cls) => cls.getField("MODULE$").get(null)
      case None =>
        val cls =
          try Class.forName(name, true, loader)
          catch { case _: ClassNotFoundException => throw new ClassNotFoundException(s"no object or class named $name in the game's jars") }
        cls.getDeclaredConstructor().newInstance()
    }
  }

  /** The first cause of an error, as a line. */
  def rootCause(e: Throwable): String = {
    var c = e
    while(c.getCause != null && (c.getCause ne c)) c = c.getCause
    s"${c.getClass.getSimpleName}: ${c.getMessage}"
  }

  /** What is wrong with a jar of the game whose classes the editor has too:
    * the editor's are the ones used (its loader is asked first), which may
    * be another version of the same library, and the game then runs with a
    * mix of both. None when it has none.
    */
  def shadowed(jar: Path, classes: Vector[String], parent: ClassLoader): Option[String] = {
    val both = classes.filterNot(n => n.startsWith("META-INF.") || n.endsWith("module-info") || n.endsWith("package-info"))
      .filter(n => parent.getResource(n.replace('.', '/') + ".class") != null)
    if(both.isEmpty) None
    else Some(s"${jar.getFileName} has ${both.size} class(es) that the editor has too (${both.take(3).mkString(", ")}" +
      s"${if(both.size > 3) ", ..." else ""}): the editor's are used, which may be another version of that library. " +
      "Give the game the version the editor has, or keep the library out of the editor")
  }

  /** The names of the classes of a jar. */
  def classesOf(jar: Path): Vector[String] =
    try {
      val zip = new java.util.zip.ZipFile(jar.toFile)
      try zip.entries().asScala.map(_.getName).filter(_.endsWith(".class")).map(_.stripSuffix(".class").replace('/', '.')).toVector
      finally zip.close()
    } catch { case NonFatal(_) => Vector.empty }

  def stamp(path: Path): (Long, Long) =
    try (Files.size(path), Files.getLastModifiedTime(path).toMillis)
    catch { case NonFatal(_) => (-1L, -1L) }

  // The locks of the folders of the editors of this process, held while it
  // runs: what tells another editor that the folder is in use.
  private val held = java.util.concurrent.ConcurrentHashMap.newKeySet[java.nio.channels.FileChannel]()

  /** A new folder for the copies of the jars, under `tmp`, locked while the
    * process runs; the folders that editors which ended without deleting
    * theirs (killed) left are deleted first.
    */
  def shadowFolder(tmp: Path, prefix: String = "sgl-editor-code"): Path = {
    val _ = cleanStale(tmp, prefix)
    val dir = Files.createTempDirectory(tmp, prefix)
    val channel = java.nio.channels.FileChannel.open(dir.resolve("lock"), java.nio.file.StandardOpenOption.CREATE,
      java.nio.file.StandardOpenOption.WRITE)
    val _ = channel.tryLock()
    held.add(channel)
    dir
  }

  /** Deletes the folders named `prefix*` under `tmp` whose lock no process
    * holds; one without a lock (of an older editor) once a day old. Returns
    * those deleted.
    */
  def cleanStale(tmp: Path, prefix: String): Vector[Path] = {
    val dirs =
      try {
        val s = Files.list(tmp)
        try s.iterator.asScala.filter(p => p.getFileName.toString.startsWith(prefix) && Files.isDirectory(p)).toVector
        finally s.close()
      } catch { case NonFatal(_) => Vector.empty }
    dirs.filter { dir =>
      val lock = dir.resolve("lock")
      val stale =
        if(!Files.exists(lock)) {
          try java.lang.System.currentTimeMillis() - Files.getLastModifiedTime(dir).toMillis > 24L * 3600 * 1000
          catch { case NonFatal(_) => false }
        } else
          try {
            val channel = java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.WRITE)
            try {
              val l = channel.tryLock()
              if(l == null) false else { l.release(); true }
            } finally channel.close()
          } catch {
            // Held by this process.
            case _: java.nio.channels.OverlappingFileLockException => false
            case NonFatal(_) => false
          }
      if(stale) deleteTree(dir)
      stale
    }
  }

  def deleteTree(dir: Path): Unit =
    try if(Files.exists(dir)) {
      val all = Files.walk(dir)
      try all.iterator.asScala.toVector.reverse.foreach(p => Files.deleteIfExists(p))
      finally all.close()
    } catch { case NonFatal(_) => () }
}
