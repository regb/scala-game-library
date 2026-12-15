package sgl.editor.ui

import java.lang.ref.WeakReference
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.code._
import sgl.editor.code.ReloadSuite._
import sgl.editor.gui.{Gui, GuiEvent}
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Texture2D

/** The game's code in the interface: the Script screen, opening sources,
  * the Build button, Play that builds first, and the code loaded again
  * between frames, on the game of testdata/reload.
  */
class CodeUiSuite extends AnyFunSuite {

  private final class Host(model: EditorModel) extends EditorHost {
    def editTexture: Texture2D = null.asInstanceOf[Texture2D]
    def gameTexture: Texture2D = null.asInstanceOf[Texture2D]
    def runScene(path: String): Unit = {
      val _ = model.play.start(path, loader => new SceneTree(TreeHost.headless(model.viewportSize, loader), TreeMode.Run))
    }
    def quit(): Unit = ()
  }

  // A workspace with the sources the game names, and a file to change.
  private def workspace(): Path = {
    val root = Files.createTempDirectory("sgl-workspace")
    def put(path: String, text: String): Unit = {
      val p = root.resolve(path)
      Files.createDirectories(p.getParent)
      Files.write(p, text.getBytes(StandardCharsets.UTF_8))
    }
    Seq("v1", "v2").foreach { v =>
      put(s"editor/testdata/reload/$v/Game.scala", new String(Files.readAllBytes(Paths.get(s"editor/testdata/reload/$v/Game.scala")), StandardCharsets.UTF_8))
    }
    put("game/Notes.scala", (1 to 40).map(i => s"// line $i").mkString("\n"))
    put("editor/testdata/broken_tmp/Game.scala", (1 to 12).map(i => s"// line $i").mkString("\n"))
    root
  }

  private final class Driver {
    val root: Path = workspace()
    val f = new Fixture(workspace = Some(root))
    val gui = new Gui()
    val ui = new EditorUi(gui, f.model, new Host(f.model), f.code)
    var time = 0.0
    ui.clock = () => time
    val problems = scala.collection.mutable.ArrayBuffer.empty[String]
    gui.diagnostics = problems += _
    def frame(n: Int = 1): Unit = (0 until n).foreach { _ =>
      time += 1.0 / 60.0
      gui.frame(Vec2(1280, 800), 1.0 / 60.0)(ui.ui())
    }
    def key(key: Keys.Key, modifiers: Keys.Key*): Unit = {
      modifiers.foreach(m => gui.input(GuiEvent.Key(m, pressed = true)))
      gui.input(GuiEvent.Key(key, pressed = true))
      gui.input(GuiEvent.Key(key, pressed = false))
      modifiers.reverse.foreach(m => gui.input(GuiEvent.Key(m, pressed = false)))
      frame(2)
    }
    def click(p: Vec2, frames: Int = 3): Unit = {
      gui.input(GuiEvent.MouseMotion(p, Vec2(0, 0)))
      frame()
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, p))
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, p))
      frame(frames)
    }
    def doubleClick(p: Vec2): Unit = {
      click(p, 1)
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, p))
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, p))
      frame(3)
    }
    def finishBuild(): Unit = { f.builds.current.foreach(_.finished = true); frame(2) }
  }

  test("the script icon's place: a game type opens its class in the Script screen, at its line") {
    val d = new Driver
    val doc = d.f.open("scenes/main.scene.json")
    d.frame(2)
    val hero = doc.nodeAt("Hero").get
    d.ui.openScriptOf(d.f.model.registry.nodeTypeOf(hero).get)
    d.frame(2)
    assert(d.ui.workspace === Workspace.Script)
    assert(d.ui.script.shown === "editor/testdata/reload/v1/Game.scala")
    assert(d.ui.script.lines(d.ui.script.line - 1).contains("class Hero extends Node2D"))
    // A slot, as a double click on a connection in the Node dock opens it.
    val slot = d.ui.slotSource(hero, "onHit").get
    d.ui.openScript(slot)
    d.frame()
    assert(d.ui.script.lines(d.ui.script.line - 1).contains("@slot def onHit()"))
    // A built-in type has its source in the engine, not in this workspace.
    d.ui.openScriptOf(Timer.nodeType)
    assert(d.f.log.last.exists(l => l.level == LogLevel.Warning && l.text.contains("Timer.scala is not in the workspace")))
    assert(d.ui.workspace === Workspace.Script)
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }

  test("the Script screen reads the file again when it changes on disk") {
    val d = new Driver
    d.ui.openScript(SourceLocation("game/Notes.scala", 30))
    d.frame(2)
    assert(d.ui.script.lines.size === 40)
    assert(d.ui.script.line === 30)
    Files.write(d.root.resolve("game/Notes.scala"), "// one\n// two\n".getBytes(StandardCharsets.UTF_8))
    Files.setLastModifiedTime(d.root.resolve("game/Notes.scala"),
      java.nio.file.attribute.FileTime.fromMillis(java.lang.System.currentTimeMillis() + 3000))
    d.frame(2)
    assert(d.ui.script.lines === Vector("// one", "// two"))
    // A place outside the workspace says why, and changes nothing.
    d.ui.openScript(SourceLocation("external/somewhere/A.scala", 3))
    assert(d.f.log.last.exists(_.text.contains("in another repository")))
    assert(d.ui.script.shown === "game/Notes.scala")
  }

  test("Open in External Editor runs the command of the settings with the file and the line") {
    val d = new Driver
    d.f.model.changeSettings(_.copy(externalEditor = Some("myeditor --goto {file}:{line}")))
    d.ui.openExternal(SourceLocation("game/Notes.scala", 12))
    assert(d.f.launcher.launched.last === Vector("myeditor", "--goto", s"${d.root.resolve("game/Notes.scala")}:12"))
    assert(d.f.log.last.exists(_.text.contains("in the external editor: myeditor --goto")))
    // The user's, not the project's.
    assert(d.f.model.userSettings.store.read().exists(_.contains("myeditor --goto {file}:{line}")))
    assert(!d.f.files.readText(EditorSettings.Path).exists(_.contains("myeditor")))
  }

  test("a failed build: its errors in the Output, a double click on one opens its line") {
    val d = new Driver
    d.frame()
    d.f.builds.lines = Files.readAllLines(Paths.get("editor/testdata/scalac-errors.txt")).toArray(new Array[String](0)).toVector
    d.f.builds.exit = 1
    d.key(Keys.B, Keys.LeftAlt)
    val (command, dir) = d.f.builds.started.last
    // With the flags the editor's jars were built with: the build writes
    // where the editor reads.
    assert(d.f.code.buildFlags.compilationMode.nonEmpty)
    assert(command === Vector("bazel", "build", "--color=no", "--curses=no") ++ d.f.code.buildFlags.args ++
      Vector("//editor:reload-game-v1_code"))
    assert(dir === d.root)
    assert(d.f.code.isBuilding)
    d.finishBuild()
    assert(d.f.code.buildState === BuildState.Failed(1, 2))
    val linked = d.f.log.lines.filter(_.location.isDefined)
    assert(linked.map(_.location.get) ===
      Vector(SourceLocation("editor/testdata/broken_tmp/Game.scala", 7), SourceLocation("editor/testdata/broken_tmp/Game.scala", 8)))
    assert(d.f.code.current.generation === 1)
    // Only the error lines with a place, for the double click to find.
    d.f.log.clear()
    linked.foreach(d.f.log.add)
    d.frame(2)
    val box = d.ui.panelBoxes("Output")
    // The first line of the text view, under the toolbar of the panel.
    val ys = Iterator.iterate(box.y + 20f)(_ + 6f).takeWhile(_ < box.y + 110f)
    ys.find { y =>
      d.doubleClick(Vec2(box.x + 80f, y))
      d.ui.workspace == Workspace.Script
    }
    assert(d.ui.workspace === Workspace.Script)
    assert(d.ui.script.shown === "editor/testdata/broken_tmp/Game.scala")
    assert(Set(7, 8).contains(d.ui.script.line))
  }

  test("a build that changes the jars loads the new code between two frames") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    d.f.builds.onStart = () => d.f.version = "v2"
    d.ui.build()
    d.frame()
    assert(d.f.code.current.generation === 1)
    d.finishBuild()
    assert(d.f.code.current.generation === 2)
    assert(d.f.code.buildState === BuildState.Succeeded(d.f.code.buildState.asInstanceOf[BuildState.Succeeded].seconds, true))
    assert(d.f.model.registry.contains("sgl.editor.testgame.Coin"))
    assert(d.f.log.lines.exists(_.text.contains("Reloaded the game's code (generation 2)")))
    // Nothing changed: nothing is loaded.
    d.f.builds.onStart = () => ()
    d.ui.build()
    d.finishBuild()
    assert(d.f.code.current.generation === 2)
    assert(d.f.log.lines.exists(_.text.contains("did not change")))
  }

  test("Play builds first, runs the new code, and does not run after a failed build") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    d.f.builds.onStart = () => d.f.version = "v2"
    d.key(Keys.F5)
    assert(d.f.code.isBuilding)
    assert(!d.f.model.play.isRunning)
    d.finishBuild()
    assert(d.f.model.play.isRunning)
    assert(d.ui.workspace === Workspace.Game)
    d.f.model.play.session.foreach(_.frame(1f / 60f))
    val hero = d.f.model.play.session.get.tree.currentScene.get.getNode[Node]("Hero")
    assert(hero.getClass.getMethod("version").invoke(hero) === 2)
    d.key(Keys.F8)
    // A source changed again, and its build fails: no run.
    Files.write(d.root.resolve("editor/testdata/reload/v2/Game.scala"), "// broken\n".getBytes(StandardCharsets.UTF_8))
    d.f.builds.exit = 1
    d.key(Keys.F5)
    d.finishBuild()
    assert(!d.f.model.play.isRunning)
    assert(d.f.log.lines.exists(_.text.contains("Not running scenes/main.scene.json: the build failed")))
    // Without Build Before Play, it runs at once.
    d.f.model.changeSettings(_.copy(buildBeforePlay = false))
    d.key(Keys.F5)
    assert(d.f.model.play.isRunning)
  }

  test("new code waits for a dialog to close and for the mouse to be released") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    d.ui.wantSettings = true
    d.frame(2)
    assert(d.gui.isPopupOpen("editor settings"))
    d.f.version = "v2"
    d.f.code.requestReload("test")
    d.frame(3)
    assert(d.f.code.current.generation === 1)
    assert(d.f.log.lines.exists(_.text.contains("it is loaded when the dialog closes")))
    d.key(Keys.Escape)
    d.frame()
    assert(!d.gui.isPopupOpen("editor settings"))
    assert(d.f.code.current.generation === 2)
    // A button held: a drag may be going on.
    d.gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(640, 400)))
    d.frame()
    d.f.code.requestReload("again")
    d.frame(2)
    assert(d.f.code.current.generation === 2)
    d.gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(640, 400)))
    d.frame(2)
    assert(d.f.code.current.generation === 3)
  }

  test("Editor Settings: the dialog shows the settings, kept in the project and in the user's file") {
    val d = new Driver
    d.f.model.changeSettings(_.copy(externalEditor = Some("idea --line {line} {file}"), buildBeforePlay = false))
    d.frame()
    d.ui.wantSettings = true
    d.frame(2)
    assert(d.gui.isPopupOpen("editor settings"))
    assert(d.ui.dialogs.settingsEditor === "idea --line {line} {file}")
    assert(!d.ui.dialogs.settingsBuildBeforePlay)
    assert(d.ui.dialogs.settingsBuild === EditorSettings.DefaultBuildCommand)
    d.key(Keys.Escape)
    assert(!d.gui.isPopupOpen("editor settings"))
    val saved = EditorSettings.load(d.f.files, d.f.model.userSettings, new OutputLog)
    assert(saved.externalEditor === Some("idea --line {line} {file}"))
    assert(!saved.buildBeforePlay)
    assert(d.f.code.externalEditor.command === Some(("idea --line {line} {file}", "the editor settings")))
    // Files that cannot be read give the defaults.
    d.f.files.writeText(EditorSettings.Path, "not json")
    d.f.model.userSettings.store.write("not json either")
    assert(EditorSettings.load(d.f.files, d.f.model.userSettings, new OutputLog) === EditorSettings())
  }

  test("after a reload the interface holds nothing of the old code: its loader can be collected") {
    val d = new Driver
    val old = uiReload(d)
    assert(collected(old), "the loader of the old code is still reachable from the interface")
    assert(d.f.code.current.generation === 2)
    assert(d.ui.nodeClipboard.isEmpty)
    assert(d.f.log.lines.exists(_.text.contains("node clipboard is emptied")))
  }

  // The interface used with the old code: the Scene dock's tree has a row
  // selected, the Node dock shows it, the clipboard has nodes, the game runs
  // with its remote tree. In a method of its own: no local keeps the code.
  private def uiReload(d: Driver): WeakReference[ClassLoader] = {
    val doc = d.f.open("scenes/main.scene.json")
    d.frame(2)
    val row = d.ui.sceneRows(doc.nodeAt("Hero").get)
    d.click(Vec2(row.x + 50f, row.centerY))
    d.ui.nodeTab = 0
    d.ui.copyNodes(doc)
    d.f.model.changeSettings(_.copy(buildBeforePlay = false))
    d.key(Keys.F5)
    d.f.model.play.session.foreach(_.frame(1f / 60f))
    d.ui.remote = true
    d.frame(2)
    d.ui.workspace = Workspace.Editor2D
    d.frame(2)
    val ref = new WeakReference(d.f.code.current.classLoader.get)
    d.f.version = "v2"
    // Loaded at once (a reload asked for while the game runs waits for its end).
    val _ = d.ui.reloadCode("test")
    d.frame(3)
    ref
  }
}
