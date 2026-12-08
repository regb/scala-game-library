package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit.dump
import sgl.editor.QaKit._
import sgl.editor.model._
import sgl.editor.project.ProjectFiles
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The model side of the fixes of the QA defects: instances that follow
  * their scene, files renamed with their references, conflicts with the
  * disk, edits refused on the nodes of other scenes, per-instance defaults.
  */
class FixesSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  private def prop(doc: SceneDocument, n: Node, name: String): Property[Node, Any] =
    Properties.find(doc.registry, n, name).getOrElse(fail(s"no property $name"))

  // ---------------------------------------------------------------------------
  // Instances follow their scene.

  test("a scene saved: the other open scenes keep their overrides, their unsaved changes, and lose their history") {
    val m = model()
    val coin = open(m, "scenes/coin.scene.json")
    val main = open(m, "scenes/main.scene.json")
    // Main overrides the coin's timer and has an unsaved change.
    main.execute(SetProperty(main, node(main, "Coin1/Timer"), "waitTime", 4f))
    main.execute(SetProperty(main, node(main, "Clock"), "waitTime", 2f))
    assert(main.isDirty && main.history.canUndo)
    coin.execute(SetProperty(coin, node(coin, "Sprite"), "position", Vec2(7, 7)))
    assert(m.save(coin).isRight)
    // The instance is the new coin, with main's override.
    assert(node(main, "Coin1/Sprite").asInstanceOf[Node2D].position === Vec2(7, 7))
    assert(node(main, "Coin1/Timer").asInstanceOf[Timer].waitTime === 4f)
    assert(node(main, "Clock").asInstanceOf[Timer].waitTime === 2f)
    assert(main.isDirty, "its unsaved changes are still unsaved")
    assert(!main.history.canUndo, "the history, which holds the old nodes, is cleared")
    assert(m.log.lines.exists(_.text.contains("undo history is cleared")))
    assert(m.save(main).isRight)
    val again = open(model(m.files), "scenes/main.scene.json")
    assert(node(again, "Coin1/Timer").asInstanceOf[Timer].waitTime === 4f)
    assert(node(again, "Coin1/Sprite").asInstanceOf[Node2D].position === Vec2(7, 7))
  }

  test("a clean scene that instances a saved one stays clean, and keeps its selection by path") {
    val m = model()
    val coin = open(m, "scenes/coin.scene.json")
    val main = open(m, "scenes/main.scene.json")
    main.selectOnly(node(main, "Coin1"))
    coin.execute(SetProperty(coin, node(coin, "Timer"), "waitTime", 9f))
    assert(m.save(coin).isRight)
    assert(!main.isDirty)
    assert(main.selection.map(main.pathOf) === Vector("Coin1"))
    assert(main.selection.head ne null)
    assert(node(main, "Coin1/Timer").asInstanceOf[Timer].waitTime === 9f)
  }

  test("an instanced scene changed on disk: the open scenes that instance it follow, an override of a node it lost is dropped") {
    val m = model()
    val main = open(m, "scenes/main.scene.json")
    main.execute(SetProperty(main, node(main, "Coin1/Timer"), "waitTime", 4f))
    assert(m.save(main).isRight)
    // The coin renames its timer, outside of the editor.
    m.files.writeText("scenes/coin.scene.json", EditorTestKit.Coin.replace("{\"name\": \"Timer\"", "{\"name\": \"Clock\""))
    m.pollFiles()
    assert(main.nodeAt("Coin1/Clock").isDefined, m.log.lines.mkString("\n") + "\n" + dump(main))
    assert(main.nodeAt("Coin1/Timer").isEmpty)
    assert(m.log.lines.exists(l => l.level == LogLevel.Warning && l.text.contains("dropped")), m.log.lines.mkString("\n"))
    assert(packs(main).isRight)
    // A coin that cannot be read: main is left as it was, nothing dropped.
    val before = dump(main)
    m.files.writeText("scenes/coin.scene.json", EditorTestKit.Coin.replace("\"Timer\"", "\"NoSuchType\""))
    m.pollFiles()
    assert(dump(main) === before)
    assert(m.log.lines.exists(_.text.contains("cannot follow")))
  }

  test("a scene with unsaved changes that changes on disk waits for a choice: reload, or keep mine") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    doc.execute(SetProperty(doc, node(doc, "Box"), "rotation", 1f))
    m.files.writeText("scenes/wired.scene.json", QaKit.Wired.replace("\"Box\"", "\"Crate\""))
    m.pollFiles()
    assert(m.conflicts.toVector === Vector("scenes/wired.scene.json"))
    assert(m.documents.contains(doc), "not reloaded behind the user's back")
    m.keepMine("scenes/wired.scene.json")
    assert(m.conflicts.isEmpty && doc.isDirty)
    // Again, and this time reload.
    m.files.writeText("scenes/wired.scene.json", QaKit.Wired.replace("\"Box\"", "\"Chest\""))
    m.pollFiles()
    val fresh = m.reloadFromDisk(doc).fold(e => fail(e), identity)
    assert(fresh.nodeAt("Chest").isDefined && !fresh.isDirty)
    assert(m.conflicts.isEmpty)
  }

  // ---------------------------------------------------------------------------
  // Files.

  test("a scene renamed: its tab, and the scenes that instance it, on disk and open, follow") {
    val m = model()
    m.files.writeText("scenes/other.scene.json", EditorTestKit.Main.replace("\"Main\"", "\"Other\""))
    val coin = open(m, "scenes/coin.scene.json")
    val main = open(m, "scenes/main.scene.json")
    main.execute(SetProperty(main, node(main, "Clock"), "waitTime", 2f))
    val updated = m.renameFile("scenes/coin.scene.json", "scenes/gold.scene.json").fold(e => fail(e), identity)
    assert(updated === Vector("scenes/main.scene.json", "scenes/other.scene.json"))
    assert(coin.path === "scenes/gold.scene.json")
    assert(!m.files.exists("scenes/coin.scene.json"))
    assert(m.files.readText("scenes/other.scene.json").exists(_.contains("scenes/gold.scene.json")))
    assert(m.files.readText("scenes/main.scene.json").exists(_.contains("scenes/gold.scene.json")))
    assert(node(main, "Coin1").sceneFilePath === "scenes/gold.scene.json")
    assert(main.isDirty, "its unsaved change is kept")
    assert(node(main, "Clock").asInstanceOf[Timer].waitTime === 2f)
    m.documents.foreach(d => assert(m.save(d).isRight))
    assert(!m.files.exists("scenes/coin.scene.json"))
    val again = open(model(m.files), "scenes/other.scene.json")
    assert(again.nodeAt("Coin1/Sprite").isDefined)
  }

  test("a renamed texture: the scenes that use it follow; a rename outside the project or onto a file is refused") {
    val m = model()
    assert(m.renameFile("sprites/coin.png", "sprites/gold.png").isRight)
    assert(m.files.readText("scenes/coin.scene.json").exists(_.contains("sprites/gold.png")))
    assert(m.renameFile("sprites/gold.png", "../gold.png").isLeft)
    assert(m.renameFile("sprites/gold.png", "sprites/player.png").isLeft)
    assert(m.renameFile("scenes/main.scene.json", "scenes/main.txt").isLeft)
    assert(m.files.exists("sprites/gold.png"))
  }

  test("paths typed by the user: cleaned, and refused outside the project or without a name") {
    assert(ProjectFiles.clean("res://scenes/./a/../b.scene.json") === Right("scenes/b.scene.json"))
    assert(ProjectFiles.clean("../x").isLeft)
    assert(ProjectFiles.clean("  ").isLeft)
    val m = model()
    assert(m.sceneFileFor("scenes/level") === Right("scenes/level.scene.json"))
    assert(m.sceneFileFor("scenes/").isLeft)
    assert(m.sceneFileFor(".scene.json").isLeft)
    assert(m.open("../../etc/passwd").isLeft)
  }

  test("Save As onto an existing scene replaces it only when asked to") {
    val m = model()
    val doc = m.newScene()
    assert(SceneEdits.addNode(doc, "Control").isRight)
    assert(m.saveAs(doc, "scenes/coin.scene.json").isLeft)
    assert(m.saveAs(doc, "scenes/coin.scene.json", overwrite = true).isRight)
    assert(m.files.readText("scenes/coin.scene.json").exists(_.contains("\"Control\"")))
    assert(m.recent.headOption.contains("scenes/coin.scene.json"))
  }

  // ---------------------------------------------------------------------------
  // The nodes of other scenes.

  test("the nodes of an instance, even with Editable Children: properties change, the tree does not") {
    val (_, doc) = EditorTestKit.openMain(model())
    val coin = node(doc, "Coin1")
    doc.editableInstances += coin
    val timer = node(doc, "Coin1/Timer")
    val text = doc.text
    Seq(
      SceneEdits.rename(doc, timer, "Fuse"),
      SceneEdits.remove(doc, Seq(timer)),
      SceneEdits.move(doc, Seq(timer), doc.root.get, DropTarget.Onto),
      SceneEdits.moveBy(doc, timer, -1)
    ).foreach { r =>
      assert(r.isLeft)
      assert(r.left.toOption.get.startsWith("Can't operate on nodes from a foreign scene!"))
      assert(r.left.toOption.get.contains("scenes/coin.scene.json"))
    }
    assert(doc.text === text)
    Inspection.set(doc, Seq(timer), prop(doc, timer, "waitTime"), 3f)
    assert(doc.text.contains("\"parent\": \"Coin1\""))
    // A node added under it is the scene's own, and can be deleted.
    val added = SceneEdits.addNode(doc, "Node2D", Some(timer)).fold(e => fail(e), identity)
    assert(SceneEdits.rename(doc, added, "Spark").isRight)
    assert(SceneEdits.remove(doc, Seq(added)).isRight)
  }

  test("an inherited scene: the nodes of the scene it inherits cannot be renamed or deleted, its own can") {
    val m = model()
    val doc = m.newScene()
    assert(SceneEdits.instanceScene(doc, "scenes/main.scene.json").isRight)
    assert(doc.root.get.sceneInheritedPath === "scenes/main.scene.json")
    val player = node(doc, "Player")
    assert(doc.isForeign(player))
    assert(SceneEdits.remove(doc, Seq(player)).isLeft)
    assert(SceneEdits.rename(doc, player, "Hero").isLeft)
    val own = SceneEdits.addNode(doc, "Node2D", Some(player)).fold(e => fail(e), identity)
    assert(!doc.isForeign(own))
    assert(m.saveAs(doc, "scenes/inherits.scene.json").isRight)
    val again = open(model(m.files), "scenes/inherits.scene.json")
    assert(dump(again) === dump(doc))
    // Undo of making the instance the root gives back the empty scene.
    doc.undo()
    doc.undo()
    assert(doc.root.isEmpty)
  }

  test("a connection made by an instance cannot be disconnected; one made here can, and undo gives it back") {
    val (_, doc) = EditorTestKit.openMain(model())
    val wired = SceneEdits.instanceScene(doc, "scenes/wired.scene.json").fold(e => fail(e), identity)
    val inside = SlotConnection(node(doc, "Wired/Clock"), "timeout", node(doc, "Wired/Counter"), "bump")
    assert(doc.isForeignConnection(inside))
    assert(SceneEdits.disconnect(doc, inside).left.toOption.exists(_.startsWith("Can't operate on connections")))
    val own = SlotConnection(node(doc, "Clock"), "timeout", node(doc, "Counter"), "bump")
    assert(!doc.isForeignConnection(own))
    val text = doc.text
    assert(SceneEdits.disconnect(doc, own).isRight)
    doc.undo()
    assert(doc.text === text)
    assert(wired.isInsideTree)
  }

  test("Connect with deferred and one-shot is saved so, and undone exactly") {
    val (_, doc) = EditorTestKit.openMain(model())
    val text = doc.text
    val c = SlotConnection(node(doc, "Counter"), "bumped", node(doc, "Counter"), "take", oneShot = true, deferred = true)
    assert(SceneEdits.connect(doc, c).isRight)
    assert(doc.text.contains("\"oneShot\": true, \"deferred\": true"))
    doc.undo()
    assert(doc.text === text)
    doc.redo()
    assert(doc.text.contains("\"deferred\": true"))
  }

  // ---------------------------------------------------------------------------
  // Defaults of the nodes of an instance.

  test("a node of an instance: the arrow shows for what this scene overrides, and revert gives the scene's value") {
    val (_, doc) = EditorTestKit.openMain(model())
    val timer = node(doc, "Coin1/Timer").asInstanceOf[Timer]
    val waitTime = prop(doc, timer, "waitTime")
    val text = doc.text
    assert(Inspection.isDefault(doc.registry, timer, waitTime))
    Inspection.set(doc, Seq(timer), waitTime, 5f)
    assert(!Inspection.isDefault(doc.registry, timer, waitTime))
    Inspection.revert(doc, Seq(timer), waitTime)
    assert(doc.text === text)
    // The root of the instance: its scene's values.
    val coin = node(doc, "Coin1")
    val position = prop(doc, coin, "position")
    assert(!Inspection.isDefault(doc.registry, coin, position), "main moves its coin")
    assert(Inspection.defaultValue(doc.registry, coin, position).contains(Vec2(0, 0)))
    // A node of the scene itself: the type's default.
    val clock = node(doc, "Clock")
    assert(Inspection.defaultValue(doc.registry, clock, prop(doc, clock, "waitTime")).contains(1f))
  }

  // ---------------------------------------------------------------------------
  // Commands that undo exactly.

  test("groups added then removed, in another order: undo gives the text back each time") {
    val doc = open(model(), "scenes/wired.scene.json")
    val counter = node(doc, "Counter")
    val text0 = doc.text
    assert(SceneEdits.addToGroup(doc, counter, "z").isRight)
    val text1 = doc.text
    assert(SceneEdits.removeFromGroup(doc, counter, "b").isRight)
    doc.undo()
    assert(doc.text === text1)
    doc.undo()
    assert(doc.text === text0)
  }
}
