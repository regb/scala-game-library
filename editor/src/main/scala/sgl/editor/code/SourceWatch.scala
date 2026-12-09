package sgl.editor.code

import java.nio.file.{Files, Path}
import java.security.MessageDigest

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

/** What `sgl_editor_code` says the game's code is made of, relative to the
  * workspace: the source files of the workspace targets of the game's
  * transitive closure (the engine's too, when it is in the workspace), and
  * their packages.
  *
  * @param gameFiles those of the targets whose own jar is one of the game's
  *   jars: a change to one of them changes a jar that the editor loads.
  * @param unwatched folders whose files are not sources (the asset folder).
  */
final case class SourceList(files: Vector[String], gameFiles: Set[String], packages: Vector[String],
  unwatched: Vector[String] = Vector.empty)

/** What the editor's jars were built with that decides where Bazel writes
  * them, from the manifest.
  *
  * @param compilationMode `fastbuild`, `dbg` or `opt`.
  * @param binDir the output folder of the configuration:
  *   `bazel-out/k8-fastbuild/bin`.
  */
final case class BuildFlags(compilationMode: Option[String], binDir: Option[String]) {
  /** The arguments of `bazel build` that make it write where the editor
    * reads: the `{flags}` of the build command.
    */
  def args: Vector[String] = compilationMode.toVector.map(m => s"--compilation_mode=$m")

  /** The folder of the configuration under `bazel-out`: `k8-fastbuild`. */
  def configDir: Option[String] = binDir.flatMap(b => b.split('/').toVector match {
    case Vector("bazel-out", config, "bin") => Some(config)
    case _ => None
  })
}

object BuildFlags {
  val Unknown: BuildFlags = BuildFlags(None, None)
}

/** A file as seen once: its size and time (-1 when it is not there), and a
  * digest of its content, so that a file saved without a change (its time
  * changed only) is not a change.
  */
final case class FileState(size: Long, modified: Long, digest: String)

object FileState {
  val Missing: FileState = FileState(-1L, -1L, "")
}

/** The sources as they were at some time: the files, the names in their
  * folders (a file added or removed), and the files that may have changed
  * after the code was built from them (`suspects`), which count as changed.
  */
final case class SourceSnapshot(files: Map[String, FileState], listings: Map[String, Set[String]], suspects: Set[String])

/** A change to the sources: a file (or a folder whose files were added or
  * removed), and when, in milliseconds of the epoch.
  */
final case class SourceChange(path: String, modified: Long)

/** Looks at the sources of the game in the workspace, to tell whether the
  * code loaded was built from them as they are: what lets Play start
  * without a build.
  *
  * Conservative: a file that cannot be read, a folder that cannot be
  * listed, a file the list names that the snapshot does not have, are
  * changes. What is looked at: the files of the list, the BUILD files and
  * `.bzl` files of its packages, the names in the folders of both, and the
  * files of the workspace's root that change every target (`MODULE.bazel`,
  * `.bazelrc`...).
  */
final class SourceWatch(val root: Path) {

  // The digests already computed, by file, with the size and time they are of.
  private val digests = scala.collection.mutable.HashMap.empty[String, (Long, Long, String)]

  /** Takes the state of the sources now. Files modified at or after
    * `suspectFrom` (milliseconds) are suspects. Files and folders that
    * `reuse` has keep the state it gives them.
    */
  def take(list: SourceList, suspectFrom: Option[Long] = None, reuse: Option[SourceSnapshot] = None): SourceSnapshot = {
    val listings = folders(list).map(d => d -> reuse.flatMap(_.listings.get(d)).getOrElse(listing(d))).toMap
    val files = watchedFiles(list, listings).map(f => f -> reuse.flatMap(_.files.get(f)).getOrElse(state(f))).toMap
    val suspects = suspectFrom match {
      case Some(t) => files.collect { case (f, s) if s.modified >= t => f }.toSet
      case None => Set.empty[String]
    }
    SourceSnapshot(files, listings, suspects ++ reuse.map(_.suspects).getOrElse(Set.empty))
  }

  /** What changed since `baseline`, at most `limit` changes. With
    * `gameOnly`, the game's files alone, and no folder.
    */
  def changes(list: SourceList, baseline: SourceSnapshot, gameOnly: Boolean = false, limit: Int = Int.MaxValue): Vector[SourceChange] = {
    val out = Vector.newBuilder[SourceChange]
    var count = 0
    def add(c: SourceChange): Unit = { out += c; count += 1 }
    val listings: Map[String, Set[String]] =
      if(gameOnly) Map.empty
      else folders(list).iterator.takeWhile(_ => count < limit).map { d =>
        val now = listing(d)
        if(!baseline.listings.get(d).contains(now)) add(SourceChange(if(d.isEmpty) "./" else d + "/", modified(d)))
        d -> now
      }.toMap
    val files = if(gameOnly) list.files.filter(list.gameFiles) else watchedFiles(list, listings ++ baseline.listings)
    files.iterator.takeWhile(_ => count < limit).foreach { f =>
      baseline.files.get(f) match {
        case None => add(SourceChange(f, modified(f)))
        case Some(before) =>
          if(baseline.suspects.contains(f) && !gameOnly) add(SourceChange(f, before.modified))
          else {
            val (size, time) = stat(f)
            if(size != before.size || (time != before.modified && digest(f, size, time) != before.digest)) add(SourceChange(f, time))
          }
      }
    }
    out.result()
  }

  // The folders whose names are compared: those of the packages and of the
  // files, but the unwatched ones.
  private def folders(list: SourceList): Vector[String] =
    (list.packages ++ list.files.map(SourceWatch.parent)).distinct.filterNot(d => SourceWatch.under(d, list.unwatched))

  private def watchedFiles(list: SourceList, listings: Map[String, Set[String]]): Vector[String] = {
    val build = list.packages.flatMap(p => SourceWatch.BuildFiles.map(SourceWatch.join(p, _)))
    val bzl = list.packages.flatMap(p => listings.getOrElse(p, Set.empty).toVector.sorted.filter(_.endsWith(".bzl")).map(SourceWatch.join(p, _)))
    (list.files ++ build ++ bzl ++ SourceWatch.RootFiles).distinct.filterNot(f => SourceWatch.under(f, list.unwatched))
  }

  private def resolve(relative: String): Path = if(relative.isEmpty) root else root.resolve(relative)

  private def stat(relative: String): (Long, Long) =
    try {
      val p = resolve(relative)
      if(Files.isRegularFile(p)) (Files.size(p), Files.getLastModifiedTime(p).toMillis) else (-1L, -1L)
    } catch { case NonFatal(_) => (-1L, -1L) }

  private def modified(relative: String): Long =
    try Files.getLastModifiedTime(resolve(relative)).toMillis
    catch { case NonFatal(_) => java.lang.System.currentTimeMillis() }

  private def state(relative: String): FileState = {
    val (size, time) = stat(relative)
    if(size < 0) FileState.Missing else FileState(size, time, digest(relative, size, time))
  }

  private def digest(relative: String, size: Long, time: Long): String =
    if(size < 0) ""
    else digests.get(relative) match {
      case Some((s, t, d)) if s == size && t == time => d
      case _ =>
        val d =
          try {
            val sha = MessageDigest.getInstance("SHA-256")
            java.util.Base64.getEncoder.encodeToString(sha.digest(Files.readAllBytes(resolve(relative))))
          } catch { case NonFatal(_) => s"unreadable-${java.lang.System.nanoTime()}" }
        digests(relative) = (size, time, d)
        d
    }

  // The names of a folder, without what editors of text leave next to a
  // file they edit (`.App.scala.swp`, `App.scala~`, `#App.scala#`). A
  // folder that is not there has a name no file has; one that cannot be
  // listed is never equal to another.
  private def listing(relative: String): Set[String] =
    try {
      val s = Files.list(resolve(relative))
      try s.iterator.asScala.map(_.getFileName.toString).filterNot(SourceWatch.isNoise).toSet
      finally s.close()
    } catch {
      case _: java.nio.file.NoSuchFileException | _: java.nio.file.NotDirectoryException => Set("/missing")
      case NonFatal(_) => Set(s"/unreadable ${java.lang.System.nanoTime()}")
    }
}

object SourceWatch {
  /** The names of a package's BUILD file. */
  val BuildFiles: Vector[String] = Vector("BUILD.bazel", "BUILD")

  /** Files of the workspace's root whose change may change any target. */
  val RootFiles: Vector[String] = Vector("MODULE.bazel", "WORKSPACE", "WORKSPACE.bazel", ".bazelrc", ".bazelversion")

  /** Milliseconds before the newest jar of a load from which a source is a
    * suspect: it may have changed while the build that wrote the jar ran.
    */
  val SuspectMargin: Long = 60000L

  def isNoise(name: String): Boolean =
    name.startsWith(".") || name.startsWith("#") || name.endsWith("~")

  def join(folder: String, name: String): String = if(folder.isEmpty) name else s"$folder/$name"

  def parent(file: String): String = file.lastIndexOf('/') match {
    case -1 => ""
    case i => file.substring(0, i)
  }

  def under(path: String, folders: Vector[String]): Boolean =
    folders.exists(d => d.nonEmpty && (path == d || path.startsWith(d + "/")))
}
