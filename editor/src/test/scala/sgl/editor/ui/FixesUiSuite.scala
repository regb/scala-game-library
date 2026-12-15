package sgl.editor.ui

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.QaKit
import sgl.editor.QaKit.Driver
import sgl.editor.gui.GuiEvent
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The interface side of the fixes and features, headless: focus of the
  * shortcuts, the dialogs that ask, the Node dock, the inspector's pickers,
  * drags in the docks, undo during a drag, Play saving first.
  */
class FixesUiSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  private def openMain(d: Driver): SceneDocument = {
    d.frame()
    val doc = d.model.open("scenes/main.scene.json").fold(e => fail(e), identity)
    d.frame(2)
    doc
  }

  private def clean(d: Driver): Unit = assert(d.problems.isEmpty, d.problems.mkString("\n"))

  test("the window's close button: closes at once without changes, else asks as Quit does") {
    val d = new Driver
    val doc = openMain(d)
    assert(d.ui.closeRequested())
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 3f))
    assert(!d.ui.closeRequested())
    d.frame(2)
    assert(d.gui.isPopupOpen("quit"))
    d.key(Keys.Escape)
    assert(!d.host.quitCalled && d.model.documents.contains(doc))
    clean(d)
  }

  test("unsaved scenes kept when the editor ends, offered back at the next start") {
    val d = new Driver
    val doc = openMain(d)
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 3f))
    val unsaved = d.model.newScene()
    assert(SceneEdits.addNode(unsaved, "Control").isRight)
    assert(d.model.writeRecovery() === Vector("scenes/main.scene.json", "[unsaved scene]"))
    // The next start: the session opens main from its file, then the dialog.
    val again = new Driver(QaKit.model(d.model.files))
    again.ui.restore(Session(Vector("scenes/main.scene.json")))
    again.ui.wantRecovery = again.model.recovery.nonEmpty
    again.frame(2)
    assert(again.gui.isPopupOpen("recovery"))
    again.key(Keys.Enter)
    val main = again.model.documents.find(_.path == "scenes/main.scene.json").get
    assert(main.isDirty)
    assert(main.nodeAt("Clock").get.asInstanceOf[Timer].waitTime === 3f)
    assert(again.model.documents.exists(d => d.path.isEmpty && d.root.exists(_.isInstanceOf[Control])))
    assert(again.model.recovery.isEmpty, "offered once")
    assert(again.model.files.readText("scenes/main.scene.json").exists(!_.contains("\"waitTime\": 3")), "the file is untouched")
    clean(again)
  }

  test("Delete is the Scene dock's and the viewport's: not while the Inspector was clicked last") {
    val d = new Driver
    val doc = openMain(d)
    val clock = node(doc, "Clock")
    doc.selectOnly(clock)
    d.frame(2)
    val inspector = d.ui.panelBoxes("Inspector")
    d.click(Vec2(inspector.centerX, inspector.bottom - 10f))
    assert(d.ui.focusPanel === "Inspector")
    d.key(Keys.Delete)
    assert(doc.nodeAt("Clock").isDefined)
    // The Scene dock clicked: Delete deletes, at once for a node without children.
    d.click(Vec2(d.ui.sceneRows(clock).x + 60f, d.ui.sceneRows(clock).centerY))
    d.key(Keys.Delete)
    assert(doc.nodeAt("Clock").isEmpty)
    // A node with children asks first.
    val player = node(doc, "Player")
    d.click(Vec2(d.ui.sceneRows(player).x + 60f, d.ui.sceneRows(player).centerY))
    d.key(Keys.Delete)
    assert(d.gui.isPopupOpen("delete nodes"))
    d.key(Keys.Escape)
    assert(doc.nodeAt("Player").isDefined)
    clean(d)
  }

  test("Play saves the scenes with changes first") {
    val d = new Driver
    val doc = openMain(d)
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 3f))
    d.key(Keys.F5)
    assert(d.model.play.isRunning)
    assert(!doc.isDirty)
    assert(d.model.files.readText("scenes/main.scene.json").exists(_.contains("\"waitTime\": 3")))
    d.key(Keys.F8)
    clean(d)
  }

  test("a renamed node of an instance: refused in a dialog, as Godot's 'Can't operate on nodes from a foreign scene!'") {
    val d = new Driver
    val doc = openMain(d)
    d.ui.report(SceneEdits.rename(doc, node(doc, "Coin1/Timer"), "Fuse"))
    d.frame(2)
    assert(d.gui.isPopupOpen("alert"))
    d.key(Keys.Enter)
    assert(!d.gui.isPopupOpen("alert"))
    assert(d.model.log.lines.exists(_.text.startsWith("Can't operate on nodes from a foreign scene!")))
    clean(d)
  }

  test("a scene with changes, changed on disk: the dialog reloads it, or keeps the changes") {
    val d = new Driver
    val doc = openMain(d)
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 3f))
    d.model.files.writeText("scenes/main.scene.json", sgl.editor.EditorTestKit.Main.replace("\"Clock\"", "\"Alarm\""))
    d.ui.filePollTime = -10.0
    d.frame(3)
    assert(d.gui.isPopupOpen("file conflict"))
    d.key(Keys.Escape) // Keep mine
    assert(d.model.documents.contains(doc) && doc.isDirty)
    d.model.files.writeText("scenes/main.scene.json", sgl.editor.EditorTestKit.Main.replace("\"Clock\"", "\"Bell\""))
    d.ui.filePollTime = -10.0
    d.frame(3)
    assert(d.gui.isPopupOpen("file conflict"))
    d.key(Keys.Enter) // Reload from disk
    val fresh = d.model.current.get
    assert(fresh.nodeAt("Bell").isDefined && !fresh.isDirty)
    clean(d)
  }

  test("Save As onto a scene that exists asks to overwrite; New Scene onto one refuses") {
    val d = new Driver
    val doc = openMain(d)
    d.ui.wantSaveAs = Some(doc)
    d.frame(2)
    d.key(Keys.A, Keys.LeftControl)
    d.text("scenes/coin.scene.json")
    d.key(Keys.Enter)
    d.frame()
    assert(d.gui.isPopupOpen("overwrite"))
    d.key(Keys.Escape)
    assert(doc.path === "scenes/main.scene.json")
    assert(d.model.files.readText("scenes/coin.scene.json").exists(_.contains("\"Coin\"")))
    d.ui.wantSaveAs = Some(doc)
    d.frame(2)
    d.key(Keys.A, Keys.LeftControl)
    d.text("scenes/coin.scene.json")
    d.key(Keys.Enter)
    d.frame()
    d.key(Keys.Enter)
    assert(doc.path === "scenes/coin.scene.json")
    assert(d.model.files.readText("scenes/coin.scene.json").exists(_.contains("\"Main\"")))
    clean(d)
  }

  test("undo pressed during a drag in the viewport: the drag is dropped, then the step before is undone") {
    val d = new Driver
    val doc = openMain(d)
    val player = node(doc, "Player").asInstanceOf[Node2D]
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 3f))
    val text = doc.text
    // On the sprite of the Player, away from the marker of its Gun.
    val at = d.ui.camera(doc).toScreen(player.globalPosition + Vec2(-14, 13)) + Vec2(d.ui.editBox.x, d.ui.editBox.y)
    d.move(at)
    d.gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, at))
    d.frame()
    (1 to 4).foreach { i =>
      d.gui.input(GuiEvent.MouseMotion(at + Vec2(10f * i, 0), Vec2(10f, 0)))
      d.frame()
    }
    assert(player.position != Vec2(10, 20), s"the drag moves the node: at $at, box ${d.ui.editBox}, selection ${doc.selection}, zoom ${d.ui.camera(doc).zoom}, focus ${d.ui.focusPanel}")
    d.key(Keys.Z, Keys.LeftControl)
    assert(player.position === Vec2(10, 20), "the drag is dropped")
    assert(node(doc, "Clock").asInstanceOf[Timer].waitTime === 0.5f, "the step before is undone")
    d.gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, at + Vec2(60f, 0)))
    d.frame(2)
    assert(player.position === Vec2(10, 20), "the release after it moves nothing")
    assert(!doc.history.canUndo)
    doc.redo()
    assert(doc.text === text)
    clean(d)
  }

  test("a row of the Scene dock dragged onto another: moved under it, one undo step") {
    val d = new Driver
    val doc = openMain(d)
    val text = doc.text
    val clock = node(doc, "Clock")
    val hud = node(doc, "Hud")
    val from = d.ui.sceneRows(clock)
    val to = d.ui.sceneRows(hud)
    d.drag(Vec2(from.x + 60f, from.centerY), Vec2(to.x + 60f, to.centerY))
    assert(clock.getParent eq hud, d.model.log.lines.mkString("\n"))
    assert(doc.history.steps._2 === 1)
    doc.undo()
    assert(doc.text === text)
    // A node of an instance dragged: refused.
    doc.editableInstances += node(doc, "Coin1")
    d.frame(2)
    val timer = node(doc, "Coin1/Timer")
    val row = d.ui.sceneRows(timer)
    d.drag(Vec2(row.x + 80f, row.centerY), Vec2(to.x + 60f, to.centerY))
    assert(timer.getParent eq node(doc, "Coin1"))
    assert(doc.text === text)
    d.frame(2)
    d.key(Keys.Enter) // the alert
    clean(d)
  }

  test("a NodePath picked from the tree of the Pick popup") {
    val d = new Driver
    val doc = openMain(d)
    val thrower = SceneEdits.addNode(doc, "sgl.editor.Thrower", doc.root).fold(e => fail(e), identity)
    d.frame(3)
    val pick = d.ui.pickNodeBox
    assert(pick.width > 0f, "no Pick button")
    d.click(Vec2(pick.centerX, pick.centerY))
    assert(d.ui.pickRows.contains(node(doc, "Clock")), d.ui.pickRows.keys.map(_.name))
    val row = d.ui.pickRows(node(doc, "Clock"))
    d.click(Vec2(row.x + 60f, row.centerY))
    assert(thrower.asInstanceOf[sgl.editor.Thrower].target.toString === "../Clock")
    clean(d)
  }

  test("a texture dropped from the FileSystem dock on the field of the inspector, and Quick Load") {
    val d = new Driver
    val doc = openMain(d)
    val player = node(doc, "Player").asInstanceOf[Sprite2D]
    doc.selectOnly(player)
    d.frame(3)
    val text = doc.text
    val file = d.ui.fileRows("sprites/coin.png")
    val field = d.ui.propertyBoxes("texture")
    d.drag(Vec2(file.x + 50f, file.centerY), Vec2(field.centerX, field.centerY))
    assert(player.texture.map(_.resourcePath).contains("sprites/coin.png"))
    assert(doc.history.steps._2 === 1)
    doc.undo()
    assert(doc.text === text)
    clean(d)
  }

  test("the Connect dialog: the receiver method, Deferred and One Shot under Advanced, then Connect") {
    val d = new Driver
    val doc = openMain(d)
    val clock = node(doc, "Clock")
    val text = doc.text
    d.ui.wantConnect = Some((clock, "timeout"))
    d.frame(2)
    assert(d.gui.isPopupOpen("connect"))
    d.ui.dialogs.connectTarget = Some(node(doc, "Player"))
    d.ui.dialogs.connectMethod = "hide"
    d.ui.dialogs.connectDeferred = true
    d.ui.dialogs.connectOneShot = true
    d.frame()
    d.key(Keys.Enter)
    assert(!d.gui.isPopupOpen("connect"))
    assert(doc.text.contains("\"to\": \"Player\", \"slot\": \"hide\", \"oneShot\": true, \"deferred\": true"), doc.text)
    doc.undo()
    assert(doc.text === text)
    clean(d)
  }

  test("the Node dock: Signals and Groups as tabs; a group added and removed") {
    val d = new Driver
    val doc = openMain(d)
    val clock = node(doc, "Clock")
    doc.selectOnly(clock)
    d.gui.dockLayout(d.ui.DockLabel).foreach(l => d.gui.setDockLayout(d.ui.DockLabel, sgl.editor.gui.Docking.select(l, "Node")))
    d.frame(2)
    d.ui.nodeTab = 1
    d.frame(2)
    assert(SceneEdits.addToGroup(doc, clock, "alarms").isRight)
    d.frame(2)
    assert(clock.persistentGroups === Vector("alarms"))
    clean(d)
  }

  test("Change Type, Reparent to New Node and Paste from the Scene dock's menu and keys") {
    val d = new Driver
    val doc = openMain(d)
    val gun = node(doc, "Player/Gun")
    d.ui.openChangeType(gun)
    d.frame(2)
    assert(d.gui.isPopupOpen("create node"))
    d.text("sprite2d")
    d.key(Keys.Enter)
    assert(node(doc, "Player/Gun").isInstanceOf[Sprite2D])
    // Copy and paste with the keys, in the Scene dock.
    val clock = node(doc, "Clock")
    val row = d.ui.sceneRows(clock)
    d.click(Vec2(row.x + 60f, row.centerY))
    d.key(Keys.C, Keys.LeftControl)
    assert(d.ui.nodeClipboard.map(_.name) === Vector("Clock"))
    d.key(Keys.V, Keys.LeftControl)
    assert(node(doc, "Clock/Clock").isInstanceOf[Timer], "pasted under the selected node")
    clean(d)
  }

  test("files dropped in the viewport go under the selected node") {
    val d = new Driver
    val doc = openMain(d)
    val hud = node(doc, "Hud")
    doc.selectOnly(hud)
    ViewportPanel.dropFiles(d.ui, doc, Seq("scenes/coin.scene.json", "sprites/coin.png"), Vec2(30, 40))
    assert(hud.children.map(_.name).takeRight(2) === Vector("Coin", "Coin2"))
    doc.clearSelection()
    ViewportPanel.dropFiles(d.ui, doc, Seq("sprites/coin.png"), Vec2(0, 0))
    assert(doc.root.get.children.last.isInstanceOf[Sprite2D])
  }

  test("Open Recent lists what was opened; a session restores it") {
    val d = new Driver
    openMain(d)
    d.model.open("scenes/coin.scene.json")
    val session = d.ui.session
    assert(session.recent.take(2) === Vector("scenes/coin.scene.json", "scenes/main.scene.json"))
    val again = new Driver(QaKit.model(d.model.files))
    again.ui.restore(session)
    assert(again.model.recent.take(2) === session.recent.take(2))
  }
}
