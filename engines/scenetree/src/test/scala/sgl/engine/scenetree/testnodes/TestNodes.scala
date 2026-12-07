package sgl.engine.scenetree.testnodes

import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Node classes of a small game, derived with the macro. They are a library
  * of their own so that it is also built for Scala.js and Scala Native.
  */
enum Team {
  case Red, Blue, Green
}

class Player extends Node2D {
  @exported @range(0, 500, 10) var speed: Float = 120f
  @exported @category("Stats") var health: Int = 100
  @exported var team: Team = Team.Red
  @exported @multiline var bio: String = ""
  @exported var target: NodePath = NodePath.Empty
  @exported var tags: Vector[String] = Vector.empty
  @exported var bullet: Option[PackedScene] = None

  val died = Signal0()
  val hit = Signal[Int]()

  // Not exported: not a property.
  var coins = 0
  var alarms = 0
  var lastHit = 0

  @slot def onCoinPicked(coin: Node): Unit = if(coin != null) coins += 1
  @slot def onAlarm(): Unit = alarms += 1
  @slot def onHit(damage: Int): Unit = lastHit = damage
}

object Player {
  given NodeType[Player] = NodeType.derived
}

class Coin extends Node2D {
  @exported var value: Int = 1
  val picked = Signal[Node]()
}

object Coin {
  given NodeType[Coin] = NodeType.derived
}

/** An abstract class can have a node type, for its properties. */
abstract class Enemy extends Node2D {
  @exported var damage: Int = 5
}

object Enemy {
  given NodeType[Enemy] = NodeType.derived
}

/** A subclass that starts somewhere else: its defaults differ from Node2D's. */
class Goblin extends Enemy {
  @exported var loud: Boolean = false
  position = Vec2(5, 5)
  damage = 7
}

object Goblin {
  given NodeType[Goblin] = NodeType.derived
}

/** A node that runs in the editor too. */
class Gizmo extends Node2D with Tool {
  var readyCount = 0
  var processCount = 0
  override def ready(): Unit = readyCount += 1
  override def process(delta: Float): Unit = processCount += 1
}

object Gizmo {
  given NodeType[Gizmo] = NodeType.derived
}

/** A node that counts its callbacks, without being a tool. */
class Counter extends Node2D {
  var readyCount = 0
  var processCount = 0
  var inputCount = 0
  override def ready(): Unit = readyCount += 1
  override def process(delta: Float): Unit = processCount += 1
  override def input(event: InputEvent): Unit = inputCount += 1
}

object Counter {
  given NodeType[Counter] = NodeType.derived
}

object Nodes {
  /** A class nested in an object, named without the `$`. */
  class Nested extends Node {
    @exported var label: String = "nested"
  }
  object Nested {
    given NodeType[Nested] = NodeType.derived
  }
}

/** The registry of the game. It is not in `Nodes`: a registry kept in the
  * object that holds a node class would make the class's given and the
  * object's initialization wait on each other, a deadlock with Scala 3 lazy
  * vals.
  */
object TestRegistry {
  val registry: NodeRegistry =
    NodeTypes.builtin ++ NodeTypes.of[(Player, Coin, Enemy, Goblin, Gizmo, Counter, Nodes.Nested)]
}
