package sgl.engine.scenetree

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.geometry.Vec2

/** Records its callbacks in a shared log, as "name:callback". */
class Recorder extends Node2D {
  var log: mutable.Buffer[String] = Recorder.sharedLog
  override def enterTree(): Unit = log += s"$name:enter"
  override def ready(): Unit = log += s"$name:ready"
  override def exitTree(): Unit = log += s"$name:exit"
  override def process(delta: Float): Unit = log += s"$name:process"
  override def physicsProcess(delta: Float): Unit = log += s"$name:physics"
  override def input(event: InputEvent): Unit = log += s"$name:input"
  override def unhandledInput(event: InputEvent): Unit = log += s"$name:unhandled"
}

object Recorder {
  val sharedLog: mutable.Buffer[String] = mutable.ArrayBuffer.empty

  def apply(name: String, log: mutable.Buffer[String]): Recorder = {
    val r = new Recorder
    r.name = name
    r.log = log
    r
  }
}

class NodeSuite extends AnyFunSuite {

  def named[A <: Node](node: A, name: String): A = { node.name = name; node }

  test("a child gets its class name, and a number when the name is taken") {
    val parent = new Node
    val a = new Node2D
    val b = new Node2D
    val c = named(new Node, "Coin1")
    val d = named(new Node, "Coin1")
    val e = named(new Node, "Coin")
    val f = named(new Node, "Coin")
    Seq(a, b, c, d, e, f).foreach(parent.addChild)
    assert(a.name === "Node2D")
    assert(b.name === "Node2D2")
    assert(c.name === "Coin1")
    assert(d.name === "Coin2")
    assert(e.name === "Coin")
    assert(f.name === "Coin3")
  }

  test("renaming keeps names unique and replaces the characters of paths") {
    val parent = new Node
    val a = named(new Node, "A")
    val b = named(new Node, "B")
    parent.addChild(a)
    parent.addChild(b)
    b.name = "A"
    assert(b.name === "A2")
    a.name = "x/y.z"
    assert(a.name === "x_y_z")
    var renamed = 0
    a.renamed.connect(() => renamed += 1)
    a.name = "C"
    assert(renamed === 1)
    assertThrows[IllegalArgumentException](a.name = "")
  }

  test("children keep their order and can be moved") {
    val parent = new Node
    val nodes = (1 to 4).map(i => named(new Node, s"N$i"))
    nodes.foreach(parent.addChild)
    parent.moveChild(nodes(3), 0)
    assert(parent.children.map(_.name) === Vector("N4", "N1", "N2", "N3"))
    parent.moveChild(nodes(3), -1)
    assert(parent.children.map(_.name) === Vector("N1", "N2", "N3", "N4"))
    assert(nodes(2).index === 2)
    assert(parent.getChild(-1) eq nodes(3))
    parent.removeChild(nodes(1))
    assert(parent.children.map(_.name) === Vector("N1", "N3", "N4"))
    assert(nodes(1).parent.isEmpty)
  }

  test("a node cannot have two parents nor be its own ancestor") {
    val a = new Node
    val b = new Node
    val c = new Node
    a.addChild(b)
    b.addChild(c)
    assertThrows[IllegalStateException](c.addChild(b))
    assertThrows[IllegalArgumentException](c.addChild(a))
    assertThrows[IllegalArgumentException](a.addChild(a))
    assertThrows[IllegalArgumentException](a.removeChild(c))
  }

  test("node paths: relative, parent, absolute") {
    val tree = new SceneTree
    val level = named(new Node2D, "Level")
    val player = named(new Node2D, "Player")
    val sprite = named(new Node2D, "Sprite")
    val enemy = named(new Node2D, "Enemy")
    tree.root.addChild(level)
    level.addChild(player)
    player.addChild(sprite)
    level.addChild(enemy)

    assert(level.getNode[Node2D]("Player/Sprite") eq sprite)
    assert(sprite.getNode[Node]("..") eq player)
    assert(sprite.getNode[Node]("../../Enemy") eq enemy)
    assert(player.getNode[Node](".") eq player)
    assert(enemy.getNode[Node2D]("/root/Level/Player") eq player)
    assert(sprite.path === "/root/Level/Player/Sprite")
    assert(tree.root.path === "/root")
    assert(sprite.getPathTo(enemy) === "../../Enemy")
    assert(level.getPathTo(sprite) === "Player/Sprite")
    assert(sprite.getPathTo(sprite) === ".")
    assert(level.hasNode("Enemy"))
    assert(!level.hasNode("Nope"))
    assert(level.getNodeOrNull[Node]("Nope") == null)
    assert(level.findNode[Node2D]("Enemy").contains(enemy))
    assert(level.findNode[Timer]("Enemy").isEmpty)
  }

  test("getNode says what is missing and what was found") {
    val tree = new SceneTree
    val level = named(new Node2D, "Level")
    tree.root.addChild(level)
    level.addChild(named(new Node2D, "Player"))
    val missing = intercept[NodeNotFoundException](level.getNode[Node]("Enemy"))
    assert(missing.getMessage.contains("'Enemy'"))
    assert(missing.getMessage.contains("/root/Level"))
    val wrongType = intercept[NodeNotFoundException](level.getNode[Timer]("Player"))
    assert(wrongType.getMessage.contains("Node2D"))
    assert(wrongType.getMessage.contains("Timer"))
  }

  test("getNode needs the type of the node") {
    assert(scala.compiletime.testing.typeCheckErrors("new Node().getNode(\"Child\")").nonEmpty)
    val parent = new Node
    val child = named(new Node2D, "Child")
    parent.addChild(child)
    val found: Node = parent.getNode[Node]("Child")
    assert(found eq child)
  }

  test("paths work outside the tree, from the topmost ancestor") {
    val top = named(new Node, "Top")
    val child = named(new Node, "Child")
    top.addChild(child)
    assert(child.getNode[Node]("/Top") eq top)
    assert(top.getNode[Node]("Child") eq child)
    assertThrows[IllegalStateException](child.path)
  }

  test("lifecycle: enter parents first, ready children first, exit children first") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val a = Recorder("A", log)
    val b = Recorder("B", log)
    val c = Recorder("C", log)
    val d = Recorder("D", log)
    a.addChild(b)
    b.addChild(c)
    a.addChild(d)
    assert(log.isEmpty, "nothing runs outside a tree")

    tree.root.addChild(a)
    assert(log.toVector === Vector(
      "A:enter", "B:enter", "C:enter", "D:enter",
      "C:ready", "B:ready", "D:ready", "A:ready"
    ))

    log.clear()
    tree.root.removeChild(a)
    assert(log.toVector === Vector("D:exit", "C:exit", "B:exit", "A:exit"))
    assert(!a.isInsideTree && !c.isInsideTree)
  }

  test("ready runs once, unless requested again") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val a = Recorder("A", log)
    tree.root.addChild(a)
    tree.root.removeChild(a)
    tree.root.addChild(a)
    assert(log.count(_ == "A:ready") === 1)
    assert(log.count(_ == "A:enter") === 2)
    a.requestReady()
    tree.root.removeChild(a)
    tree.root.addChild(a)
    assert(log.count(_ == "A:ready") === 2)
  }

  test("a child added in the tree is ready at once, and its siblings are not ready again") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val a = Recorder("A", log)
    tree.root.addChild(a)
    log.clear()
    a.addChild(Recorder("B", log))
    assert(log.toVector === Vector("B:enter", "B:ready"))
  }

  test("built-in signals of the lifecycle") {
    val tree = new SceneTree
    val parent = named(new Node, "Parent")
    val child = named(new Node, "Child")
    val events = mutable.ArrayBuffer.empty[String]
    child.treeEntered.connect(() => events += "entered")
    child.readySignal.connect(() => events += "ready")
    child.treeExiting.connect(() => events += "exiting")
    child.treeExited.connect(() => events += s"exited:${child.isInsideTree}")
    parent.childEnteredTree.connect(n => events += s"child-entered:${n.name}")
    parent.childExitingTree.connect(n => events += s"child-exiting:${n.name}")
    var added = Vector.empty[String]
    tree.nodeAdded.connect(n => added :+= n.name)
    parent.addChild(child)
    tree.root.addChild(parent)
    tree.root.removeChild(parent)
    assert(events.toVector === Vector(
      "entered", "child-entered:Child", "ready", "exiting", "child-exiting:Child", "exited:false"
    ))
    assert(added === Vector("Parent", "Child"))
  }

  test("owner must be an ancestor and is cleared when the node leaves it") {
    val root = named(new Node, "Root")
    val a = named(new Node, "A")
    val b = named(new Node, "B")
    root.addChild(a)
    a.addChild(b)
    b.owner = Some(root)
    assert(b.owner.contains(root))
    val stranger = new Node
    assertThrows[IllegalArgumentException](b.owner = Some(stranger))
    // Moved with its owner: kept.
    root.removeChild(a)
    assert(b.owner.isEmpty, "the owner is outside the removed subtree")
    a.owner = None
    b.owner = Some(a)
    root.addChild(a)
    root.removeChild(a)
    assert(b.owner.contains(a), "the owner is inside the removed subtree")
  }

  test("groups are registered with the tree while inside it, in tree order") {
    val tree = new SceneTree
    val a = named(new Node, "A")
    val b = named(new Node, "B")
    val c = named(new Node, "C")
    a.addToGroup("enemies")
    c.addToGroup("enemies", persistent = true)
    tree.root.addChild(c)
    tree.root.addChild(a)
    tree.root.addChild(b)
    assert(tree.getNodesInGroup("enemies") === Vector(c, a))
    b.addToGroup("enemies")
    assert(tree.getNodesInGroup("enemies") === Vector(c, a, b))
    assert(a.isInGroup("enemies"))
    assert(c.persistentGroups === Vector("enemies"))
    assert(a.persistentGroups.isEmpty)
    tree.root.removeChild(a)
    assert(tree.getNodesInGroup("enemies") === Vector(c, b))
    assert(a.isInGroup("enemies"), "a node keeps its groups outside the tree")
    b.removeFromGroup("enemies")
    c.removeFromGroup("enemies")
    assert(!tree.hasGroup("enemies"))
    tree.root.addChild(a)
    assert(tree.getFirstNodeInGroup("enemies").contains(a))
  }

  test("callGroup runs on the nodes of a type") {
    val tree = new SceneTree
    val a = new Node2D
    val b = new Timer
    a.addToGroup("g")
    b.addToGroup("g")
    tree.root.addChild(a)
    tree.root.addChild(b)
    var moved = 0
    tree.callGroup[Node2D]("g")(n => { n.position = Vec2(1, 1); moved += 1 })
    assert(moved === 1)
    assert(a.position === Vec2(1, 1))
  }

  test("queueFree frees at the end of the frame, children included") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val a = Recorder("A", log)
    val b = Recorder("B", log)
    a.addChild(b)
    tree.root.addChild(a)
    log.clear()
    a.queueFree()
    assert(a.isQueuedForDeletion)
    assert(a.isInsideTree)
    a.queueFree()
    tree.frame(0.016f)
    assert(log.toVector === Vector("A:process", "B:process", "B:exit", "A:exit"))
    assert(a.isFreed && b.isFreed)
    assert(!Node.isInstanceValid(a))
    assert(tree.root.childCount === 0)
    assertThrows[IllegalStateException](a.addChild(new Node))
    assertThrows[IllegalStateException](tree.root.addChild(a))
  }

  test("queueFree outside a tree frees at once; the root cannot be freed") {
    val n = new Node
    n.queueFree()
    assert(n.isFreed)
    val tree = new SceneTree
    assertThrows[IllegalStateException](tree.root.queueFree())
    assertThrows[IllegalStateException](tree.root.free())
  }

  test("reparent keeps the global transform of a Node2D and the owner") {
    val tree = new SceneTree
    val scene = named(new Node2D, "Scene")
    val a = named(new Node2D, "A")
    val b = named(new Node2D, "B")
    val moving = named(new Node2D, "Moving")
    tree.root.addChild(scene)
    scene.addChild(a)
    scene.addChild(b)
    a.position = Vec2(100, 0)
    b.position = Vec2(0, 50)
    b.scale = Vec2(2, 2)
    a.addChild(moving)
    moving.owner = Some(scene)
    moving.position = Vec2(10, 10)
    assert(moving.globalPosition === Vec2(110, 10))
    val log = mutable.ArrayBuffer.empty[String]
    moving.treeExiting.connect(() => log += "exit")
    moving.treeEntered.connect(() => log += "enter")
    moving.reparent(b)
    assert(log.toVector === Vector("exit", "enter"))
    assert(moving.getParent eq b)
    assert(moving.globalPosition === Vec2(110, 10))
    assert(moving.position === Vec2(55, -20))
    assert(moving.owner.contains(scene))
    moving.reparent(a, keepGlobalTransform = false)
    assert(moving.position === Vec2(55, -20))
  }

  test("replaceBy moves the children to the new node") {
    val parent = named(new Node, "P")
    val old = named(new Node, "Old")
    val replacement = named(new Node2D, "New")
    parent.addChild(named(new Node, "First"))
    parent.addChild(old)
    old.addChild(named(new Node, "Kid"))
    old.replaceBy(replacement)
    assert(parent.children.map(_.name) === Vector("First", "New"))
    assert(replacement.children.map(_.name) === Vector("Kid"))
    assert(old.childCount === 0)
  }

  test("Node2D global transform goes through Node2D ancestors only") {
    val outer = new Node2D
    val plain = new Node
    val inner = new Node2D
    outer.position = Vec2(100, 100)
    outer.addChild(plain)
    plain.addChild(inner)
    inner.position = Vec2(1, 2)
    assert(inner.globalPosition === Vec2(1, 2), "a plain Node breaks the chain")

    val parent = new Node2D
    val child = new Node2D
    parent.addChild(child)
    parent.position = Vec2(10, 0)
    parent.rotation = (math.Pi / 2).toFloat
    child.position = Vec2(5, 0)
    val g = child.globalPosition
    assert(math.abs(g.x - 10f) < 1e-4f && math.abs(g.y - 5f) < 1e-4f)
    child.globalPosition = Vec2(10, 20)
    assert(math.abs(child.position.x - 20f) < 1e-4f && math.abs(child.position.y) < 1e-4f)
    assert(math.abs(child.globalRotation - parent.rotation) < 1e-5f)
    assert(math.abs(child.toLocal(child.toGlobal(Vec2(3, 4))).x - 3f) < 1e-4f)
  }

  test("Transform2D composes, inverts and decomposes") {
    val t = Transform2D(Vec2(3, 4), 0.5f, Vec2(2, -3))
    val p = Vec2(7, -1)
    val back = t.inverse(t(p))
    assert(math.abs(back.x - p.x) < 1e-4f && math.abs(back.y - p.y) < 1e-4f)
    assert(math.abs(t.rotation - 0.5f) < 1e-5f)
    assert(math.abs(t.scale.x - 2f) < 1e-5f && math.abs(t.scale.y + 3f) < 1e-5f)
    val u = Transform2D(Vec2(1, 0), 0f, Vec2(1, 1))
    assert((u * t)(p) === u(t(p)))
  }

  test("visibility and z index follow canvas item ancestors") {
    val parent = new Node2D
    val child = new Node2D
    parent.addChild(child)
    var changes = 0
    parent.visibilityChanged.connect(() => changes += 1)
    assert(child.isVisibleInTree)
    parent.hide()
    assert(changes === 1)
    assert(child.visible && !child.isVisibleInTree)
    parent.zIndex = 3
    child.zIndex = 2
    assert(child.effectiveZIndex === 5)
    child.zAsRelative = false
    assert(child.effectiveZIndex === 2)
  }
}
