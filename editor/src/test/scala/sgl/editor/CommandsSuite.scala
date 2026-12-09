package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit._
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Every command done, undone and done again: the tree and the text of the
  * scene file are back to what they were each time.
  */
class CommandsSuite extends AnyFunSuite {

  /** Runs `edit`, checks it changed the scene, then that undo gives back the
    * same tree and text, and redo the changed ones.
    */
  private def roundTrip(doc: SceneDocument, steps: Int = 1)(edit: => Unit): Unit = {
    val textBefore = doc.text
    val treeBefore = dump(doc)
    val dirtyBefore = doc.isDirty
    edit
    val textAfter = doc.text
    val treeAfter = dump(doc)
    assert(textAfter != textBefore || treeAfter != treeBefore, "the edit changed nothing")
    assert(doc.isDirty)
    (0 until steps).foreach(_ => assert(doc.undo().isDefined))
    assert(dump(doc) === treeBefore)
    assert(doc.text === textBefore)
    assert(doc.isDirty === dirtyBefore)
    (0 until steps).foreach(_ => assert(doc.redo().isDefined))
    assert(dump(doc) === treeAfter)
    assert(doc.text === textAfter)
    // And once more, as redo and undo must be repeatable.
    (0 until steps).foreach(_ => doc.undo())
    assert(doc.text === textBefore)
    (0 until steps).foreach(_ => doc.redo())
    assert(doc.text === textAfter)
  }

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  test("an opened scene packs as the engine writes it, and is clean") {
    val (m, doc) = openMain()
    // As the engine packs it, the resources with the ids of the file.
    val file = m.loader.loadScene("scenes/main.scene.json")
    val engineText = m.loader.pack(file.instantiate(), "scenes/main.scene.json", file.data.resources).write
    assert(doc.text === engineText)
    assert(!doc.isDirty)
    assert(doc.isInstance(node(doc, "Coin1")))
    assert(doc.isInsideInstance(node(doc, "Coin1/Sprite")))
    assert(doc.selectableFor(node(doc, "Coin1/Sprite")).contains(node(doc, "Coin1")))
  }

  test("set property, with the steps of a drag merged into one") {
    val (_, doc) = openMain()
    val player = node(doc, "Player").asInstanceOf[Sprite2D]
    roundTrip(doc) {
      doc.execute(SetProperty(doc, player, "position", Vec2(11, 20)), mergeable = true)
      doc.execute(SetProperty(doc, player, "position", Vec2(12, 20)), mergeable = true)
      doc.execute(SetProperty(doc, player, "position", Vec2(40, 50)), mergeable = true)
      doc.sealHistory()
    }
    assert(player.position === Vec2(40, 50))
    assert(doc.history.steps._2 === 1)
    // A new drag is a new step.
    doc.execute(SetProperty(doc, player, "position", Vec2(0, 0)), mergeable = true)
    assert(doc.history.steps._2 === 2)
  }

  test("add a node, a child of the selected one") {
    val (_, doc) = openMain()
    val gun = node(doc, "Player/Gun")
    roundTrip(doc) {
      val added = SceneEdits.addNode(doc, "Sprite2D", Some(gun))
      assert(added.isRight)
      assert(doc.selection === added.toOption.toVector)
    }
    val added = node(doc, "Player/Gun/Sprite2D")
    assert(added.owner.contains(doc.root.get))
    assert(doc.text.contains("\"name\": \"Sprite2D\", \"type\": \"Sprite2D\", \"parent\": \"Player/Gun\""))
    assert(SceneEdits.addNode(doc, "sgl.editor.Pickup").isLeft, "abstract types are not created")
    assert(SceneEdits.addNode(doc, "NoSuchType").isLeft)
  }

  test("remove nodes, and get them back with their index, owners, groups and connections") {
    val (_, doc) = openMain()
    val textBefore = doc.text
    roundTrip(doc) {
      assert(SceneEdits.remove(doc, Seq(node(doc, "Player"), node(doc, "Player/Gun"), node(doc, "Clock"), node(doc, "Coin1"))).isRight)
    }
    doc.undo()
    assert(doc.text === textBefore)
    assert(node(doc, "Player/Gun").owner.contains(doc.root.get))
    assert(node(doc, "Coin1/Sprite").owner.contains(node(doc, "Coin1")))
    assert(node(doc, "Player").persistentGroups === Vector("players"))
    assert(doc.text.contains("\"from\": \"Clock\", \"signal\": \"timeout\", \"to\": \"Counter\", \"slot\": \"bump\""))
  }

  test("remove the root, and undo") {
    val (_, doc) = openMain()
    val root = doc.root.get
    doc.execute(new RemoveNode(doc, root))
    assert(doc.root.isEmpty)
    doc.undo()
    assert(doc.root.contains(root))
    assert(!doc.isDirty)
  }

  test("reparent keeps the owners of what moves, its place on screen and its name") {
    val (_, doc) = openMain()
    val player = node(doc, "Player").asInstanceOf[Node2D]
    val gun = node(doc, "Player/Gun").asInstanceOf[Node2D]
    val coin = node(doc, "Coin1").asInstanceOf[Node2D]
    val gunGlobal = gun.globalPosition
    roundTrip(doc) {
      assert(SceneEdits.move(doc, Seq(player), coin, DropTarget.Onto).isRight)
    }
    assert(player.getParent eq coin)
    assert(gun.owner.contains(doc.root.get))
    assert(player.owner.contains(doc.root.get))
    assert((gun.globalPosition - gunGlobal).norm < 1e-3f)
    // Saved under the instance, as Godot saves a node added to one.
    assert(doc.text.contains("\"name\": \"Player\", \"type\": \"Sprite2D\", \"parent\": \"Coin1\""))
    assert(doc.text.contains("\"name\": \"Gun\", \"type\": \"Node2D\", \"parent\": \"Coin1/Player\""))
  }

  test("reorder among siblings, above, below and by one") {
    val (_, doc) = openMain()
    val root = doc.root.get
    roundTrip(doc) {
      assert(SceneEdits.move(doc, Seq(node(doc, "Clock")), node(doc, "Player"), DropTarget.Above).isRight)
    }
    assert(root.children.map(_.name).take(2) === Vector("Clock", "Player"))
    doc.undo()
    roundTrip(doc) {
      assert(SceneEdits.move(doc, Seq(node(doc, "Player"), node(doc, "Counter")), node(doc, "Hud"), DropTarget.Below).isRight)
    }
    assert(root.children.map(_.name) === Vector("Coin1", "Clock", "Hud", "Player", "Counter"))
    doc.undo()
    roundTrip(doc) {
      assert(SceneEdits.moveBy(doc, node(doc, "Coin1"), -1).isRight)
    }
    assert(root.children.head.name === "Coin1")
    assert(SceneEdits.moveBy(doc, node(doc, "Coin1"), -1).isLeft)
  }

  test("rename, unique among siblings") {
    val (_, doc) = openMain()
    roundTrip(doc) {
      assert(SceneEdits.rename(doc, node(doc, "Clock"), "Ticker").isRight)
    }
    assert(doc.text.contains("\"from\": \"Ticker\""))
    assert(SceneEdits.rename(doc, node(doc, "Ticker"), "Player").isRight)
    assert(node(doc, "Player2").isInstanceOf[Timer])
    assert(SceneEdits.rename(doc, node(doc, "Player2"), "  ").isLeft)
  }

  test("duplicate nodes and instances, next to the originals") {
    val (_, doc) = openMain()
    val sprite = node(doc, "Coin1/Sprite").asInstanceOf[Sprite2D]
    doc.execute(SetProperty(doc, sprite, "position", Vec2(3, 4)))
    doc.history.markSaved()
    roundTrip(doc) {
      assert(SceneEdits.duplicate(doc, Seq(node(doc, "Player"), node(doc, "Coin1"))).isRight)
    }
    val root = doc.root.get
    assert(root.children.map(_.name).take(4) === Vector("Player", "Player2", "Coin1", "Coin2"))
    val copy = node(doc, "Player2").asInstanceOf[Sprite2D]
    assert(copy.position === Vec2(10, 20))
    assert(copy.texture.map(_.resourcePath).contains("sprites/player.png"))
    assert(copy.persistentGroups === Vector("players"))
    assert(node(doc, "Player2/Gun").owner.contains(root))
    val coin2 = node(doc, "Coin2")
    assert(doc.isInstance(coin2))
    assert(node(doc, "Coin2/Sprite").asInstanceOf[Sprite2D].position === Vec2(3, 4))
    assert(node(doc, "Coin2/Sprite").owner.contains(coin2))
    assert(SceneEdits.duplicate(doc, Seq(root)).isLeft)
  }

  test("instance a scene, and refuse a scene instancing itself") {
    val (_, doc) = openMain()
    roundTrip(doc) {
      assert(SceneEdits.instanceScene(doc, "scenes/coin.scene.json", None, Some(Vec2(7, 8))).isRight)
    }
    val coin = node(doc, "Coin")
    assert(coin.asInstanceOf[Node2D].position === Vec2(7, 8))
    assert(doc.isInstance(coin))
    // The id the file gives the coin scene.
    assert(doc.text.contains("\"name\": \"Coin\", \"instance\": {\"res\": 1}, \"parent\": \".\""))
    assert(SceneEdits.instanceScene(doc, "scenes/main.scene.json").isLeft)
    assert(SceneEdits.instanceScene(doc, "scenes/missing.scene.json").isLeft)
  }

  test("overrides of nodes inside an instance are saved and undone") {
    val (_, doc) = openMain()
    val sprite = node(doc, "Coin1/Sprite")
    roundTrip(doc) {
      doc.execute(SetProperty(doc, sprite, "visible", false))
    }
    assert(doc.text.contains("\"name\": \"Sprite\", \"parent\": \"Coin1\", \"props\": {\n      \"visible\": false"))
  }

  test("groups") {
    val (_, doc) = openMain()
    val counter = node(doc, "Counter")
    roundTrip(doc) {
      assert(SceneEdits.addToGroup(doc, counter, "scoring").isRight)
    }
    assert(doc.text.contains("\"groups\": [\"scoring\"]"))
    assert(SceneEdits.addToGroup(doc, counter, "scoring").isLeft)
    roundTrip(doc) {
      assert(SceneEdits.removeFromGroup(doc, node(doc, "Player"), "players").isRight)
    }
  }

  test("connect a signal to a compatible slot, and disconnect") {
    val (_, doc) = openMain()
    val counter = node(doc, "Counter")
    val player = node(doc, "Player")
    // A signal with a value goes to slots with or without a parameter; one
    // without, only to slots without.
    assert(Connections.compatibleSlots(doc, counter, "bumped", counter).map(_.name).toSet.contains("take"))
    assert(!Connections.compatibleSlots(doc, player, "visibilityChanged", counter).map(_.name).contains("take"))
    roundTrip(doc) {
      assert(SceneEdits.connect(doc, SlotConnection(counter, "bumped", player, "hide")).isRight)
    }
    assert(doc.text.contains("\"from\": \"Counter\", \"signal\": \"bumped\", \"to\": \"Player\", \"slot\": \"hide\""))
    assert(SceneEdits.connect(doc, SlotConnection(counter, "bumped", player, "hide")).isLeft)
    val clock = node(doc, "Clock")
    roundTrip(doc) {
      assert(SceneEdits.disconnect(doc, SlotConnection(clock, "timeout", counter, "bump")).isRight)
    }
    assert(!doc.text.contains("\"slot\": \"bump\""))
  }

  test("a batch of edits is one step, and a redo stack is dropped by a new edit") {
    val (_, doc) = openMain()
    val player = node(doc, "Player")
    doc.execute(SetProperty(doc, player, "visible", false))
    doc.undo()
    assert(doc.history.canRedo)
    doc.execute(SetProperty(doc, player, "zIndex", 3))
    assert(!doc.history.canRedo)
    // Undoing the new edit is back at the saved state.
    doc.undo()
    assert(!doc.isDirty)
  }
}
