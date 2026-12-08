package sgl.editor

import sgl.editor.model._
import sgl.editor.project.InMemoryProjectFiles
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** A node whose code throws after some frames, to test error capture. */
class Thrower extends Node2D {
  @exported var throwAfter: Int = 3
  @exported var target: NodePath = NodePath.Empty
  var frames = 0
  override def process(delta: Float): Unit = {
    frames += 1
    if(frames >= throwAfter) throw new IllegalStateException("boom")
  }
}

object Thrower {
  given NodeType[Thrower] = NodeType.derived
}

/** A node that counts its frames and the calls of its slot. */
class Counter extends Node2D {
  @exported var step: Int = 1
  val bumped: Signal[Int] = Signal[Int]()
  var count = 0
  var frames = 0
  override def process(delta: Float): Unit = frames += 1
  @slot def bump(): Unit = count += step
  @slot def take(value: Int): Unit = count += value
}

object Counter {
  given NodeType[Counter] = NodeType.derived
}

/** A node that quits the game in its first frame. */
class Quitter extends Node {
  override def process(delta: Float): Unit = tree.quit(3)
}

object Quitter {
  given NodeType[Quitter] = NodeType.derived
}

/** An abstract node class: listed, not created. */
abstract class Pickup extends Node2D {
  @exported var value: Int = 1
}

object Pickup {
  given NodeType[Pickup] = NodeType.derived
}

object TestTypes {
  val registry: NodeRegistry = NodeTypes.builtin ++ NodeTypes.of[(Thrower, Counter, Pickup, Quitter)]
}

/** A small project in memory: a main scene that instances a coin scene,
  * with a connection, groups and a texture.
  */
object EditorTestKit {
  val Coin: String =
    """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Texture", "path": "sprites/coin.png"}
      |  ],
      |  "nodes": [
      |    {"name": "Coin", "type": "Node2D"},
      |    {"name": "Sprite", "type": "Sprite2D", "parent": ".", "props": {"texture": {"res": 1}}},
      |    {"name": "Timer", "type": "Timer", "parent": "."}
      |  ]
      |}""".stripMargin

  val Main: String =
    """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Scene", "path": "scenes/coin.scene.json"},
      |    {"id": 2, "type": "Texture", "path": "sprites/player.png"}
      |  ],
      |  "nodes": [
      |    {"name": "Main", "type": "Node2D"},
      |    {"name": "Player", "type": "Sprite2D", "parent": ".", "groups": ["players"], "props": {"position": [10, 20], "texture": {"res": 2}}},
      |    {"name": "Gun", "type": "Node2D", "parent": "Player", "props": {"position": [5, 0]}},
      |    {"name": "Coin1", "instance": {"res": 1}, "parent": ".", "props": {"position": [100, 0]}},
      |    {"name": "Counter", "type": "sgl.editor.Counter", "parent": "."},
      |    {"name": "Clock", "type": "Timer", "parent": ".", "props": {"waitTime": 0.5}},
      |    {"name": "Hud", "type": "CanvasLayer", "parent": "."},
      |    {"name": "Score", "type": "Label", "parent": "Hud", "props": {"text": "0"}}
      |  ],
      |  "connections": [
      |    {"from": "Clock", "signal": "timeout", "to": "Counter", "slot": "bump"}
      |  ]
      |}""".stripMargin

  val Broken: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Broken", "type": "Node2D"},
      |    {"name": "Thrower", "type": "sgl.editor.Thrower", "parent": "."}
      |  ]
      |}""".stripMargin

  /** Textures without a renderer: a size and nothing to draw. */
  val resources: ResourceLoader = ResourceLoader.byKind(
    ResourceKinds.Texture -> ((path: String) => Right(Texture2D.placeholder(path, Vec2(32, 32)))),
    ResourceKinds.Audio -> ((path: String) => Right(new AudioStream(path)))
  )

  def files(): InMemoryProjectFiles = new InMemoryProjectFiles(Map(
    "scenes/coin.scene.json" -> Coin,
    "scenes/main.scene.json" -> Main,
    "scenes/broken.scene.json" -> Broken,
    "sprites/coin.png" -> "png",
    "sprites/player.png" -> "png"
  ))

  def model(): EditorModel =
    new EditorModel(files(), TestTypes.registry, resources, Vec2(480, 720), "scenes/main.scene.json")

  def openMain(m: EditorModel = model()): (EditorModel, SceneDocument) =
    (m, m.open("scenes/main.scene.json").fold(e => throw new AssertionError(e), identity))

  /** The tree as text: names, types, owners and groups, to compare states. */
  def dump(doc: SceneDocument): String = doc.root match {
    case None => "<empty>"
    case Some(root) =>
      root.selfAndDescendants.map { n =>
        val depth = Iterator.iterate(n)(_.getParent.nn).takeWhile(x => x ne root).size
        val owner = n.owner.map(o => root.getPathTo(o)).getOrElse("-")
        s"${"  " * depth}${n.name}:${n.getClass.getSimpleName} owner=$owner groups=${n.persistentGroups.mkString(",")}"
      }.mkString("\n")
  }
}
