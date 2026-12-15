package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.geometry.Vec2

/** Areas: overlaps found after each physics step, layers and masks. */
class Area2DSuite extends AnyFunSuite {

  private def area(shape: Shape2D, at: Vec2): Area2D = {
    val a = new Area2D
    a.position = at
    val s = new CollisionShape2D
    s.shape = Some(shape)
    a.addChild(s)
    a
  }

  private val Step = 1f / 60f

  test("entered and exited, both ways, after the physics step") {
    val t = new SceneTree()
    val a = area(CircleShape2D(10), Vec2(0, 0))
    val b = area(RectangleShape2D(Vec2(10, 10)), Vec2(100, 0))
    t.root.addChild(a)
    t.root.addChild(b)
    var log = Vector.empty[String]
    a.areaEntered.connect(other => log :+= s"a+${other eq b}")
    a.areaExited.connect(other => log :+= s"a-${other eq b}")
    b.areaEntered.connect(_ => log :+= "b+")
    t.frame(Step)
    assert(log.isEmpty && !a.hasOverlappingAreas)

    b.position = Vec2(14, 0)
    assert(log.isEmpty, "nothing until the physics step")
    t.frame(Step)
    assert(log === Vector("a+true", "b+"))
    assert(a.getOverlappingAreas === Vector(b))
    assert(b.overlapsArea(a))
    t.frame(Step)
    assert(log.size === 2, "no new signal while it stays")

    b.position = Vec2(16, 0)
    t.frame(Step)
    assert(log === Vector("a+true", "b+", "a-true"))
  }

  test("rotated rectangles, scaled circles") {
    val t = new SceneTree()
    val a = area(RectangleShape2D(Vec2(20, 2)), Vec2(0, 0))
    val b = area(RectangleShape2D(Vec2(2, 2)), Vec2(0, 8))
    t.root.addChild(a)
    t.root.addChild(b)
    t.frame(Step)
    assert(!a.hasOverlappingAreas)
    a.rotation = (math.Pi / 2).toFloat
    t.frame(Step)
    assert(a.hasOverlappingAreas)

    val c = area(CircleShape2D(1), Vec2(0, 30))
    t.root.addChild(c)
    t.frame(Step)
    assert(!c.hasOverlappingAreas)
    c.scale = Vec2(25, 25)
    t.frame(Step)
    assert(c.getOverlappingAreas.toSet === Set(a, b))
  }

  test("layers, masks, monitoring, disabled shapes, and leaving the tree") {
    val t = new SceneTree()
    val player = area(CircleShape2D(5), Vec2(0, 0))
    val mob = area(CircleShape2D(5), Vec2(3, 0))
    player.collisionMask = 2
    mob.collisionLayer = 2
    mob.collisionMask = 0
    t.root.addChild(player)
    t.root.addChild(mob)
    t.frame(Step)
    assert(player.getOverlappingAreas === Vector(mob))
    assert(!mob.hasOverlappingAreas, "the mob looks at no layer")
    assert(player.getCollisionMaskValue(2) && !player.getCollisionMaskValue(1))

    mob.monitorable = false
    t.frame(Step)
    assert(!player.hasOverlappingAreas)
    mob.monitorable = true
    mob.getChild(0).asInstanceOf[CollisionShape2D].disabled = true
    t.frame(Step)
    assert(!player.hasOverlappingAreas)
    mob.getChild(0).asInstanceOf[CollisionShape2D].disabled = false
    t.frame(Step)
    assert(player.hasOverlappingAreas)

    var exited = 0
    player.areaExited.connect(_ => exited += 1)
    mob.queueFree()
    t.frame(Step)
    t.frame(Step)
    assert(exited === 1)
    assert(!player.hasOverlappingAreas)

    // Areas do not look in edit mode.
    val edit = new SceneTree(TreeHost.headless(), TreeMode.Edit)
    val x = area(CircleShape2D(5), Vec2(0, 0))
    edit.root.addChild(x)
    edit.root.addChild(area(CircleShape2D(5), Vec2(0, 0)))
    edit.frame(Step)
    assert(!x.hasOverlappingAreas)
  }

  test("an area can free what it touches from the signal") {
    val t = new SceneTree()
    val a = area(CircleShape2D(5), Vec2(0, 0))
    val b = area(CircleShape2D(5), Vec2(1, 0))
    t.root.addChild(a)
    t.root.addChild(b)
    a.areaEntered.connect(other => other.queueFree())
    t.frame(Step)
    assert(b.isFreed)
    t.frame(Step)
    assert(!a.hasOverlappingAreas)
  }
}
