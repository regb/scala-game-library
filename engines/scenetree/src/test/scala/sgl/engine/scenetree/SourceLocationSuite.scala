package sgl.engine.scenetree

import java.nio.file.{Files, Paths}

import scala.jdk.CollectionConverters._

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.scenetree.testnodes._

/** Where node types, properties, signals and slots are defined, recorded at
  * compile time for the editor's "Open Script".
  */
class SourceLocationSuite extends AnyFunSuite {

  private val TestNodesFile = "engines/scenetree/src/test/scala/sgl/engine/scenetree/testnodes/TestNodes.scala"

  // The sources are data of the test: the expected lines are found in them,
  // so that editing the file does not break the test.
  private def lineOf(file: String, text: String): Int = {
    val lines = Files.readAllLines(Paths.get(file)).asScala.toVector
    val i = lines.indexWhere(_.contains(text))
    assert(i >= 0, s"'$text' not in $file")
    i + 1
  }

  test("a derived type records its file, relative to the workspace, and the line of its class") {
    val source = NodeType[Player].source.getOrElse(fail("no source"))
    assert(source.file === TestNodesFile)
    assert(source.line === lineOf(TestNodesFile, "class Player extends Node2D"))
    assert(NodeType[Nodes.Nested].source.map(_.line) === Some(lineOf(TestNodesFile, "class Nested extends Node")))
    // An abstract class too.
    assert(NodeType[Enemy].source.map(_.line) === Some(lineOf(TestNodesFile, "abstract class Enemy")))
  }

  test("exported properties, signals and slots record their line") {
    val player = NodeType[Player]
    def propertyLine(name: String) = player.ownProperties.find(_.name == name).flatMap(_.source).map(_.line)
    assert(propertyLine("speed") === Some(lineOf(TestNodesFile, "var speed: Float")))
    assert(propertyLine("bullet") === Some(lineOf(TestNodesFile, "var bullet: Option[PackedScene]")))
    assert(player.ownProperties.forall(_.source.exists(_.file == TestNodesFile)))
    assert(player.slot("onHit").flatMap(_.source).map(_.line) === Some(lineOf(TestNodesFile, "def onHit(damage: Int)")))
    assert(player.slot("onAlarm").flatMap(_.source).map(_.line) === Some(lineOf(TestNodesFile, "def onAlarm()")))
    assert(player.signal("died").flatMap(_.source).map(_.line) === Some(lineOf(TestNodesFile, "val died = Signal0()")))
  }

  test("members a trait of another file brings are found in the trait's file; an override in the class's") {
    val qa = "engines/scenetree/src/test/scala/sgl/engine/scenetree/testnodes/QaNodes.scala"
    val fix = "engines/scenetree/src/test/scala/sgl/engine/scenetree/testnodes/FixNodes.scala"
    val strong = NodeType[StrongHealth]
    assert(strong.source === Some(SourceLocation(fix, lineOf(fix, "class StrongHealth extends Node2D with QaHealth"))))
    assert(strong.property("hp").flatMap(_.source) === Some(SourceLocation(qa, lineOf(qa, "@exported var hp: Int"))))
    assert(strong.signal("hurt").flatMap(_.source) === Some(SourceLocation(qa, lineOf(qa, "val hurt = Signal[Int]()"))))
    assert(strong.slot("heal").flatMap(_.source) === Some(SourceLocation(fix, lineOf(fix, "@slot override def heal()"))))
    assert(NodeType[QaWithTrait].slot("heal").flatMap(_.source) === Some(SourceLocation(qa, lineOf(qa, "@slot def heal()"))))
  }

  test("built-in types record the file and line of their class") {
    val file = "engines/scenetree/src/main/scala/sgl/engine/scenetree/Nodes2D.scala"
    assert(Sprite2D.nodeType.source === Some(SourceLocation(file, lineOf(file, "class Sprite2D extends Node2D"))))
    // A type written as NodeType.Impl, an abstract one.
    val control = "engines/scenetree/src/main/scala/sgl/engine/scenetree/Control.scala"
    assert(Container.nodeType.source.map(_.file) === Some(control))
    assert(Container.nodeType.source.map(_.line) === Some(lineOf(control, "class Container extends Control")))
    // Every built-in type has one, in the engine.
    NodeTypes.builtin.types.foreach { t =>
      assert(t.source.exists(_.file.startsWith("engines/scenetree/src/main/scala/")), t.name)
    }
  }

  test("a built-in property records where it is described") {
    val file = "engines/scenetree/src/main/scala/sgl/engine/scenetree/Nodes2D.scala"
    val texture = Sprite2D.nodeType.ownProperties.find(_.name == "texture").flatMap(_.source)
    assert(texture === Some(SourceLocation(file, lineOf(file, "(\"texture\", _.texture, _.texture = _)"))))
  }

  test("SourceLocation.here is where it is asked for") {
    def where(using at: SourceLocation): SourceLocation = at
    val here = where
    assert(here.file === "engines/scenetree/src/test/scala/sgl/engine/scenetree/SourceLocationSuite.scala")
    assert(here.line === lineOf(here.file, "val here = where"))
    assert(here.toString === s"${here.file}:${here.line}")
  }

  test("paths of a sandbox or of the current directory are made relative to the workspace") {
    assert(SourceLocation.relative("/home/u/.cache/bazel/_bazel_u/abc/sandbox/worker/1/execroot/_main/game/App.scala") === "game/App.scala")
    assert(SourceLocation.relative("/x/execroot/_main/external/repo+/src/A.scala") === "external/repo+/src/A.scala")
    assert(SourceLocation.relative("./game/App.scala") === "game/App.scala")
    assert(SourceLocation.relative("game/App.scala") === "game/App.scala")
  }
}
