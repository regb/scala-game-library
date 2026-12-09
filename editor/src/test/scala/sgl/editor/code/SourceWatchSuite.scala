package sgl.editor.code

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import java.nio.file.attribute.FileTime

import org.scalatest.funsuite.AnyFunSuite

/** The sources of the game as the editor looks at them before Play: what is
  * a change and what is not, on a workspace in a temporary folder.
  */
class SourceWatchSuite extends AnyFunSuite {
  import SourceWatchSuite._

  private val list = SourceList(
    files = Vector("game/App.scala", "game/Util.scala", "lib/Lib.scala"),
    gameFiles = Set("game/App.scala", "game/Util.scala"),
    packages = Vector("game", "lib"),
    unwatched = Vector("game/assets")
  )

  private def workspace(): Path = {
    val root = Files.createTempDirectory("sgl-watch-ws")
    put(root, "MODULE.bazel", "module(name = \"game\")\n")
    put(root, "game/BUILD", "scala_library(name = \"core\")\n")
    put(root, "game/App.scala", "object App\n")
    put(root, "game/Util.scala", "object Util\n")
    put(root, "game/assets/scenes/main.scene.json", "{}\n")
    put(root, "lib/BUILD.bazel", "scala_library(name = \"lib\")\n")
    put(root, "lib/Lib.scala", "object Lib\n")
    put(root, "lib/defs.bzl", "def lib(): pass\n")
    root
  }

  test("nothing changed is no change; a file saved again without a change is none either") {
    val root = workspace()
    val w = new SourceWatch(root)
    val s = w.take(list)
    assert(w.changes(list, s).isEmpty)
    touch(root, "game/App.scala", 5000)
    touch(root, "game/BUILD", 5000)
    assert(w.changes(list, s).isEmpty, "only the time changed")
    assert(s.files("lib/BUILD").size === -1L, "no lib/BUILD, but a lib/BUILD.bazel")
  }

  test("a changed source, BUILD file, .bzl file of a package, or MODULE.bazel is a change") {
    for(file <- Seq("game/App.scala", "lib/Lib.scala", "game/BUILD", "lib/BUILD.bazel", "lib/defs.bzl", "MODULE.bazel")) {
      val root = workspace()
      val w = new SourceWatch(root)
      val s = w.take(list)
      put(root, file, "changed, and longer than before\n")
      assert(w.changes(list, s).map(_.path) === Vector(file), file)
      assert(w.changes(list, s, limit = 1).size === 1)
    }
    // Same size, other content.
    val root = workspace()
    val w = new SourceWatch(root)
    val s = w.take(list)
    put(root, "game/App.scala", "object Ap2\n")
    touch(root, "game/App.scala", 3000)
    assert(w.changes(list, s).map(_.path) === Vector("game/App.scala"))
  }

  test("a file added to or removed from a package, or a BUILD file added, is a change; editors' own files are not") {
    val root = workspace()
    val w = new SourceWatch(root)
    val s = w.take(list)
    put(root, "game/.App.scala.swp", "x")
    put(root, "game/App.scala~", "x")
    put(root, "game/#App.scala#", "x")
    assert(w.changes(list, s).isEmpty)
    put(root, "game/New.scala", "object New\n")
    assert(w.changes(list, s).map(_.path) === Vector("game/"))
    Files.delete(root.resolve("game/New.scala"))
    assert(w.changes(list, s).isEmpty)
    Files.delete(root.resolve("game/Util.scala"))
    assert(w.changes(list, s).map(_.path).toSet === Set("game/", "game/Util.scala"))
    val again = workspace()
    val w2 = new SourceWatch(again)
    val s2 = w2.take(list)
    put(again, "lib/BUILD", "# a second BUILD file\n")
    assert(w2.changes(list, s2).map(_.path).toSet === Set("lib/", "lib/BUILD"))
  }

  test("the asset folder, whose scenes the editor writes, is not looked at") {
    val root = workspace()
    val w = new SourceWatch(root)
    val s = w.take(list)
    put(root, "game/assets/scenes/main.scene.json", "{\"format\": 1}\n")
    put(root, "game/assets/scenes/new.scene.json", "{}\n")
    assert(w.changes(list, s).isEmpty)
    // Even when the build named it as a source.
    val withAsset = list.copy(files = list.files :+ "game/assets/scenes/main.scene.json")
    val s2 = w.take(withAsset)
    put(root, "game/assets/scenes/main.scene.json", "{\"format\": 2, \"nodes\": []}\n")
    assert(w.changes(withAsset, s2).isEmpty)
  }

  test("suspects are changes until a snapshot without them; a file the list names that the snapshot has not is one") {
    val root = workspace()
    val w = new SourceWatch(root)
    touch(root, "game/App.scala", 60000)
    val t = Files.getLastModifiedTime(root.resolve("game/App.scala")).toMillis
    val s = w.take(list, suspectFrom = Some(t))
    assert(s.suspects === Set("game/App.scala"))
    assert(w.changes(list, s).map(_.path) === Vector("game/App.scala"))
    assert(w.changes(list, w.take(list)).isEmpty)
    // The build added a file to the list.
    put(root, "game/Other.scala", "object Other\n")
    val before = w.take(list)
    val grown = list.copy(files = list.files :+ "game/Other.scala", gameFiles = list.gameFiles + "game/Other.scala")
    assert(w.changes(grown, before).map(_.path) === Vector("game/Other.scala"))
    // Taken again from the snapshot of before, for the new list: what it had
    // is kept as it was.
    val extended = w.take(grown, Some(t + 3600000L), Some(before))
    assert(w.changes(grown, extended).isEmpty)
  }

  test("the game's own files alone, by their content, for the check of builds the editor does not see") {
    val root = workspace()
    val w = new SourceWatch(root)
    val s = w.take(list)
    put(root, "lib/Lib.scala", "object Lib { val changed = 1 }\n")
    put(root, "game/New.scala", "object New\n")
    assert(w.changes(list, s, gameOnly = true).isEmpty)
    put(root, "game/Util.scala", "object Util { val changed = 1 }\n")
    val changed = w.changes(list, s, gameOnly = true)
    assert(changed.map(_.path) === Vector("game/Util.scala"))
    assert(changed.head.modified === Files.getLastModifiedTime(root.resolve("game/Util.scala")).toMillis)
  }

  test("a folder that is not there is the same each time; the workspace's root files that are missing too") {
    val root = Files.createTempDirectory("sgl-watch-empty")
    val w = new SourceWatch(root)
    val s = w.take(list)
    assert(w.changes(list, s).isEmpty)
    put(root, "game/App.scala", "object App\n")
    assert(w.changes(list, s).map(_.path).toSet === Set("game/", "game/App.scala"))
  }

  test("the flags of the manifest: what {flags} gives, and the folder of the configuration") {
    val flags = BuildFlags(Some("opt"), Some("bazel-out/k8-opt/bin"))
    assert(flags.args === Vector("--compilation_mode=opt"))
    assert(flags.configDir === Some("k8-opt"))
    assert(BuildFlags.Unknown.args.isEmpty)
    assert(BuildFlags(None, Some("elsewhere")).configDir.isEmpty)
    assert(GameCode.expandBuildCommand("bazel build --color=no {flags} {labels}", flags.args, Vector("//a:b", "//c:d")) ===
      Vector("bazel", "build", "--color=no", "--compilation_mode=opt", "//a:b", "//c:d"))
    assert(GameCode.expandBuildCommand("bazel build {flags} {labels}", Vector.empty, Vector("//a:b")) === Vector("bazel", "build", "//a:b"))
    assert(GameCode.expandBuildCommand("sh -c 'bazel build {flags} {labels}'", flags.args, Vector("//a:b")) ===
      Vector("sh", "-c", "bazel build --compilation_mode=opt //a:b"))
    assert(GameCode.expandBuildCommand("bazel build {labels}", flags.args, Vector("//a:b")) === Vector("bazel", "build", "//a:b"))
  }

  test("the manifest of a game's editor: its flags, its sources without the asset folder, and the check of its project") {
    val jars = CodeManifest.read(CodeManifest.findInRunfiles("engines/scenetree/examples/dodge/editor_code.json").get)
      .fold(e => fail(e), identity)
    val mode = jars.flags.compilationMode.get
    assert(Set("fastbuild", "dbg", "opt").contains(mode))
    assert(jars.flags.binDir.exists(b => b.startsWith("bazel-out/") && b.endsWith(s"-$mode/bin")), jars.flags)
    assert(jars.jarPaths.forall(_.startsWith(jars.flags.binDir.get + "/")))
    val sources = jars.sources.get
    assert(sources.gameFiles === Set("engines/scenetree/examples/dodge/App.scala"))
    assert(sources.files.contains("engines/scenetree/examples/dodge/App.scala"))
    // The engine's, which is in this workspace.
    assert(sources.files.exists(_.startsWith("engines/scenetree/src/")))
    assert(sources.packages.contains("engines/scenetree/examples/dodge"))
    assert(sources.unwatched === Vector("engines/scenetree/examples/dodge/assets"))
    assert(!sources.files.exists(_.startsWith("engines/scenetree/examples/dodge/assets/")), "the scenes are the editor's")
    assert(!sources.files.exists(f => f.startsWith("external/") || f.startsWith("../")))
    // The project is checked when the editor is built: generated code of the
    // game's side that needs it to be a SceneTreeProject, in the game's jars.
    assert(jars.jars.map(_.getFileName.toString).contains("editor_bridge.jar"))
    val check = new String(Files.readAllBytes(CodeManifest.findInRunfiles(
      "engines/scenetree/examples/dodge/editor_bridge_src.scala").get), StandardCharsets.UTF_8)
    assert(check.contains("val project: _root_.sgl.engine.scenetree.SceneTreeProject =\n    " +
      "_root_.sgl.examples.scenetree.dodge.core.DodgeProject // <- sgl_editor(project = " +
      "\"sgl.examples.scenetree.dodge.core.DodgeProject\") of //engines/scenetree/examples/dodge:editor"))
    assert(check.contains("final class EditorAssetsBridge"))
    // The test game's, made by sgl_editor_code directly: its own source.
    val test = CodeManifest.read(ReloadSuite.manifest("v1")).fold(e => fail(e), identity)
    assert(test.sources.get.gameFiles === Set("editor/testdata/reload/v1/Game.scala"))
    assert(test.sources.get.unwatched.isEmpty)
  }
}

object SourceWatchSuite {
  def put(root: Path, path: String, text: String): Unit = {
    val p = root.resolve(path)
    Files.createDirectories(p.getParent)
    Files.write(p, text.getBytes(StandardCharsets.UTF_8))
  }

  /** Moves the time of a file by `millis`, its content as it is. */
  def touch(root: Path, path: String, millis: Long): Unit = {
    val p = root.resolve(path)
    Files.setLastModifiedTime(p, FileTime.fromMillis(Files.getLastModifiedTime(p).toMillis + millis))
  }

  /** A time long before any jar was built. */
  val LongAgo: FileTime = FileTime.fromMillis(946684800000L)

  def age(root: Path): Unit = {
    val all = Files.walk(root)
    try all.iterator.forEachRemaining(p => Files.setLastModifiedTime(p, LongAgo))
    finally all.close()
  }
}
