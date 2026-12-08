package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit.dump
import sgl.editor.QaKit._
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Adversarial checks of saving, files, play, the inspector's model and the
  * viewport's model.
  */
class QaModelSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  private def prop(doc: SceneDocument, n: Node, name: String): Property[Node, Any] =
    Properties.find(doc.registry, n, name).getOrElse(fail(s"no property $name"))

  private def headlessTree(m: EditorModel)(loader: SceneLoader): SceneTree =
    new SceneTree(TreeHost.headless(m.viewportSize, loader), TreeMode.Run)

  // ---------------------------------------------------------------------------
  // Saving.

  test("every scene of the kit saves to text that opens back to the same tree and text") {
    val m = model()
    m.sceneFiles.foreach { path =>
      val doc = open(m, path)
      val text = doc.text
      m.files.writeText("copy/" + path, text)
      val again = open(model(m.files), "copy/" + path)
      assert(dump(again) === dump(doc), path)
      assert(again.text.replace("copy/", "") === text.replace("copy/", ""), path)
    }
  }

  ignore("KNOWN BUG: Save As with an empty name is refused, not written to a hidden '.scene.json'") {
    val m = model()
    val doc = m.newScene()
    assert(SceneEdits.addNode(doc, "Node2D").isRight)
    val result = m.saveAs(doc, "")
    assert(result.isLeft, s"saved to '${doc.path}'")
    assert(!m.files.exists(".scene.json"))
  }

  ignore("KNOWN BUG: Save As does not silently overwrite a scene of the project that is not open") {
    val m = model()
    val coin = m.files.readText("scenes/coin.scene.json")
    val doc = m.newScene()
    assert(SceneEdits.addNode(doc, "Control").isRight)
    // Godot asks first; the model has no way to ask, so it must refuse.
    val result = m.saveAs(doc, "scenes/coin.scene.json")
    assert(result.isLeft)
    assert(m.files.readText("scenes/coin.scene.json") === coin)
  }

  ignore("KNOWN BUG: a scene with unsaved changes that changes on disk is flagged, not silently overwritten at the next save") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    doc.execute(SetProperty(doc, node(doc, "Box"), "rotation", 1f))
    m.files.writeText("scenes/wired.scene.json", QaKit.Wired.replace("\"Box\"", "\"Crate\""))
    val linesBefore = m.log.lines.size
    m.pollFiles()
    val said = m.log.lines.drop(linesBefore)
    assert(said.exists(l => l.level != LogLevel.Info && l.text.contains("scenes/wired.scene.json")),
      s"nothing said about the conflict: ${said.mkString("; ")}")
  }

  test("a scene deleted on disk while open: no error, the tab stays, Save writes it again") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    m.files.delete("scenes/wired.scene.json")
    assert(m.pollFiles().contains("scenes/wired.scene.json"))
    assert(m.documents.contains(doc))
    assert(m.save(doc).isRight)
    assert(m.files.exists("scenes/wired.scene.json"))
  }

  test("a clean scene changed on disk is reloaded; Save All skips clean and unnamed scenes") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    m.files.writeText("scenes/wired.scene.json", QaKit.Wired.replace("\"Box\"", "\"Crate\""))
    m.pollFiles()
    val fresh = m.current.get
    assert(fresh ne doc)
    assert(fresh.nodeAt("Crate").isDefined)
    val unnamed = m.newScene()
    assert(SceneEdits.addNode(unnamed, "Node2D").isRight)
    assert(m.saveAll().isEmpty)
    assert(unnamed.isDirty)
  }

  test("Save As to a path outside the project is an error, not a crash, and the scene keeps its path") {
    val dir = java.nio.file.Files.createTempDirectory("qa-editor")
    val files = new sgl.editor.project.JvmProjectFiles(dir)
    EditorTestKit.files().list().foreach(p => files.writeText(p, EditorTestKit.files().readText(p).get))
    val m = model(files)
    val doc = open(m, "scenes/main.scene.json")
    val result = m.saveAs(doc, "../escaped")
    assert(result.isLeft)
    assert(doc.path === "scenes/main.scene.json")
    assert(!java.nio.file.Files.exists(dir.getParent.resolve("escaped.scene.json")))
  }

  // ---------------------------------------------------------------------------
  // The session file.

  test("a session file that is not JSON, or of the wrong shape, is ignored") {
    val m = model()
    m.files.writeText(Session.Path, "{not json")
    assert(Session.load(m.files).isEmpty)
    val odd = Session.fromJson(Json.parse("""{"openScenes": [1, "a", null], "active": "x", "views": {"a": {"pan": 3}}, "layout": 4}"""))
    assert(odd.openScenes === Vector("a"))
    assert(odd.active === 0)
    assert(odd.views.isEmpty)
  }

  test("a restored view with an absurd zoom is brought back in range") {
    val c = new ViewCamera()
    c.restore(ViewState(Vec2(0, 0), 0f))
    assert(c.zoom === ViewCamera.MinZoom)
    c.restore(ViewState(Vec2(0, 0), 1e9f))
    assert(c.zoom === ViewCamera.MaxZoom)
    c.restore(ViewState(Vec2(0, 0), -3f))
    assert(c.zoom === ViewCamera.MinZoom)
  }

  // ---------------------------------------------------------------------------
  // Play.

  test("a node that throws in ready: the error is in the Output, nothing escapes, the scene is untouched") {
    val m = model()
    val doc = open(m, "scenes/notready.scene.json")
    val text = doc.text
    val result =
      try m.play.start("scenes/notready.scene.json", headlessTree(m))
      catch { case e: Throwable => fail(s"escaped: $e") }
    result.foreach(_ => (0 until 3).foreach(_ => m.play.frame(1f / 60f)))
    assert(m.log.lines.exists(l => l.level == LogLevel.Error && l.text.contains("ready failed")), m.log.lines.mkString("\n"))
    m.play.stop()
    assert(doc.text === text)
  }

  test("a slot that throws pauses the game; Stop with a node that throws on exit; Play again runs") {
    val m = model()
    val session = m.play.start("scenes/explosive.scene.json", headlessTree(m)).fold(e => fail(e), identity)
    (0 until 20).foreach(_ => m.play.frame(1f / 60f))
    assert(session.paused)
    assert(session.error.exists(_.contains("slot exploded")), session.error)
    m.play.stop()
    assert(!m.play.isRunning)
    assert(m.log.lines.exists(_.text.contains("exit exploded")))
    val again = m.play.start("scenes/explosive.scene.json", headlessTree(m)).fold(e => fail(e), identity)
    assert(!again.paused && again.error.isEmpty)
    m.play.frame(1f / 60f)
    assert(again.frames === 1L)
    m.play.stop()
  }

  test("the running game changing its nodes, groups and connections leaves the document alone") {
    val m = model()
    val doc = open(m, "scenes/wired.scene.json")
    val text = doc.text
    val session = m.play.start("scenes/wired.scene.json", headlessTree(m)).fold(e => fail(e), identity)
    m.play.frame(1f / 60f)
    val live = session.tree.currentScene.get
    live.getNode[Node]("Counter").removeFromGroup("a")
    live.getNode[Node]("Box").name = "Renamed"
    live.getNode[Node]("Clock").queueFree()
    m.play.frame(1f / 60f)
    m.play.stop()
    assert(doc.text === text)
    assert(!doc.isDirty)
  }

  // ---------------------------------------------------------------------------
  // The inspector's model.

  ignore("KNOWN BUG: a node inside an instance has no revert arrow for what its scene sets, and revert gives the scene's value") {
    val (_, doc) = EditorTestKit.openMain(model())
    val sprite = node(doc, "Coin1/Sprite")
    val texture = prop(doc, sprite, "texture")
    val text = doc.text
    assert(Inspection.isDefault(doc.registry, sprite, texture), "the revert arrow shows for the coin's own texture")
    Inspection.revert(doc, Seq(sprite), texture)
    assert(doc.text === text, "revert wrote an override to an empty texture")
  }

  test("invalid input in the inspector: refused, nothing changes") {
    val (_, doc) = EditorTestKit.openMain(model())
    val player = node(doc, "Player")
    val text = doc.text
    assert(Inspection.setText(doc, Seq(player), prop(doc, player, "position"), "[1, ").isLeft)
    assert(Inspection.setText(doc, Seq(player), prop(doc, player, "position"), "\"left\"").isLeft)
    assert(Inspection.setText(doc, Seq(player), prop(doc, player, "visible"), "3").isLeft)
    assert(Inspection.setResource(doc, Seq(player), prop(doc, player, "position"), "sprites/coin.png").isLeft)
    assert(doc.text === text)
    assert(!doc.isDirty)
  }

  test("several nodes of different types: the common properties, one undo step") {
    val (_, doc) = EditorTestKit.openMain(model())
    val nodes = Seq(node(doc, "Player"), node(doc, "Counter"), node(doc, "Coin1"))
    val sections = Inspection.sections(doc.registry, nodes)
    assert(sections.map(_.className).headOption.contains("Node2D"))
    Inspection.set(doc, nodes, prop(doc, nodes.head, "rotation"), 0.25f)
    assert(nodes.forall(_.asInstanceOf[Node2D].rotation == 0.25f))
    assert(doc.history.steps._2 === 1)
    doc.undo()
    assert(!doc.isDirty)
  }

  // ---------------------------------------------------------------------------
  // The viewport's model.

  private val Transformed: String =
    """{
      |  "format": 1,
      |  "resources": [{"id": 1, "type": "Texture", "path": "sprites/coin.png"}],
      |  "nodes": [
      |    {"name": "Root", "type": "Node2D"},
      |    {"name": "Parent", "type": "Node2D", "parent": ".", "props": {"position": [100, 100], "rotation": 1.5707964, "scale": [2, 2]}},
      |    {"name": "Child", "type": "Sprite2D", "parent": "Parent", "props": {"position": [10, 0], "texture": {"res": 1}}},
      |    {"name": "Layer", "type": "CanvasLayer", "parent": ".", "props": {"offset": [300, 0], "scale": [2, 2]}},
      |    {"name": "InLayer", "type": "Sprite2D", "parent": "Layer", "props": {"texture": {"res": 1}}}
      |  ]
      |}""".stripMargin

  private def transformed(): SceneDocument = {
    val m = model()
    m.files.writeText("scenes/transformed.scene.json", Transformed)
    open(m, "scenes/transformed.scene.json")
  }

  test("picking through a rotated, scaled parent and through a canvas layer") {
    val doc = transformed()
    val child = node(doc, "Parent/Child")
    // The child is at (100, 120) on the canvas, 64 by 64 pixels.
    assert(Picking.nodesAt(doc, Vec2(100, 120), 1f).headOption.contains(child))
    assert(Picking.nodesAt(doc, Vec2(128, 148), 1f).headOption.contains(child))
    assert(!Picking.nodesAt(doc, Vec2(136, 120), 1f).contains(child))
    val inLayer = node(doc, "Layer/InLayer")
    assert(Picking.nodesAt(doc, Vec2(330, 30), 1f).headOption.contains(inLayer))
    assert(!Picking.nodesAt(doc, Vec2(0, 0), 1f).contains(inLayer))
  }

  test("a drag in a scaled canvas layer follows the mouse on the canvas") {
    val doc = transformed()
    val inLayer = node(doc, "Layer/InLayer").asInstanceOf[Node2D]
    val drag = new TransformDrag(doc, Handle.FreeMove, Seq(inLayer), Vec2(300, 0), Vec2(300, 0))
    drag.update(Vec2(320, 0))
    assert(inLayer.position === Vec2(10, 0))
    assert(Picking.pivot(Seq(inLayer)).contains(Vec2(320, 0)))
    drag.cancel()
    assert(inLayer.position === Vec2(0, 0))
    assert(drag.finish().isEmpty, "a cancelled drag makes no step")
  }

  test("zoom stays within its bounds, and toWorld undoes toScreen at the extremes") {
    val c = new ViewCamera(Vec2(13, 17), 1f)
    (0 until 200).foreach(_ => c.zoomAt(Vec2(50, 50), 1.1f))
    assert(c.zoom === ViewCamera.MaxZoom)
    assert((c.toWorld(c.toScreen(Vec2(3, 4))) - Vec2(3, 4)).norm < 1e-3f)
    (0 until 400).foreach(_ => c.zoomAt(Vec2(50, 50), 1f / 1.1f))
    assert(c.zoom === ViewCamera.MinZoom)
    assert((c.toWorld(c.toScreen(Vec2(3000, -4000))) - Vec2(3000, -4000)).norm < 1f)
  }

  ignore("KNOWN BUG: a child selected before its parent moves once with it, not twice") {
    val doc = open(model(), "scenes/wired.scene.json")
    val box = node(doc, "Box").asInstanceOf[Node2D]
    val inner = node(doc, "Box/Inner").asInstanceOf[Node2D]
    val drag = new TransformDrag(doc, Handle.FreeMove, Seq(inner, box), inner.globalPosition, Vec2(0, 0))
    drag.update(Vec2(10, 0))
    assert(box.globalPosition === Vec2(60, 0))
    assert(inner.globalPosition === Vec2(65, 5), "the child moved twice")
  }

  ignore("KNOWN BUG: a parent and its child scaled together: the child is scaled once, by its parent") {
    val doc = open(model(), "scenes/wired.scene.json")
    val box = node(doc, "Box").asInstanceOf[Node2D]
    val inner = node(doc, "Box/Inner").asInstanceOf[Node2D]
    val drag = new TransformDrag(doc, Handle.ScaleBoth, Seq(box, inner), box.globalPosition, Vec2(60, 0))
    drag.update(Vec2(70, 0))
    assert(box.scale === Vec2(2, 2))
    assert(inner.scale === Vec2(1, 1), "the child is scaled by itself and by its parent")
  }

  ignore("KNOWN BUG: with snap on, a click on a node without moving the mouse does not move it") {
    val doc = open(model(), "scenes/wired.scene.json")
    val inner = node(doc, "Box/Inner").asInstanceOf[Node2D]
    // Inner is at (55, 5), off the grid of 8.
    val at = inner.globalPosition
    val drag = new TransformDrag(doc, Handle.FreeMove, Seq(inner), at, at)
    drag.update(at, snap = 8f)
    assert(drag.finish().isEmpty, s"moved to ${inner.globalPosition}")
    assert(!doc.isDirty)
  }
}
