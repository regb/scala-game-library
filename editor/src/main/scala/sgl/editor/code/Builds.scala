package sgl.editor.code

import java.io.{BufferedReader, InputStreamReader}
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue

import scala.util.control.NonFatal

import sgl.editor.model.LogLevel
import sgl.engine.scenetree.SourceLocation

/** A build that runs while the editor goes on: its output comes line by
  * line, read on the editor's thread at each frame.
  */
trait RunningBuild {
  /** The lines printed since the last call. */
  def drain(): Vector[String]

  /** The exit code, once it ended and its output was all drained. */
  def exitCode: Option[Int]

  /** Stops it. */
  def cancel(): Unit
}

/** Starts builds: a process in the system, or a fake in tests. */
trait BuildRunner {
  def start(command: Vector[String], directory: Path): Either[String, RunningBuild]
}

object BuildRunner {
  /** Processes of the system, their output and errors read by a thread. The
    * environment is the editor's, without what `bazel run` gives a program
    * about its runfiles, which a build has no use for.
    */
  val system: BuildRunner = new BuildRunner {
    def start(command: Vector[String], directory: Path): Either[String, RunningBuild] =
      try {
        val builder = new ProcessBuilder(command*)
        builder.directory(directory.toFile)
        builder.redirectErrorStream(true)
        val env = builder.environment()
        Seq("RUNFILES_DIR", "RUNFILES_MANIFEST_FILE", "JAVA_RUNFILES", "TEST_SRCDIR").foreach(env.remove)
        val process = builder.start()
        process.getOutputStream.close()
        Right(new ProcessBuild(process))
      } catch { case NonFatal(e) => Left(s"Cannot run ${command.mkString(" ")}: ${e.getMessage}") }
  }

  private final class ProcessBuild(process: Process) extends RunningBuild {
    private val lines = new ConcurrentLinkedQueue[String]()
    @volatile private var readerDone = false
    private val reader = new Thread(() => {
      try {
        val in = new BufferedReader(new InputStreamReader(process.getInputStream, StandardCharsets.UTF_8))
        var line = in.readLine()
        while(line != null) {
          lines.add(line)
          line = in.readLine()
        }
      } catch { case NonFatal(_) => () }
      finally readerDone = true
    }, "sgl-editor-build-output")
    reader.setDaemon(true)
    reader.start()

    def drain(): Vector[String] = {
      val out = Vector.newBuilder[String]
      var line = lines.poll()
      while(line != null) { out += line; line = lines.poll() }
      out.result()
    }

    def exitCode: Option[Int] =
      if(readerDone && !process.isAlive && lines.isEmpty) Some(process.exitValue()) else None

    // The client of Bazel, stopped, stops its build.
    def cancel(): Unit = process.destroy()
  }
}

/** What the output of a build says, line by line. */
object BuildOutput {
  // A path ending in a source file name, then :line and maybe :column, as
  // scalac (`-- Error: game/App.scala:12:7`), javac and Bazel
  // (`ERROR: /ws/game/BUILD:3:8: ...`) print them.
  private val Location = """((?:[A-Za-z]:)?[^\s:"'()\[\]]*?(?:\.scala|\.java|\.bzl|\.bazel|BUILD)):(\d+)(?::(\d+))?""".r

  /** The place in the source a line names, if it names one. */
  def location(line: String): Option[SourceLocation] =
    Location.findFirstMatchIn(line).flatMap { m =>
      val line = m.group(2).toIntOption.getOrElse(0)
      if(line <= 0) None else Some(SourceLocation(m.group(1), line))
    }

  /** The column a line names after its file and line, 1 if none. */
  def column(line: String): Int =
    Location.findFirstMatchIn(line).flatMap(m => Option(m.group(3))).flatMap(_.toIntOption).getOrElse(1)

  /** How bad a line is, for the Output panel. */
  def level(line: String): LogLevel = {
    val t = line.trim
    if(t.startsWith("ERROR:") || t.startsWith("-- Error") || t.matches("""^-- \[E\d+\].*Error:.*""") || t.startsWith("[error]") ||
        t.contains(": error:")) LogLevel.Error
    else if(t.startsWith("WARNING:") || t.startsWith("-- Warning") || t.matches("""^-- \[E\d+\].*Warning:.*""") || t.startsWith("[warn]") ||
        t.contains(": warning:")) LogLevel.Warning
    else LogLevel.Info
  }

  /** Whether a line is the noise of Bazel's progress: shown only while the
    * build runs, in the status bar.
    */
  def isProgress(line: String): Boolean = {
    val t = line.trim
    t.isEmpty || t.matches("""^\[[\d,]+ / [\d,]+\].*""") || t.startsWith("Loading:") || t.startsWith("Analyzing:") ||
      t.startsWith("Computing main repo mapping") || t.startsWith("INFO: Invocation ID")
  }
}
