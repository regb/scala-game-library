package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.EditorTestKit._
import sgl.editor.gui.{DockNode, Gui, GuiEvent}
import sgl.editor.model._
import sgl.editor.ui._
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Texture2D

/** The interface without OpenGL: the toolkit records its drawings, the
  * events are scripted, and the model is checked.
  */
class EditorUiSuite extends AnyFunSuite {

  private final class Host(model: EditorModel) extends EditorHost {
    var quitCalled = false
    def editTexture: Texture2D = null.asInstanceOf[Texture2D]
    def gameTexture: Texture2D = null.asInstanceOf[Texture2D]
    def runScene(path: String): Unit = {
      val _ = model.play.start(path, loader => new SceneTree(TreeHost.headless(model.viewportSize, loader), TreeMode.Run))
    }
    def quit(): Unit = quitCalled = true
  }

  private final class Driver(val model: EditorModel = EditorTestKit.model()) {
    val gui = new Gui()
    val host = new Host(model)
    val ui = new EditorUi(gui, model, host)
    /** What the toolkit reports, such as two widgets with one identifier. */
    val problems = scala.collection.mutable.ArrayBuffer.empty[String]
    gui.diagnostics = problems += _
    def frame(n: Int = 1): Unit = (0 until n).foreach(_ => gui.frame(Vec2(1280, 800), 1.0 / 60.0)(ui.ui()))
    def key(key: Keys.Key, modifiers: Keys.Key*): Unit = {
      modifiers.foreach(m => gui.input(GuiEvent.Key(m, pressed = true)))
      gui.input(GuiEvent.Key(key, pressed = true))
      gui.input(GuiEvent.Key(key, pressed = false))
      modifiers.reverse.foreach(m => gui.input(GuiEvent.Key(m, pressed = false)))
      frame(2)
    }
    def text(s: String): Unit = { gui.input(GuiEvent.Text(s)); frame() }
    def click(p: Vec2): Unit = {
      gui.input(GuiEvent.MouseMotion(p, Vec2(0, 0)))
      frame()
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, p))
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, p))
      frame(3)
    }
  }

  test("Ctrl+N, Ctrl+A, a search and Enter: a scene with a Sprite2D root, then a child") {
    val d = new Driver
    d.frame(2)
    d.key(Keys.N, Keys.LeftControl)
    val doc = d.model.current.get
    assert(doc.root.isEmpty)
    d.key(Keys.A, Keys.LeftControl)
    assert(d.gui.isPopupOpen("create node"))
    d.text("sprite2d")
    d.key(Keys.Enter)
    assert(!d.gui.isPopupOpen("create node"))
    assert(doc.root.exists(_.isInstanceOf[Sprite2D]), d.model.log.lines.mkString("\n"))
    // Again: a child of the selected root, of a type of the game.
    d.key(Keys.A, Keys.LeftControl)
    d.text("counter")
    d.key(Keys.Enter)
    assert(doc.root.get.children.map(_.getClass.getSimpleName) === Vector("Counter"))
    assert(doc.isDirty)
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }

  test("Delete, then Ctrl+Z, and Ctrl+D, on the selection") {
    val d = new Driver
    d.frame()
    val doc = d.model.open("scenes/main.scene.json").toOption.get
    d.frame(2)
    val player = doc.nodeAt("Player").get
    doc.selectOnly(player)
    d.key(Keys.Delete)
    // The Player has a child: Godot asks first.
    assert(d.gui.isPopupOpen("delete nodes"))
    d.key(Keys.Enter)
    assert(doc.nodeAt("Player").isEmpty)
    d.key(Keys.Z, Keys.LeftControl)
    assert(doc.nodeAt("Player").contains(player))
    doc.selectOnly(player)
    d.key(Keys.D, Keys.LeftControl)
    assert(doc.nodeAt("Player2").isDefined)
    // A click on a row of the Scene dock selects it.
    d.frame()
    val row = d.ui.sceneRows(doc.nodeAt("Clock").get)
    d.click(Vec2(row.x + 50f, row.centerY))
    assert(doc.selection.map(_.name) === Vector("Clock"))
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }

  test("closing a scene with changes asks first: Escape cancels, Enter saves and closes") {
    val d = new Driver
    d.frame()
    val doc = d.model.open("scenes/main.scene.json").toOption.get
    doc.execute(SetProperty(doc, doc.nodeAt("Player").get, "rotation", 1f))
    d.key(Keys.W, Keys.LeftControl, Keys.LeftShift)
    assert(d.gui.isPopupOpen("close scene"))
    d.key(Keys.Escape)
    assert(d.model.documents === Vector(doc))
    d.key(Keys.W, Keys.LeftControl, Keys.LeftShift)
    d.key(Keys.Enter)
    assert(d.model.documents.isEmpty)
    assert(d.model.files.readText("scenes/main.scene.json").exists(_.contains("\"rotation\": 1")))
  }

  test("quit asks for the scenes with changes") {
    val d = new Driver
    d.frame()
    val doc = d.model.open("scenes/main.scene.json").toOption.get
    d.key(Keys.Q, Keys.LeftControl)
    assert(d.host.quitCalled, "nothing to save: quits at once")
    d.host.quitCalled = false
    doc.execute(SetProperty(doc, doc.nodeAt("Player").get, "rotation", 1f))
    d.key(Keys.Q, Keys.LeftControl)
    assert(!d.host.quitCalled)
    assert(d.gui.isPopupOpen("quit"))
  }

  test("F5 runs the project in the Game screen, the Remote tree is the live one, F8 stops") {
    val d = new Driver
    d.frame()
    val doc = d.model.open("scenes/main.scene.json").toOption.get
    d.key(Keys.F5)
    assert(d.model.play.isRunning)
    assert(d.ui.workspace === Workspace.Game)
    d.model.play.session.foreach(_.frame(1f / 60f))
    d.ui.remote = true
    val live = d.model.play.session.get.tree.currentScene.get.getNode[Node2D]("Player")
    d.ui.remoteSelection = Some(live)
    d.frame(2)
    val target = InspectorPanel.target(d.ui).get
    assert(target.nodes === Seq(live))
    target.set(Properties.find(doc.registry, live, "position").get, Vec2(5, 6), mergeable = false)
    assert(live.position === Vec2(5, 6))
    assert(doc.nodeAt("Player").get.asInstanceOf[Node2D].position === Vec2(10, 20))
    assert(!doc.isDirty)
    d.key(Keys.F8)
    assert(!d.model.play.isRunning)
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
    assert(d.ui.workspace === Workspace.Editor2D)
  }

  test("the session: open scenes, the tab, the docks and the views, restored") {
    val d = new Driver
    d.frame()
    d.model.open("scenes/coin.scene.json")
    val main = d.model.open("scenes/main.scene.json").toOption.get
    d.frame(2)
    d.ui.camera(main).pan = Vec2(12, 34)
    d.ui.camera(main).zoom = 2f
    d.gui.setDockLayout(d.ui.DockLabel, DockNode.Row(0.3f, DockNode.Slot(Vector("Scene", "FileSystem")),
      DockNode.Row(0.7f, DockNode.Slot(Vector("Main"), tabs = false), DockNode.Slot(Vector("Inspector", "Node", "Output")))))
    d.frame()
    val session = d.ui.session
    assert(session.openScenes === Vector("scenes/coin.scene.json", "scenes/main.scene.json"))
    assert(session.active === 1)
    Session.save(d.model.files, session)

    val again = new Driver(new EditorModel(d.model.files, TestTypes.registry, resources, Vec2(480, 720), "scenes/main.scene.json"))
    again.ui.restore(Session.load(again.model.files).get)
    again.frame(2)
    assert(again.model.documents.map(_.path) === Vector("scenes/coin.scene.json", "scenes/main.scene.json"))
    assert(again.model.current.map(_.path).contains("scenes/main.scene.json"))
    val camera = again.ui.camera(again.model.current.get)
    assert(camera.pan === Vec2(12, 34) && camera.zoom === 2f)
    assert(again.gui.dockLayout(again.ui.DockLabel).map(LayoutJson.write) === session.layout)
  }
}
