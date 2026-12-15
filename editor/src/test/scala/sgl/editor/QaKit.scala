package sgl.editor

import scala.collection.mutable
import scala.util.Try

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.model._
import sgl.editor.project.{InMemoryProjectFiles, ProjectFiles}
import sgl.editor.gui.{Gui, GuiEvent}
import sgl.editor.ui.{EditorHost, EditorUi}
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Texture2D

/** A node that throws when it enters the tree, in `ready`. */
class ReadyThrower extends Node2D {
  override def ready(): Unit = throw new IllegalStateException("ready failed")
}

object ReadyThrower {
  given NodeType[ReadyThrower] = NodeType.derived
}

/** A node whose slot throws, and whose `exitTree` throws. */
class Exploder extends Node2D {
  @exported var explodeOnExit: Boolean = false
  @slot def explode(): Unit = throw new IllegalStateException("slot exploded")
  override def exitTree(): Unit = if(explodeOnExit) throw new IllegalStateException("exit exploded")
}

object Exploder {
  given NodeType[Exploder] = NodeType.derived
}

/** What the QA suites share: more scenes than [[EditorTestKit]], a model and
  * an interface driven headless.
  */
object QaKit {

  val registry: NodeRegistry =
    NodeTypes.builtin ++ NodeTypes.of[(Thrower, Counter, Pickup, Quitter, ReadyThrower, Exploder)]

  /** Groups, a unique name, two connections of one signal, a deferred one. */
  val Wired: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Wired", "type": "Node2D"},
      |    {"name": "Counter", "type": "sgl.editor.Counter", "parent": ".", "groups": ["a", "b", "c"]},
      |    {"name": "Clock", "type": "Timer", "parent": "."},
      |    {"name": "Player", "type": "Sprite2D", "parent": ".", "unique": true},
      |    {"name": "Box", "type": "Node2D", "parent": ".", "props": {"position": [50, 0]}},
      |    {"name": "Inner", "type": "Node2D", "parent": "Box", "props": {"position": [5, 5]}}
      |  ],
      |  "connections": [
      |    {"from": "Clock", "signal": "timeout", "to": "Counter", "slot": "bump"},
      |    {"from": "Clock", "signal": "timeout", "to": "Player", "slot": "hide"},
      |    {"from": "Counter", "signal": "bumped", "to": "Player", "slot": "show", "deferred": true}
      |  ]
      |}""".stripMargin

  /** A scene whose node throws in `ready`. */
  val NotReady: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "NotReady", "type": "Node2D"},
      |    {"name": "Bad", "type": "sgl.editor.ReadyThrower", "parent": "."}
      |  ]
      |}""".stripMargin

  /** A scene whose timer calls a slot that throws, and a node that throws
    * when it leaves the tree.
    */
  val Explosive: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Explosive", "type": "Node2D"},
      |    {"name": "Bomb", "type": "sgl.editor.Exploder", "parent": ".", "props": {"explodeOnExit": true}},
      |    {"name": "Fuse", "type": "Timer", "parent": ".", "props": {"waitTime": 0.05, "autostart": true}}
      |  ],
      |  "connections": [
      |    {"from": "Fuse", "signal": "timeout", "to": "Bomb", "slot": "explode"}
      |  ]
      |}""".stripMargin

  def files(): InMemoryProjectFiles = {
    val f = EditorTestKit.files()
    f.writeText("scenes/wired.scene.json", Wired)
    f.writeText("scenes/notready.scene.json", NotReady)
    f.writeText("scenes/explosive.scene.json", Explosive)
    f
  }

  def model(files: ProjectFiles = files()): EditorModel =
    new EditorModel(files, registry, EditorTestKit.resources, Vec2(480, 720), "scenes/main.scene.json")

  def open(m: EditorModel, path: String): SceneDocument =
    m.open(path).fold(e => throw new AssertionError(e), identity)

  /** Whether the scene can be packed, and the error if not. */
  def packs(doc: SceneDocument): Either[String, String] =
    Try(doc.text).toEither.left.map(_.getMessage)

  /** The tree of a scene file as a fresh model opens it. */
  def reopened(files: ProjectFiles, path: String): String = {
    val m = model(files)
    EditorTestKit.dump(open(m, path))
  }

  /** An interface without a window: the toolkit records, events are scripted. */
  final class Host(model: EditorModel) extends EditorHost {
    var quitCalled = false
    def editTexture: Texture2D = null.asInstanceOf[Texture2D]
    def gameTexture: Texture2D = null.asInstanceOf[Texture2D]
    def runScene(path: String): Unit = {
      val _ = model.play.start(path, loader => new SceneTree(TreeHost.headless(model.viewportSize, loader), TreeMode.Run))
    }
    def quit(): Unit = quitCalled = true
  }

  final class Driver(val model: EditorModel = QaKit.model()) {
    val gui = new Gui()
    val host = new Host(model)
    val ui = new EditorUi(gui, model, host)
    val problems: mutable.ArrayBuffer[String] = mutable.ArrayBuffer.empty[String]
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
    def move(p: Vec2): Unit = { gui.input(GuiEvent.MouseMotion(p, Vec2(0, 0))); frame() }
    def click(p: Vec2, button: MouseButtons.MouseButton = MouseButtons.Left): Unit = {
      move(p)
      gui.input(GuiEvent.MouseButton(button, pressed = true, p))
      gui.input(GuiEvent.MouseButton(button, pressed = false, p))
      frame(3)
    }
    def drag(from: Vec2, to: Vec2, steps: Int = 6): Unit = {
      move(from)
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = true, from))
      frame()
      (1 to steps).foreach { i =>
        val p = from + (to - from) * (i.toFloat / steps)
        gui.input(GuiEvent.MouseMotion(p, (to - from) * (1f / steps)))
        frame()
      }
      gui.input(GuiEvent.MouseButton(MouseButtons.Left, pressed = false, to))
      frame(3)
    }
  }
}
