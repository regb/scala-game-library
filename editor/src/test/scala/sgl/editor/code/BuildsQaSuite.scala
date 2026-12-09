package sgl.editor.code

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import scala.jdk.CollectionConverters._

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.code.ReloadSuite._
import sgl.engine.scenetree.SourceLocation

/** Adversarial tests of builds, sources and the external editor: crafted
  * output lines, paths out of the workspace, processes that do not end.
  */
class BuildsQaSuite extends AnyFunSuite {

  private def workspace(): Path = {
    val root = Files.createTempDirectory("sgl-qa-ws").resolve("ws")
    Files.createDirectories(root.resolve("game"))
    Files.write(root.resolve("game/App.scala"), "object App\n".getBytes(StandardCharsets.UTF_8))
    // A file next to the workspace, which no line of a build may open.
    Files.write(root.getParent.resolve("secret.scala"), "secret\n".getBytes(StandardCharsets.UTF_8))
    root
  }

  test("a place out of the workspace is never resolved: .. inside a path, an absolute path elsewhere") {
    val root = workspace()
    val sources = new SourceFiles(Some(root))
    assert(sources.resolve("game/App.scala").isRight)
    assert(sources.resolve(root.resolve("game/App.scala").toString).isRight, "an absolute path in the workspace")
    assert(sources.resolve("game/../../secret.scala").isLeft)
    assert(sources.resolve("../secret.scala").isLeft)
    assert(sources.resolve(root.getParent.resolve("secret.scala").toString).isLeft)
    assert(sources.resolve(root.resolve("game/../../secret.scala").toString).isLeft)
    // Not a path at all: no exception.
    assert(sources.resolve("game/a\u0000b.scala").isLeft)
  }

  test("a crafted line of a build names no place out of the workspace, and a bad path does not throw") {
    val root = workspace()
    val f = new Fixture(workspace = Some(root))
    f.builds.lines = Vector(
      "-- Error: game/../../secret.scala:1:1 ---",
      s"-- Error: ${root.getParent.resolve("secret.scala")}:1:1 ---",
      "../../etc/passwd:1",
      "-- Error: game/a\u0000b.scala:3:1 ---",
      "-- Error: game/App.scala:1:1 ---"
    )
    f.builds.exit = 1
    assert(f.code.build(0.0).isRight)
    f.builds.current.foreach(_.finished = true)
    f.code.poll(1.0)
    assert(!f.code.isBuilding)
    val located = f.log.lines.flatMap(_.location)
    assert(located === Vector(SourceLocation("game/App.scala", 1)))
  }

  test("the error count of a failed build counts the compiler's errors, not Bazel's summary lines") {
    val f = new Fixture(workspace = Some(workspace()))
    f.builds.lines = Files.readAllLines(Paths.get("editor/testdata/scalac-errors.txt")).asScala.toVector
    f.builds.exit = 1
    assert(f.code.build(0.0).isRight)
    f.builds.current.foreach(_.finished = true)
    f.code.poll(1.0)
    assert(f.code.buildState === BuildState.Failed(1, 2))
  }

  test("paths with spaces: scalac's and Bazel's forms keep the whole path") {
    assert(BuildOutput.location("-- [E007] Type Mismatch Error: my game/App.scala:7:31 ------") ===
      Some(SourceLocation("my game/App.scala", 7)))
    assert(BuildOutput.column("-- [E007] Type Mismatch Error: my game/App.scala:7:31 ------") === 31)
    assert(BuildOutput.location("-- Warning: my game/App.scala:3:2 ") === Some(SourceLocation("my game/App.scala", 3)))
    assert(BuildOutput.location("ERROR: /home/me/My Games/ws/game/BUILD:4:14: scala @@//game:core failed: (Exit 1)") ===
      Some(SourceLocation("/home/me/My Games/ws/game/BUILD", 4)))
    assert(BuildOutput.location("my game/Foo.java:12: error: ';' expected") === Some(SourceLocation("my game/Foo.java", 12)))
    // Generated files, under bazel-out.
    assert(BuildOutput.location("-- Error: bazel-out/k8-fastbuild/bin/game/editor_Main.scala:20:5 ---") ===
      Some(SourceLocation("bazel-out/k8-fastbuild/bin/game/editor_Main.scala", 20)))
  }

  test("the external editor's command: a file name with {line} in it is not changed") {
    assert(ExternalEditor.expand("ed {file}:{line}", "/w/a{line}{col}.scala", 3, 4) === Vector("ed", "/w/a{line}{col}.scala:3"))
    assert(ExternalEditor.expand("ed --col {col} {file}", "/w/$(rm -rf x);.scala", 3, 4) ===
      Vector("ed", "--col", "4", "/w/$(rm -rf x);.scala"))
  }

  test("the Script screen's lines: tabs become spaces, any line break ends a line") {
    val root = workspace()
    Files.write(root.resolve("game/Tabs.scala"), "a\tb\r\n\tc\rd\n".getBytes(StandardCharsets.UTF_8))
    val lines = new SourceFiles(Some(root)).read(root.resolve("game/Tabs.scala")).fold(e => fail(e), identity)
    assert(lines === Vector("a   b", "    c", "d"))
  }

  test("a build program that is not installed says so") {
    val dir = Files.createTempDirectory("sgl-process")
    val result = BuildRunner.system.start(Vector("sgl-no-such-build-tool", "build"), dir)
    assert(result.left.exists(e => e.contains("sgl-no-such-build-tool") && e.contains("PATH")), result)
  }

  test("why nothing can be built: the workspace unknown is not code linked in") {
    val f = new Fixture()
    assert(f.code.whyNoBuild.exists(_.contains("workspace is unknown")))
    val linked = GameCode.linked(f.model)
    assert(linked.whyNoBuild.exists(_.contains("linked")))
    val ws = new Fixture(workspace = Some(workspace()))
    assert(ws.code.whyNoBuild.isEmpty)
  }

  private def waitExit(b: RunningBuild, seconds: Double): Option[Int] = {
    val deadline = java.lang.System.nanoTime() + (seconds * 1e9).toLong
    var code = b.exitCode
    while(code.isEmpty && java.lang.System.nanoTime() < deadline) {
      b.drain()
      Thread.sleep(20)
      code = b.exitCode
    }
    code
  }

  test("Cancel stops a build that ignores the first request") {
    val dir = Files.createTempDirectory("sgl-process")
    val b = BuildRunner.system.start(Vector("sh", "-c", "trap '' TERM; echo started; while true; do sleep 0.1; done"), dir)
      .fold(e => fail(e), identity)
    // Started, with its trap in place.
    val deadline = java.lang.System.nanoTime() + 5e9.toLong
    var out = Vector.empty[String]
    while(!out.contains("started") && java.lang.System.nanoTime() < deadline) { out ++= b.drain(); Thread.sleep(10) }
    b.cancel()
    assert(waitExit(b, 1.0).isEmpty, "it ignores a polite stop")
    b.cancel()
    assert(waitExit(b, 5.0).isDefined, "a second Cancel must end it")
  }

  test("a build whose program ended is over, even if a process it left holds its output") {
    val dir = Files.createTempDirectory("sgl-process")
    val b = BuildRunner.system.start(Vector("sh", "-c", "sleep 30 & echo done; exit 3"), dir).fold(e => fail(e), identity)
    assert(waitExit(b, 8.0) === Some(3))
  }
}
