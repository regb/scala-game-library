package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys
import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

/** What Godot code calls by its Godot names. */
class GodotNamesSuite extends AnyFunSuite {

  val CoinType = "sgl.engine.scenetree.testnodes.Coin"
  val PlayerType = "sgl.engine.scenetree.testnodes.Player"

  def scene(nodes: String, connections: String = "", resources: String = ""): String =
    s"""{"format": 1, "resources": [$resources], "nodes": [$nodes], "connections": [$connections]}"""

  val coin: String = scene(
    s"""{"name": "Coin", "type": "$CoinType", "groups": ["coins"]},
       |{"name": "Sprite", "type": "Node2D", "parent": ".", "unique": true},
       |{"name": "Life", "type": "Timer", "parent": "."}""".stripMargin,
    """{"from": "Life", "signal": "timeout", "to": ".", "slot": "queueFree"}"""
  )

  def loader(files: (String, String)*): SceneLoader =
    SceneLoader.inMemory(FixRegistry.registry, Map("coin.json" -> coin) ++ files)

  def named[A <: Node](node: A, name: String): A = { node.name = name; node }

  def own(root: Node, nodes: Node*): Unit = nodes.foreach(_.owner = Some(root))

  // ---------------------------------------------------------------------------
  // Unique names.

  test("%Name finds a node of the scene by its unique name, from anywhere in the scene") {
    val root = named(new Node2D, "Level")
    val hud = named(new Node2D, "Hud")
    val panel = named(new Node2D, "Panel")
    val score = named(new Node2D, "Score")
    root.addChild(hud); hud.addChild(panel); panel.addChild(score)
    own(root, hud, panel, score)
    score.uniqueNameInOwner = true
    panel.uniqueNameInOwner = true
    assert(root.getNode[Node]("%Score") eq score)
    assert(hud.getNode[Node]("%Score") eq score, "through the owner")
    assert(root.getNode[Node]("%Panel/Score") eq score)
    assert(root.getNodeOrNull[Node]("%Hud") == null, "not unique")
    score.name = "Points"
    assert(root.getNodeOrNull[Node]("%Score") == null && (root.getNode[Node]("%Points") eq score))
    val taken = named(new Node2D, "Taken")
    hud.addChild(taken); taken.owner = Some(root)
    taken.uniqueNameInOwner = true
    taken.name = "Points"
    assert(!taken.uniqueNameInOwner && (root.getNode[Node]("%Points") eq score), "renamed to a taken name: not unique")
    hud.removeChild(taken)
    val other = named(new Node2D, "Points")
    hud.addChild(other); other.owner = Some(root)
    intercept[IllegalStateException](other.uniqueNameInOwner = true)
    assert(!other.uniqueNameInOwner)
    score.uniqueNameInOwner = false
    assert(root.getNodeOrNull[Node]("%Points") == null)
    other.uniqueNameInOwner = true
    assert(root.getNode[Node]("%Points") eq other)
    // Leaving the scene leaves its unique names.
    hud.removeChild(other)
    assert(root.getNodeOrNull[Node]("%Points") == null)
  }

  test("unique names are saved, and an instance's are its own") {
    val l = loader()
    val root = named(new Node2D, "Level")
    val c = l.loadScene("coin.json").instantiate()
    val label = named(new Node2D, "Label")
    root.addChild(c); root.addChild(label)
    own(root, c, label)
    label.uniqueNameInOwner = true
    assert(c.getNode[Node]("%Sprite") eq c.getNode[Node]("Sprite"), "the coin's own scene")
    assert(root.getNodeOrNull[Node]("%Sprite") == null, "not the level's")
    assert(c.getNode[Node]("Sprite").getNode[Node]("%Sprite") eq c.getNode[Node]("Sprite"))
    val text = l.pack(root).write
    assert(text.contains("{\"name\": \"Label\", \"type\": \"Node2D\", \"parent\": \".\", \"unique\": true}"), text)
    assert(!text.contains("Sprite"), "the coin's unique name is in coin.json")
    val back = l.parse(text).instantiate()
    assert(back.getNode[Node]("%Label") eq back.getNode[Node]("Label"))
    assert(l.pack(back).write === text)
  }

  // ---------------------------------------------------------------------------
  // Duplicate.

  test("duplicate copies properties, groups, owners, unique names, instances and connections inside") {
    val l = loader()
    val root = named(new Node2D, "Level")
    val team = named(new Node2D, "Team")
    val p = named(new Player, "P")
    p.speed = 33
    p.addToGroup("players", persistent = true)
    p.addToGroup("live")
    val c = l.loadScene("coin.json").instantiate()
    c.asInstanceOf[Coin].value = 9
    val outside = named(new Player, "Outside")
    root.addChild(team); team.addChild(p); team.addChild(c); root.addChild(outside)
    own(root, team, p, c, outside)
    p.uniqueNameInOwner = true
    assert(l.registry.connect(c, "picked", p, "onCoinPicked").isRight)
    assert(l.registry.connect(c, "picked", outside, "onCoinPicked").isRight)

    val copy = team.duplicate(l.registry)
    assert(copy.getParent == null && copy.owner.isEmpty)
    val p2 = copy.getNode[Player]("P")
    val c2 = copy.getNode[Coin]("Coin")
    assert(p2 ne p)
    assert(p2.speed === 33 && p2.persistentGroups === Vector("players") && p2.groups === Vector("players", "live"))
    assert(p2.owner.isEmpty, "owned by the level, outside the copy")
    assert(p2.uniqueNameInOwner)
    assert(c2.value === 9 && c2.sceneFilePath === "coin.json")
    assert(c2.getNode[Node]("Sprite").owner.exists(_ eq c2), "the instance's nodes are the instance's")
    assert(c2.getNode[Node]("%Sprite") eq c2.getNode[Node]("Sprite"))
    c2.picked.emit(c2)
    assert(p2.coins === 1 && p.coins === 0, "to the copy of the target")
    assert(outside.coins === 1, "to the same target outside")
    // The timer of the copy still frees it: the coin's own connection is copied.
    assert(c2.getNode[Timer]("Life").timeout.connectionCount === 1)

    // In the level, the copy saves as the original does.
    root.addChild(copy)
    own(root, copy, p2, c2)
    assert(!p2.uniqueNameInOwner && (root.getNode[Node]("%P") eq p), "the name was taken: as Godot, the copy is not unique")
    val data = l.pack(root).data
    val names = data.nodes.map(_.path)
    assert(names.contains("Team2/P") && names.contains("Team2/Coin"), names)
    assert(data.nodes.find(_.path == "Team2/Coin").exists(_.instance.isDefined))
    // In a tree, duplicate() takes the node types of its host.
    val tree = new SceneTree(TreeHost.headless(resources = l))
    val again = l.loadScene("coin.json").instantiate()
    tree.root.addChild(again)
    assert(again.duplicate().getNode[Node]("Life").isInstanceOf[Timer])
    intercept[IllegalStateException](new QaUnregistered().duplicate())
  }

  // ---------------------------------------------------------------------------
  // Quit.

  test("quit asks the host to stop, once, with an exit code") {
    val tree = new SceneTree
    var codes = Vector.empty[Int]
    tree.quitRequested.connect(code => codes :+= code)
    assert(!tree.isQuitRequested)
    val n = new Node
    tree.root.addChild(n)
    n.getTree.notNull.quit(3)
    n.getTree.notNull.quit(4)
    assert(tree.isQuitRequested && tree.exitCode === 3 && codes === Vector(3))
    tree.frame(0) // the tree still runs: the host decides
  }

  // ---------------------------------------------------------------------------
  // Finding nodes.

  test("findChild and findChildren: Godot's patterns, recursion and owned nodes") {
    val root = named(new Node2D, "Level")
    val enemies = named(new Node2D, "Enemies")
    val e1 = named(new Player, "Enemy1")
    val e2 = named(new Coin, "Enemy2")
    val boss = named(new Player, "BigBoss")
    val byCode = named(new Player, "Enemy3")
    root.addChild(enemies); enemies.addChild(e1); enemies.addChild(e2); enemies.addChild(boss)
    enemies.addChild(byCode)
    own(root, enemies, e1, e2, boss)
    assert(root.findChild("Enemy?") eq e1)
    assert(root.findChild("Enemy?", recursive = false) == null)
    assert(root.findChild("*Boss") eq boss)
    assert(root.findChild("Enemy3") == null, "added by code, without owner")
    assert(root.findChild("Enemy3", owned = false) eq byCode)
    assert(root.findChildren("Enemy*") === Vector(e1, e2))
    assert(root.findChildren("*", "Player") === Vector(e1, boss))
    assert(root.findChildren("", "Node2D", owned = false) === Vector(enemies, e1, e2, boss, byCode))
    assert(root.findChildren("*", "CanvasItem", recursive = false) === Vector(enemies))
    assert(Node.globMatch("a*b?c", "aXXbYc") && Node.globMatch("*", "") && !Node.globMatch("a?", "a"))
    assert(Node.globMatch("**x*", "abxcd") && !Node.globMatch("abc", "abd"))
  }

  // ---------------------------------------------------------------------------
  // Input.

  test("inside input(event): event.isActionPressed, isActionReleased, isAction, isEcho, and Input") {
    val tree = new SceneTree
    tree.input.addAction("jump", InputTrigger.Key(Keys.Space))
    Seq("left", "right", "up", "down").zip(Seq(Keys.Left, Keys.Right, Keys.Up, Keys.Down)).foreach { (a, k) =>
      tree.input.addAction(a, InputTrigger.Key(k))
    }
    val j = new Jumper
    tree.root.addChild(j)
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true))
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true, echo = true))
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = false))
    tree.dispatchInput(InputEvent.Key(Keys.A, pressed = true))
    assert(j.log === Vector("pressed", "just", "echo", "released", "other"))
    tree.dispatchInput(InputEvent.Key(Keys.Right, pressed = true))
    tree.dispatchInput(InputEvent.Key(Keys.Down, pressed = true))
    tree.frame(1f / 60)
    val d = 1f / math.sqrt(2).toFloat
    assert(math.abs(j.position.x - d) < 1e-5 && math.abs(j.position.y - d) < 1e-5, j.position)
    assert(InputEvent.Action("jump", pressed = true).isPressed && InputEvent.Touch(0, pressed = false, Vec2(0, 0)).isReleased)
    assert(!InputEvent.Text("x").isPressed && !InputEvent.Text("x").isReleased && !InputEvent.Text("x").isEcho)
    assert(tree.input.getActionStrength(InputEvent.Action("jump", pressed = true, strength = 0.25f), "jump") === 0.25f)
  }

  // ---------------------------------------------------------------------------
  // Aliases.

  test("Godot's spellings: getChildren, getChildCount, getIndex, getPath, moveLocalX and moveLocalY") {
    val tree = new SceneTree
    val p = named(new Node2D, "P")
    val a = named(new Node2D, "A")
    val b = named(new Node2D, "B")
    tree.root.addChild(p); p.addChild(a); p.addChild(b)
    assert(p.getChildren === Vector(a, b) && p.getChildCount === 2 && b.getIndex === 1)
    assert(b.getPath === "/root/P/B")
    a.rotation = (math.Pi / 2).toFloat
    a.scale = Vec2(2, 3)
    a.moveLocalX(10)
    assert(math.abs(a.position.x) < 1e-4 && math.abs(a.position.y - 10) < 1e-4, a.position)
    a.position = Vec2(0, 0)
    a.moveLocalY(1, scaled = true)
    assert(math.abs(a.position.x + 3) < 1e-4 && math.abs(a.position.y) < 1e-4, a.position)
  }
}
