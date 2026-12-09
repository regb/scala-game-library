package sgl.editor.code

import java.io.File
import java.nio.file.{Files, Path, Paths}

import scala.util.control.NonFatal

/** Starts programs without waiting for them: the external editor. Behind a
  * trait so that tests see what would be run.
  */
trait ProcessLauncher {
  /** Starts `command` (the program, then its arguments) in `directory`, and
    * returns at once.
    */
  def launch(command: Vector[String], directory: Option[Path]): Either[String, Unit]

  /** Whether a program can be found on the `PATH`, or is a file. */
  def isInstalled(program: String): Boolean
}

object ProcessLauncher {
  /** Processes of the operating system. Their output goes where the
    * editor's goes.
    */
  val system: ProcessLauncher = new ProcessLauncher {
    def launch(command: Vector[String], directory: Option[Path]): Either[String, Unit] =
      try {
        val builder = new ProcessBuilder(command*)
        directory.foreach(d => builder.directory(d.toFile))
        builder.redirectOutput(ProcessBuilder.Redirect.INHERIT)
        builder.redirectError(ProcessBuilder.Redirect.INHERIT)
        val _ = builder.start()
        Right(())
      } catch { case NonFatal(e) => Left(s"Cannot run ${command.mkString(" ")}: ${e.getMessage}") }

    def isInstalled(program: String): Boolean =
      if(program.contains(File.separatorChar)) Files.isExecutable(Paths.get(program))
      else sys.env.get("PATH").toVector.flatMap(_.split(File.pathSeparator)).filter(_.nonEmpty)
        .exists(dir => Files.isExecutable(Paths.get(dir, program)))
  }
}

/** Opens a source file at a line in the user's editor, Godot's "Use External
  * Editor" with its exec flags.
  *
  * The command is a template: `{file}`, `{line}` and `{col}` are replaced,
  * and it is split on spaces (quotes keep spaces in an argument). It is the
  * editor setting if there is one, else the environment variable
  * `SGL_EDITOR_OPEN`, else the first installed of VS Code
  * (`code -g {file}:{line}`), IntelliJ IDEA (`idea --line {line} {file}`) and
  * `xdg-open {file}`, which opens the file without its line.
  */
final class ExternalEditor(launcher: ProcessLauncher, setting: () => Option[String], env: String => Option[String]) {

  /** The template used now, and where it comes from, or None if nothing is
    * set and nothing is installed.
    */
  def command: Option[(String, String)] =
    setting().filter(_.trim.nonEmpty).map(_ -> "the editor settings")
      .orElse(env("SGL_EDITOR_OPEN").filter(_.trim.nonEmpty).map(_ -> "SGL_EDITOR_OPEN"))
      .orElse(ExternalEditor.Candidates.find(c => ExternalEditor.split(c).headOption.exists(launcher.isInstalled)).map(_ -> "found installed"))

  /** Opens `file` at `line`; returns the command run, or why nothing was. */
  def open(file: Path, line: Int, column: Int = 1): Either[String, String] =
    command match {
      case None =>
        Left("No external editor: set one in Editor > Editor Settings, or SGL_EDITOR_OPEN " +
          "(for example \"code -g {file}:{line}\")")
      case Some((template, _)) =>
        val args = ExternalEditor.expand(template, file.toString, line, column)
        if(args.isEmpty) Left("The external editor command is empty")
        else launcher.launch(args, Option(file.getParent)).map(_ => args.mkString(" "))
    }
}

object ExternalEditor {
  /** Tried in order when nothing is set. */
  val Candidates: Vector[String] = Vector("code -g {file}:{line}", "idea --line {line} {file}", "xdg-open {file}")

  /** A command line split into its arguments, on spaces outside quotes. */
  def split(command: String): Vector[String] = {
    val args = Vector.newBuilder[String]
    val current = new StringBuilder
    var quote: Char = 0
    var started = false
    command.foreach { ch =>
      if(quote != 0) {
        if(ch == quote) quote = 0 else current += ch
      } else if(ch == '"' || ch == '\'') { quote = ch; started = true }
      else if(ch.isWhitespace) {
        if(started || current.nonEmpty) { args += current.toString; current.clear(); started = false }
      } else current += ch
    }
    if(started || current.nonEmpty) args += current.toString
    args.result()
  }

  /** The arguments of a template for a file and a line. The file stays one
    * argument, spaces and all.
    */
  def expand(template: String, file: String, line: Int, column: Int): Vector[String] =
    // In one pass: a file named a{line}.scala stays so.
    split(template).map(arg => Placeholder.replaceAllIn(arg, m => java.util.regex.Matcher.quoteReplacement(m.group(1) match {
      case "file" => file
      case "line" => line.toString
      case _ => column.toString
    })))

  private val Placeholder = """\{(file|line|col)\}""".r
}
