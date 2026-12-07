package sgl.engine.scenetree

import scala.compiletime.testing.typeCheckErrors

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

// Classes that NodeType.derived should refuse, or whose message is checked.
class QaGeneric[T] extends Node
class QaDefaultArgs(val x: Int = 3) extends Node
class QaProtectedExported extends Node { @exported protected var hidden: Int = 0 }
abstract class QaAbstractVar extends Node { @exported var hp: Int }
class QaOverloadedSlot extends Node {
  @slot def hit(): Unit = ()
  @slot def hit(n: Int): Unit = ()
}
class QaVarSignal extends Node { var changed = Signal0() }

class QaNodeTypeSuite extends AnyFunSuite {

  test("three levels with an abstract middle class without properties") {
    val leaf = NodeType[QaLeaf]
    assert(leaf.ancestry.map(_.name).take(3) ===
      Vector("sgl.engine.scenetree.testnodes.QaLeaf", "sgl.engine.scenetree.testnodes.QaMiddle",
        "sgl.engine.scenetree.testnodes.QaBase"))
    assert(NodeType[QaMiddle].ownProperties.isEmpty)
    val names = leaf.properties.map(_.name)
    assert(names.takeRight(2) === Vector("baseProp", "leafProp"))
    assert(names.distinct === names)
    assert(leaf.signal("baseSignal").isDefined)
    val node = new QaLeaf
    val baseProp = leaf.property("baseProp").get
    assert(leaf.isDefault(node, baseProp), "3 is the leaf's default")
    assert(leaf.defaultValue(baseProp.asInstanceOf[Property[QaLeaf, Int]]) === 3)
  }

  test("KNOWN BUG: an @exported var, a signal and a @slot from a trait are not silently dropped") {
    val t = NodeType[QaWithTrait]
    // Either list them, or refuse the class at compile time; today they are ignored.
    assert(t.property("hp").isDefined, s"properties: ${t.properties.map(_.name)}")
    assert(t.signal("hurt").isDefined)
    assert(t.slot("heal").isDefined)
  }

  test("a class in an object in an object is named with dots") {
    assert(NodeType[QaOuter.Inner.QaDeep].name === "sgl.engine.scenetree.testnodes.QaOuter.Inner.QaDeep")
    assert(QaRegistry.registry.get("sgl.engine.scenetree.testnodes.QaOuter.Inner.QaDeep").isDefined)
  }

  test("slots with Int, String and Vec2 parameters get the signal's value") {
    val registry = QaRegistry.registry
    val n = new QaSlots
    assert(registry.connect(n, "intSignal", n, "onInt").isRight)
    n.intSignal.emit(7)
    assert(n.got == 7)
    assert(registry.connect(n, "vecSignal", n, "onVec").isRight)
    n.vecSignal.emit(Vec2(1, 2))
    assert(n.got == Vec2(1, 2))
    assert(registry.connect(n, "stringSignal", n, "onAny").isRight)
    n.stringSignal.emit("x")
    assert(n.count === 1)
  }

  test("KNOWN BUG: connecting a signal to a slot of another parameter type is refused when connecting") {
    val registry = QaRegistry.registry
    val n = new QaSlots
    val result = registry.connect(n, "stringSignal", n, "onInt")
    // Today it connects, and the first emission throws in the middle of the game.
    val thrown = result.toOption.map(_ => scala.util.Try(n.stringSignal.emit("oops")).isFailure)
    assert(result.isLeft, s"connected; emitting then fails: $thrown")
  }

  test("compile errors are readable: generic class, default arguments, protected property") {
    def message(errors: List[scala.compiletime.testing.Error]): String = {
      assert(errors.nonEmpty)
      errors.head.message
    }
    assert(message(typeCheckErrors("NodeType.derived[QaGeneric[Int]]")).contains("type parameters"))
    assert(message(typeCheckErrors("NodeType.derived[QaDefaultArgs]")).contains("constructor without parameters"))
    assert(message(typeCheckErrors("NodeType.derived[QaProtectedExported]")).contains("must be public"))
  }

  test("an @exported abstract var gets an error about vars, not about methods") {
    val errors = typeCheckErrors("NodeType.derived[QaAbstractVar]")
    // It is a var, and a subclass will implement it; the message should not
    // say to put @exported on a var.
    assert(errors.isEmpty || !errors.head.message.contains("goes on a var"), errors.map(_.message).mkString("\n"))
  }

  test("KNOWN BUG: two @slot methods with the same name are refused (a connection names one by name)") {
    val errors = typeCheckErrors("NodeType.derived[QaOverloadedSlot]")
    assert(errors.nonEmpty, "both are listed as 'hit'; connections by name pick the first")
  }

  test("a signal in a var is not a signal of the type (documented: public vals only)") {
    val errors = typeCheckErrors("NodeType.derived[QaVarSignal]")
    assert(errors.isEmpty)
  }

  test("codecs of collections and options of enums, Vec2 and scenes round trip through text") {
    val t = NodeType[QaValues]
    val loader = SceneLoader.inMemory(QaRegistry.registry,
      Map("a.scene.json" -> """{"format": 1, "nodes": [{"name": "A", "type": "Node"}]}"""))
    val n = new QaValues
    n.name = "Values"
    n.teams =Vector(Team.Blue, Team.Red)
    n.maybeTeam = Some(Team.Green)
    n.points = Vector(Vec2(1, 2), Vec2(-0.5f, 1e-3f))
    n.maybePoints = Some(Vector.empty)
    n.scenes = Vector(loader.loadScene("a.scene.json"), loader.loadScene("a.scene.json"))
    n.link = NodePath("../x")
    val text = loader.pack(n).write
    val back = loader.parse(text).instantiate().asInstanceOf[QaValues]
    t.properties.foreach(p => assert(p.sameValue(back, n), s"${p.name}: ${p.get(back)} vs ${p.get(n)}"))
    assert(loader.pack(back).write === text)
    assert(text.contains("\"maybePoints\": []"))
    assert(text.contains("\"scenes\": [{\"res\": 1}, {\"res\": 1}]"))
  }

  test("KNOWN BUG: a root that was never named is saved with a name the loader accepts") {
    val loader = SceneLoader.inMemory(QaRegistry.registry, Map.empty)
    val text = loader.pack(new QaValues).write // "name": ""
    assert(scala.util.Try(loader.parse(text).instantiate()).isSuccess, text)
  }
}
