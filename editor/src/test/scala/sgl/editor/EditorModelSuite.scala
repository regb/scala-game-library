package sgl.editor

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.EditorTestKit._
import sgl.editor.model._
import sgl.editor.project.{FileWatcher, InMemoryProjectFiles, ProjectFiles}
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Color

class EditorModelSuite extends AnyFunSuite {

  private def node(doc: SceneDocument, path: String): Node = doc.nodeAt(path).getOrElse(fail(s"no node $path"))

  private def prop(doc: SceneDocument, n: Node, name: String): Property[Node, Any] =
    Properties.find(doc.registry, n, name).getOrElse(fail(s"no property $name"))

  // ---------------------------------------------------------------------------
  // Files and documents.

  test("save writes what the engine packs, to the project, and marks clean") {
    val (m, doc) = openMain()
    doc.execute(SetProperty(doc, node(doc, "Player"), "rotation", 0.5f))
    assert(doc.isDirty)
    assert(m.save(doc).isRight)
    assert(!doc.isDirty)
    assert(m.files.readText("scenes/main.scene.json").contains(doc.text))
    assert(doc.text.contains("\"rotation\": 0.5"))
    // Opened again, it is the same.
    val m2 = new EditorModel(m.files, TestTypes.registry, resources, Vec2(480, 720), "scenes/main.scene.json")
    assert(m2.open("scenes/main.scene.json").map(_.text) === Right(doc.text))
  }

  test("new scene: a root, Save As with the extension, then tabs and close") {
    val m = model()
    val doc = m.newScene()
    assert(doc.root.isEmpty && !doc.isDirty)
    assert(SceneEdits.addNode(doc, "Node2D").isRight)
    assert(doc.root.map(_.name).contains("Node2D"))
    assert(SceneEdits.addNode(doc, "Sprite2D").isRight)
    assert(doc.isDirty)
    assert(m.save(doc).isLeft)
    assert(m.saveAs(doc, "scenes/level").isRight)
    assert(doc.path === "scenes/level.scene.json")
    assert(m.files.exists("scenes/level.scene.json"))
    assert(m.sceneFiles.contains("scenes/level.scene.json"))
    assert(doc.title === "level")
    val main = m.open("scenes/main.scene.json").toOption.get
    assert(m.documents.size === 2 && m.current.contains(main))
    assert(m.open("scenes/level.scene.json").toOption.contains(doc))
    assert(m.current.contains(doc))
    m.close(doc)
    assert(m.documents === Vector(main))
    assert(m.open("scenes/missing.scene.json").isLeft)
    assert(m.log.lines.exists(_.level == LogLevel.Error))
  }

  test("files changed on disk: polled, and a clean open scene is reloaded") {
    val (m, doc) = openMain()
    assert(m.pollFiles().isEmpty)
    m.files.writeText("scenes/main.scene.json", Main.replace("\"waitTime\": 0.5", "\"waitTime\": 2"))
    m.files.writeText("sprites/new.png", "png")
    assert(m.pollFiles() === Set("scenes/main.scene.json", "sprites/new.png"))
    val reloaded = m.current.get
    assert(reloaded ne doc)
    assert(node(reloaded, "Clock").asInstanceOf[Timer].waitTime === 2f)
    // Files the editor writes itself are not changes.
    assert(m.save(reloaded).isRight)
    assert(m.pollFiles().isEmpty)
  }

  test("the in-memory and folder files: list, hidden files, rename, delete") {
    val files = new InMemoryProjectFiles(Map("a/b.txt" -> "x", ".sgl-editor/session.json" -> "{}"))
    assert(files.list() === Vector("a/b.txt"))
    files.rename("a/b.txt", "c.txt")
    assert(files.readText("res://c.txt").contains("x"))
    files.delete("c.txt")
    assert(files.list().isEmpty)
    val watcher = new FileWatcher(files)
    files.writeText("d.txt", "y")
    assert(watcher.poll() === Set("d.txt"))
    assert(ProjectFiles.resourceKind("sprites/a.PNG").contains("Texture"))
    assert(ProjectFiles.parentOf("a/b/c.png") === "a/b")

    val dir = java.nio.file.Files.createTempDirectory("sgl-editor-files")
    val disk = new sgl.editor.project.JvmProjectFiles(dir)
    disk.writeText("scenes/x.scene.json", "{}")
    assert(disk.list() === Vector("scenes/x.scene.json"))
    assert(disk.readText("scenes/x.scene.json").contains("{}"))
    assert(disk.stamp("scenes/x.scene.json") > 0)
    assertThrows[IllegalArgumentException](disk.readText("../outside"))
  }

  test("the session is written in the project and read back") {
    val files = new InMemoryProjectFiles()
    val session = Session(Vector("scenes/main.scene.json", "scenes/coin.scene.json"), 1,
      Some(Json.obj("row" -> Json.Num(0.2))), Map("scenes/main.scene.json" -> ViewState(Vec2(10, -4), 2f)))
    Session.save(files, session)
    assert(files.list().isEmpty, "hidden from the file dock")
    assert(Session.load(files) === Some(session))
    files.writeText(Session.Path, "not json")
    assert(Session.load(files).isEmpty)
  }

  // ---------------------------------------------------------------------------
  // Inspector.

  test("sections: the most derived class first, by category") {
    val (_, doc) = openMain()
    val sections = Inspection.sections(doc.registry, Seq(node(doc, "Player")))
    assert(sections.map(_.className) === Vector("Sprite2D", "Node2D", "CanvasItem", "Node"))
    assert(sections(1).groups.head._2.map(_.name).take(3) === Vector("position", "rotation", "scale"))
    // Common to a Sprite2D and a Timer: what Node has.
    assert(Inspection.sections(doc.registry, Seq(node(doc, "Player"), node(doc, "Clock"))).map(_.className) === Vector("Node"))
    assert(Inspection.label("processMode") === "Process Mode")
    assert(Inspection.label("zIndex") === "Z Index")
  }

  test("an edit of each kind of property, through its codec, undone") {
    val (_, doc) = openMain()
    val player = node(doc, "Player").asInstanceOf[Sprite2D]
    val label = node(doc, "Hud/Score").asInstanceOf[Label]
    val counter = node(doc, "Counter").asInstanceOf[Counter]
    def edit(n: Node, name: String, json: Json)(check: => Boolean): Unit = {
      val p = prop(doc, n, name)
      assert(p.kind != null)
      val before = doc.text
      assert(Inspection.setJson(doc, Seq(n), p, json) === Right(()), name)
      assert(check, name)
      doc.undo()
      assert(doc.text === before, name)
      doc.redo()
      assert(check, name)
    }
    edit(player, "visible", Json.Bool(false))(!player.visible)                                    // Bool
    edit(player, "zIndex", Json.Num(5))(player.zIndex == 5)                                       // Integer
    edit(player, "rotation", Json.Num(1.5))(player.rotation == 1.5f)                              // Number
    edit(label, "text", Json.Str("Score: 3"))(label.text == "Score: 3")                           // Text
    edit(player, "position", Json.arr(Json.Num(1), Json.Num(2)))(player.position == Vec2(1, 2))  // Vec2
    edit(player, "modulate", Json.arr(Json.Num(1), Json.Num(0), Json.Num(0), Json.Num(1)))(player.modulate == Color(1f, 0f, 0f, 1f)) // Color
    edit(player, "processMode", Json.Str("Always"))(player.processMode == ProcessMode.Always)    // Enum
    edit(counter, "step", Json.Num(4))(counter.step == 4)
    // Resource: set from a path, cleared.
    val texture = prop(doc, player, "texture")
    assert(Inspection.resourceKind(texture.kind) === Some(("Texture", true)))
    assert(Inspection.setResource(doc, Seq(player), texture, "sprites/coin.png") === Right(()))
    assert(Inspection.resourcePath(player, texture) === "sprites/coin.png")
    assert(Inspection.setResource(doc, Seq(player), texture, "") === Right(()))
    assert(player.texture.isEmpty)
    doc.undo(); doc.undo()
    assert(Inspection.resourcePath(player, texture) === "sprites/player.png")
    // A wrong value is refused and changes nothing.
    val steps = doc.history.steps._2
    assert(Inspection.setJson(doc, Seq(player), prop(doc, player, "position"), Json.Str("left")).isLeft)
    assert(doc.history.steps._2 === steps)
  }

  test("node paths, lists as JSON text, revert to default, and several nodes at once") {
    val m = model()
    m.files.writeText("scenes/t.scene.json",
      """{"format": 1, "nodes": [{"name": "T", "type": "Node2D"}, {"name": "Thrower", "type": "sgl.editor.Thrower", "parent": "."},
        |{"name": "Shape", "type": "Polygon2D", "parent": "."}]}""".stripMargin)
    val doc = m.open("scenes/t.scene.json").toOption.get
    val thrower = node(doc, "Thrower").asInstanceOf[Thrower]
    val shape = node(doc, "Shape").asInstanceOf[Polygon2D]
    val target = prop(doc, thrower, "target")
    assert(target.kind === PropertyKind.NodePath)
    assert(Inspection.set(doc, Seq(thrower), target, NodePath(thrower.getPathTo(shape))) === ())
    assert(thrower.target.resolve[Polygon2D](thrower).contains(shape))
    val polygon = prop(doc, shape, "polygon")
    assert(polygon.kind === PropertyKind.List(PropertyKind.Vec2))
    assert(Inspection.setText(doc, Seq(shape), polygon, "[[0, 0], [10, 0], [10, 10]]") === Right(()))
    assert(shape.polygon.size === 3)
    assert(Inspection.setText(doc, Seq(shape), polygon, "[[0").isLeft)
    // Revert.
    val rotation = prop(doc, shape, "rotation")
    Inspection.set(doc, Seq(shape), rotation, 2f)
    assert(!Inspection.isDefault(doc.registry, shape, rotation))
    Inspection.revert(doc, Seq(shape), rotation)
    assert(shape.rotation === 0f)
    assert(Inspection.isDefault(doc.registry, shape, rotation))
    // Two nodes at once, one undo step.
    val visible = prop(doc, shape, "visible")
    val steps = doc.history.steps._2
    Inspection.set(doc, Seq(shape, thrower), visible, false)
    assert(!shape.visible && !thrower.visible)
    assert(doc.history.steps._2 === steps + 1)
    assert(Inspection.sameOnAll(Seq(shape, thrower), visible))
    doc.undo()
    assert(shape.visible && thrower.visible)
  }

  // ---------------------------------------------------------------------------
  // Viewport.

  test("the camera zooms at the cursor and frames a rectangle") {
    val camera = new ViewCamera(Vec2(0, 0), 1f)
    camera.zoomAt(Vec2(100, 50), 2f)
    assert(camera.toScreen(Vec2(100, 50)) === Vec2(100, 50))
    assert(camera.zoom === 2f)
    camera.frame(Rect2(0, 0, 480, 720), Vec2(800, 600))
    val center = camera.toScreen(Vec2(240, 360))
    assert((center - Vec2(400, 300)).norm < 0.01f)
  }

  test("picking the item under a point selects what the scene owns, top first") {
    val (_, doc) = openMain()
    // The player's texture is 32 by 32, centered on (10, 20).
    assert(Picking.nodesAt(doc, Vec2(0, 30), 4f).headOption.contains(node(doc, "Player")))
    // The gun has no bounds: picked near its origin, over the player.
    assert(Picking.nodesAt(doc, Vec2(14, 21), 4f).headOption.contains(node(doc, "Player/Gun")))
    // The coin's sprite is inside an instance: the instance is picked.
    assert(Picking.nodesAt(doc, Vec2(100, 0), 4f).headOption.contains(node(doc, "Coin1")))
    assert(Picking.nodesAt(doc, Vec2(300, 300), 4f).isEmpty)
    assert(Picking.nodesIn(doc, Rect2(0, 0, 50, 50)).contains(node(doc, "Player")))
    assert(Picking.bounds(Seq(node(doc, "Player"))).contains(Rect2(-6, 4, 32, 32)))
  }

  test("a drag of the gizmo is one undo step, along an axis, snapped") {
    val (_, doc) = openMain()
    val player = node(doc, "Player").asInstanceOf[Node2D]
    val gun = node(doc, "Player/Gun").asInstanceOf[Node2D]
    val before = doc.text
    val drag = new TransformDrag(doc, Handle.MoveX, Seq(player), Vec2(10, 20), Vec2(10, 20))
    drag.update(Vec2(20, 30))
    drag.update(Vec2(33, 70), snap = 8f)
    assert(player.position === Vec2(32, 20))
    assert(gun.globalPosition === Vec2(37, 20))
    assert(drag.finish().isDefined)
    assert(doc.history.steps._2 === 1)
    doc.undo()
    assert(doc.text === before)
    // Rotation around the pivot, and scale on one axis.
    val rotate = new TransformDrag(doc, Handle.Rotate, Seq(player), Vec2(10, 20), Vec2(20, 20))
    rotate.update(Vec2(10, 30))
    assert(math.abs(player.rotation - math.Pi / 2).toFloat < 1e-3f)
    rotate.finish()
    val scale = new TransformDrag(doc, Handle.ScaleX, Seq(gun), gun.globalPosition, gun.globalPosition + Vec2(0, 10))
    scale.update(gun.globalPosition + Vec2(0, 20))
    assert(math.abs(gun.scale.x - 2f) < 1e-3f && gun.scale.y === 1f)
    scale.cancel()
    assert(gun.scale === Vec2(1, 1))
    // Arrow keys.
    assert(Nudge(doc, Seq(player), Vec2(1, 0)).isDefined)
    assert(player.position === Vec2(11, 20))
  }

  // ---------------------------------------------------------------------------
  // Play.

  private def headlessTree(m: EditorModel)(loader: SceneLoader): SceneTree =
    new SceneTree(TreeHost.headless(m.viewportSize, loader), TreeMode.Run)

  test("play runs the scenes as edited, unsaved; stop leaves the documents as they were") {
    val (m, doc) = openMain()
    doc.execute(SetProperty(doc, node(doc, "Clock"), "autostart", true))
    doc.execute(SetProperty(doc, node(doc, "Clock"), "waitTime", 0.1f))
    val text = doc.text
    val session = m.play.start(m.mainScene, headlessTree(m)).toOption.get
    (0 until 30).foreach(_ => session.frame(1f / 60f))
    val running = session.tree.currentScene.get
    assert(running ne doc.root.get)
    val counter = running.getNode[Counter]("Counter")
    assert(counter.frames > 20)
    assert(counter.count >= 3, "the connection runs, with the unsaved autostart")
    // In edit mode, the document's nodes did not run.
    assert(node(doc, "Counter").asInstanceOf[Counter].frames === 0)
    // A live edit, Godot's remote inspector: on the running node only.
    running.getNode[Node2D]("Player").position = Vec2(99, 99)
    // Pause and step.
    m.play.togglePause()
    val frames = session.frames
    session.frame(1f / 60f)
    assert(session.frames === frames)
    session.step(1f / 60f)
    assert(session.frames === frames + 1)
    m.play.stop()
    assert(!m.play.isRunning)
    assert(doc.text === text)
    assert(node(doc, "Player").asInstanceOf[Node2D].position === Vec2(10, 20))
    assert(m.files.readText("scenes/main.scene.json").contains(Main))
  }

  test("an exception in game code pauses the game and names the node") {
    val m = model()
    val session = m.play.start("scenes/broken.scene.json", headlessTree(m)).toOption.get
    (0 until 10).foreach(_ => session.frame(1f / 60f))
    assert(session.paused)
    val error = session.error.getOrElse(fail("no error"))
    assert(error.contains("boom"))
    assert(error.contains("/root/Broken/Thrower"), error)
    assert(m.log.lines.exists(l => l.level == LogLevel.Error && l.text.contains("boom")))
    val frames = session.frames
    session.frame(1f / 60f)
    assert(session.frames === frames)
    m.play.stop()
  }

  test("a game that quits stops Play, not the editor") {
    val m = model()
    m.files.writeText("scenes/quit.scene.json", """{"format": 1, "nodes": [{"name": "Q", "type": "sgl.editor.Quitter"}]}""")
    assert(m.play.start("scenes/quit.scene.json", headlessTree(m)).isRight)
    (0 until 3).foreach(_ => m.play.frame(1f / 60f))
    assert(!m.play.isRunning)
    assert(m.log.lines.exists(_.text.contains("exit code 3")))
  }

  test("a property the type no longer has is a warning in the Output, and the scene opens") {
    val m = model()
    m.files.writeText("scenes/old.scene.json", """{"format": 1, "nodes": [{"name": "N", "type": "Node2D", "props": {"gone": 1}}]}""")
    val doc = m.open("scenes/old.scene.json")
    assert(doc.isRight, doc)
    assert(m.log.lines.exists(l => l.level == LogLevel.Warning && l.text.contains("gone")), m.log.lines.mkString("\n"))
  }

  test("a scene that cannot run says why") {
    val m = model()
    assert(m.play.start("scenes/missing.scene.json", headlessTree(m)).isLeft)
    assert(!m.play.isRunning)
  }
}
