package sgl.engine.scenetree

import scala.compiletime.testing.typeCheckErrors

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

// Classes that NodeType.derived must refuse, with a clear message.
class NoDefaultConstructor(val x: Int) extends Node
class ExportedVal extends Node { @exported val speed: Int = 1 }
class WithoutCodec extends Node { @exported var thing: StringBuilder = new StringBuilder }
class UntypedParent extends Node2D
class ChildOfUntyped extends UntypedParent
class TwoParameterSlot extends Node { @slot def both(a: Int, b: Int): Unit = () }
class RangeOnText extends Node { @exported @range(0, 1) var text: String = "" }
class PrivateExported extends Node { @exported private var hidden: Int = 0; def peek: Int = hidden }
class ExportedMethod extends Node { @exported def computed: Int = 1 }
trait NodeTrait extends Node

class NodeTypeSuite extends AnyFunSuite {

  class Inner extends Node

  val playerType: NodeType[Player] = NodeType[Player]

  def prop[A <: Node, T](nodeType: NodeType[A], name: String): Property[A, T] =
    nodeType.property(name).getOrElse(fail(s"no property $name")).asInstanceOf[Property[A, T]]

  test("a derived type is named after the class and links to the parent's type") {
    assert(playerType.name === "sgl.engine.scenetree.testnodes.Player")
    assert(playerType.parent.contains(Node2D.nodeType))
    assert(playerType.ancestry.map(_.name) === Vector(playerType.name, "Node2D", "CanvasItem", "Node"))
    assert(NodeType[Nodes.Nested].name === "sgl.engine.scenetree.testnodes.Nodes.Nested")
    assert(playerType.create().isInstanceOf[Player])
    assert(playerType.isInstance(new Player))
    assert(!playerType.isInstance(new Coin))
  }

  test("exported vars become properties, inherited ones first") {
    assert(playerType.ownProperties.map(_.name) === Vector("speed", "health", "team", "bio", "target", "tags", "bullet"))
    assert(playerType.properties.map(_.name).take(8) === Vector(
      "processMode", "processPriority", "visible", "zIndex", "zAsRelative", "position", "rotation", "scale"
    ))
    assert(playerType.property("coins").isEmpty, "a var without @exported is not a property")
  }

  test("kinds come from the codecs and the hints") {
    def kind(name: String) = playerType.property(name).get.kind
    assert(kind("speed") === PropertyKind.Number(Some(0), Some(500), Some(10)))
    assert(kind("health") === PropertyKind.Integer(None, None, None))
    assert(playerType.property("health").get.category.contains("Stats"))
    assert(kind("team") === PropertyKind.Enum(Vector("Red", "Blue", "Green")))
    assert(kind("bio") === PropertyKind.Text(true))
    assert(kind("target") === PropertyKind.NodePath)
    assert(kind("tags") === PropertyKind.List(PropertyKind.Text(false)))
    assert(kind("bullet") === PropertyKind.Optional(PropertyKind.Resource("Scene")))
    assert(kind("position") === PropertyKind.Vec2)
    assert(kind("processMode") === PropertyKind.Enum(Vector("Inherit", "Pausable", "WhenPaused", "Always", "Disabled")))
    assert(NodeType[Timer].property("waitTime").get.kind === PropertyKind.Number(Some(0.001), Some(4096), Some(0.001)))
  }

  test("properties read and write the node") {
    val player = new Player
    val speed = prop[Player, Float](playerType, "speed")
    val team = prop[Player, Team](playerType, "team")
    val position = prop[Player, Vec2](playerType, "position")
    speed.set(player, 300f)
    team.set(player, Team.Blue)
    position.set(player, Vec2(1, 2))
    assert(player.speed === 300f)
    assert(team.get(player) === Team.Blue)
    assert(player.position === Vec2(1, 2))
    val copy = new Player
    speed.copyValue(player, copy)
    assert(copy.speed === 300f)
    assert(speed.sameValue(player, copy))
  }

  test("defaults come from a fresh instance of the concrete type") {
    val goblinType = NodeType[Goblin]
    val position = prop[Goblin, Vec2](goblinType, "position")
    val damage = prop[Goblin, Int](goblinType, "damage")
    assert(goblinType.defaultValue(position) === Vec2(5, 5))
    assert(goblinType.defaultValue(damage) === 7)
    val goblin = new Goblin
    assert(goblinType.isDefault(goblin, position))
    goblin.position = Vec2(0, 0)
    assert(!goblinType.isDefault(goblin, position), "Node2D's default is not Goblin's")
    assert(NodeType[Enemy].isAbstract)
    assertThrows[UnsupportedOperationException](NodeType[Enemy].create())
    assert(goblinType.parent.contains(NodeType[Enemy]))
    assert(goblinType.property("damage").isDefined)
  }

  test("signals and slots are listed with their types") {
    assert(playerType.signals.map(_.name).takeRight(2) === Vector("died", "hit"))
    assert(playerType.signal("hit").get.argType === "Int")
    assert(playerType.signal("died").get.argType === "Unit")
    assert(playerType.signal("ready").isDefined)
    assert(playerType.signal("timeout").isEmpty)
    val player = new Player
    assert(playerType.signal("hit").get.signalOf(player) eq player.hit)

    val picked = playerType.slot("onCoinPicked").get
    assert(picked.arity === 1 && picked.paramType === "Node")
    picked.invoke(player, new Coin)
    assert(player.coins === 1)
    val alarm = playerType.slot("onAlarm").get
    assert(alarm.arity === 0)
    alarm.invoke(player, "anything")
    assert(player.alarms === 1)
    playerType.slot("onHit").get.invoke(player, 12)
    assert(player.lastHit === 12)
    val error = intercept[IllegalArgumentException](picked.invoke(player, "not a node"))
    assert(error.getMessage.contains("onCoinPicked"))
    assert(playerType.slot("queueFree").isDefined, "inherited from Node")
  }

  test("tool types are known from the Tool trait") {
    assert(NodeType[Gizmo].isTool)
    assert(!playerType.isTool)
  }

  test("NodeType.derived refuses what it cannot describe") {
    def errorOf(errors: List[scala.compiletime.testing.Error]): String = {
      assert(errors.nonEmpty)
      errors.head.message
    }
    assert(errorOf(typeCheckErrors("NodeType.derived[NoDefaultConstructor]")).contains("constructor without parameters"))
    assert(errorOf(typeCheckErrors("NodeType.derived[ExportedVal]")).contains("must be a var"))
    assert(errorOf(typeCheckErrors("NodeType.derived[WithoutCodec]")).contains("No PropertyCodec"))
    assert(errorOf(typeCheckErrors("NodeType.derived[ChildOfUntyped]")).contains("UntypedParent, which has no NodeType"))
    assert(errorOf(typeCheckErrors("NodeType.derived[TwoParameterSlot]")).contains("no parameter or one"))
    assert(errorOf(typeCheckErrors("NodeType.derived[RangeOnText]")).contains("@range applies to a number"))
    assert(errorOf(typeCheckErrors("NodeType.derived[PrivateExported]")).contains("must be public"))
    assert(errorOf(typeCheckErrors("NodeType.derived[ExportedMethod]")).contains("goes on a var"))
    assert(errorOf(typeCheckErrors("NodeType.derived[NodeTrait]")).contains("trait"))
    assert(errorOf(typeCheckErrors("NodeType.derived[Inner]")).contains("top-level or in an object"))
    assert(typeCheckErrors("NodeType.derived[String]").nonEmpty)
  }

  test("a registry finds types by name and the most specific type of a node") {
    val registry = TestRegistry.registry
    assert(registry.get("Node2D").contains(Node2D.nodeType))
    assert(registry.get(playerType.name).contains(playerType))
    assert(registry.typeOf(new Goblin).contains(NodeType[Goblin]))
    assert(registry.typeOf(new Node2D {}).contains(Node2D.nodeType), "an unregistered subclass gets its closest type")
    assert(registry.typeOf(new Timer).contains(Timer.nodeType))
    assert(registry.names.head === "Node", "ancestors come first")
    val small = NodeTypes.of[Player *: EmptyTuple]
    assert(small.names === Vector("Node", "CanvasItem", "Node2D", playerType.name), "ancestors are added")
    assertThrows[IllegalArgumentException](
      NodeRegistry(Node.nodeType, NodeType.builtin[Node]("Node", None, () => new Node)()))
  }

  test("a registry connects a signal to a slot by name, and says what is wrong") {
    val registry = TestRegistry.registry
    val coin = new Coin
    val player = new Player
    val connection = registry.connect(coin, "picked", player, "onCoinPicked").toOption.get
    assert(connection.persist.exists(p => (p.target eq player) && p.slot == "onCoinPicked"))
    coin.picked.emit(coin)
    assert(player.coins === 1)
    assert(registry.connect(coin, "nope", player, "onCoinPicked").left.toOption.get.contains("no signal 'nope'"))
    assert(registry.connect(coin, "picked", player, "nope").left.toOption.get.contains("no slot 'nope'"))
    assert(registry.connect(player, "died", player, "onHit").left.toOption.get.contains("carries nothing"))
  }

  test("codecs write and read values, and say what is wrong") {
    val ctx = EncodeContext.standalone
    val dctx = DecodeContext.standalone(ResourceLoader.none)
    def roundTrip[T](value: T)(using codec: PropertyCodec[T]): T = codec.decode(codec.encode(value, ctx), dctx).toOption.get

    assert(PropertyCodec[Float].encode(0.1f, ctx) === Json.Num(0.1))
    assert(roundTrip(0.1f) === 0.1f)
    assert(roundTrip(Vec2(1.5f, -2f)) === Vec2(1.5f, -2f))
    assert(roundTrip(Team.Green) === Team.Green)
    assert(roundTrip(Option.empty[Int]).isEmpty)
    assert(roundTrip(Option(3)) === Some(3))
    assert(roundTrip(Vector("a", "b")) === Vector("a", "b"))
    assert(roundTrip(List(1, 2)) === List(1, 2))
    assert(roundTrip(NodePath("../A")) === NodePath("../A"))
    assert(roundTrip(Long.MaxValue / 4096) === Long.MaxValue / 4096)
    assert(PropertyCodec[Int].decode(Json.Num(1.5), dctx).left.toOption.get.contains("whole number"))
    assert(PropertyCodec[Vec2].decode(Json.Str("x"), dctx).left.toOption.get.contains("[x, y]"))
    assert(PropertyCodec[Team].decode(Json.Str("Pink"), dctx).left.toOption.get.contains("Red, Blue, Green"))
    assert(PropertyCodec[Vector[Int]].decode(Json.arr(Json.Num(1), Json.Str("x")), dctx).left.toOption.get.contains("index 1"))
  }

  test("an open codec: a game type through mapped") {
    final case class Gold(amount: Int)
    given PropertyCodec[Gold] = PropertyCodec.mapped[Int, Gold](
      n => if(n >= 0) Right(Gold(n)) else Left("gold cannot be negative"),
      _.amount
    )
    val codec = PropertyCodec[Gold]
    assert(codec.kind === PropertyKind.Integer(None, None, None))
    assert(codec.encode(Gold(5), EncodeContext.standalone) === Json.Num(5))
    assert(codec.decode(Json.Num(-1), DecodeContext.standalone(ResourceLoader.none)) === Left("gold cannot be negative"))
  }

  test("JSON: numbers as people write them, escapes, order kept") {
    val json = Json.obj(
      "b" -> Json.Num(140),
      "a" -> Json.Num(0.25),
      "s" -> Json.Str("line\n\"quoted\"\u0001"),
      "l" -> Json.arr(Json.Bool(true), Json.Null)
    )
    val text = json.write
    val expected = "{\"b\": 140, \"a\": 0.25, \"s\": \"line\\n\\\"quoted\\\"\\u0001\", \"l\": [true, null]}"
    assert(text === expected)
    assert(Json.parse(text) === json)
    val error = intercept[Json.ParseError](Json.parse("{\"a\": }"))
    assert(error.getMessage.contains("offset"))
  }
}
