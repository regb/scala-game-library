package sgl.editor.project

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}

import scala.collection.mutable
import scala.jdk.CollectionConverters._

/** The files of the project the editor works on: the asset folder of the
  * game in the source tree, Godot's `res://`.
  *
  * Paths are relative to that folder, with `/`, as scene files name assets:
  * `scenes/main.scene.json`. The editor writes here, not in the packaged
  * assets of the running program, so that what it saves is what the build
  * packages next time.
  *
  * Core reads packaged resources only; this is the editor's own seam to the
  * file system, so that everything above it runs in tests on files kept in
  * memory ([[InMemoryProjectFiles]]).
  */
trait ProjectFiles {
  /** Every file, sorted, without the folders and files whose name starts
    * with a dot (the editor's own `.sgl-editor` among them).
    */
  def list(): Vector[String]

  def exists(path: String): Boolean

  def readText(path: String): Option[String]

  /** Writes a whole file, creating its folders. */
  def writeText(path: String, text: String): Unit

  def delete(path: String): Unit

  /** Moves a file. */
  def rename(from: String, to: String): Unit

  /** Something that changes when the file changes: a modification time, a
    * version. Watching is done by polling these.
    */
  def stamp(path: String): Long

  /** What the user calls this folder, for titles. */
  def describe: String
}

object ProjectFiles {
  /** A path cleaned of `./`, leading `/` and `res://`. */
  def normalize(path: String): String = {
    val noScheme = path.stripPrefix("res://")
    noScheme.split('/').iterator.filter(p => p.nonEmpty && p != ".").mkString("/")
  }

  /** A path typed by the user made into one of the project: cleaned as
    * [[normalize]] does, with `..` resolved, or why it is not one (empty, or
    * outside the project).
    */
  def clean(path: String): Either[String, String] = {
    val parts = scala.collection.mutable.ArrayBuffer.empty[String]
    var outside = false
    path.trim.stripPrefix("res://").split('/').foreach {
      case "" | "." => ()
      case ".." => if(parts.isEmpty) outside = true else parts.remove(parts.length - 1)
      case part => parts += part
    }
    if(outside) Left(s"$path is outside the project")
    else if(parts.isEmpty) Left("The path is empty")
    else Right(parts.mkString("/"))
  }

  /** Whether a path is hidden from listings: a part starts with a dot. */
  def isHidden(path: String): Boolean = path.split('/').exists(_.startsWith("."))

  /** The folder of a path, "" at the root. */
  def parentOf(path: String): String = {
    val slash = path.lastIndexOf('/')
    if(slash < 0) "" else path.substring(0, slash)
  }

  /** The last part of a path. */
  def nameOf(path: String): String = path.substring(path.lastIndexOf('/') + 1)

  /** Whether a path names a scene file. */
  def isScene(path: String): Boolean = path.endsWith(".scene.json")

  /** Whether a path names an image the engine loads as a texture. */
  def isImage(path: String): Boolean = {
    val lower = path.toLowerCase
    lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
  }

  def isAudio(path: String): Boolean = {
    val lower = path.toLowerCase
    lower.endsWith(".wav") || lower.endsWith(".ogg") || lower.endsWith(".mp3")
  }

  /** The kind of resource a file is, as scene files name it. */
  def resourceKind(path: String): Option[String] =
    if(isScene(path)) Some("Scene")
    else if(isImage(path)) Some("Texture")
    else if(isAudio(path)) Some("Audio")
    else None
}

/** The files of a folder on disk. */
final class JvmProjectFiles(val root: Path) extends ProjectFiles {

  private def resolve(path: String): Path = {
    val clean = ProjectFiles.normalize(path)
    val resolved = root.resolve(clean).normalize()
    if(!resolved.startsWith(root.normalize())) throw new IllegalArgumentException(s"$path is outside the project")
    resolved
  }

  def list(): Vector[String] = {
    if(!Files.isDirectory(root)) Vector.empty
    else {
      val stream = Files.walk(root)
      try {
        stream.iterator().asScala
          .filter(p => Files.isRegularFile(p))
          .map(p => root.relativize(p).toString.replace('\\', '/'))
          .filterNot(ProjectFiles.isHidden)
          .toVector
          .sorted
      } finally stream.close()
    }
  }

  // A path outside the project is not one of its files (reading or writing
  // one is an error).
  private def inside(path: String): Option[Path] =
    try Some(resolve(path)) catch { case _: IllegalArgumentException => None }

  def exists(path: String): Boolean = inside(path).exists(Files.isRegularFile(_))

  def readText(path: String): Option[String] = {
    val file = resolve(path)
    if(Files.isRegularFile(file)) Some(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)) else None
  }

  def writeText(path: String, text: String): Unit = {
    val file = resolve(path)
    Option(file.getParent).foreach(Files.createDirectories(_))
    // Written next to it, then moved: a reader never sees half a file.
    val temporary = file.resolveSibling(file.getFileName.toString + ".tmp")
    Files.write(temporary, text.getBytes(StandardCharsets.UTF_8))
    Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
  }

  def delete(path: String): Unit = { val _ = Files.deleteIfExists(resolve(path)) }

  def rename(from: String, to: String): Unit = {
    val target = resolve(to)
    Option(target.getParent).foreach(Files.createDirectories(_))
    val _ = Files.move(resolve(from), target)
  }

  def stamp(path: String): Long = inside(path) match {
    case Some(file) if Files.isRegularFile(file) => Files.getLastModifiedTime(file).toMillis * 31 + Files.size(file)
    case _ => -1L
  }

  def describe: String = root.toString
}

/** Files kept in memory, for tests and tools. */
final class InMemoryProjectFiles(initial: Map[String, String] = Map.empty) extends ProjectFiles {
  private val files = mutable.HashMap.empty[String, (String, Long)]
  private var version = 0L
  initial.foreach((path, text) => writeText(path, text))

  def list(): Vector[String] = files.keys.filterNot(ProjectFiles.isHidden).toVector.sorted
  def exists(path: String): Boolean = files.contains(ProjectFiles.normalize(path))
  def readText(path: String): Option[String] = files.get(ProjectFiles.normalize(path)).map(_._1)
  def writeText(path: String, text: String): Unit = {
    version += 1
    files(ProjectFiles.normalize(path)) = (text, version)
  }
  def delete(path: String): Unit = { val _ = files.remove(ProjectFiles.normalize(path)) }
  def rename(from: String, to: String): Unit =
    files.remove(ProjectFiles.normalize(from)).foreach { (text, _) => writeText(to, text) }
  def stamp(path: String): Long = files.get(ProjectFiles.normalize(path)).map(_._2).getOrElse(-1L)
  def describe: String = "<memory>"
}

/** Watches the files of a project by polling: Godot's file system dock
  * scans the same way. Each [[poll]] compares the listing and the stamps with
  * the previous one.
  */
final class FileWatcher(files: ProjectFiles) {
  private var known: Map[String, Long] = snapshot()

  private def snapshot(): Map[String, Long] = files.list().iterator.map(p => p -> files.stamp(p)).toMap

  /** The paths added, removed or changed since the last poll. */
  def poll(): Set[String] = {
    val now = snapshot()
    val changed = (now.keySet ++ known.keySet).filter(p => now.get(p) != known.get(p))
    known = now
    changed
  }

  /** Takes the current state as seen, after the editor wrote a file itself. */
  def acknowledge(): Unit = known = snapshot()
}
