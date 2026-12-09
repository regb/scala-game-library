package sgl.editor.code

import java.lang.ref.WeakReference
import java.nio.file.{Files, Path, StandardCopyOption}

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit
import sgl.editor.model._
import sgl.editor.project.InMemoryProjectFiles
import sgl.engine.scenetree._

/** The game's code loaded again while the editor runs, on two versions of a
  * small game (testdata/reload) whose jars are not on the class path of the
  * tests: the manifests that `sgl_editor_code` makes list them, as for the
  * editor of a game.
  */
class ReloadSuite extends AnyFunSuite {
  import ReloadSuite._

  test("the manifest lists the game's jar, not the engine's, and the target that builds it") {
    val jars = CodeManifest.read(manifest("v1")).fold(e => fail(e), identity)
    assert(jars.project === "sgl.editor.testgame.ReloadProject")
    assert(jars.jars.map(_.getFileName.toString) === Vector("reload-game-v1.jar"))
    assert(jars.labels === Vector("//editor:reload-game-v1_code"))
    // The game's classes are not the tests': only the loader of the code
    // has them.
    intercept[ClassNotFoundException](Class.forName("sgl.editor.testgame.Hero"))
  }

  test("a property added and one removed, a type added and one removed, a new slot") {
    val f = new Fixture
    val doc = f.open("scenes/main.scene.json")
    val hero = doc.nodeAt("Hero").get
    assert(f.model.registry.nodeTypeOf(hero).get.property("armor").isDefined)
    assert(f.model.registry.contains("sgl.editor.testgame.Gem"))

    f.version = "v2"
    val report = f.code.reload("test").fold(e => fail(e), identity)
    assert(report.generation === 2)
    assert(report.changes.contains("new type Coin"))
    assert(report.changes.contains("type Gem removed"))
    assert(report.changes.contains("Hero: new property jump"))
    assert(report.changes.contains("Hero: property armor removed"))
    assert(report.changes.contains("Hero: new slot onLanded"))

    val fresh = f.model.current.get
    assert(fresh ne doc)
    val newHero = fresh.nodeAt("Hero").get
    val heroType = f.model.registry.nodeTypeOf(newHero).get
    // The Inspector lists the new property, with its default.
    val inspected = Inspection.sections(f.model.registry, Seq(newHero)).flatMap(_.groups).flatMap(_._2).map(_.name)
    assert(inspected.contains("jump"))
    assert(!inspected.contains("armor"))
    assert(heroType.property("speed").get.get(newHero) === 150f)
    // The Connect dialog offers the new slot.
    val clock = fresh.nodeAt("Clock").get
    assert(Connections.compatibleSlots(fresh, clock, "timeout", newHero).map(_.name).contains("onLanded"))
    // Create New Node lists the new type, not the removed one.
    assert(f.model.registry.names.contains("sgl.editor.testgame.Coin"))
    assert(!f.model.registry.names.contains("sgl.editor.testgame.Gem"))
    assert(f.log.lines.exists(l => l.text.contains("Reloaded the game's code (generation 2)")))
  }

  test("a removed property is dropped from the nodes, but not from the file until a save by hand") {
    val f = new Fixture
    f.open("scenes/main.scene.json")
    val before = f.files.readText("scenes/main.scene.json").get
    assert(before.contains("\"armor\": 3"))
    f.version = "v2"
    f.reload()
    val doc = f.model.current.get
    assert(doc.isDirty, "what the code dropped is a change")
    assert(doc.dropsOnSave.exists(_.contains("armor")))
    assert(f.log.lines.exists(l => l.level == LogLevel.Warning && l.text.contains("armor")))
    // Save All, as before a run, leaves it alone.
    val notSaved = f.model.saveAll()
    assert(notSaved.exists(_.contains("armor")))
    assert(f.files.readText("scenes/main.scene.json").get === before)
    // A save by hand drops it, and says so.
    assert(f.model.save(doc).isRight)
    assert(!f.files.readText("scenes/main.scene.json").get.contains("armor"))
    assert(doc.dropsOnSave.isEmpty)
    assert(!doc.isDirty)
  }

  test("a scene with a type that is gone keeps its text, and comes back with code that has it") {
    val f = new Fixture
    val doc = f.open("scenes/gems.scene.json")
    doc.selectOnly(doc.nodeAt("Gem").get)
    Inspection.set(doc, Seq(doc.nodeAt("Gem").get), f.property(doc.nodeAt("Gem").get, "value"), 7)
    assert(doc.isDirty)
    val text = doc.text

    f.version = "v2"
    f.reload()
    val broken = f.model.current.get
    assert(broken.unloadable.exists(_.contains("sgl.editor.testgame.Gem")))
    assert(broken.root.isEmpty)
    assert(broken.isDirty)
    assert(broken.text === text)
    assert(f.model.save(broken).isLeft)
    assert(f.model.saveAll().exists(_.contains("gems.scene.json")))
    assert(f.files.readText("scenes/gems.scene.json").get === Gems)

    f.version = "v1"
    f.reload()
    val back = f.model.current.get
    assert(back.unloadable.isEmpty)
    val gem = back.nodeAt("Gem").get
    assert(f.model.registry.nodeTypeOf(gem).get.property("value").get.get(gem) === 7)
    assert(back.isDirty)
  }

  test("unsaved changes, the selection and the open tab survive; the undo history is cleared") {
    val f = new Fixture
    f.open("scenes/gems.scene.json")
    val doc = f.open("scenes/main.scene.json")
    val hero = doc.nodeAt("Hero").get
    Inspection.set(doc, Seq(hero), f.property(hero, "speed"), 333f)
    doc.selectOnly(doc.nodeAt("Hero/Gun").get)
    assert(doc.history.canUndo)

    f.reload()
    val fresh = f.model.current.get
    assert(fresh.path === "scenes/main.scene.json")
    assert(f.model.documents.map(_.path) === Vector("scenes/gems.scene.json", "scenes/main.scene.json"))
    assert(fresh.isDirty)
    val newHero = fresh.nodeAt("Hero").get
    assert(f.model.registry.nodeTypeOf(newHero).get.property("speed").get.get(newHero) === 333f)
    assert(fresh.selection.map(fresh.pathOf) === Vector("Hero/Gun"))
    assert(!fresh.history.canUndo)
    assert(f.log.lines.exists(_.text.contains("Undo history cleared")))
    // The other one had no changes: it has none now.
    assert(!f.model.documents.head.isDirty)
  }

  test("new code that cannot be loaded leaves the old code in place") {
    val f = new Fixture
    val doc = f.open("scenes/main.scene.json")
    val registry = f.model.registry
    f.version = "broken"
    val result = f.code.reload("test")
    assert(result.left.exists(_.contains("the registry is broken")))
    assert(f.model.registry eq registry)
    assert(f.model.current.contains(doc))
    assert(f.code.current.generation === 1)
    assert(!f.code.current.isClosed)
    assert(f.log.lines.exists(l => l.level == LogLevel.Error && l.text.contains("keeps the code it has")))
    // A project that is not there.
    val missing = new JarCodeSource(
      () => CodeManifest.read(manifest("v1")).map(_.copy(project = "sgl.editor.testgame.Missing")),
      getClass.getClassLoader, Files.createTempDirectory("sgl-reload"))
    assert(missing.load(5).left.exists(_.contains("no object or class named sgl.editor.testgame.Missing")))
    // The jars changed again: it can be loaded.
    f.version = "v2"
    assert(f.code.reload("test").isRight)
  }

  test("Play runs the code loaded last, and a reload stops it") {
    val f = new Fixture
    f.open("scenes/main.scene.json")
    def call(node: Node, method: String): Any = node.getClass.getMethod(method).invoke(node)
    // The hero of a run, and how many frames one frame counts in it.
    def run(): (Node, Int) = {
      val session = f.model.play.start("scenes/main.scene.json",
        loader => new SceneTree(TreeHost.headless(f.model.viewportSize, loader), TreeMode.Run)).fold(e => fail(e), identity)
      session.frame(1f / 60f)
      session.frame(1f / 60f)
      val hero = session.tree.root.findNode[Node]("Main/Hero").get
      val before = call(hero, "frames").asInstanceOf[Int]
      session.frame(1f / 60f)
      (hero, call(hero, "frames").asInstanceOf[Int] - before)
    }
    val (hero1, step1) = run()
    assert(call(hero1, "version") === 1)
    assert(step1 === 1)

    f.version = "v2"
    f.reload()
    assert(!f.model.play.isRunning)
    assert(f.log.lines.exists(_.text.contains("The game stopped")))
    val (hero2, step2) = run()
    assert(call(hero2, "version") === 2)
    assert(step2 === 2)
    assert(hero1.getClass.getName === hero2.getClass.getName)
    assert(!(hero1.getClass eq hero2.getClass))
  }

  test("the objects of the game start again from their initial state") {
    val f = new Fixture
    def made(): Any = {
      val loader = f.code.current.classLoader.get
      val counter = Class.forName("sgl.editor.testgame.Counter$", true, loader).getField("MODULE$").get(null)
      counter.getClass.getMethod("made").invoke(counter)
    }
    assert(made() === 1)
    f.reload()
    assert(made() === 1)
  }

  test("the old class loader can be collected after a reload") {
    val f = new Fixture
    val old = oldLoaderAfterReload(f)
    assert(collected(old), "the loader of the old code is still reachable")
    assert(f.code.current.generation === 2)
  }

  // In a method of its own, so that no local of the test holds the old code:
  // a scene open with a node selected and changed, and the game running.
  private def oldLoaderAfterReload(f: Fixture): WeakReference[ClassLoader] = {
    val doc = f.open("scenes/main.scene.json")
    val hero = doc.nodeAt("Hero").get
    doc.selectOnly(hero)
    Inspection.set(doc, Seq(hero), f.property(hero, "speed"), 10f)
    val _ = f.model.play.start("scenes/main.scene.json",
      loader => new SceneTree(TreeHost.headless(f.model.viewportSize, loader), TreeMode.Run))
    f.model.play.frame(1f / 60f)
    val ref = new WeakReference(f.code.current.classLoader.get)
    f.version = "v2"
    f.reload()
    ref
  }

  test("a build outside the editor that writes new jars asks for a reload, once they stay the same") {
    val dir = Files.createTempDirectory("sgl-reload-jars")
    val jar = dir.resolve("game.jar")
    val v1 = CodeManifest.read(manifest("v1")).fold(e => fail(e), identity)
    val v2 = CodeManifest.read(manifest("v2")).fold(e => fail(e), identity)
    Files.copy(v1.jars.head, jar)
    val source = new JarCodeSource(() => Right(v1.copy(jars = Vector(jar))), getClass.getClassLoader, dir.resolve("shadow"))
    val f = new Fixture(source)
    f.code.poll(0.0)
    assert(f.code.reloadWanted.isEmpty)
    Files.copy(v2.jars.head, jar, StandardCopyOption.REPLACE_EXISTING)
    Files.setLastModifiedTime(jar, java.nio.file.attribute.FileTime.fromMillis(java.lang.System.currentTimeMillis() + 5000))
    f.code.poll(1.0)
    assert(f.code.reloadWanted.isEmpty, "the jar just changed: it may still be written")
    f.code.poll(2.0)
    assert(f.code.reloadWanted.exists(_.contains("changed on disk")))
    assert(f.code.reload(f.code.reloadWanted.get).isRight)
    assert(f.model.registry.contains("sgl.editor.testgame.Coin"))
    f.code.poll(3.0)
    f.code.poll(4.0)
    assert(f.code.reloadWanted.isEmpty, "loaded: nothing more to do")
  }
}

object ReloadSuite {
  def manifest(version: String): Path =
    CodeManifest.findInRunfiles(s"editor/reload-game-${version}_code.json")
      .getOrElse(throw new AssertionError(s"no manifest for $version in the runfiles"))

  val Main: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Main", "type": "Node2D"},
      |    {"name": "Hero", "type": "sgl.editor.testgame.Hero", "parent": ".", "props": {"speed": 150, "armor": 3}},
      |    {"name": "Gun", "type": "Node2D", "parent": "Hero"},
      |    {"name": "Clock", "type": "Timer", "parent": "."}
      |  ],
      |  "connections": [
      |    {"from": "Clock", "signal": "timeout", "to": "Hero", "slot": "onHit"}
      |  ]
      |}""".stripMargin

  val Gems: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Gems", "type": "Node2D"},
      |    {"name": "Gem", "type": "sgl.editor.testgame.Gem", "parent": ".", "props": {"value": 2}}
      |  ]
      |}""".stripMargin

  /** Builds that the tests script: lines, then an exit code; `onStart` runs
    * when one starts, as the build writing jars.
    */
  final class FakeBuilds extends BuildRunner {
    var lines: Vector[String] = Vector.empty
    var exit: Int = 0
    var onStart: () => Unit = () => ()
    val started = scala.collection.mutable.ArrayBuffer.empty[(Vector[String], Path)]
    var current: Option[FakeBuild] = None
    def start(command: Vector[String], directory: Path): Either[String, RunningBuild] = {
      started += ((command, directory))
      onStart()
      val b = new FakeBuild(lines, exit)
      current = Some(b)
      Right(b)
    }
  }

  final class FakeBuild(lines: Vector[String], exit: Int) extends RunningBuild {
    var finished = false
    private var pending = lines
    def drain(): Vector[String] = { val out = pending; pending = Vector.empty; out }
    def exitCode: Option[Int] = if(finished && pending.isEmpty) Some(exit) else None
    def cancel(): Unit = finished = true
  }

  /** Records what would be launched. */
  final class FakeLauncher(installed: Set[String] = Set.empty) extends ProcessLauncher {
    val launched = scala.collection.mutable.ArrayBuffer.empty[Vector[String]]
    def launch(command: Vector[String], directory: Option[Path]): Either[String, Unit] = { launched += command; Right(()) }
    def isInstalled(program: String): Boolean = installed.contains(program)
  }

  /** A model on the game of testdata/reload, whose version the tests switch
    * as a build would.
    */
  final class Fixture(sourceOverride: JarCodeSource | Null = null, workspace: Option[Path] = None) {
    var version = "v1"
    val files = new InMemoryProjectFiles(Map("scenes/main.scene.json" -> Main, "scenes/gems.scene.json" -> Gems))
    val log = new OutputLog
    val source: JarCodeSource =
      if(sourceOverride != null) sourceOverride.nn
      else new JarCodeSource(() => CodeManifest.read(manifest(version)), getClass.getClassLoader, Files.createTempDirectory("sgl-reload"))
    val builds = new FakeBuilds
    val launcher = new FakeLauncher
    // The first code is not kept here: only the GameCode holds it, so that
    // it can be collected once replaced.
    val (model, code) = {
      val initial = source.load(1).fold(e => throw new AssertionError(e), identity)
      val m = new EditorModel(files, initial.project.nodeTypes, EditorTestKit.resources,
        GameCode.viewportOf(initial.project), initial.project.mainScene, log)
      (m, new GameCode(initial, m, source, new SourceFiles(workspace), builds, launcher, _ => None))
    }

    def property(node: Node, name: String): Property[Node, Any] =
      model.registry.nodeTypeOf(node).get.property(name).get.asInstanceOf[Property[Node, Any]]

    def open(path: String): SceneDocument = model.open(path).fold(e => throw new AssertionError(e), identity)
    def reload(): Unit = { val _ = code.reload("test").fold(e => throw new AssertionError(e), identity) }
  }

  /** Whether the referent goes, with a few collections. */
  def collected(ref: WeakReference[?]): Boolean = {
    var i = 0
    while(ref.get != null && i < 40) {
      java.lang.System.gc()
      // Garbage, to push the collector.
      val _ = Array.fill(64)(new Array[Byte](1 << 16))
      Thread.sleep(25)
      i += 1
    }
    ref.get == null
  }
}
