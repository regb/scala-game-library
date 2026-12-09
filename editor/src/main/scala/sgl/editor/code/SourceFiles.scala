package sgl.editor.code

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, InvalidPathException, Path, Paths}

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal


/** The source files of the game, in the workspace: what a
  * [[SourceLocation]] names, relative to it.
  *
  * @param workspace the root of the Bazel workspace, None when unknown (the
  *   editor not started by `bazel run`): no source can then be shown.
  */
final class SourceFiles(val workspace: Option[Path]) {

  /** The file a location names, or why it cannot be shown: outside of the
    * workspace (an engine built-in when the game is in another repository is
    * under `external/`), or gone.
    */
  def resolve(file: String): Either[String, Path] = {
    val named =
      try Right(Paths.get(file))
      catch { case _: InvalidPathException => Left(s"'$file' is not a path") }
    val candidate = named.flatMap { n =>
      if(file.startsWith("external/") || file.startsWith("../"))
        Left(s"$file is in another repository, not in the workspace")
      else workspace match {
        // Only a file of the workspace: a line of a build, which anything
        // can print, must not open another one (`game/../../x`, `/etc/x`).
        case Some(ws) =>
          val root = ws.toAbsolutePath.normalize()
          val p = (if(n.isAbsolute) n else root.resolve(n)).normalize()
          if(p.startsWith(root)) Right(p) else Left(s"$file is not in the workspace")
        case None => Left(s"the workspace is unknown (BUILD_WORKSPACE_DIRECTORY is not set): $file cannot be found")
      }
    }
    candidate.flatMap(p => if(Files.isRegularFile(p)) Right(p) else Left(s"$file is not in the workspace"))
  }

  /** The lines of a file, its tabs as spaces (to the next multiple of
    * [[TabSize]]), which the editor's font does not draw.
    */
  def read(path: Path): Either[String, Vector[String]] =
    try Right(new String(Files.readAllBytes(path), StandardCharsets.UTF_8).split("\r\n|\r|\n", -1).toVector match {
      // A last line break does not make a line.
      case lines if lines.size > 1 && lines.last.isEmpty => lines.init.map(SourceFiles.expandTabs)
      case lines => lines.map(SourceFiles.expandTabs)
    })
    catch { case NonFatal(e) => Left(s"Cannot read $path: ${e.getMessage}") }

  /** What changes when a file is written: its size and time, -1 if gone. */
  def stamp(path: Path): (Long, Long) =
    try (Files.size(path), Files.getLastModifiedTime(path).toMillis)
    catch { case NonFatal(_) => (-1L, -1L) }

  /** A path as it is shown: relative to the workspace when inside of it. */
  def shown(path: Path): String = workspace match {
    case Some(root) if path.normalize().startsWith(root) =>
      root.relativize(path.normalize()).iterator.asScala.map(_.toString).mkString("/")
    case _ => path.toString
  }
}

object SourceFiles {
  /** The columns between two tab stops. */
  val TabSize = 4

  def expandTabs(line: String): String =
    if(line.indexOf('\t') < 0) line
    else {
      val out = new StringBuilder
      line.foreach { c =>
        if(c == '\t') out.append(" " * (TabSize - out.length % TabSize)) else out.append(c)
      }
      out.toString
    }

  /** The workspace that `bazel run` gives in `BUILD_WORKSPACE_DIRECTORY`. */
  def fromEnvironment(env: String => Option[String] = sys.env.get): SourceFiles =
    new SourceFiles(env("BUILD_WORKSPACE_DIRECTORY").filter(_.nonEmpty).map(Paths.get(_).toAbsolutePath.normalize()))
}
