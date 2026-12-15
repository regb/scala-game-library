package sgl.engine.scenetree

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

/** The fixes that go with the QA suites: what they did not cover. */
class EngineFixesSuite extends AnyFunSuite {

  val CoinType = "sgl.engine.scenetree.testnodes.Coin"
  val PlayerType = "sgl.engine.scenetree.testnodes.Player"

  def scene(nodes: String, connections: String = "", resources: String = ""): String =
    s"""{"format": 1, "resources": [$resources], "nodes": [$nodes], "connections": [$connections]}"""

  def res(id: Int, path: String): String = s"""{"id": $id, "type": "Scene", "path": "$path"}"""

  val coin: String = scene(
    s"""{"name": "Coin", "type": "$CoinType", "groups": ["coins"]},
       |{"name": "Sprite", "type": "Node2D", "parent": "."},
       |{"name": "Life", "type": "Timer", "parent": "."}""".stripMargin,
    """{"from": "Life", "signal": "timeout", "to": ".", "slot": "queueFree"}"""
  )

  def loader(files: (String, String)*): SceneLoader =
    SceneLoader.inMemory(FixRegistry.registry, Map("coin.json" -> coin) ++ files)

  def named[A <: Node](node: A, name: String): A = { node.name = name; node }

  def millis(body: => Unit): Long = {
    val start = System.nanoTime()
    body
    (System.nanoTime() - start) / 1000000
  }

  // ---------------------------------------------------------------------------
  // Lifecycle.

  test("an exception in enterTree, ready or exitTree does not leave a subtree half in the tree") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val p = QaHooked("P", log)
    val a = QaHooked("A", log)
    val b = QaHooked("B", log)
    p.addChild(a); p.addChild(b)
    a.onEnter = _ => throw new RuntimeException("enter")
    b.onReady = _ => throw new RuntimeException("ready")
    val e = intercept[RuntimeException](tree.root.addChild(p))
    assert(e.getMessage === "enter", "the first exception is the one thrown")
    assert(Seq(p, a, b).forall(_.isInsideTree))
    assert(Seq(p, a, b).forall(_.isNodeReady), s"log: $log")
    a.onExit = _ => throw new RuntimeException("exit")
    intercept[RuntimeException](tree.root.removeChild(p))
    assert(Seq(p, a, b).forall(n => !n.isInsideTree))
    assert(p.getParent == null && tree.getNodesInGroup("x").isEmpty)
    assert(tree.root.childCount === 0)
    // Moved even though a callback threw on the way.
    val other = named(new Node, "Other")
    tree.root.addChild(other)
    a.onEnter = _ => ()
    tree.root.addChild(p)
    intercept[RuntimeException](p.reparent(other))
    assert((p.getParent eq other) && Seq(p, a, b).forall(_.isInsideTree))
  }

  test("reparent under its own descendant is refused before anything moves") {
    val root = named(new Node, "R")
    val a = named(new Node, "A")
    val a1 = named(new Node, "A1")
    root.addChild(a); a.addChild(a1)
    intercept[IllegalArgumentException](a.reparent(a1))
    assert(a.getParent eq root)
  }

  test("replaceBy: what the old node owned goes to the new one; groups only with keepGroups") {
    val root = named(new Node2D, "Scene")
    val old = named(new Node2D, "Old")
    root.addChild(old); old.owner = Some(root)
    val inner = named(new Node2D, "Inner")
    old.addChild(inner); inner.owner = Some(old)
    old.addToGroup("g", persistent = true)
    val fresh = new Node2D
    old.replaceBy(fresh)
    assert(inner.owner.exists(_ eq fresh))
    assert(!fresh.isInGroup("g"))
    val other = new Node2D
    fresh.replaceBy(other, keepGroups = true)
    assert(!other.isInGroup("g"), "fresh had no group")
    other.addToGroup("h", persistent = true)
    val last = new Node2D
    other.replaceBy(last, keepGroups = true)
    assert(last.persistentGroups === Vector("h"))
    assert(last.owner.exists(_ eq root) && inner.owner.exists(_ eq last))
  }

  // ---------------------------------------------------------------------------
  // Names, indices, groups.

  test("names: a freed number is given again; renaming updates the lookup by name") {
    val p = named(new Node, "P")
    val made = (1 to 4).map(_ => { val n = named(new Node, "Enemy"); p.addChild(n); n })
    assert(made.map(_.name) === Seq("Enemy", "Enemy2", "Enemy3", "Enemy4"))
    p.removeChild(made(1))
    val again = named(new Node, "Enemy")
    p.addChild(again)
    assert(again.name === "Enemy2")
    made(2).name = "Boss"
    assert(p.getChildNamed("Boss") eq made(2))
    assert(p.getChildNamed("Enemy3") == null)
    val third = named(new Node, "Enemy")
    p.addChild(third)
    assert(third.name === "Enemy3")
    assert(p.getNode[Node]("Enemy3") eq third)
  }

  test("indices follow moves and removals") {
    val p = new Node
    val nodes = (0 until 5).map(i => named(new Node, s"N$i"))
    nodes.foreach(p.addChild)
    assert(nodes.map(_.getIndex) === (0 until 5))
    p.moveChild(nodes(4), 0)
    p.removeChild(nodes(2))
    assert(p.getChildren.map(_.name) === Seq("N4", "N0", "N1", "N3"))
    assert(p.getChildren.map(_.getIndex) === (0 until 4))
    assert(nodes(2).getIndex === -1)
  }

  test("groups stay in tree order after moves and reparenting") {
    val tree = new SceneTree
    val a = named(new Node, "A")
    val b = named(new Node, "B")
    val c = named(new Node, "C")
    Seq(c, b, a).foreach(_.addToGroup("g"))
    Seq(a, b, c).foreach(tree.root.addChild)
    assert(tree.getNodesInGroup("g") === Vector(a, b, c))
    tree.root.moveChild(c, 0)
    assert(tree.getNodesInGroup("g") === Vector(c, a, b))
    a.reparent(c)
    assert(tree.getNodesInGroup("g") === Vector(c, a, b))
    b.reparent(a)
    assert(tree.getNodesInGroup("g") === Vector(c, a, b))
    assert(tree.getFirstNodeInGroup("g").contains(c))
    assert(tree.getNodeCountInGroup("g") === 3)
  }

  // ---------------------------------------------------------------------------
  // Signals.

  test("freeing a node that listens to 20,000 signals, and one whose signal 20,000 listen to, is fast") {
    val listener = new Node
    val emitters = Vector.fill(20000)(new Node)
    emitters.foreach(e => e.renamed.connect(() => ())(using listener))
    val listened = new Node
    val listeners = Vector.fill(20000)(new Node)
    listeners.foreach(l => listened.renamed.connect(() => ())(using l))
    val ms = millis {
      listener.free()
      listeners.take(10000).foreach(_.free())
      assert(listened.renamed.connectionCount === 10000)
      listened.free()
    }
    info(s"frees: $ms ms")
    assert(ms < 1000, s"$ms ms")
    assert(emitters.forall(!_.renamed.hasConnections))
    assert(listeners.forall(_.listenedConnections.isEmpty))
  }

  test("disconnect and isConnected by the function given to connect") {
    given SignalScope = SignalScope.none
    val s = Signal[Int]()
    var sum = 0
    val add: Int => Unit = n => sum += n
    val other: Int => Unit = n => sum -= n
    s.connect(add)
    assert(s.isConnected(add) && !s.isConnected(other))
    s.emit(2)
    assert(s.disconnect(add))
    assert(!s.disconnect(add) && !s.isConnected(add))
    s.emit(5)
    assert(sum === 2)
    val s0 = Signal0()
    val tick: () => Unit = () => sum += 100
    s0.connect(tick)
    assert(s0.disconnect(tick) && !s0.hasConnections)
  }

  test("a deferred connection runs at the end of the frame, with the value of the emission") {
    val tree = new SceneTree
    val emitter = new Node
    val listener = new Node
    tree.root.addChild(emitter); tree.root.addChild(listener)
    val got = mutable.ArrayBuffer.empty[String]
    emitter.renamed.connect(() => got += emitter.name, deferred = true)(using listener)
    emitter.childEnteredTree.connect((c: Node) => got += s"child ${c.name}", deferred = true)(using listener)
    emitter.name = "First"
    emitter.addChild(named(new Node, "Kid"))
    emitter.name = "Second"
    assert(got.isEmpty)
    tree.frame(0)
    assert(got === Seq("Second", "child Kid", "Second"))
    // Outside a tree, there is no frame to wait for.
    val alone = new Node
    var ran = false
    alone.renamed.connect(() => ran = true, deferred = true)(using SignalScope.none)
    alone.name = "X"
    assert(ran)
  }

  test("connections by name: the types are checked, the same one twice is refused, deferred is saved") {
    val registry = FixRegistry.registry
    val watcher = new Watcher
    val coinNode = new Coin
    val player = new Player
    // Coin.picked carries a Node: a slot that takes a Player may get one.
    assert(registry.connect(coinNode, "picked", watcher, "onPlayer").isRight)
    coinNode.picked.emit(player)
    assert(watcher.players === 1)
    // Player.hit carries an Int: to Any, yes; to a Node, no.
    assert(registry.connect(player, "hit", watcher, "onAnything").isRight)
    player.hit.emit(4)
    assert(watcher.anything === Vector(4))
    val refused = registry.connect(player, "hit", player, "onCoinPicked")
    assert(refused.left.exists(_.contains("carries a Int")), refused)
    assert(registry.connect(player, "hit", watcher, "onAnything").isLeft, "already connected")
    assert(registry.isConnected(player, "hit", watcher, "onAnything"))

    val l = loader()
    val root = named(new Node2D, "Root")
    val p = named(new Player, "P")
    val c = named(new Coin, "C")
    root.addChild(p); root.addChild(c)
    p.owner = Some(root); c.owner = Some(root)
    assert(registry.connect(c, "picked", p, "onCoinPicked", deferred = true).isRight)
    val text = l.pack(root).write
    assert(text.contains("\"slot\": \"onCoinPicked\", \"deferred\": true"), text)
    val tree = new SceneTree
    val back = l.parse(text).instantiate()
    tree.root.addChild(back)
    back.getNode[Coin]("C").picked.emit(back)
    assert(back.getNode[Player]("P").coins === 0)
    tree.frame(0)
    assert(back.getNode[Player]("P").coins === 1)
    assert(l.pack(back).write === text)
  }

  // ---------------------------------------------------------------------------
  // Scenes.

  test("a connection listed twice in a file is made once, with a warning") {
    val text = scene(
      s"""{"name": "R", "type": "Node"}, {"name": "P", "type": "$PlayerType", "parent": "."}, {"name": "C", "type": "$CoinType", "parent": "."}""",
      """{"from": "C", "signal": "picked", "to": "P", "slot": "onCoinPicked"},
        |{"from": "C", "signal": "picked", "to": "P", "slot": "onCoinPicked"}""".stripMargin)
    val l = loader("x.json" -> text)
    val (root, warnings) = l.loadScene("x.json").instantiateWithWarnings()
    assert(warnings.map(_.getMessage) === Vector("x.json: connection C.picked -> P.onCoinPicked: listed twice"))
    root.getNode[Coin]("C").picked.emit(root)
    assert(root.getNode[Player]("P").coins === 1)
    assert(l.pack(root).data.connections.size === 1)
    // instantiate() hands the warnings to the loader.
    val seen = mutable.ArrayBuffer.empty[SceneError]
    l.onWarning = seen += _
    l.loadScene("x.json").instantiate()
    assert(seen.size === 1)
  }

  test("a connection to a node that is not saved is not saved") {
    val l = loader()
    val root = named(new Node2D, "Root")
    val byCode = named(new Node2D, "ByCode") // no owner: not saved
    val p = named(new Player, "P")
    root.addChild(byCode); byCode.addChild(p)
    p.owner = Some(root) // owned, but under a node that is not saved
    val c = named(new Coin, "C")
    root.addChild(c); c.owner = Some(root)
    assert(l.registry.connect(c, "picked", p, "onCoinPicked").isRight)
    val data = l.pack(root).data
    assert(data.nodes.map(_.name) === Vector("Root", "C"))
    assert(data.connections.isEmpty)
    l.parse(l.pack(root).write).instantiate()
  }

  test("a node of an instance that was renamed or moved is an error when saving") {
    val l = loader()
    val root = named(new Node2D, "Root")
    val c = l.loadScene("coin.json").instantiate()
    root.addChild(c); c.owner = Some(root)
    c.getNode[Node]("Sprite").name = "Renamed"
    val e = intercept[SceneError](l.pack(root))
    assert(e.getMessage.contains("Coin/Renamed") && e.getMessage.contains("coin.json"), e.getMessage)
    c.getNode[Node]("Renamed").name = "Sprite"
    l.pack(root)
    // Freed (by the game): the instance makes it again, nothing to save.
    c.getNode[Node]("Sprite").free()
    assert(l.pack(root).data.nodes.size === 2)
  }

  test("cycles are found whatever the spelling of the paths") {
    val a = scene("""{"name": "A", "type": "Node"}, {"name": "B", "instance": {"res": 1}, "parent": "."}""",
      resources = res(1, "./dir/../b.json"))
    val b = scene("""{"name": "B", "type": "Node"}, {"name": "A", "instance": {"res": 1}, "parent": "."}""",
      resources = res(1, "a.json"))
    val l = loader("a.json" -> a, "b.json" -> b, "./dir/../b.json" -> b)
    val e = intercept[SceneError](l.loadScene("a.json").instantiate())
    assert(e.getMessage.contains("the scene instances itself: a.json -> b.json -> a.json"), e.getMessage)
    assert(SceneLoader.normalizePath("./scenes//x/../a.json") === "scenes/a.json")
    assert(SceneLoader.normalizePath("../a.json") === "../a.json")
  }

  test("a node without a name in a file is an error; a root without a name is saved with its class name") {
    val l = loader()
    val e = intercept[SceneError](l.parse(scene("""{"name": "", "type": "Node"}"""), "n.json"))
    assert(e.getMessage === "n.json: node #0 has an empty name")
    assert(l.pack(new Player).data.nodes.head.name === "Player")
  }

  test("NaN and infinities are saved as Godot writes them and loaded back") {
    val l = loader()
    val v = named(new QaValues, "V")
    v.f = Float.NaN
    v.d = Double.NegativeInfinity
    v.points = Vector(Vec2(Float.PositiveInfinity, 1))
    val text = l.pack(v).write
    assert(text.contains("\"f\": \"nan\"") && text.contains("\"d\": \"-inf\"") && text.contains("[\"inf\", 1]"), text)
    val back = l.parse(text).instantiate().asInstanceOf[QaValues]
    assert(back.f.isNaN && back.d == Double.NegativeInfinity && back.points === Vector(Vec2(Float.PositiveInfinity, 1)))
    assert(l.pack(back).write === text)
  }

  test("a Long beyond 2^53 is written as a string of its digits") {
    val l = loader()
    val v = named(new QaValues, "V")
    v.l = (1L << 53) + 1
    val text = l.pack(v).write
    assert(text.contains("\"l\": \"9007199254740993\""), text)
    v.l = 1L << 53
    assert(l.pack(v).write.contains("\"l\": 9007199254740992"))
    v.l = Long.MinValue
    assert(l.parse(l.pack(v).write).instantiate().asInstanceOf[QaValues].l === Long.MinValue)
  }

  test("an anonymous subclass is saved as its superclass; a named one needs its own type") {
    val l = loader()
    val root = named(new Node2D, "R")
    val anonymous = new Node2D { override def process(delta: Float): Unit = () }
    root.addChild(anonymous); anonymous.owner = Some(root)
    assert(l.pack(root).data.nodes.map(_.nodeType) === Vector(Some("Node2D"), Some("Node2D")))
    val named2 = new QaUnregistered
    root.addChild(named2); named2.owner = Some(root)
    val e = intercept[SceneError](l.pack(root))
    assert(e.getMessage.contains("sgl.engine.scenetree.QaUnregistered has no registered node type, only its ancestor Node2D"),
      e.getMessage)
  }

  test("a property, a signal and a slot from a trait round trip through a scene") {
    val l = loader()
    val root = named(new QaWithTrait, "Hero")
    root.hp = 42
    val clock = named(new Timer, "Clock")
    root.addChild(clock); clock.owner = Some(root)
    assert(l.registry.connect(clock, "timeout", root, "heal").isRight)
    val text = l.pack(root).write
    assert(text.contains("\"hp\": 42"), text)
    val back = l.parse(text).instantiate().asInstanceOf[QaWithTrait]
    back.getNode[Timer]("Clock").timeout.emit()
    assert(back.hp === 43)
    val strong = NodeType[StrongHealth]
    assert(strong.slots.count(_.name == "heal") === 1 && strong.property("hp").isDefined)
    val s = new StrongHealth
    strong.slot("heal").get.invoke(s, ())
    assert(s.hp === 15)
  }

  // ---------------------------------------------------------------------------
  // Inherited scenes.

  test("an inherited scene keeps its link, its overrides, what it adds and nothing twice") {
    val gold = scene(
      s"""{"name": "GoldCoin", "instance": {"res": 1}, "props": {"value": 50}},
         |{"name": "Sprite", "parent": ".", "props": {"zIndex": 2}},
         |{"name": "Shine", "type": "Node2D", "parent": "Sprite"},
         |{"name": "Owner", "type": "$PlayerType", "parent": "."}""".stripMargin,
      """{"from": ".", "signal": "picked", "to": "Owner", "slot": "onCoinPicked"}""",
      resources = res(1, "coin.json"))
    val l = loader("gold.json" -> gold)
    val g = l.loadScene("gold.json").instantiate()
    assert(g.sceneFilePath === "gold.json" && g.sceneInheritedPath === "coin.json")
    assert(l.loadScene("gold.json").data.inheritedScene.contains("coin.json"))
    val text = l.pack(g, "gold.json").write
    val nodes = l.parse(text).data.nodes
    assert(nodes.map(n => (n.path, n.nodeType.isDefined, n.instance.isDefined)) === Vector(
      (".", false, true), ("Sprite", false, false), ("Sprite/Shine", true, false), ("Owner", true, false)))
    assert(l.parse(text).data.connections.size === 1, "the coin's own connection is the coin's")
    assert(l.pack(l.parse(text, "gold.json").instantiate(), "gold.json").write === text)
    // The coin's timer still frees it once, and the added connection works.
    g.asInstanceOf[Coin].picked.emit(g)
    assert(g.getNode[Player]("Owner").coins === 1)

    // An inherited scene, then an instance of it in a level.
    val level = scene("""{"name": "Level", "type": "Node2D"}, {"name": "G", "instance": {"res": 1}, "parent": "."}""",
      resources = res(1, "gold.json"))
    val l2 = loader("gold.json" -> gold, "level.json" -> level)
    val lv = l2.loadScene("level.json").instantiate()
    assert(lv.getNode[Coin]("G").value === 50 && lv.hasNode("G/Sprite/Shine"))
    assert(l2.pack(lv).data.nodes.size === 2)
  }

  test("a new inherited scene from instantiateInherited packs as an instance root") {
    val l = loader()
    val made = l.loadScene("coin.json").instantiateInherited()
    assert(made.sceneFilePath === "" && made.sceneInheritedPath === "coin.json")
    made.name = "Silver"
    made.asInstanceOf[Coin].value = 5
    val extra = named(new Node2D, "Glow")
    made.addChild(extra); extra.owner = Some(made)
    val text = l.pack(made, "silver.json").write
    val data = l.parse(text).data
    assert(data.nodes.head.instance.isDefined && data.nodes.head.props === Vector("value" -> Json.Num(5)))
    assert(data.nodes.map(_.name) === Vector("Silver", "Glow"))
    assert(data.connections.isEmpty)
  }
}
