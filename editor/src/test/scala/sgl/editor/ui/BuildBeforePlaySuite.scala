package sgl.editor.ui

import java.nio.file.{Files, Path, StandardCopyOption}
import java.nio.file.attribute.FileTime

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys
import sgl.editor.code._
import sgl.editor.code.ReloadSuite._
import sgl.editor.code.SourceWatchSuite.{age, put}
import sgl.editor.gui.{Gui, GuiEvent}
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Texture2D

/** Play without a build when the game's sources did not change since the
  * code in use was built; the flags of the Build button; builds that the
  * editor does not see, said once. On the game of testdata/reload, with a
  * workspace of its own whose files are older than its jars.
  */
class BuildBeforePlaySuite extends AnyFunSuite {

  private final class Host(model: EditorModel) extends EditorHost {
    def editTexture: Texture2D = null.asInstanceOf[Texture2D]
    def gameTexture: Texture2D = null.asInstanceOf[Texture2D]
    def runScene(path: String): Unit = {
      val _ = model.play.start(path, loader => new SceneTree(TreeHost.headless(model.viewportSize, loader), TreeMode.Run))
    }
    def quit(): Unit = ()
  }

  private val Flags = BuildFlags(Some("fastbuild"), Some("bazel-out/k8-fastbuild/bin"))
  private val List = SourceList(Vector("game/App.scala", "lib/Lib.scala"), Set("game/App.scala"), Vector("game", "lib"))

  private def workspace(): Path = {
    val root = Files.createTempDirectory("sgl-play-ws")
    put(root, "game/BUILD", "scala_library(name = \"core\")\n")
    put(root, "game/App.scala", "object App\n")
    put(root, "lib/BUILD", "scala_library(name = \"lib\")\n")
    put(root, "lib/Lib.scala", "object Lib\n")
    age(root)
    root
  }

  // A change made a moment ago, before any build that follows starts.
  private def edit(root: Path, path: String, text: String): Unit = {
    put(root, path, text)
    Files.setLastModifiedTime(root.resolve(path), FileTime.fromMillis(java.lang.System.currentTimeMillis() - 2000))
  }

  private final class Driver(jars: () => Either[String, CodeJars] = null) {
    val root: Path = workspace()
    var version = "v1"
    var sourced = true
    val source = new JarCodeSource(
      if(jars != null) jars
      else () => CodeManifest.read(manifest(version)).map(_.copy(flags = Flags, sources = if(sourced) Some(List) else None)),
      getClass.getClassLoader, Files.createTempDirectory("sgl-play-shadow"))
    val f = new Fixture(source, workspace = Some(root))
    val gui = new Gui()
    val ui = new EditorUi(gui, f.model, new Host(f.model), f.code)
    var time = 0.0
    ui.clock = () => time
    def frame(n: Int = 1): Unit = (0 until n).foreach { _ =>
      time += 1.0 / 60.0
      gui.frame(Vec2(1280, 800), 1.0 / 60.0)(ui.ui())
    }
    def key(key: Keys.Key): Unit = {
      gui.input(GuiEvent.Key(key, pressed = true))
      gui.input(GuiEvent.Key(key, pressed = false))
      frame(2)
    }
    def finishBuild(): Unit = { f.builds.current.foreach(_.finished = true); frame(2) }
    def building: Vector[String] = f.log.lines.map(_.text).filter(_.startsWith("Building the game's code"))
    def warnings(text: String): Vector[LogLine] = f.log.lines.filter(l => l.level == LogLevel.Warning && l.text.contains(text))
  }

  test("Play starts at once when no source changed since the code in use was built, and says nothing of a build") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    assert(d.f.code.whyBuildBeforePlay === None)
    d.key(Keys.F5)
    assert(d.f.model.play.isRunning)
    assert(d.f.builds.started.isEmpty)
    assert(d.building.isEmpty)
    assert(!d.f.log.lines.exists(_.text.contains("Build")), d.f.log.lines.map(_.text).mkString("\n"))
  }

  test("a changed source: Play builds first and says why; once built and loaded, Play starts at once again") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    edit(d.root, "game/App.scala", "object App { val changed = 1 }\n")
    d.f.builds.onStart = () => d.version = "v2"
    d.key(Keys.F5)
    assert(d.f.code.isBuilding)
    assert(!d.f.model.play.isRunning)
    assert(d.building === Vector("Building the game's code (game/App.scala changed): bazel build --color=no --curses=no " +
      "--compilation_mode=fastbuild //editor:reload-game-v1_code"))
    d.finishBuild()
    assert(d.f.model.play.isRunning)
    assert(d.f.code.current.generation === 2)
    d.key(Keys.F8)
    d.key(Keys.F5)
    assert(d.f.model.play.isRunning)
    assert(d.f.builds.started.size === 1, "nothing changed since the build")
  }

  test("a file added to a package, a BUILD file changed, jars changed on disk: each makes Play build") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    def playBuilds(why: String): Unit = {
      val before = d.f.builds.started.size
      d.key(Keys.F5)
      assert(d.f.builds.started.size === before + 1, why)
      assert(d.building.last.contains(s"($why)"), d.building.last)
      d.finishBuild()
      assert(d.f.model.play.isRunning)
      d.key(Keys.F8)
      // Built: the next Play starts at once.
      d.key(Keys.F5)
      assert(d.f.builds.started.size === before + 1, s"after $why")
      d.key(Keys.F8)
    }
    put(d.root, "lib/New.scala", "object New\n")
    playBuilds("lib/ changed")
    edit(d.root, "lib/BUILD", "scala_library(name = \"lib\", srcs = glob([\"*.scala\"]))\n")
    playBuilds("lib/BUILD changed")
    d.version = "v2"
    d.source.refresh()
    playBuilds("the game's jars changed on disk")
    assert(d.f.code.current.generation === 2)
  }

  test("without the sources in the manifest, or with Build Before Play off") {
    val d = new Driver
    d.sourced = false
    d.source.refresh()
    d.f.open("scenes/main.scene.json")
    d.frame()
    d.key(Keys.F5)
    assert(d.f.code.isBuilding)
    assert(d.building.last.contains("lists no sources"))
    d.finishBuild()
    d.key(Keys.F8)
    d.key(Keys.F5)
    assert(d.f.builds.started.size === 2, "any doubt means a build")
    d.finishBuild()
    d.key(Keys.F8)
    d.f.model.changeSettings(_.copy(buildBeforePlay = false))
    d.key(Keys.F5)
    assert(d.f.model.play.isRunning)
    assert(d.f.builds.started.size === 2)
  }

  test("a build that does not change the jars although the game's source changed: said once, with what to do") {
    val d = new Driver
    edit(d.root, "game/App.scala", "object App { val changed = 1 }\n")
    def build(): Unit = {
      assert(d.f.code.build(d.time).isRight)
      d.finishBuild()
      assert(d.f.code.buildState.isInstanceOf[BuildState.Succeeded])
    }
    build()
    val told = d.warnings("did not change the jars that the editor loads")
    assert(told.size === 1, d.f.log.lines.map(_.text).mkString("\n"))
    assert(told.head.text.contains("game/App.scala changed"))
    assert(told.head.text.contains("bazel-out/k8-fastbuild/bin, compilation mode fastbuild"))
    // The command had the flags: the editor was started with others.
    assert(told.head.text.contains("started with flags that this build does not pass"))
    build()
    assert(d.warnings("did not change the jars").size === 1, "said once")
    // The code in use is not what the sources make: Play still builds.
    assert(d.f.code.whyBuildBeforePlay === Some("game/App.scala changed"))
    // Once new code is loaded, it can be said again; with a build command
    // without the flags, what to put in it.
    d.version = "v2"
    d.source.refresh()
    assert(d.f.code.reload("test").isRight)
    d.f.model.changeSettings(_.copy(buildCommand = "bazel build {labels}"))
    edit(d.root, "game/App.scala", "object App { val changed = 2 }\n")
    build()
    val again = d.warnings("did not change the jars that the editor loads")
    assert(again.size === 2)
    assert(again.last.text.contains("put {flags} in it"))
    assert(again.last.text.contains("bazel build --compilation_mode=fastbuild //editor:reload-game-v2_code"))
  }

  test("a build without a change of the jars after a change outside the game's own sources: the code is up to date") {
    val d = new Driver
    edit(d.root, "lib/Lib.scala", "object Lib { val changed = 1 }\n")
    assert(d.f.code.whyBuildBeforePlay === Some("lib/Lib.scala changed"))
    assert(d.f.code.build(d.time).isRight)
    d.finishBuild()
    assert(d.warnings("did not change").isEmpty)
    assert(d.f.code.whyBuildBeforePlay === None)
  }

  test("a build from a terminal with other flags: said once, a few seconds after, with the command the editor sees") {
    val v1 = CodeManifest.read(manifest("v1")).fold(e => fail(e), identity)
    val execroot = Files.createTempDirectory("sgl-execroot")
    val mine = "bazel-out/k8-fastbuild/bin/game/core.jar"
    val jar = execroot.resolve(mine)
    Files.createDirectories(jar.getParent)
    Files.copy(v1.jars.head, jar)
    Files.setLastModifiedTime(jar, FileTime.fromMillis(SourceWatchSuite.LongAgo.toMillis + 86400000L))
    val jars = v1.copy(jars = Vector(jar), manifest = None, flags = Flags, sources = Some(List), execroot = Some(execroot),
      jarPaths = Vector(mine))
    val d = new Driver(() => Right(jars))
    val code = d.f.code
    code.poll(0.0)
    edit(d.root, "game/App.scala", "object App { val changed = 1 }\n")
    // Not built, or built with the editor's flags, or for the web or Scala
    // Native (a transition writes the same jar elsewhere): nothing to say.
    for(config <- Seq("k8-fastbuild-ST-6aba8b7b3a55", "k8-opt-exec")) {
      val other = execroot.resolve(s"bazel-out/$config/bin/game/core.jar")
      Files.createDirectories(other.getParent)
      Files.copy(v1.jars.head, other)
    }
    (1 to 20).foreach(i => code.poll(i.toDouble))
    assert(d.warnings("does not see").isEmpty)
    // `bazel build -c opt` from a terminal.
    val theirs = execroot.resolve("bazel-out/k8-opt/bin/game/core.jar")
    Files.createDirectories(theirs.getParent)
    Files.copy(v1.jars.head, theirs, StandardCopyOption.REPLACE_EXISTING)
    code.poll(21.0)
    code.poll(23.0)
    assert(d.warnings("does not see").isEmpty, "a build with the editor's flags may follow")
    code.poll(26.5)
    val told = d.warnings("does not see that build")
    assert(told.size === 1)
    assert(told.head.text.contains("game/App.scala changed, and a build wrote the game's jars in bazel-out/k8-opt/bin since"))
    assert(told.head.text.contains("bazel-out/k8-fastbuild/bin, compilation mode fastbuild"))
    assert(told.head.text.contains("bazel build --compilation_mode=fastbuild //editor:reload-game-v1_code"))
    (27 to 60).foreach(i => code.poll(i.toDouble))
    assert(d.warnings("does not see").size === 1, "said once")
    assert(code.otherBuilds(jars, 0L) === Vector("k8-opt"))
  }
}
