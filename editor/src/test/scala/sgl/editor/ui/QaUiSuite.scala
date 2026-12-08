package sgl.editor.ui

import java.nio.file.Files

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.QaKit
import sgl.editor.QaKit.Driver
import sgl.editor.model._
import sgl.editor.project.{JvmProjectFiles, ProjectFiles}
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Adversarial checks of the interface, headless: shortcuts, the dialogs of
  * the FileSystem dock, the session, the inspector with several nodes.
  */
class QaUiSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  /** The files of the kit in a temporary folder on disk. */
  private def onDisk(): (java.nio.file.Path, ProjectFiles) = {
    val dir = Files.createTempDirectory("qa-editor-ui")
    val files = new JvmProjectFiles(dir)
    val kit = QaKit.files()
    kit.list().foreach(p => files.writeText(p, kit.readText(p).get))
    (dir, files)
  }

  private def openMain(d: Driver): SceneDocument = {
    d.frame()
    val doc = d.model.open("scenes/main.scene.json").fold(e => fail(e), identity)
    d.frame(2)
    doc
  }

  // ---------------------------------------------------------------------------
  // Shortcuts.

  ignore("KNOWN BUG: Delete and Ctrl+Z pressed in the running game do not edit the scene behind it") {
    val d = new Driver
    val doc = openMain(d)
    val player = node(doc, "Player")
    doc.selectOnly(player)
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 3f))
    d.key(Keys.F5)
    assert(d.ui.workspace === Workspace.Game)
    d.frame(2)
    // The game has the mouse and the keyboard.
    d.click(Vec2(d.ui.gameBox.centerX, d.ui.gameBox.centerY))
    d.key(Keys.Delete)
    assert(doc.nodeAt("Player").isDefined, "Delete in the game deleted the selected node of the scene")
    d.key(Keys.Z, Keys.LeftControl)
    assert(node(doc, "Clock").asInstanceOf[Timer].waitTime === 3f, "Ctrl+Z in the game undid an edit of the scene")
  }

  test("Delete while typing in the Scene dock's filter deletes nothing") {
    val d = new Driver
    val doc = openMain(d)
    doc.selectOnly(node(doc, "Player"))
    d.frame()
    val filter = d.ui.panelBoxes("Scene")
    // The filter is on the toolbar of the dock, right of the two buttons.
    d.click(Vec2(filter.right - 40f, filter.y + 14f))
    d.text("pl")
    d.key(Keys.Delete)
    assert(doc.nodeAt("Player").isDefined)
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }

  test("a right click on a row of the Scene dock selects it, Escape then closes its menu") {
    val d = new Driver
    val doc = openMain(d)
    val row = d.ui.sceneRows(node(doc, "Clock"))
    d.click(Vec2(row.x + 60f, row.centerY), MouseButtons.Right)
    assert(doc.selection === Vector(node(doc, "Clock")), "a right click selects the row")
    d.key(Keys.Escape)
    // Escape went to the menu: the scene is as it was.
    assert(!doc.isDirty)
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }

  test("Ctrl+S on an empty new scene asks for a path, and saving it fails with a message, writing nothing") {
    val d = new Driver
    d.frame()
    d.key(Keys.N, Keys.LeftControl)
    val doc = d.model.current.get
    d.key(Keys.S, Keys.LeftControl)
    assert(d.gui.isPopupOpen("save as"))
    d.key(Keys.Enter)
    assert(doc.path.isEmpty)
    assert(!d.model.files.list().exists(_.contains("scene.scene.json")))
    assert(d.model.log.lines.exists(_.text.contains("empty")), d.model.log.lines.mkString("\n"))
  }

  ignore("KNOWN BUG: one Escape closes Open Scene, even with the keyboard in its search field") {
    val d = new Driver
    d.frame()
    d.key(Keys.O, Keys.LeftControl)
    assert(d.gui.isPopupOpen("pick scene"))
    d.key(Keys.Escape)
    assert(!d.gui.isPopupOpen("pick scene"), "the first Escape only left the search field")
  }

  // ---------------------------------------------------------------------------
  // The FileSystem dock's dialogs.

  ignore("KNOWN BUG: renaming a file to a path outside the project is refused, not a crash of the editor") {
    val (_, files) = onDisk()
    val d = new Driver(QaKit.model(files))
    d.frame()
    d.ui.wantRenameFile = Some("scenes/coin.scene.json")
    d.frame(2)
    assert(d.gui.isPopupOpen("rename file"))
    d.text("../../outside.scene.json")
    try d.key(Keys.Enter)
    catch { case e: Throwable => fail(s"the editor's frame threw: $e") }
    assert(files.exists("scenes/coin.scene.json"))
  }

  ignore("KNOWN BUG: renaming the file of an open scene moves its tab, and Save does not write the old file again") {
    val d = new Driver
    d.frame()
    val coin = d.model.open("scenes/coin.scene.json").fold(e => fail(e), identity)
    d.frame()
    d.ui.wantRenameFile = Some("scenes/coin.scene.json")
    d.frame(2)
    d.text("scenes/gold.scene.json")
    d.key(Keys.Enter)
    d.frame(3)
    assert(d.model.files.exists("scenes/gold.scene.json"))
    assert(coin.path === "scenes/gold.scene.json" || d.model.documents.exists(_.path == "scenes/gold.scene.json"),
      s"tabs: ${d.model.documents.map(_.path)}")
    d.model.documents.foreach(doc => d.model.save(doc))
    assert(!d.model.files.exists("scenes/coin.scene.json"), "the old file is back")
  }

  ignore("KNOWN BUG: New Scene in the FileSystem dock refuses a path that exists, instead of overwriting it") {
    val d = new Driver
    d.frame()
    val coin = d.model.files.readText("scenes/coin.scene.json")
    d.ui.wantNewSceneFile = Some("scenes")
    d.frame(2)
    assert(d.gui.isPopupOpen("new scene file"))
    d.text("scenes/coin.scene.json")
    d.key(Keys.Enter)
    assert(d.model.files.readText("scenes/coin.scene.json") === coin, "the coin scene was replaced by an empty Node2D")
  }

  test("New Scene in the FileSystem dock: a Node2D root named after the file, saved, in a tab") {
    val d = new Driver
    d.frame()
    d.ui.wantNewSceneFile = Some("scenes")
    d.frame(2)
    d.text("scenes/level_two.scene.json")
    d.key(Keys.Enter)
    val doc = d.model.current.get
    assert(doc.path === "scenes/level_two.scene.json")
    assert(doc.root.map(_.name).contains("Level_two"))
    assert(!doc.isDirty)
    assert(d.model.files.exists("scenes/level_two.scene.json"))
  }

  // ---------------------------------------------------------------------------
  // The session.

  ignore("KNOWN BUG: a session naming a path outside the project does not stop the editor from starting") {
    val (_, files) = onDisk()
    val d = new Driver(QaKit.model(files))
    val session = Session(Vector("../../../etc/passwd.scene.json", "scenes/main.scene.json"), active = 1)
    try d.ui.restore(session)
    catch { case e: Throwable => fail(s"restore threw: $e") }
    assert(d.model.current.map(_.path).contains("scenes/main.scene.json"))
  }

  ignore("KNOWN BUG: a session whose first scene is gone shows the tab it saved as active") {
    val d = new Driver
    val session = Session(Vector("scenes/gone.scene.json", "scenes/coin.scene.json", "scenes/main.scene.json"), active = 1)
    d.ui.restore(session)
    d.frame()
    assert(d.model.documents.map(_.path) === Vector("scenes/coin.scene.json", "scenes/main.scene.json"))
    assert(d.model.current.map(_.path).contains("scenes/coin.scene.json"))
  }

  test("a session with a missing scene, a non-scene file and a corrupt layout still opens the rest") {
    val d = new Driver
    val session = Session(Vector("scenes/gone.scene.json", "sprites/coin.png", "scenes/main.scene.json"), active = 2,
      layout = Some(Json.parse("""{"row": "x", "panels": 5}""")))
    d.ui.restore(session)
    d.frame(2)
    assert(d.model.documents.map(_.path) === Vector("scenes/main.scene.json"))
    Seq("Scene", "FileSystem", "Main", "Inspector").foreach(p => assert(d.ui.panelBoxes.contains(p), p))
  }

  // ---------------------------------------------------------------------------
  // The inspector.

  ignore("KNOWN BUG: typing x of the position of two nodes keeps the y of each, as Godot's multi-node edit") {
    val d = new Driver
    val doc = openMain(d)
    val player = node(doc, "Player").asInstanceOf[Node2D]
    val coin = node(doc, "Coin1").asInstanceOf[Node2D]
    doc.select(Seq(player, coin))
    d.frame(2)
    val box = d.ui.propertyBoxes.getOrElse("position", fail(s"no position field: ${d.ui.propertyBoxes.keys}"))
    d.click(Vec2(box.x + box.width * 0.25f, box.centerY))
    d.key(Keys.A, Keys.LeftControl)
    d.text("7")
    d.key(Keys.Enter)
    assert(player.position === Vec2(7, 20))
    assert(coin.position === Vec2(7, 0), "the y of the first node was given to the others")
  }

  test("a number too big for a float typed in the inspector leaves the scene savable") {
    val d = new Driver
    val doc = openMain(d)
    doc.selectOnly(node(doc, "Player"))
    d.frame(2)
    val rotation = d.ui.propertyBoxes("rotation")
    d.click(Vec2(rotation.centerX, rotation.centerY))
    d.key(Keys.A, Keys.LeftControl)
    d.text("1e999")
    d.key(Keys.Enter)
    assert(QaKit.packs(doc).isRight, s"rotation ${node(doc, "Player").asInstanceOf[Node2D].rotation}: ${QaKit.packs(doc)}")
  }

  test("a name typed in the inspector, then another node clicked: the other node keeps its name") {
    val d = new Driver
    val doc = openMain(d)
    doc.selectOnly(node(doc, "Player"))
    d.frame(2)
    val name = d.ui.propertyBoxes("name")
    d.click(Vec2(name.centerX, name.centerY))
    d.key(Keys.A, Keys.LeftControl)
    d.text("Hero")
    val row = d.ui.sceneRows(node(doc, "Clock"))
    d.click(Vec2(row.x + 60f, row.centerY))
    d.frame(2)
    assert(doc.nodeAt("Clock").isDefined, s"Clock was renamed: ${doc.root.get.children.map(_.name)}")
    assert(doc.root.get.children.map(_.name).count(_ == "Hero") <= 1)
  }

  ignore("KNOWN BUG: a float typed in the inspector, then another node clicked: the value does not go to that node") {
    val d = new Driver
    val doc = openMain(d)
    val player = node(doc, "Player").asInstanceOf[Node2D]
    doc.selectOnly(player)
    d.frame(2)
    val rotation = d.ui.propertyBoxes("rotation")
    d.click(Vec2(rotation.centerX, rotation.centerY))
    d.key(Keys.A, Keys.LeftControl)
    d.text("0.75")
    // Another node of the same type is clicked while the field has the text.
    val coin = node(doc, "Coin1").asInstanceOf[Node2D]
    val row = d.ui.sceneRows(coin)
    d.click(Vec2(row.x + 60f, row.centerY))
    d.frame(2)
    assert(coin.rotation === 0f, "the value typed for the Player went to Coin1")
    assert(player.rotation === 0.75f || player.rotation === 0f)
  }

  test("Remote: the running tree in the Scene dock, a live node in the inspector, gone after Stop") {
    val d = new Driver
    val doc = openMain(d)
    d.key(Keys.F5)
    assert(d.model.play.isRunning)
    // The host runs the game's frames; this driver has none.
    d.model.play.frame(1f / 60f)
    d.frame(3)
    d.ui.remote = true
    d.frame(2)
    val live = d.model.play.session.get.tree.currentScene.get
    d.ui.remoteSelection = Some(live)
    d.frame(2)
    assert(InspectorPanel.target(d.ui).exists(_.nodes == Seq(live)))
    d.key(Keys.F8)
    assert(!d.ui.remote && d.ui.remoteSelection.isEmpty)
    assert(InspectorPanel.target(d.ui).forall(_.nodes.forall(doc.contains)))
    assert(d.problems.isEmpty, d.problems.mkString("\n"))
  }
}
