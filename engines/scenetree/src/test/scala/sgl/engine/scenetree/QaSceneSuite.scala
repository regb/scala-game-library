package sgl.engine.scenetree

import scala.util.Random

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

/** A Node2D subclass without a NodeType. */
class QaUnregistered extends Node2D

class QaSceneSuite extends AnyFunSuite {

  val CoinType = "sgl.engine.scenetree.testnodes.Coin"
  val PlayerType = "sgl.engine.scenetree.testnodes.Player"

  def scene(nodes: String, connections: String = "", resources: String = ""): String =
    s"""{"format": 1, "resources": [$resources], "nodes": [$nodes], "connections": [$connections]}"""

  def res(id: Int, path: String): String = s"""{"id": $id, "type": "Scene", "path": "$path"}"""

  // coin: Coin > Sprite(Node2D) > Shine(Node2D), plus a Timer
  val coin: String = scene(
    s"""{"name": "Coin", "type": "$CoinType", "groups": ["coins"]},
       |{"name": "Sprite", "type": "Node2D", "parent": "."},
       |{"name": "Shine", "type": "Node2D", "parent": "Sprite"},
       |{"name": "Life", "type": "Timer", "parent": "."}""".stripMargin,
    """{"from": "Life", "signal": "timeout", "to": ".", "slot": "queueFree"}"""
  )
  // pile: Pile > Top (coin instance, overridden)
  val pile: String = scene(
    s"""{"name": "Pile", "type": "Node2D"},
       |{"name": "Top", "instance": {"res": 1}, "parent": ".", "props": {"value": 3}}""".stripMargin,
    resources = res(1, "coin.json")
  )

  def loader(extra: (String, String)*): SceneLoader =
    SceneLoader.inMemory(QaRegistry.registry, Map("coin.json" -> coin, "pile.json" -> pile) ++ extra)

  def own(root: Node, nodes: Node*): Unit = nodes.foreach(_.owner = Some(root))

  def roundTrip(l: SceneLoader, root: Node): (String, String) = {
    val first = l.pack(root).write
    val again = l.pack(l.parse(first, "gen.json").instantiate()).write
    (first, again)
  }

  // ---------------------------------------------------------------------------
  // Round trips.

  val oddStrings = Vector("", "plain", "quote \" and \\ backslash", "line\nbreak\r\ttab", "\u0001\u001f",
    "unicode éà 漢字 😀", "  ", "{\"json\": [1, 2]}")

  val oddFloats = Vector(0f, -0f, 0.1f, -2.5f, 1e-30f, 1.4e-45f, 3.4028235e38f, -1e20f, 123456.79f, 1f / 3, 16777217f)

  def randomTree(rng: Random, l: SceneLoader): Node = {
    val root = new Node2D
    root.name = "Root"
    var all = Vector[Node](root)
    var count = 0
    while(count < 40) {
      val parent = all(rng.nextInt(all.size))
      // Only add under nodes the root owns (or the root), so everything is saved.
      if((parent eq root) || parent.owner.exists(_ eq root)) {
        val child: Node = rng.nextInt(7) match {
          case 0 =>
            val p = new Player
            p.speed = oddFloats(rng.nextInt(oddFloats.size))
            p.health = rng.nextInt()
            p.bio = oddStrings(rng.nextInt(oddStrings.size))
            p.tags = Vector.fill(rng.nextInt(3))(oddStrings(rng.nextInt(oddStrings.size)))
            p.team = Team.values(rng.nextInt(3))
            if(rng.nextBoolean()) p.addToGroup("g" + rng.nextInt(3), persistent = true)
            p
          case 1 =>
            val v = new QaValues
            v.f = oddFloats(rng.nextInt(oddFloats.size))
            v.d = rng.nextDouble() * math.pow(10, rng.nextInt(40) - 20)
            v.l = rng.nextLong() >> 12 // within 2^53
            v.s = oddStrings(rng.nextInt(oddStrings.size))
            v.points = Vector.fill(rng.nextInt(3))(Vec2(oddFloats(rng.nextInt(oddFloats.size)), rng.nextFloat()))
            v
          case 2 =>
            val t = new Timer
            t.waitTime = 0.001f + rng.nextFloat() * 10
            t.oneShot = rng.nextBoolean()
            t
          case 3 => new QaLeaf
          case 4 | 5 =>
            val c = l.loadScene("coin.json").instantiate()
            if(rng.nextBoolean()) c.asInstanceOf[Coin].value = rng.nextInt(100)
            if(rng.nextBoolean()) c.getNode[Node2D]("Sprite").position = Vec2(rng.nextFloat(), -1)
            if(rng.nextBoolean()) c.getNode[Node2D]("Sprite/Shine").visible = false
            if(rng.nextBoolean()) c.getNode[Node]("Sprite").addToGroup("shiny", persistent = true)
            c
          case _ =>
            val n = new Node2D
            n.rotation = oddFloats(rng.nextInt(oddFloats.size))
            n
        }
        if(rng.nextInt(4) == 0) child.name = oddStrings(rng.nextInt(oddStrings.size)).filter(_ >= ' ') + "N"
        parent.addChild(child)
        child.owner = Some(root)
        all = all :+ child
        count += 1
      }
    }
    // Connections between random saved nodes.
    val players = all.collect { case p: Player => p }
    val coins = all.collect { case c: Coin => c }
    val timers = all.collect { case t: Timer => t }
    for(c <- coins; p <- players.headOption) l.registry.connect(c, "picked", p, "onCoinPicked", oneShot = rng.nextBoolean())
    for(t <- timers; p <- players.lastOption) l.registry.connect(t, "timeout", p, "onAlarm")
    root
  }

  test("round trip of generated trees is byte-identical: pack, write, parse, instantiate, pack, write") {
    val l = loader()
    (1 to 25).foreach { seed =>
      val root = randomTree(new Random(seed), l)
      val (first, again) = roundTrip(l, root)
      assert(first === again, s"seed $seed")
    }
  }

  test("an empty scene (a lone root) round trips") {
    val l = loader()
    val root = new Node
    root.name = "Lonely"
    val (first, again) = roundTrip(l, root)
    assert(first === again)
    assert(l.pack(root).data.nodes.size === 1)
  }

  // ---------------------------------------------------------------------------
  // Instances, for the editor.

  test("editor: editing a node inside an instance, in an edit-mode tree, saves an override; it loads back") {
    val level = scene(
      """{"name": "Level", "type": "Node2D"},
        |{"name": "Coin1", "instance": {"res": 1}, "parent": "."}""".stripMargin,
      resources = res(1, "coin.json"))
    val l = loader("level.json" -> level)
    val tree = new SceneTree(mode = TreeMode.Edit)
    val edited = l.loadScene("level.json").instantiate()
    tree.root.addChild(edited)
    assert(edited.getNode[Node]("Coin1").owner.exists(_ eq edited))
    assert(edited.getNode[Node]("Coin1/Sprite").owner.exists(_.name == "Coin1"))
    edited.getNode[Node2D]("Coin1/Sprite/Shine").position = Vec2(9, 9)
    val added = new Node2D
    added.name = "Extra"
    edited.getNode[Node]("Coin1/Sprite").addChild(added)
    added.owner = Some(edited)
    val text = l.pack(edited, "level.json").write
    assert(text.contains("""{"name": "Shine", "parent": "Coin1/Sprite", "props": {"""), text)
    assert(text.contains("""{"name": "Extra", "type": "Node2D", "parent": "Coin1/Sprite"}"""), text)
    val back = l.parse(text, "level.json").instantiate()
    assert(back.getNode[Node2D]("Coin1/Sprite/Shine").position === Vec2(9, 9))
    assert(back.hasNode("Coin1/Sprite/Extra"))
    assert(l.pack(back, "level.json").write === text)
  }

  test("nested instances: override two levels down and a connection out of a nested instance") {
    val room = scene(
      s"""{"name": "Room", "type": "Node2D"},
         |{"name": "Hero", "type": "$PlayerType", "parent": "."},
         |{"name": "Pile1", "instance": {"res": 1}, "parent": "."}""".stripMargin,
      resources = res(1, "pile.json"))
    val l = loader("room.json" -> room)
    val r = l.loadScene("room.json").instantiate()
    r.getNode[Node2D]("Pile1/Top/Sprite/Shine").scale = Vec2(2, 2)
    r.getNode[Node]("Pile1/Top/Sprite").addToGroup("glint", persistent = true)
    l.registry.connect(r.getNode[Coin]("Pile1/Top"), "picked", r.getNode[Player]("Hero"), "onCoinPicked")
    val text = l.pack(r).write
    assert(text.contains("\"from\": \"Pile1/Top\""), text)
    val back = l.parse(text).instantiate()
    assert(back.getNode[Node2D]("Pile1/Top/Sprite/Shine").scale === Vec2(2, 2))
    assert(back.getNode[Node]("Pile1/Top/Sprite").isInGroup("glint"))
    assert(back.getNode[Coin]("Pile1/Top").value === 3, "the pile's own override stays")
    back.getNode[Coin]("Pile1/Top").picked.emit(back)
    assert(back.getNode[Player]("Hero").coins === 1)
    assert(l.pack(back).write === text)
  }

  test("a scene whose root is an instance (inherited scene) packs back as an instance") {
    val gold = scene(
      """{"name": "GoldCoin", "instance": {"res": 1}, "props": {"value": 50}},
        |{"name": "Sprite", "parent": ".", "props": {"zIndex": 2}}""".stripMargin,
      resources = res(1, "coin.json"))
    val l = loader("gold.json" -> gold)
    val g = l.loadScene("gold.json").instantiate()
    assert(g.asInstanceOf[Coin].value === 50)
    val text = l.pack(g, "gold.json").write
    // The parser accepts an instance root, but pack writes every node of
    // coin.json as a typed node of gold.json: the link to coin.json is lost.
    assert(text.contains("\"instance\""), text)
  }

  test("cyclic instancing through two files is reported with the chain") {
    val a = scene("""{"name": "A", "type": "Node"}, {"name": "B", "instance": {"res": 1}, "parent": "."}""",
      resources = res(1, "b.json"))
    val b = scene("""{"name": "B", "type": "Node"}, {"name": "A", "instance": {"res": 1}, "parent": "."}""",
      resources = res(1, "a.json"))
    val l = loader("a.json" -> a, "b.json" -> b)
    val e = intercept[SceneError](l.loadScene("a.json").instantiate())
    assert(e.getMessage.contains("a.json -> b.json -> a.json"), e.getMessage)
  }

  // ---------------------------------------------------------------------------
  // Values.

  test("NaN and infinite floats: either saved, or the error names the node and the property") {
    val l = loader()
    val root = new Node
    root.name = "R"
    val v = new QaValues
    v.name = "V"
    root.addChild(v)
    own(root, v)
    v.f = Float.PositiveInfinity
    val outcome = scala.util.Try(l.pack(root).write)
    outcome.failed.foreach { e =>
      assert(e.isInstanceOf[SceneError], s"got ${e.getClass.getSimpleName}: ${e.getMessage}")
      assert(e.getMessage.contains("'V'") && e.getMessage.contains("'f'"), e.getMessage)
    }
  }

  test("a node whose default value is NaN can be saved without being touched") {
    val l = loader()
    val n = new QaNanDefault
    n.name = "N"
    val text = scala.util.Try(l.pack(n).write)
    assert(text.isSuccess, text.failed.map(_.toString).getOrElse(""))
    assert(!text.get.contains("ratio"), "NaN is the default and should not be written")
  }

  test("a Long beyond 2^53 is saved and loaded back unchanged, or refused when saving") {
    val l = loader()
    val v = new QaValues
    v.name = "V"
    v.l = (1L << 53) + 1
    val packed = scala.util.Try(l.pack(v).write)
    packed.foreach { text =>
      val back = scala.util.Try(l.parse(text).instantiate().asInstanceOf[QaValues].l)
      assert(back == scala.util.Success(v.l), s"saved as $text, loaded back as $back")
    }
    val max = new QaValues
    max.name = "M"
    max.l = Long.MaxValue
    scala.util.Try(l.pack(max).write).foreach { text =>
      assert(scala.util.Try(l.parse(text).instantiate()).isSuccess, s"saved, but cannot be loaded: $text")
    }
  }

  test("default elision: a subclass default from the constructor is not written; the parent's default is") {
    val l = loader()
    val leaf = new QaLeaf
    leaf.name = "L"
    assert(!l.pack(leaf).write.contains("baseProp"))
    leaf.baseProp = 1 // QaBase's default, not QaLeaf's
    assert(l.pack(leaf).write.contains("\"baseProp\": 1"))
  }

  test("a node of a class without a NodeType is not saved silently as its registered ancestor") {
    val l = loader()
    val root = new Node2D
    root.name = "R"
    val u = new QaUnregistered
    u.name = "U"
    root.addChild(u)
    own(root, u)
    val outcome = scala.util.Try(l.pack(root).write)
    assert(outcome.isFailure, s"saved as: ${outcome.getOrElse("")}")
  }

  // ---------------------------------------------------------------------------
  // Errors.

  test("errors in a nested instance name the inner file, node and property") {
    val bad = scene(s"""{"name": "Bad", "type": "$CoinType", "props": {"value": "lots"}}""")
    val outer = scene("""{"name": "O", "type": "Node"}, {"name": "B", "instance": {"res": 1}, "parent": "."}""",
      resources = res(1, "bad.json"))
    val l = loader("bad.json" -> bad, "outer.json" -> outer)
    val e = intercept[SceneError](l.loadScene("outer.json").instantiate())
    val m = e.getMessage
    assert(m.contains("outer.json") && m.contains("bad.json") && m.contains("'value'") && m.contains("'B'"), m)
  }

  test("errors: unknown type, unknown property (a warning), override of a missing node, bad slot") {
    def err(text: String): String = intercept[SceneError](loader("x.json" -> text).loadScene("x.json").instantiate()).getMessage
    val m1 = err(scene("""{"name": "R", "type": "Node"}, {"name": "K", "type": "game.Nope", "parent": "."}"""))
    assert(m1.contains("x.json") && m1.contains("'K'") && m1.contains("game.Nope"), m1)
    val (_, warnings) = loader("x.json" -> scene("""{"name": "R", "type": "Node2D", "props": {"speed": 1}}"""))
      .loadScene("x.json").instantiateWithWarnings()
    val m2 = warnings.map(_.getMessage).mkString
    assert(m2.contains("'speed'") && m2.contains("node '.'"), m2)
    val m3 = err(scene("""{"name": "R", "type": "Node"}, {"name": "Ghost", "parent": "."}"""))
    assert(m3.contains("'Ghost'"), m3)
    val m4 = err(scene("""{"name": "R", "type": "Timer"}""", """{"from": ".", "signal": "timeout", "to": ".", "slot": "nope"}"""))
    assert(m4.contains("nope"), m4)
    val m5 = intercept[SceneError](loader().parse("""{"format": 1, "nodes": []}""", "e.json")).getMessage
    assert(m5.contains("e.json"), m5)
  }
}
