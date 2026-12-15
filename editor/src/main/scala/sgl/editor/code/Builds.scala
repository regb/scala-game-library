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
      } catch {
        // The program is not there: the editor was not started from a
        // shell that has it (a packaged editor, a desktop launcher).
        case e: java.io.IOException if command.nonEmpty && Option(e.getMessage).exists(_.contains("error=2")) =>
          Left(s"Cannot run ${command.head}: it is not installed, or not on the PATH of the editor " +
            s"(${sys.env.getOrElse("PATH", "")}). Set the build command in Editor > Editor Settings")
        case NonFatal(e) => Left(s"Cannot run ${command.mkString(" ")}: ${e.getMessage}")
      }
  }

  private final class ProcessBuild(process: Process) extends RunningBuild {
    private val lines = new ConcurrentLinkedQueue[String]()
    @volatile private var readerDone = false
    private var cancels = 0
    // When the program was seen ended, in nanoseconds; -1 before.
    private var endedAt = -1L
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

    // Its output is all read once the program ended, unless a process that
    // it left (`cmd &` in a script) still holds it: then not waited for long.
    def exitCode: Option[Int] = {
      // Read before the lines: once done, the reader added them all.
      val done = readerDone
      if(process.isAlive || !lines.isEmpty) None
      else {
        val now = java.lang.System.nanoTime()
        if(endedAt < 0) endedAt = now
        if(done || now - endedAt > BuildRunner.OutputGrace) Some(process.exitValue()) else None
      }
    }

    // The client of Bazel, stopped, stops its build. A second Cancel kills
    // what does not stop when asked.
    def cancel(): Unit = {
      cancels += 1
      if(cancels == 1) process.destroy()
      else { val _ = process.destroyForcibly() }
    }
  }

  /** Nanoseconds that the output of a build is waited for, once its program
    * ended.
    */
  val OutputGrace: Long = 1500000000L
}

/** What the output of a build says, line by line. */
object BuildOutput {
  // A path ending in a source file name, then :line and maybe :column, as
  // scalac (`-- Error: game/App.scala:12:7`), javac and Bazel
  // (`ERROR: /ws/game/BUILD:3:8: ...`) print them.
  private val Location = """((?:[A-Za-z]:)?[^\s:"'()\[\]]*?(?:\.scala|\.java|\.bzl|\.bazel|BUILD)):(\d+)(?::(\d+))?""".r
  // Forms whose path runs from a known place, so that it may have spaces:
  // scalac's header (`-- [E007] Type Mismatch Error: my game/App.scala:7:31 ---`),
  // Bazel's (`ERROR: /home/me/My Games/ws/BUILD:4:14: ...`) and javac's.
  private val FileName = """(.+?(?:\.scala|\.java|\.bzl|\.bazel|BUILD))"""
  private val Forms = Vector(
    raw"""^\s*-- (?:\[E\d+\] )?[^:]*: $FileName:(\d+):(\d+)(?:\s+-*)?\s*$$""".r,
    raw"""^(?:ERROR|WARNING|INFO|DEBUG): $FileName:(\d+):(\d+): .*""".r,
    raw"""^$FileName:(\d+)():? (?:error|warning):.*""".r
  )

  private def found(line: String): Option[(String, Int, Option[Int])] =
    Forms.iterator.flatMap(_.findFirstMatchIn(line)).map(m => (m.group(1), m.group(2), Option(m.group(3)).filter(_.nonEmpty)))
      .nextOption()
      .orElse(Location.findFirstMatchIn(line).map(m => (m.group(1), m.group(2), Option(m.group(3)))))
      .flatMap((file, l, c) => l.toIntOption.filter(_ > 0).map(n => (file, n, c.flatMap(_.toIntOption))))

  /** The place in the source a line names, if it names one. */
  def location(line: String): Option[SourceLocation] =
    found(line).map((file, l, _) => SourceLocation(file, l))

  /** The column a line names after its file and line, 1 if none. */
  def column(line: String): Int = found(line).flatMap(_._3).getOrElse(1)

  /** Whether a line is an error of a compiler (scalac, javac), as opposed
    * to one of Bazel's: what the error count of a failed build counts.
    */
  def isCompilerError(line: String): Boolean = {
    val t = line.trim
    level(line) == LogLevel.Error && !t.startsWith("ERROR:")
  }

  /** Bazel's lines that sum up a failure that other lines told. */
  def isSummary(line: String): Boolean = {
    val t = line.trim
    t.startsWith("ERROR: Build did NOT complete successfully") || t.startsWith("ERROR: Build failed") ||
      t.startsWith("FAILED: Build did NOT complete successfully")
  }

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
