package sgl.editor.ui

import java.lang.ref.WeakReference
import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.code._
import sgl.editor.code.ReloadSuite._
import sgl.editor.gui.{Gui, GuiEvent}
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Texture2D

/** Adversarial tests of the game's code in the interface: saving what a
  * reload dropped, builds while the game runs, Play after code that cannot
  * be loaded, what the interface holds of the old code.
  */
class CodeUiQaSuite extends AnyFunSuite {

  private final class Host(model: EditorModel) extends EditorHost {
    def editTexture: Texture2D = null.asInstanceOf[Texture2D]
    def gameTexture: Texture2D = null.asInstanceOf[Texture2D]
    def runScene(path: String): Unit = {
      val _ = model.play.start(path, loader => new SceneTree(TreeHost.headless(model.viewportSize, loader), TreeMode.Run))
    }
    def quit(): Unit = ()
  }

  private final class Driver {
    var version = "v1"
    val source = new JarCodeSource(() => CodeManifest.read(manifest(version)), getClass.getClassLoader,
      Files.createTempDirectory("sgl-ui-qa"))
    val f = new Fixture(source, workspace = Some(Files.createTempDirectory("sgl-ui-qa-ws")))
    ReloadQaSuite.Extra.foreach((p, t) => f.files.writeText(p, t))
    f.model.watcher.acknowledge()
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
    def finishBuild(): Unit = { f.builds.current.foreach(_.finished = true); frame(2) }
    // The jars as a build outside the editor leaves them.
    def externalBuild(to: String): Unit = {
      version = to
      f.code.requestReload("the game's jars changed on disk (a build outside the editor)")
    }
  }

  test("saving by hand a scene whose values a reload dropped asks first, and Cancel keeps the file") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    val file = d.f.files.readText("scenes/main.scene.json").get
    d.externalBuild("v2")
    d.frame(2)
    assert(d.f.model.current.get.dropsOnSave.nonEmpty)
    d.key(Keys.S, Keys.LeftControl)
    assert(d.f.files.readText("scenes/main.scene.json").get === file, "saved at once, dropping the armor")
    assert(d.gui.isPopupOpen("save drops"))
    d.key(Keys.Escape)
    assert(!d.gui.isPopupOpen("save drops"))
    assert(d.f.files.readText("scenes/main.scene.json").get === file)
    // Confirmed: saved without what the code no longer has.
    d.key(Keys.S, Keys.LeftControl)
    d.key(Keys.Enter)
    assert(!d.f.files.readText("scenes/main.scene.json").get.contains("armor"))
    assert(!d.f.model.current.get.isDirty)
  }

  test("new code from a build outside the editor does not stop the running game: it is loaded when the game stops") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.f.model.changeSettings(_.copy(buildBeforePlay = false))
    d.frame()
    d.key(Keys.F5)
    assert(d.f.model.play.isRunning)
    d.externalBuild("v2")
    d.frame(3)
    assert(d.f.model.play.isRunning, "the game was stopped by a build in a terminal")
    assert(d.f.code.current.generation === 1)
    assert(d.f.log.lines.exists(_.text.contains("when the game stops")))
    d.key(Keys.F8)
    d.frame(2)
    assert(!d.f.model.play.isRunning)
    assert(d.f.code.current.generation === 2)
  }

  test("Play does not run old code when the code just built cannot be loaded") {
    val d = new Driver
    d.f.open("scenes/main.scene.json")
    d.frame()
    d.f.builds.onStart = () => d.version = "broken"
    // A source of the game changed: Play builds first.
    val game = d.f.code.sources.workspace.get.resolve("editor/testdata/reload/v1/Game.scala")
    Files.createDirectories(game.getParent)
    Files.write(game, "// changed\n".getBytes(java.nio.charset.StandardCharsets.UTF_8))
    d.key(Keys.F5)
    assert(d.f.code.isBuilding)
    d.finishBuild()
    d.frame(2)
    assert(d.f.code.current.generation === 1)
    assert(!d.f.model.play.isRunning, "it ran the old code as if it were the new")
    assert(d.f.log.lines.exists(l => l.level == LogLevel.Warning && l.text.contains("Not running")))
    // Fixed: it runs.
    d.f.builds.onStart = () => d.version = "v2"
    d.key(Keys.F5)
    d.finishBuild()
    d.frame(2)
    assert(d.f.model.play.isRunning)
    assert(d.f.code.current.generation === 2)
  }

  test("after a reload nothing of the Connect and Create Node dialogs, the inspector or a failed run holds the old code") {
    val d = new Driver
    val old = uiUse(d)
    assert(collected(old), "the loader of the old code is still reachable from the interface")
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }

  private def uiUse(d: Driver): WeakReference[ClassLoader] = {
    val doc = d.f.open("scenes/level.scene.json")
    d.frame(2)
    // The inspector on a node with an enum of the game.
    doc.selectOnly(doc.nodeAt("Shape").get)
    d.frame(3)
    // The Connect dialog, opened then closed.
    d.ui.wantConnect = Some((doc.nodeAt("Clock").get, "timeout"))
    d.frame(3)
    d.key(Keys.Escape)
    // Create New Node, opened then closed.
    d.ui.openCreateNode()
    d.frame(3)
    d.key(Keys.Escape)
    d.key(Keys.Escape)
    // A run whose game code throws.
    d.f.model.changeSettings(_.copy(buildBeforePlay = false))
    d.key(Keys.F5)
    d.f.model.play.session.foreach(_.guarded("test")(throw new IllegalStateException("from the game")))
    d.frame(2)
    d.key(Keys.F8)
    d.frame(2)
    val ref = new WeakReference(d.f.code.current.classLoader.get)
    d.version = "v2"
    d.f.code.requestReload("test")
    d.frame(3)
    assert(d.f.code.current.generation === 2)
    ref
  }
}
