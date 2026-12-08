package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit.dump
import sgl.editor.QaKit._
import sgl.editor.model._
import sgl.editor.ui.{NodePanel, OutputPanel}
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The Godot features added to the Scene dock and the docks: each command
  * undoes to the exact text the scene had, and what it makes saves and opens
  * back the same.
  */
class FeaturesSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  /** The edit, then undo: the text is back; redo gives the same text again. */
  private def undoesExactly(doc: SceneDocument)(edit: => Unit): String = {
    val text = doc.text
    edit
    val after = doc.text
    assert(after != text, "the edit changed nothing")
    assert(doc.undo().isDefined)
    assert(doc.text === text)
    assert(doc.redo().isDefined)
    assert(doc.text === after)
    after
  }

  private def savesAndOpensBack(m: EditorModel, doc: SceneDocument, path: String): Unit = {
    assert(m.saveAs(doc, path, overwrite = true).isRight, m.log.lines.mkString("\n"))
    assert(reopened(m.files, path) === dump(doc))
  }

  test("Change Type: the children, the name, the groups, the common values stay; undo is exact") {
    val (m, doc) = EditorTestKit.openMain(model())
    undoesExactly(doc) {
      assert(SceneEdits.changeType(doc, node(doc, "Player"), "Node2D").isRight)
    }
    val player = node(doc, "Player")
    assert(player.getClass === classOf[Node2D])
    assert(player.asInstanceOf[Node2D].position === Vec2(10, 20))
    assert(player.persistentGroups === Vector("players"))
    assert(node(doc, "Player/Gun").owner.contains(doc.root.get))
    assert(doc.root.get.children.map(_.name).indexOf("Player") === 0)
    savesAndOpensBack(m, doc, "scenes/changed.scene.json")
  }

  test("Change Type: the connections the new type cannot take are dropped, and come back with undo") {
    val (_, doc) = EditorTestKit.openMain(model())
    val text = doc.text
    val (_, lost) = SceneEdits.changeType(doc, node(doc, "Counter"), "Node2D").fold(e => fail(e), identity)
    assert(lost.exists(_.contains("bump")))
    assert(!doc.text.contains("\"slot\": \"bump\""))
    doc.undo()
    assert(doc.text === text)
    // Of the root, of an instance, of a node of an instance: refused or fine.
    assert(SceneEdits.changeType(doc, node(doc, "Coin1"), "Node2D").isLeft)
    assert(SceneEdits.changeType(doc, node(doc, "Coin1/Timer"), "Node").isLeft)
    undoesExactly(doc)(assert(SceneEdits.changeType(doc, doc.root.get, "Node").isRight))
  }

  test("Make Scene Root: the node becomes the root, the old root its last child; undo is exact") {
    val (m, doc) = EditorTestKit.openMain(model())
    undoesExactly(doc) {
      assert(SceneEdits.makeRoot(doc, node(doc, "Hud")).isRight)
    }
    assert(doc.root.get.name === "Hud")
    assert(doc.root.get.children.map(_.name) === Vector("Score", "Main"))
    assert(node(doc, "Main/Player").owner.contains(doc.root.get))
    assert(node(doc, "Main/Coin1/Sprite").owner.exists(_.name == "Coin1"))
    savesAndOpensBack(m, doc, "scenes/hud.scene.json")
    assert(SceneEdits.makeRoot(doc, doc.root.get).isLeft)
    assert(SceneEdits.makeRoot(doc, node(doc, "Main/Coin1")).isLeft)
  }

  test("Reparent to New Node: the nodes under a new one, where the first was, in place on screen; undo is exact") {
    val (m, doc) = EditorTestKit.openMain(model())
    val player = node(doc, "Player").asInstanceOf[Node2D]
    val global = player.globalPosition
    undoesExactly(doc) {
      assert(SceneEdits.reparentToNew(doc, Seq(node(doc, "Coin1"), player), "Node2D").isRight)
      assert(doc.selection === Vector(node(doc, "Node2D")))
    }
    val made = node(doc, "Node2D")
    assert(made.children.map(_.name) === Vector("Player", "Coin1"))
    assert(doc.root.get.children.indexOf(made) === 0)
    assert(node(doc, "Node2D/Player").asInstanceOf[Node2D].globalPosition === global)
    savesAndOpensBack(m, doc, "scenes/reparented.scene.json")
    assert(SceneEdits.reparentToNew(doc, Seq(node(doc, "Node2D/Coin1/Timer")), "Node").isLeft)
  }

  test("Make Local: the instance's nodes and connections are the scene's own, saved in full; undo is exact") {
    val (m, doc) = EditorTestKit.openMain(model())
    val wired = SceneEdits.instanceScene(doc, "scenes/wired.scene.json").fold(e => fail(e), identity)
    assert(m.save(doc).isRight)
    undoesExactly(doc) {
      assert(SceneEdits.makeLocal(doc, wired).isRight)
    }
    assert(wired.sceneFilePath === "")
    assert(node(doc, "Wired/Clock").owner.contains(doc.root.get))
    assert(!doc.isForeign(node(doc, "Wired/Clock")))
    assert(doc.text.contains("\"from\": \"Wired/Clock\", \"signal\": \"timeout\", \"to\": \"Wired/Counter\""))
    savesAndOpensBack(m, doc, "scenes/local.scene.json")
    assert(SceneEdits.makeLocal(doc, node(doc, "Player")).isLeft)
  }

  test("Copy and Paste: copies under the node chosen, instances as instances; undo is exact; paste again") {
    val (m, doc) = EditorTestKit.openMain(model())
    val clip = SceneEdits.copy(doc, Seq(node(doc, "Player"), node(doc, "Coin1"))).fold(e => fail(e), identity)
    val hud = node(doc, "Hud")
    undoesExactly(doc) {
      assert(SceneEdits.paste(doc, clip, Some(hud)).isRight)
    }
    assert(hud.children.map(_.name) === Vector("Score", "Player", "Coin1"))
    assert(node(doc, "Hud/Coin1").sceneFilePath === "scenes/coin.scene.json")
    assert(doc.isInstance(node(doc, "Hud/Coin1")))
    assert(node(doc, "Hud/Coin1/Sprite").owner.exists(_ eq node(doc, "Hud/Coin1")))
    assert(node(doc, "Hud/Player/Gun").owner.contains(doc.root.get))
    assert(node(doc, "Hud/Coin1").asInstanceOf[Node2D].position === Vec2(100, 0))
    assert(SceneEdits.paste(doc, clip, Some(hud)).isRight)
    assert(hud.children.map(_.name) === Vector("Score", "Player", "Coin1", "Player2", "Coin2"))
    savesAndOpensBack(m, doc, "scenes/pasted.scene.json")
    // Into another scene.
    val coin = open(m, "scenes/coin.scene.json")
    assert(SceneEdits.paste(coin, clip.take(1), None).isRight)
    assert(coin.nodeAt("Player/Gun").isDefined)
  }

  test("Save Branch as Scene: the branch in its own file, an instance in its place; undo puts the branch back") {
    val (m, doc) = EditorTestKit.openMain(model())
    val text = doc.text
    val player = node(doc, "Player")
    val instance = m.saveBranchAsScene(doc, player, "scenes/hero").fold(e => fail(e), identity)
    assert(m.files.exists("scenes/hero.scene.json"))
    assert(instance.sceneFilePath === "scenes/hero.scene.json")
    assert(doc.isInstance(node(doc, "Player")))
    assert(node(doc, "Player/Gun").owner.exists(_ eq instance))
    assert(doc.root.get.children.indexOf(instance) === 0)
    val hero = open(model(m.files), "scenes/hero.scene.json")
    assert(hero.root.get.persistentGroups === Vector("players"))
    assert(hero.nodeAt("Gun").isDefined)
    doc.undo()
    assert(doc.text === text)
    assert(m.files.exists("scenes/hero.scene.json"), "the file stays, as in Godot")
    assert(m.saveBranchAsScene(doc, player, "scenes/hero").isLeft, "it exists")
    assert(m.saveBranchAsScene(doc, doc.root.get, "scenes/x").isLeft)
    assert(m.saveBranchAsScene(doc, node(doc, "Coin1"), "scenes/x").isLeft)
  }

  test("the Signals tab: the classes of the node, most derived first, each with its signals and their connections") {
    val (_, doc) = EditorTestKit.openMain(model())
    val rows = NodePanel.rows(doc, node(doc, "Clock"))
    val classes = rows.collect { case (NodePanel.Row.ClassHeader(name), _) => name }
    assert(classes === Vector("Timer", "Node"))
    val timeout = rows.indexWhere(_._1 == NodePanel.Row.SignalRow("timeout"))
    assert(timeout === 1)
    rows(timeout + 1)._1 match {
      case NodePanel.Row.ConnectionRow("timeout", c) => assert(c.to.name === "Counter" && c.slot === "bump")
      case other => fail(s"not the connection: $other")
    }
  }

  test("Anchors Preset: the anchors and offsets of a control set together, one step undone exactly") {
    val m = model()
    val doc = m.newScene()
    val panel = SceneEdits.addNode(doc, "Panel").fold(e => fail(e), identity)
    val label = SceneEdits.addNode(doc, "Label", Some(panel)).fold(e => fail(e), identity).asInstanceOf[Control]
    undoesExactly(doc) {
      Inspection.mutate(doc, Seq(label), Nil, "Anchors Preset Full Rect")(n => n.asInstanceOf[Control].setAnchorsAndOffsetsPreset(LayoutPreset.FullRect))
    }
    assert((label.anchorLeft, label.anchorTop, label.anchorRight, label.anchorBottom) === (0f, 0f, 1f, 1f))
    assert(doc.history.steps._2 === 3, "two nodes added, then one step for the preset")
    assert(sgl.editor.ui.InspectorPanel.AnchorPresets.contains("Full Rect"))
  }

  test("the Output filter: text, and levels") {
    val lines = Vector(LogLine(LogLevel.Info, "Saved a"), LogLine(LogLevel.Warning, "careful"), LogLine(LogLevel.Error, "Saved b failed"))
    assert(OutputPanel.shown(lines, "saved", LogLevel.values.toSet).map(_.text) === Vector("Saved a", "Saved b failed"))
    assert(OutputPanel.shown(lines, "", Set(LogLevel.Warning)).map(_.text) === Vector("careful"))
  }

  test("Open Recent: the scenes opened and saved, most recent first, kept in the session") {
    val m = model()
    open(m, "scenes/coin.scene.json")
    open(m, "scenes/main.scene.json")
    assert(m.recent.take(2) === Vector("scenes/main.scene.json", "scenes/coin.scene.json"))
    open(m, "scenes/coin.scene.json")
    assert(m.recent.head === "scenes/main.scene.json", "showing an open tab is not opening it")
    val s = Session(recent = m.recent)
    assert(Session.fromJson(s.toJson).recent === m.recent)
  }

  test("the viewport: an Area2D is framed by its shapes, a camera by its frame") {
    val m = model()
    m.files.writeText("scenes/area.scene.json",
      """{"format": 1, "nodes": [
        |  {"name": "R", "type": "Node2D"},
        |  {"name": "Area", "type": "Area2D", "parent": ".", "props": {"position": [100, 100]}},
        |  {"name": "Shape", "type": "CollisionShape2D", "parent": "Area", "props": {"position": [10, 0], "shape": {"type": "RectangleShape2D", "size": [20, 40]}}},
        |  {"name": "Cam", "type": "Camera2D", "parent": ".", "props": {"position": [50, 50]}}
        |]}""".stripMargin)
    val doc = open(m, "scenes/area.scene.json")
    val area = Picking.bounds(Seq(node(doc, "Area"))).getOrElse(fail("no bounds"))
    assert(area === Rect2(Vec2(100, 80), Vec2(20, 40)), area)
    val cam = Picking.bounds(Seq(node(doc, "Cam")), Vec2(480, 720)).getOrElse(fail("no bounds"))
    assert(cam === Rect2(Vec2(50 - 240, 50 - 360), Vec2(480, 720)))
    // Picked by its edge, not inside.
    assert(Picking.nodesAt(doc, Vec2(50 - 240, 0), 4f).contains(node(doc, "Cam")))
    assert(!Picking.nodesAt(doc, Vec2(60, 60), 4f).contains(node(doc, "Cam")))
    assert(Picking.nodesAt(doc, Vec2(50, 50), 4f).contains(node(doc, "Cam")))
  }
}
