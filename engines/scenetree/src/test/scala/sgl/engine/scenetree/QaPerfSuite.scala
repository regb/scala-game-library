package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

/** Coarse checks of how costs grow with the size of a scene. The bounds are
  * an order of magnitude above what a linear implementation takes, so that a
  * loaded machine does not make them fail.
  */
class QaPerfSuite extends AnyFunSuite {

  def millis(body: => Unit): Long = {
    val start = System.nanoTime()
    body
    (System.nanoTime() - start) / 1000000
  }

  test("KNOWN BUG: adding 1500 children of the same name (spawning) is not cubic") {
    val parent = new Node
    // Unnamed nodes are named after their class: every Bullet is "Bullet"
    // and the next free number is searched from 2 with a scan of the
    // siblings for each candidate.
    val ms = millis((1 to 1500).foreach(_ => parent.addChild(new Node)))
    info(s"1500 same-name addChild: $ms ms")
    assert(parent.childCount === 1500)
    assert(ms < 1000, s"$ms ms")
  }

  test("KNOWN BUG: getNodesInGroup costs the size of the group, not of the tree") {
    val tree = new SceneTree
    val world = new Node
    tree.root.addChild(world)
    (1 to 20000).foreach { i => val n = new Node; n.name = s"E$i"; world.addChild(n) }
    world.getChild(0).addToGroup("player")
    tree.frame(0)
    // 5000 enemies looking for the player once each.
    val ms = millis((1 to 5000).foreach(_ => tree.getFirstNodeInGroup("player")))
    info(s"5000 group lookups in a 20000-node tree: $ms ms")
    assert(ms < 200, s"$ms ms")
  }

  test("a frame of a 5000-node tree and a 5000-node scene instantiate and pack stay fast") {
    val registry = NodeTypes.builtin
    val loader = SceneLoader.inMemory(registry, Map.empty)
    val root = new Node2D
    root.name = "Big"
    (1 to 50).foreach { i =>
      val group = new Node2D
      group.name = s"G$i"
      root.addChild(group)
      group.owner = Some(root)
      (1 to 100).foreach { j =>
        val n = new Node2D
        n.name = s"N$j"
        n.position = sgl.geometry.Vec2(i.toFloat, j.toFloat)
        group.addChild(n)
        n.owner = Some(root)
      }
    }
    var text = ""
    val packMs = millis { text = loader.pack(root).write }
    var back: Node = null
    val loadMs = millis { back = loader.parse(text).instantiate() }
    val tree = new SceneTree
    tree.root.addChild(back)
    tree.frame(1f / 60)
    val frameMs = millis((1 to 100).foreach(_ => tree.frame(1f / 60)))
    info(s"pack $packMs ms, instantiate $loadMs ms, 100 frames $frameMs ms")
    assert(packMs < 5000 && loadMs < 5000 && frameMs < 5000)
  }
}
