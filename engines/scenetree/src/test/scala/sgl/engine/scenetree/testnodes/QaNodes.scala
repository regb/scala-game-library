package sgl.engine.scenetree.testnodes

import sgl.engine.scenetree._
import sgl.geometry.Vec2

// Node classes for the QA suites. Every derivation here must compile; the
// cases NodeType.derived should refuse are in the test target, behind
// typeCheckErrors.

/** Three levels: an abstract base with a property, an abstract middle class
  * with none, and a leaf that changes the base's default.
  */
abstract class QaBase extends Node2D {
  @exported var baseProp: Int = 1
  val baseSignal = Signal0()
}

object QaBase {
  given NodeType[QaBase] = NodeType.derived
}

abstract class QaMiddle extends QaBase

object QaMiddle {
  given NodeType[QaMiddle] = NodeType.derived
}

class QaLeaf extends QaMiddle {
  @exported var leafProp: String = "leaf"
  baseProp = 3
}

object QaLeaf {
  given NodeType[QaLeaf] = NodeType.derived
}

/** A trait that brings an exported var, a signal and a slot. */
trait QaHealth extends Node {
  @exported var hp: Int = 10
  val hurt = Signal[Int]()
  @slot def heal(): Unit = hp += 1
}

class QaWithTrait extends Node2D with QaHealth

object QaWithTrait {
  given NodeType[QaWithTrait] = NodeType.derived
}

/** Values of every built-in codec, and collections of them. */
class QaValues extends Node {
  @exported var f: Float = 0f
  @exported var d: Double = 0.0
  @exported var l: Long = 0L
  @exported var s: String = ""
  @exported var teams: Vector[Team] = Vector.empty
  @exported var maybeTeam: Option[Team] = None
  @exported var points: Vector[Vec2] = Vector.empty
  @exported var maybePoints: Option[Vector[Vec2]] = None
  @exported var scenes: Vector[PackedScene] = Vector.empty
  @exported var link: NodePath = NodePath.Empty
}

object QaValues {
  given NodeType[QaValues] = NodeType.derived
}

/** A class whose default value is NaN, as "not set yet". */
class QaNanDefault extends Node {
  @exported var ratio: Float = Float.NaN
}

object QaNanDefault {
  given NodeType[QaNanDefault] = NodeType.derived
}

/** Slots of several parameter types, and signals to feed them. */
class QaSlots extends Node {
  var got: Any = null
  var count = 0
  val intSignal = Signal[Int]()
  val stringSignal = Signal[String]()
  val vecSignal = Signal[Vec2]()
  @slot def onInt(n: Int): Unit = got = n
  @slot def onString(s: String): Unit = got = s
  @slot def onVec(v: Vec2): Unit = got = v
  @slot def onAny(): Unit = count += 1
}

object QaSlots {
  given NodeType[QaSlots] = NodeType.derived
}

object QaOuter {
  object Inner {
    class QaDeep extends Node {
      @exported var depth: Int = 2
    }
    object QaDeep {
      given NodeType[QaDeep] = NodeType.derived
    }
  }
}

/** Kept out of the objects that hold node classes, see TestRegistry. */
object QaRegistry {
  val registry: NodeRegistry =
    TestRegistry.registry ++
      NodeTypes.of[(QaLeaf, QaWithTrait, QaValues, QaNanDefault, QaSlots, QaOuter.Inner.QaDeep)]
}
