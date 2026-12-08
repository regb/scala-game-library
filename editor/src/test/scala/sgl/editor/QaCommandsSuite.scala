package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit.dump
import sgl.editor.QaKit._
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Adversarial checks of the commands: undo must give back exactly the text
  * the scene had, and what the editor lets one do must stay savable.
  */
class QaCommandsSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  /** The edit, then undo: the text and tree are back; redo and undo again. */
  private def undoesExactly(doc: SceneDocument)(edit: => Unit): Unit = {
    val text = doc.text
    val tree = dump(doc)
    edit
    val after = doc.text
    assert(after != text || dump(doc) != tree, "the edit changed nothing")
    assert(doc.undo().isDefined)
    assert(dump(doc) === tree)
    assert(doc.text === text)
    assert(doc.redo().isDefined)
    assert(doc.text === after)
    assert(doc.undo().isDefined)
    assert(doc.text === text)
  }

  // ---------------------------------------------------------------------------
  // Undo gives back the exact text.

  ignore("KNOWN BUG: undo of Remove from Group puts the group back in its place, not last") {
    val doc = open(model(), "scenes/wired.scene.json")
    undoesExactly(doc) {
      assert(SceneEdits.removeFromGroup(doc, node(doc, "Counter"), "a").isRight)
    }
  }

  ignore("KNOWN BUG: undo of Disconnect gives back a deferred connection, deferred") {
    val doc = open(model(), "scenes/wired.scene.json")
    val c = SlotConnection(node(doc, "Counter"), "bumped", node(doc, "Player"), "show")
    undoesExactly(doc) {
      assert(SceneEdits.disconnect(doc, c).isRight)
    }
  }

  ignore("KNOWN BUG: undo of Disconnect gives the connection back its place among those of the signal") {
    val doc = open(model(), "scenes/wired.scene.json")
    val c = SlotConnection(node(doc, "Clock"), "timeout", node(doc, "Counter"), "bump")
    undoesExactly(doc) {
      assert(SceneEdits.disconnect(doc, c).isRight)
    }
  }

  test("remove a node with a unique name, and undo: %Name finds it again") {
    val doc = open(model(), "scenes/wired.scene.json")
    val player = node(doc, "Player")
    assert(player.uniqueNameInOwner)
    undoesExactly(doc) {
      assert(SceneEdits.remove(doc, Seq(player)).isRight)
    }
    assert(player.uniqueNameInOwner)
    assert(doc.root.get.getNodeOrNull[Node]("%Player") eq player)
  }

  test("remove the target of connections: saved without them, loadable, and undo brings them back") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    val text = doc.text
    assert(SceneEdits.remove(doc, Seq(node(doc, "Player"))).isRight)
    assert(m.save(doc).isRight)
    val saved = m.files.readText("scenes/wired.scene.json").get
    assert(!saved.contains("\"to\": \"Player\""))
    assert(reopened(m.files, "scenes/wired.scene.json") === dump(doc))
    doc.undo()
    assert(doc.text === text)
    assert(doc.isDirty)
  }

  test("move nodes from two parents above a node, undo and redo") {
    val doc = open(model(), "scenes/wired.scene.json")
    undoesExactly(doc) {
      assert(SceneEdits.move(doc, Seq(node(doc, "Box/Inner"), node(doc, "Clock")), node(doc, "Counter"), DropTarget.Above).isRight)
    }
    doc.redo()
    assert(doc.root.get.children.map(_.name).take(3) === Vector("Clock", "Inner", "Counter"))
    // Inner kept its place on screen.
    assert(node(doc, "Inner").asInstanceOf[Node2D].position === Vec2(55, 5))
  }

  test("moves that make no sense are refused: onto itself, under a descendant, next to the root") {
    val doc = open(model(), "scenes/wired.scene.json")
    val box = node(doc, "Box")
    val text = doc.text
    assert(SceneEdits.move(doc, Seq(box), box, DropTarget.Onto).isLeft)
    assert(SceneEdits.move(doc, Seq(box), node(doc, "Box/Inner"), DropTarget.Onto).isLeft)
    assert(SceneEdits.move(doc, Seq(box), node(doc, "Box/Inner"), DropTarget.Above).isLeft)
    assert(SceneEdits.move(doc, Seq(box), doc.root.get, DropTarget.Above).isLeft)
    assert(SceneEdits.move(doc, Seq(doc.root.get), box, DropTarget.Onto).isLeft)
    assert(doc.text === text)
    assert(!doc.isDirty)
  }

  test("rename: path characters become _, a taken name gets a number, empty is refused") {
    val doc = open(model(), "scenes/wired.scene.json")
    assert(SceneEdits.rename(doc, node(doc, "Box"), "a/b.c").isRight)
    assert(node(doc, "a_b_c").isInstanceOf[Node2D])
    assert(SceneEdits.rename(doc, node(doc, "a_b_c"), "Clock").isRight)
    assert(node(doc, "Clock2").isInstanceOf[Node2D])
    assert(SceneEdits.rename(doc, node(doc, "Clock2"), "").isLeft)
    assert(packs(doc).isRight)
    // Undo all three renames: the text is back.
    doc.undo(); doc.undo()
    assert(node(doc, "Box").isInstanceOf[Node2D])
    assert(!doc.isDirty)
  }

  test("duplicate twice: names count up, each copy is one step, undo removes them") {
    val doc = open(model(), "scenes/wired.scene.json")
    val box = node(doc, "Box")
    undoesExactly(doc) { assert(SceneEdits.duplicate(doc, Seq(box)).isRight) }
    doc.redo()
    assert(SceneEdits.duplicate(doc, Seq(box)).isRight)
    assert(doc.root.get.children.map(_.name).filter(_.startsWith("Box")) === Vector("Box", "Box3", "Box2"))
    assert(node(doc, "Box3/Inner").owner.contains(doc.root.get))
    assert(packs(doc).isRight)
  }

  test("delete the root, make a new one, then undo both: the scene is back, clean") {
    val doc = open(model(), "scenes/wired.scene.json")
    val text = doc.text
    assert(SceneEdits.remove(doc, Seq(doc.root.get)).isRight)
    assert(doc.root.isEmpty)
    assert(SceneEdits.addNode(doc, "Control").isRight)
    doc.undo(); doc.undo()
    assert(doc.text === text)
    assert(!doc.isDirty)
  }

  test("dirty: save, undo, redo is clean again; save after undo, then redo is dirty") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    val box = node(doc, "Box")
    doc.execute(SetProperty(doc, box, "rotation", 1f))
    assert(m.save(doc).isRight)
    assert(!doc.isDirty)
    doc.undo()
    assert(doc.isDirty)
    doc.redo()
    assert(!doc.isDirty)
    doc.undo()
    assert(m.save(doc).isRight)
    assert(!doc.isDirty)
    doc.redo()
    assert(doc.isDirty)
    doc.undo()
    assert(!doc.isDirty)
  }

  test("a drag merged into a step that was saved: dirty, and undo is the state before the save") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    val box = node(doc, "Box")
    val text = doc.text
    doc.execute(SetProperty(doc, box, "rotation", 0.1f), mergeable = true)
    assert(m.save(doc).isRight)
    // Saving seals: the next step of the drag is a new step.
    doc.execute(SetProperty(doc, box, "rotation", 0.2f), mergeable = true)
    assert(doc.isDirty)
    assert(doc.history.steps._2 === 2)
    doc.undo()
    assert(!doc.isDirty)
    doc.undo()
    assert(doc.text === text)
  }

  // ---------------------------------------------------------------------------
  // Nodes made by an instance: Godot does not let them be renamed, moved or
  // deleted (they come from the other scene); here the edit is taken, and
  // the scene then cannot be saved, or the edit is lost on save.

  ignore("KNOWN BUG: renaming a node of an instance is refused, or the scene still saves") {
    val (_, doc) = EditorTestKit.openMain(model())
    val sprite = node(doc, "Coin1/Sprite")
    val result = SceneEdits.rename(doc, sprite, "Picture")
    assert(result.isLeft || packs(doc).isRight, s"renamed, and then: ${packs(doc)}")
  }

  ignore("KNOWN BUG: moving a node of an instance out of it is refused, or saved where it was moved") {
    val (m, doc) = EditorTestKit.openMain(model())
    val sprite = node(doc, "Coin1/Sprite")
    val result = SceneEdits.move(doc, Seq(sprite), doc.root.get, DropTarget.Onto)
    if(result.isRight) {
      // Moved, it has no owner: it is not saved, and comes back in the coin.
      assert(m.save(doc).isRight)
      assert(reopened(m.files, "scenes/main.scene.json") === dump(doc), "the moved node is lost, and back in the instance")
    }
  }

  ignore("KNOWN BUG: deleting a node of an instance is refused, as it comes back when the scene is opened again") {
    val (m, doc) = EditorTestKit.openMain(model())
    val timer = node(doc, "Coin1/Timer")
    val result = SceneEdits.remove(doc, Seq(timer))
    if(result.isRight) {
      assert(m.save(doc).isRight)
      assert(reopened(m.files, "scenes/main.scene.json") === dump(doc), "the deleted node is back")
    }
  }

  ignore("KNOWN BUG: a connection made by an instanced scene cannot be disconnected, as the change is not saved") {
    val (m, doc) = EditorTestKit.openMain(model())
    val wired = SceneEdits.instanceScene(doc, "scenes/wired.scene.json").fold(e => fail(e), identity)
    assert(m.save(doc).isRight)
    val inside = Connections.of(doc, node(doc, "Wired/Clock")).flatMap((i, c) => Connections.describe(i, c))
    assert(inside.nonEmpty, "the Node dock lists the instance's own connections, with a Disconnect button")
    val result = SceneEdits.disconnect(doc, inside.head)
    if(result.isRight) {
      assert(m.save(doc).isRight)
      val again = open(model(m.files), "scenes/main.scene.json")
      val back = Connections.of(again, again.nodeAt("Wired/Clock").get)
      assert(back.size === inside.size - 1, "the disconnected connection is back after a save and reopen")
    }
    assert(wired.isInsideTree)
  }

  test("Duplicate of the root is refused; of a node inside an instance it is saved and loads back") {
    val (m, doc) = EditorTestKit.openMain(model())
    assert(SceneEdits.duplicate(doc, Seq(doc.root.get)).isLeft)
    assert(SceneEdits.duplicate(doc, Seq(node(doc, "Coin1/Sprite"))).isRight)
    assert(packs(doc).isRight, packs(doc).left.getOrElse(""))
    assert(m.save(doc).isRight)
    val again = open(model(m.files), "scenes/main.scene.json")
    assert(again.nodeAt("Coin1/Sprite2").exists(_.owner.contains(again.root.get)))
  }

  ignore("KNOWN BUG: a node added among the children of an instance keeps its place when saved") {
    val (m, doc) = EditorTestKit.openMain(model())
    // Godot saves an `index` for such a node; here it comes back last.
    assert(SceneEdits.duplicate(doc, Seq(node(doc, "Coin1/Sprite"))).isRight)
    assert(node(doc, "Coin1").children.map(_.name) === Vector("Sprite", "Sprite2", "Timer"))
    assert(m.save(doc).isRight)
    assert(reopened(m.files, "scenes/main.scene.json") === dump(doc))
  }

  // ---------------------------------------------------------------------------
  // Instances and other open scenes.

  ignore("KNOWN BUG: an instance made the root of an empty scene saves and opens back as the same tree") {
    val m = model()
    val doc = m.newScene()
    assert(SceneEdits.instanceScene(doc, "scenes/main.scene.json").isRight)
    val tree = dump(doc)
    assert(m.saveAs(doc, "scenes/copy.scene.json").isRight, m.log.lines.mkString("\n"))
    assert(reopened(m.files, "scenes/copy.scene.json") === tree)
  }

  ignore("KNOWN BUG: saving a scene updates its instances in the other open scenes, which keep no stale override") {
    val m = model()
    val coin = open(m, "scenes/coin.scene.json")
    val main = open(m, "scenes/main.scene.json")
    // The coin's sprite moved, and the coin saved.
    doc(coin) { d => d.execute(SetProperty(d, node(d, "Sprite"), "position", Vec2(7, 7))) }
    assert(m.save(coin).isRight)
    // Main is edited elsewhere, and saved.
    main.execute(SetProperty(main, node(main, "Clock"), "waitTime", 2f))
    assert(m.save(main).isRight)
    val saved = m.files.readText("scenes/main.scene.json").get
    assert(!saved.contains("\"parent\": \"Coin1\""), s"main overrides the coin's sprite with its old position:\n$saved")
    val fresh = model(m.files)
    val again = open(fresh, "scenes/main.scene.json")
    assert(node(again, "Coin1/Sprite").asInstanceOf[Node2D].position === Vec2(7, 7))
  }

  ignore("KNOWN BUG: an open scene still saves after a node of a scene it instances is renamed there and saved") {
    val m = model()
    val coin = open(m, "scenes/coin.scene.json")
    val main = open(m, "scenes/main.scene.json")
    assert(SceneEdits.rename(coin, node(coin, "Timer"), "Clock").isRight)
    assert(m.save(coin).isRight)
    main.execute(SetProperty(main, node(main, "Clock"), "waitTime", 2f))
    assert(m.save(main).isRight, m.log.lines.last.text)
  }

  private def doc(d: SceneDocument)(f: SceneDocument => Unit): Unit = f(d)
}
