package sgl.engine.scenetree.smoke

import sgl.engine.scenetree._
import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

/** Runs the engine end to end, to be linked and run on Scala.js and Scala
  * Native, where the unit tests do not run: derived node types, a scene file
  * with an instance, connections, a tree driven for a few frames, and a round
  * trip back to the same text. Prints "scenetree smoke ok" or throws.
  */
object CrossSmoke {

  private val coin =
    """{"format": 1, "nodes": [
      |  {"name": "Coin", "type": "sgl.engine.scenetree.testnodes.Coin"},
      |  {"name": "Life", "type": "Timer", "parent": ".", "props": {"waitTime": 0.5, "oneShot": true, "autostart": true}}
      |], "connections": [{"from": "Life", "signal": "timeout", "to": ".", "slot": "queueFree"}]}""".stripMargin

  private val level =
    """{"format": 1, "resources": [{"id": 1, "type": "Scene", "path": "coin.json"}], "nodes": [
      |  {"name": "Level", "type": "Node2D"},
      |  {"name": "Player", "type": "sgl.engine.scenetree.testnodes.Player", "parent": ".",
      |   "props": {"position": [10, 20], "speed": 250, "team": "Green", "tags": ["a"]}},
      |  {"name": "Coin1", "instance": {"res": 1}, "parent": ".", "props": {"value": 3}}
      |], "connections": [{"from": "Coin1", "signal": "picked", "to": "Player", "slot": "onCoinPicked"}]}""".stripMargin

  private def check(condition: Boolean, what: String): Unit =
    if(!condition) throw new AssertionError(s"scenetree smoke failed: $what")

  def run(): Unit = {
    val loader = SceneLoader.inMemory(TestRegistry.registry, Map("coin.json" -> coin, "level.json" -> level))
    val tree = new SceneTree(TreeHost.headless(resources = loader))
    tree.changeSceneToFile("level.json")
    tree.frame(0)
    val scene = tree.currentScene.getOrElse(throw new AssertionError("no scene"))
    val player = scene.getNode[Player]("Player")
    check(player.position == Vec2(10, 20), "position")
    check(player.speed == 250f && player.team == Team.Green && player.tags == Vector("a"), "properties")
    check(player.toString == "Player:Player", s"class name, got $player")
    val coinNode = scene.getNode[Coin]("Coin1")
    check(coinNode.value == 3, "override")
    coinNode.picked.emit(player)
    check(player.coins == 1, "connection")

    val text = loader.pack(scene).write
    check(loader.pack(loader.parse(text).instantiate()).write == text, "round trip")

    (1 to 40).foreach(_ => tree.frame(1f / 60))
    check(coinNode.isFreed, "timer and queueFree")
    check(scene.childCount == 1, "freed child removed")
    runtimeClasses()
    println("scenetree smoke ok")
  }

  // What uses classes at runtime: the checks of connections, the exact type
  // of a node, findChildren by class name, and copies.
  private def runtimeClasses(): Unit = {
    val registry = FixRegistry.registry
    val player = new Player
    val watcher = new Watcher
    val coinNode = new Coin
    check(registry.connect(player, "hit", player, "onCoinPicked").isLeft, "an Int signal to a Node slot")
    check(registry.connect(coinNode, "picked", watcher, "onPlayer").isRight, "a Node signal to a Player slot")
    check(registry.connect(player, "hit", watcher, "onAnything").isRight, "an Int signal to an Any slot")
    player.hit.emit(2)
    check(watcher.anything == Vector(2), "an Int to Any")
    check(registry.exactTypeOf(new Node2D { override def toString = "anonymous" }).isRight, "an anonymous class")
    check(registry.exactTypeOf(new Goblin).isRight && registry.exactTypeOf(player).isRight, "exact types")
    val root = new Node2D
    root.name = "Root"
    root.addChild(player)
    player.owner = Some(root)
    player.uniqueNameInOwner = true
    check(root.findChildren("*", "Node2D") == Vector(player) && root.findChildren("*", "CanvasItem") == Vector(player), "findChildren")
    check(root.getNode[Node]("%Player") eq player, "unique name")
    val copy = root.duplicate(registry)
    check(copy.getNode[Player]("%Player").isInstanceOf[Player], "duplicate")
    val values = new QaValues
    values.name = "V"
    values.f = Float.NaN
    values.l = Long.MaxValue
    val loader = SceneLoader.inMemory(registry, Map.empty)
    val text = loader.pack(values).write
    val back = loader.parse(text).instantiate().asInstanceOf[QaValues]
    check(back.f.isNaN && back.l == Long.MaxValue, s"NaN and a big Long, from $text")
  }

  def main(args: Array[String]): Unit = run()
}
