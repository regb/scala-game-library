package sgl.editor.code

import java.nio.file.{Files, Paths}

import scala.jdk.CollectionConverters._

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.code.ReloadSuite._
import sgl.editor.model.LogLevel
import sgl.engine.scenetree.SourceLocation

/** What builds print, read for the Output panel; the external editor's
  * command; building from the editor without a workspace.
  */
class BuildsSuite extends AnyFunSuite {

  test("real output of Bazel and scalac: the errors, their files and lines") {
    // Captured from `bazel build` of a scala_library with two errors.
    val lines = Files.readAllLines(Paths.get("editor/testdata/scalac-errors.txt")).asScala.toVector
    val shown = lines.filterNot(BuildOutput.isProgress)
    assert(!shown.exists(_.startsWith("Loading:")))
    assert(!shown.exists(_.startsWith("Analyzing:")))
    val errors = shown.filter(l => BuildOutput.level(l) == LogLevel.Error)
    assert(errors.size === 4, errors.mkString("\n"))
    val located = shown.flatMap(l => BuildOutput.location(l).map(l -> _))
    assert(located.map(_._2.file).count(_ == "editor/testdata/broken_tmp/Game.scala") === 2)
    val mismatch = located.find(_._1.contains("Type Mismatch Error")).get
    assert(mismatch._2 === SourceLocation("editor/testdata/broken_tmp/Game.scala", 7))
    assert(BuildOutput.column(mismatch._1) === 31)
    val notFound = located.find(_._1.contains("Not Found Error")).get
    assert(notFound._2 === SourceLocation("editor/testdata/broken_tmp/Game.scala", 8))
    // Bazel's own error names the BUILD file, by its absolute path.
    val build = located.find(_._1.startsWith("ERROR:")).get._2
    assert(build.file.endsWith("/editor/testdata/broken_tmp/BUILD") && build.file.startsWith("/"))
    assert(build.line === 4)
    // The lines of the code shown under an error do not name a place.
    assert(BuildOutput.location("7 |  @exported var speed: Float = \"fast\"").isEmpty)
  }

  test("other forms: warnings, javac, a file without a column, stack frames") {
    assert(BuildOutput.level("-- [E198] Unused Symbol Warning: game/App.scala:3:24 ----") === LogLevel.Warning)
    assert(BuildOutput.location("-- [E198] Unused Symbol Warning: game/App.scala:3:24 ----") === Some(SourceLocation("game/App.scala", 3)))
    assert(BuildOutput.level("-- Error: game/App.scala:31:16 ") === LogLevel.Error)
    assert(BuildOutput.location("game/Foo.java:12: error: ';' expected") === Some(SourceLocation("game/Foo.java", 12)))
    assert(BuildOutput.level("game/Foo.java:12: error: ';' expected") === LogLevel.Error)
    assert(BuildOutput.column("game/Foo.java:12: error") === 1)
    assert(BuildOutput.level("INFO: Build completed successfully, 3 total actions") === LogLevel.Info)
    assert(BuildOutput.isProgress("[117 / 120] scala @@//engines/scenetree:sgl-scenetree; 11s disk-cache, worker"))
    assert(BuildOutput.location("INFO: Elapsed time: 0.484s, Critical Path: 0.20s").isEmpty)
  }

  test("the external editor: the setting, else SGL_EDITOR_OPEN, else the first installed") {
    val launcher = new FakeLauncher(installed = Set("idea", "xdg-open"))
    var setting: Option[String] = None
    var env = Map.empty[String, String]
    val editor = new ExternalEditor(launcher, () => setting, env.get)
    // Nothing set: VS Code is not installed, IntelliJ IDEA is.
    assert(editor.command === Some(("idea --line {line} {file}", "found installed")))
    env = Map("SGL_EDITOR_OPEN" -> "emacsclient -n +{line} {file}")
    val withEnv = new ExternalEditor(launcher, () => setting, env.get)
    assert(withEnv.command.map(_._2) === Some("SGL_EDITOR_OPEN"))
    setting = Some("code -g {file}:{line}:{col}")
    assert(withEnv.command.map(_._2) === Some("the editor settings"))
    val file = Paths.get("/work space/game/App.scala")
    assert(withEnv.open(file, 42, 7) === Right("code -g /work space/game/App.scala:42:7"))
    // The file stays one argument, spaces and all.
    assert(launcher.launched.last === Vector("code", "-g", "/work space/game/App.scala:42:7"))
    val none = new ExternalEditor(new FakeLauncher(), () => None, _ => None)
    assert(none.command.isEmpty)
    assert(none.open(file, 1).left.exists(_.contains("No external editor")))
  }

  test("command templates are split on spaces outside quotes") {
    assert(ExternalEditor.split("""subl "{file}:{line}" --wait""") === Vector("subl", "{file}:{line}", "--wait"))
    assert(ExternalEditor.split("  a   'b c'  \"\" ") === Vector("a", "b c", ""))
    assert(ExternalEditor.expand("idea --line {line} {file}", "/x/A.scala", 3, 1) === Vector("idea", "--line", "3", "/x/A.scala"))
  }

  test("without a workspace, or with code linked in, nothing is built") {
    val f = new Fixture()
    assert(!f.code.canBuild)
    assert(f.code.build(0.0).left.exists(_.contains("workspace is unknown")))
    assert(f.builds.started.isEmpty)
    val linked = GameCode.linked(f.model)
    assert(!linked.canBuild)
    assert(linked.source.watched().isEmpty)
  }

  test("a build that cannot start is an error of the Output, and the next one can") {
    val f = new Fixture(workspace = Some(Files.createTempDirectory("sgl-ws")))
    val failing = new GameCode(LoadedCode.none(1), f.model, f.source, f.code.sources,
      new BuildRunner { def start(c: Vector[String], d: java.nio.file.Path) = Left("Cannot run bazel: not found") })
    assert(failing.build(0.0).isLeft)
    assert(failing.buildState === BuildState.Failed(-1, 1))
    assert(!failing.isBuilding)
    assert(f.log.last.exists(l => l.level == LogLevel.Error && l.text.contains("not found")))
  }

  test("a process of the system: its output and errors as lines, then its exit code") {
    val dir = Files.createTempDirectory("sgl-process")
    val b = BuildRunner.system.start(Vector("sh", "-c", "echo one; echo two 1>&2; pwd; exit 3"), dir).fold(e => fail(e), identity)
    val lines = Vector.newBuilder[String]
    var code: Option[Int] = None
    val deadline = java.lang.System.currentTimeMillis() + 10000
    while(code.isEmpty && java.lang.System.currentTimeMillis() < deadline) {
      lines ++= b.drain()
      code = b.exitCode
      Thread.sleep(10)
    }
    lines ++= b.drain()
    assert(code === Some(3))
    assert(lines.result() === Vector("one", "two", dir.toRealPath().toString))
    assert(BuildRunner.system.start(Vector("/no/such/program"), dir).left.exists(_.contains("Cannot run")))
  }

  test("a running build: its progress for the status bar, and Cancel") {
    val f = new Fixture(workspace = Some(Files.createTempDirectory("sgl-ws")))
    f.builds.lines = Vector("[1 / 4] scala @@//game:core; 2s worker", "INFO: Found 1 target...")
    assert(f.code.build(0.0).isRight)
    assert(f.code.build(0.0).left.exists(_.contains("running")))
    f.code.poll(0.5)
    assert(f.code.buildProgress === "[1 / 4] scala @@//game:core; 2s worker")
    assert(f.log.lines.exists(_.text == "INFO: Found 1 target..."))
    assert(!f.log.lines.exists(_.text.startsWith("[1 / 4]")))
    f.code.cancelBuild()
    f.code.poll(1.0)
    assert(!f.code.isBuilding)
  }
}
