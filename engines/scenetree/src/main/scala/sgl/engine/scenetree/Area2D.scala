package sgl.engine.scenetree

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.Color

/** What has collision shapes and layers, Godot's `CollisionObject2D`.
  *
  * `collisionLayer` says which layers the object is in, `collisionMask`
  * which layers it looks at, one bit per layer; both are layer 1 by default.
  * Its shapes are its enabled [[CollisionShape2D]] children.
  */
abstract class CollisionObject2D extends Node2D {
  var collisionLayer: Int = 1
  var collisionMask: Int = 1

  def setCollisionLayerValue(layer: Int, value: Boolean): Unit =
    collisionLayer = if(value) collisionLayer | (1 << (layer - 1)) else collisionLayer & ~(1 << (layer - 1))
  def getCollisionLayerValue(layer: Int): Boolean = (collisionLayer & (1 << (layer - 1))) != 0
  def setCollisionMaskValue(layer: Int, value: Boolean): Unit =
    collisionMask = if(value) collisionMask | (1 << (layer - 1)) else collisionMask & ~(1 << (layer - 1))
  def getCollisionMaskValue(layer: Int): Boolean = (collisionMask & (1 << (layer - 1))) != 0

  // The areas that list this object as overlapping them.
  private[scenetree] val monitoredBy = mutable.ArrayBuffer.empty[Area2D]

  /** Adds the enabled shapes, on the canvas, to `shapes`. */
  private[scenetree] def placeShapes(shapes: Shapes2D.ShapeList, owner: Int): Unit = {
    val kids = children
    var i = 0
    while(i < kids.size) {
      kids(i) match {
        case s: CollisionShape2D if !s.disabled && s.shape.isDefined => shapes.add(s.shape.get, s.globalTransform, owner)
        case _ => ()
      }
      i += 1
    }
  }

  override private[scenetree] def internalEnterTree(): Unit = tree.world2D.add(this)

  override private[scenetree] def internalExitTree(): Unit = getTree match {
    case null => ()
    case t => t.notNull.world2D.remove(this)
  }
}

object CollisionObject2D {
  given nodeType: NodeType[CollisionObject2D] = new NodeType.Impl[CollisionObject2D](
    "CollisionObject2D", Some(Node2D.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("CollisionObject2D is abstract"),
    _.isInstanceOf[CollisionObject2D],
    Vector(
      Property[CollisionObject2D, Int]("collisionLayer", _.collisionLayer, _.collisionLayer = _),
      Property[CollisionObject2D, Int]("collisionMask", _.collisionMask, _.collisionMask = _)
    ),
    Vector.empty, Vector.empty,
    source = Some(SourceLocation.ofClass[CollisionObject2D])
  )
}

/** A region that tells which areas and bodies overlap it, Godot's `Area2D`.
  *
  * At the end of each physics step, after every `physicsProcess`, an area
  * that is `monitoring` finds the `monitorable` areas and the bodies
  * ([[StaticBody2D]], [[CharacterBody2D]]) in a layer of its mask that
  * overlap it, and emits `areaEntered`, `areaExited`, `bodyEntered` and
  * `bodyExited` for the changes since the step before. Nothing is found
  * while the tree is paused, as Godot pauses physics. An area or a body that
  * leaves the tree (removed or freed) leaves the lists of the areas at once,
  * with their exit signals, and an area that leaves emits its own.
  */
class Area2D extends CollisionObject2D {
  var monitoring: Boolean = true
  var monitorable: Boolean = true

  val areaEntered: Signal[Area2D] = Signal[Area2D]()
  val areaExited: Signal[Area2D] = Signal[Area2D]()
  val bodyEntered: Signal[Node2D] = Signal[Node2D]()
  val bodyExited: Signal[Node2D] = Signal[Node2D]()

  private[scenetree] var overlapping: Vector[Area2D] = Vector.empty
  private[scenetree] var overlappingBodies: Vector[PhysicsBody2D] = Vector.empty
  // What the last step found.
  private[scenetree] val seenNow = mutable.ArrayBuffer.empty[CollisionObject2D]

  /** The areas overlapping it at the last physics step, Godot's
    * `get_overlapping_areas`.
    */
  def getOverlappingAreas: Vector[Area2D] = overlapping

  def hasOverlappingAreas: Boolean = overlapping.nonEmpty

  def overlapsArea(area: Area2D): Boolean = overlapping.exists(_ eq area)

  /** The bodies overlapping it at the last physics step, Godot's
    * `get_overlapping_bodies`.
    */
  def getOverlappingBodies: Vector[PhysicsBody2D] = overlappingBodies

  def hasOverlappingBodies: Boolean = overlappingBodies.nonEmpty

  def overlapsBody(body: Node): Boolean = overlappingBodies.exists(_ eq body)
}

object Area2D {
  given nodeType: NodeType[Area2D] = NodeType.builtin[Area2D]("Area2D", Some(CollisionObject2D.nodeType), () => new Area2D)(
    properties = Vector(
      Property[Area2D, Boolean]("monitoring", _.monitoring, _.monitoring = _),
      Property[Area2D, Boolean]("monitorable", _.monitorable, _.monitorable = _)
    ),
    signals = Vector(
      SignalInfo[Area2D]("areaEntered", "Area2D", _.areaEntered, Some(classOf[Area2D])),
      SignalInfo[Area2D]("areaExited", "Area2D", _.areaExited, Some(classOf[Area2D])),
      SignalInfo[Area2D]("bodyEntered", "Node2D", _.bodyEntered, Some(classOf[Node2D])),
      SignalInfo[Area2D]("bodyExited", "Node2D", _.bodyExited, Some(classOf[Node2D]))
    )
  )
}

/** Gives its parent [[CollisionObject2D]] a shape, Godot's `CollisionShape2D`.
  * Drawn in the editor, and in the game with `tree.debugCollisionsHint`.
  */
class CollisionShape2D extends Node2D {
  var shape: Option[Shape2D] = None
  var disabled: Boolean = false
  var debugColor: Color = Color(0f, 0.6f, 0.7f, 0.42f)

  override def editorBounds: Option[Rect2] = shape.map(_.getRect)

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    if(isInsideTree && (tree.isEditMode || tree.debugCollisionsHint)) shape.foreach {
      case CircleShape2D(r) => canvas.circle(Vec2(0, 0), r, debugColor)
      case RectangleShape2D(s) => canvas.rect(Rect2(s * -0.5f, s), debugColor)
    }
}

object CollisionShape2D {
  given nodeType: NodeType[CollisionShape2D] = NodeType.builtin[CollisionShape2D](
    "CollisionShape2D", Some(Node2D.nodeType), () => new CollisionShape2D)(
    properties = Vector(
      Property[CollisionShape2D, Option[Shape2D]]("shape", _.shape, _.shape = _),
      Property[CollisionShape2D, Boolean]("disabled", _.disabled, _.disabled = _),
      Property[CollisionShape2D, Color]("debugColor", _.debugColor, _.debugColor = _)
    )
  )
}

/** The collision objects of a tree: what Godot's physics server does for
  * areas and kinematic bodies. Shapes are circles and rectangles under any
  * transform (parallelograms when skewed).
  *
  * Each step, the shapes of every object are placed once, and a uniform grid
  * over their bounds gives the pairs to test: the cost follows the objects
  * and the pairs that are near, not every pair.
  */
private[scenetree] final class World2D(tree: SceneTree) {
  import Shapes2D.ShapeList

  private val objects = mutable.LinkedHashSet.empty[CollisionObject2D]
  private var bodyVersion = 0L

  def add(o: CollisionObject2D): Unit = {
    objects += o
    if(o.isInstanceOf[PhysicsBody2D]) bodyVersion += 1
  }

  /** An object leaves: it leaves the lists of the areas, which say so, and
    * an area says it no longer sees what it saw.
    */
  def remove(o: CollisionObject2D): Unit = {
    if(objects.remove(o)) {
      if(o.isInstanceOf[PhysicsBody2D]) bodyVersion += 1
      val watchers = o.monitoredBy.toVector
      o.monitoredBy.clear()
      o match {
        case b: Area2D => watchers.foreach(a => if(a.overlapping.exists(_ eq b)) { a.overlapping = a.overlapping.filterNot(_ eq b); a.areaExited.emit(b) })
        case b: PhysicsBody2D => watchers.foreach(a => if(a.overlappingBodies.exists(_ eq b)) { a.overlappingBodies = a.overlappingBodies.filterNot(_ eq b); a.bodyExited.emit(b) })
        case _ => ()
      }
      o match {
        case a: Area2D =>
          val areas = a.overlapping
          val bodies = a.overlappingBodies
          a.overlapping = Vector.empty
          a.overlappingBodies = Vector.empty
          areas.foreach { b => b.monitoredBy -= a; a.areaExited.emit(b) }
          bodies.foreach { b => b.monitoredBy -= a; a.bodyExited.emit(b) }
        case _ => ()
      }
    }
  }

  private def registered(o: CollisionObject2D): Boolean = objects.contains(o) && (o.getTree eq tree) && !o.isFreed

  // ---------------------------------------------------------------------------
  // The overlaps of the areas, once per physics step.

  private val stepObjects = mutable.ArrayBuffer.empty[CollisionObject2D]
  private val stepShapes = new ShapeList
  private val stepGrid = new Shapes2D.Grid
  private var shapeStart = new Array[Int](64)
  private var shapeEnd = new Array[Int](64)

  // Places the shapes of `list` in `shapes`, and the bounds of each object.
  private def placeAll(list: mutable.ArrayBuffer[CollisionObject2D], shapes: ShapeList, grid: Shapes2D.Grid): Unit = {
    val n = list.size
    if(shapeStart.length < n) {
      shapeStart = new Array[Int](n * 2)
      shapeEnd = new Array[Int](n * 2)
    }
    shapes.clear()
    grid.begin(n)
    var i = 0
    while(i < n) {
      shapeStart(i) = shapes.size
      list(i).placeShapes(shapes, i)
      shapeEnd(i) = shapes.size
      var k = shapeStart(i)
      var x0 = Float.MaxValue; var y0 = Float.MaxValue; var x1 = -Float.MaxValue; var y1 = -Float.MaxValue
      while(k < shapeEnd(i)) {
        x0 = x0.min(shapes.minX(k)); y0 = y0.min(shapes.minY(k)); x1 = x1.max(shapes.maxX(k)); y1 = y1.max(shapes.maxY(k))
        k += 1
      }
      grid.set(i, x0, y0, x1, y1, shapeEnd(i) > shapeStart(i))
      i += 1
    }
    grid.build()
  }

  private def anyOverlap(i: Int, j: Int): Boolean = {
    var a = shapeStart(i)
    while(a < shapeEnd(i)) {
      var b = shapeStart(j)
      while(b < shapeEnd(j)) {
        if(Shapes2D.overlaps(stepShapes, a, stepShapes, b)) return true
        b += 1
      }
      a += 1
    }
    false
  }

  private def sees(a: CollisionObject2D, b: CollisionObject2D): Boolean = a match {
    case area: Area2D if area.monitoring && (area.collisionMask & b.collisionLayer) != 0 =>
      b match {
        case other: Area2D => other.monitorable
        case _: PhysicsBody2D => true
        case _ => false
      }
    case _ => false
  }

  private val pairVisitor: (Int, Int) => Unit = (i, j) => {
    val a = stepObjects(i)
    val b = stepObjects(j)
    val ab = sees(a, b)
    val ba = sees(b, a)
    if((ab || ba) && anyOverlap(i, j)) {
      if(ab) a.asInstanceOf[Area2D].seenNow += b
      if(ba) b.asInstanceOf[Area2D].seenNow += a
    }
  }

  /** Finds the overlaps and emits what changed. Nothing while paused. */
  def step(): Unit = if(!tree.paused && objects.nonEmpty) {
    stepObjects.clear()
    objects.foreach(o => if((o.getTree eq tree) && !o.isFreed) stepObjects += o)
    var hasArea = false
    stepObjects.foreach {
      case a: Area2D =>
        a.seenNow.clear()
        hasArea = true
      case _ => ()
    }
    if(hasArea) {
      placeAll(stepObjects, stepShapes, stepGrid)
      stepGrid.forEachPair(pairVisitor)
      // Apply, area by area: exits, then entries.
      val n = stepObjects.size
      var i = 0
      while(i < n) {
        stepObjects(i) match {
          case a: Area2D if registered(a) && changed(a) => apply(a)
          case _ => ()
        }
        i += 1
      }
    }
  }

  private def changed(a: Area2D): Boolean = {
    val seen = a.seenNow
    var areas = 0
    var i = 0
    while(i < seen.size) {
      seen(i) match {
        case b: Area2D =>
          areas += 1
          if(!a.overlapping.exists(_ eq b)) return true
        case b: PhysicsBody2D =>
          if(!a.overlappingBodies.exists(_ eq b)) return true
        case _ => ()
      }
      i += 1
    }
    areas != a.overlapping.size || seen.size - areas != a.overlappingBodies.size
  }

  private def apply(a: Area2D): Unit = {
    val seen = a.seenNow.toVector
    a.overlapping.foreach { b =>
      if(!seen.exists(_ eq b) && a.overlapping.exists(_ eq b)) {
        a.overlapping = a.overlapping.filterNot(_ eq b)
        b.monitoredBy -= a
        a.areaExited.emit(b)
      }
    }
    a.overlappingBodies.foreach { b =>
      if(!seen.exists(_ eq b) && a.overlappingBodies.exists(_ eq b)) {
        a.overlappingBodies = a.overlappingBodies.filterNot(_ eq b)
        b.monitoredBy -= a
        a.bodyExited.emit(b)
      }
    }
    seen.foreach {
      case b: Area2D =>
        if(registered(a) && registered(b) && !a.overlapping.exists(_ eq b)) {
          a.overlapping = a.overlapping :+ b
          b.monitoredBy += a
          a.areaEntered.emit(b)
        }
      case b: PhysicsBody2D =>
        if(registered(a) && registered(b) && !a.overlappingBodies.exists(_ eq b)) {
          a.overlappingBodies = a.overlappingBodies :+ b
          b.monitoredBy += a
          a.bodyEntered.emit(b)
        }
      case _ => ()
    }
  }

  // ---------------------------------------------------------------------------
  // Motion of kinematic bodies.

  // The static bodies, placed once per frame and physics step.
  private val statics = mutable.ArrayBuffer.empty[CollisionObject2D]
  private val staticShapes = new ShapeList
  private val staticGrid = new Shapes2D.Grid
  private var staticStart = new Array[Int](0)
  private var staticEnd = new Array[Int](0)
  private var staticStamp = (-1L, -1L, -1L)

  private def refreshStatics(): Unit = {
    val stamp = (tree.physicsFrames, tree.processFrames, bodyVersion)
    if(stamp != staticStamp) {
      staticStamp = stamp
      statics.clear()
      objects.foreach {
        case s: StaticBody2D if (s.getTree eq tree) && !s.isFreed => statics += s
        case _ => ()
      }
      placeAll(statics, staticShapes, staticGrid)
      staticStart = shapeStart.take(statics.size)
      staticEnd = shapeEnd.take(statics.size)
    }
  }

  private val moving = new ShapeList
  private val others = new ShapeList
  private val othersOwner = mutable.ArrayBuffer.empty[CollisionObject2D]
  private val contact = new Shapes2D.Contact

  /** Moves `body` by `motion` until it hits a body of its mask, Godot's
    * `move_and_collide`: first out of what it is in (its `margin` away),
    * then along the motion, stopping `margin` away from what it hits.
    *
    * @return the collision, if any; the body has moved unless `testOnly`.
    */
  def move(body: PhysicsBody2D, motion: Vec2, margin: Float, testOnly: Boolean): Option[KinematicCollision2D] = {
    moving.clear()
    body.placeShapes(moving, 0)
    if(moving.size == 0) {
      if(!testOnly) body.globalPosition = body.globalPosition + motion
      return None
    }
    refreshStatics()
    // What it can hit, near the path.
    var x0 = Float.MaxValue; var y0 = Float.MaxValue; var x1 = -Float.MaxValue; var y1 = -Float.MaxValue
    var smallest = Float.MaxValue
    var k = 0
    while(k < moving.size) {
      x0 = x0.min(moving.minX(k)); y0 = y0.min(moving.minY(k)); x1 = x1.max(moving.maxX(k)); y1 = y1.max(moving.maxY(k))
      smallest = smallest.min((moving.maxX(k) - moving.minX(k)).min(moving.maxY(k) - moving.minY(k)) / 2f)
      k += 1
    }
    val reach = margin + 1f
    val qx0 = x0.min(x0 + motion.x) - reach
    val qy0 = y0.min(y0 + motion.y) - reach
    val qx1 = x1.max(x1 + motion.x) + reach
    val qy1 = y1.max(y1 + motion.y) + reach
    others.clear()
    othersOwner.clear()
    staticGrid.query(qx0, qy0, qx1, qy1, i => {
      val s = statics(i)
      if(!(s eq body) && (body.collisionMask & s.collisionLayer) != 0) {
        var j = staticStart(i)
        while(j < staticEnd(i)) {
          others.copyFrom(staticShapes, j, othersOwner.size)
          othersOwner += s
          j += 1
        }
      }
    })
    objects.foreach {
      case c: CharacterBody2D if !(c eq body) && (c.getTree eq tree) && !c.isFreed && (body.collisionMask & c.collisionLayer) != 0 =>
        val before = others.size
        c.placeShapes(others, 0)
        var j = before
        while(j < others.size) {
          others.owner(j) = othersOwner.size
          othersOwner += c
          j += 1
        }
      case _ => ()
    }
    if(others.size == 0) {
      if(!testOnly) body.globalPosition = body.globalPosition + motion
      return None
    }
    val eps = 0.001f
    // The deepest contact at an offset, margin included, in `contact`.
    def deepest(ox: Float, oy: Float): Int = {
      var best = -1
      var bestDepth = -Float.MaxValue
      var nx = 0f; var ny = 0f
      var a = 0
      while(a < moving.size) {
        var b = 0
        while(b < others.size) {
          Shapes2D.penetration(moving, a, ox, oy, others, b, contact)
          if(contact.depth + margin > bestDepth) {
            bestDepth = contact.depth + margin
            best = b
            nx = contact.nx; ny = contact.ny
          }
          b += 1
        }
        a += 1
      }
      contact.depth = bestDepth; contact.nx = nx; contact.ny = ny
      best
    }
    // Out of what it is in.
    var rx = 0f
    var ry = 0f
    var round = 0
    while(round < 4 && { deepest(rx, ry); contact.depth > eps }) {
      rx += contact.nx * contact.depth
      ry += contact.ny * contact.depth
      round += 1
    }
    // Along the motion: samples, then halving.
    val length = motion.norm
    val samples = if(length == 0f) 1 else (length / smallest.max(0.5f) * 2f).ceil.toInt.max(1).min(64)
    var safe = 0f
    var unsafe = -1f
    var s = 1
    while(s <= samples && unsafe < 0f) {
      val t = s.toFloat / samples
      deepest(rx + motion.x * t, ry + motion.y * t)
      if(contact.depth > eps) unsafe = t else safe = t
      s += 1
    }
    if(unsafe >= 0f) {
      var h = 0
      while(h < 14) {
        val t = (safe + unsafe) / 2f
        deepest(rx + motion.x * t, ry + motion.y * t)
        if(contact.depth > eps) unsafe = t else safe = t
        h += 1
      }
    }
    val travel = Vec2(rx + motion.x * safe, ry + motion.y * safe)
    val result =
      if(unsafe < 0f) None
      else {
        val hit = deepest(rx + motion.x * unsafe, ry + motion.y * unsafe)
        val normal = Vec2(contact.nx, contact.ny)
        val depth = contact.depth - margin
        // The point of the shape that touches, at the safe place.
        val a = moving.nearestTo(rx + motion.x * safe, ry + motion.y * safe, -normal.x, -normal.y)
        val point = moving.support(a, -normal.x, -normal.y) + travel
        val collider = othersOwner(others.owner(hit))
        Some(new KinematicCollision2D(point, normal, travel, motion * (1f - safe), collider, depth.max(0f)))
      }
    if(!testOnly) body.globalPosition = body.globalPosition + travel
    result
  }
}

/** Shapes placed on the canvas, their tests, and a grid to find the near
  * ones, without allocating in the steady state.
  */
private[scenetree] object Shapes2D {

  /** Shapes in arrays: a circle (center, radius) or a box (center, unit axes
    * u and v, half extents along them; a parallelogram when skewed).
    */
  final class ShapeList {
    var size = 0
    private var capacity = 16
    var owner = new Array[Int](capacity)
    var circle = new Array[Boolean](capacity)
    var cx = new Array[Float](capacity)
    var cy = new Array[Float](capacity)
    var r = new Array[Float](capacity)
    var ux = new Array[Float](capacity)
    var uy = new Array[Float](capacity)
    var vx = new Array[Float](capacity)
    var vy = new Array[Float](capacity)
    var hx = new Array[Float](capacity)
    var hy = new Array[Float](capacity)
    var minX = new Array[Float](capacity)
    var minY = new Array[Float](capacity)
    var maxX = new Array[Float](capacity)
    var maxY = new Array[Float](capacity)

    def clear(): Unit = size = 0

    private def grow(): Unit = if(size == capacity) {
      capacity *= 2
      owner = java.util.Arrays.copyOf(owner, capacity)
      circle = java.util.Arrays.copyOf(circle, capacity)
      def g(a: Array[Float]): Array[Float] = java.util.Arrays.copyOf(a, capacity)
      cx = g(cx); cy = g(cy); r = g(r); ux = g(ux); uy = g(uy); vx = g(vx); vy = g(vy); hx = g(hx); hy = g(hy)
      minX = g(minX); minY = g(minY); maxX = g(maxX); maxY = g(maxY)
    }

    def add(shape: Shape2D, t: Transform2D, ownerIndex: Int): Unit = {
      grow()
      val i = size
      owner(i) = ownerIndex
      cx(i) = t.origin.x
      cy(i) = t.origin.y
      shape match {
        case CircleShape2D(radius) =>
          circle(i) = true
          val s = t.scale
          r(i) = radius * math.max(math.abs(s.x), math.abs(s.y))
          minX(i) = cx(i) - r(i); maxX(i) = cx(i) + r(i); minY(i) = cy(i) - r(i); maxY(i) = cy(i) + r(i)
        case RectangleShape2D(sz) =>
          circle(i) = false
          val xn = t.x.norm
          val yn = t.y.norm
          if(xn > 0f) { ux(i) = t.x.x / xn; uy(i) = t.x.y / xn } else { ux(i) = 1f; uy(i) = 0f }
          if(yn > 0f) { vx(i) = t.y.x / yn; vy(i) = t.y.y / yn } else { vx(i) = -uy(i); vy(i) = ux(i) }
          hx(i) = math.abs(sz.x) / 2f * xn
          hy(i) = math.abs(sz.y) / 2f * yn
          val ex = hx(i) * math.abs(ux(i)) + hy(i) * math.abs(vx(i))
          val ey = hx(i) * math.abs(uy(i)) + hy(i) * math.abs(vy(i))
          minX(i) = cx(i) - ex; maxX(i) = cx(i) + ex; minY(i) = cy(i) - ey; maxY(i) = cy(i) + ey
      }
      size += 1
    }

    def copyFrom(from: ShapeList, j: Int, ownerIndex: Int): Unit = {
      grow()
      val i = size
      owner(i) = ownerIndex
      circle(i) = from.circle(j)
      cx(i) = from.cx(j); cy(i) = from.cy(j); r(i) = from.r(j)
      ux(i) = from.ux(j); uy(i) = from.uy(j); vx(i) = from.vx(j); vy(i) = from.vy(j); hx(i) = from.hx(j); hy(i) = from.hy(j)
      minX(i) = from.minX(j); minY(i) = from.minY(j); maxX(i) = from.maxX(j); maxY(i) = from.maxY(j)
      size += 1
    }

    /** The point of shape `i` furthest along (dx, dy). */
    def support(i: Int, dx: Float, dy: Float): Vec2 =
      if(circle(i)) {
        val n = math.sqrt((dx * dx + dy * dy).toDouble).toFloat
        if(n == 0f) Vec2(cx(i), cy(i)) else Vec2(cx(i) + dx / n * r(i), cy(i) + dy / n * r(i))
      } else {
        val su = if(ux(i) * dx + uy(i) * dy >= 0f) 1f else -1f
        val sv = if(vx(i) * dx + vy(i) * dy >= 0f) 1f else -1f
        Vec2(cx(i) + su * hx(i) * ux(i) + sv * hy(i) * vx(i), cy(i) + su * hx(i) * uy(i) + sv * hy(i) * vy(i))
      }

    /** The shape that reaches furthest along (dx, dy), moved by (ox, oy). */
    def nearestTo(ox: Float, oy: Float, dx: Float, dy: Float): Int = {
      var best = 0
      var bestD = -Float.MaxValue
      var i = 0
      while(i < size) {
        val p = support(i, dx, dy)
        val d = (p.x + ox) * dx + (p.y + oy) * dy
        if(d > bestD) { bestD = d; best = i }
        i += 1
      }
      best
    }
  }

  /** How deep two shapes are in each other along `normal`, which goes from
    * the second to the first; negative when apart.
    */
  final class Contact {
    var depth = 0f
    var nx = 0f
    var ny = 0f
  }

  private val scratch = new Contact

  /** Whether two shapes overlap, touching included. */
  def overlaps(a: ShapeList, i: Int, b: ShapeList, j: Int): Boolean = {
    penetration(a, i, 0f, 0f, b, j, scratch)
    scratch.depth >= 0f
  }

  // The radius of box `i` along a unit axis.
  private def radius(s: ShapeList, i: Int, nx: Float, ny: Float): Float =
    s.hx(i) * math.abs(s.ux(i) * nx + s.uy(i) * ny) + s.hy(i) * math.abs(s.vx(i) * nx + s.vy(i) * ny)

  /** The depth of shape `i` of `a`, moved by (ox, oy), in shape `j` of `b`,
    * and the direction to push it out, into `out`.
    */
  def penetration(a: ShapeList, i: Int, ox: Float, oy: Float, b: ShapeList, j: Int, out: Contact): Unit = {
    val ax = a.cx(i) + ox
    val ay = a.cy(i) + oy
    val dx = ax - b.cx(j)
    val dy = ay - b.cy(j)
    if(a.circle(i) && b.circle(j)) {
      val d = math.sqrt((dx * dx + dy * dy).toDouble).toFloat
      out.depth = a.r(i) + b.r(j) - d
      if(d > 0f) { out.nx = dx / d; out.ny = dy / d } else { out.nx = 0f; out.ny = -1f }
    } else if(!a.circle(i) && !b.circle(j)) {
      out.depth = Float.MaxValue
      def axis(nx: Float, ny: Float): Unit = {
        val c = dx * nx + dy * ny
        val o = radius(a, i, nx, ny) + radius(b, j, nx, ny) - math.abs(c)
        if(o < out.depth) {
          out.depth = o
          if(c >= 0f) { out.nx = nx; out.ny = ny } else { out.nx = -nx; out.ny = -ny }
        }
      }
      axis(-a.uy(i), a.ux(i)); axis(-a.vy(i), a.vx(i)); axis(-b.uy(j), b.ux(j)); axis(-b.vy(j), b.vx(j))
    } else if(a.circle(i)) {
      circleBox(ax, ay, a.r(i), b, j, out)
    } else {
      circleBox(b.cx(j), b.cy(j), b.r(j), a, i, ox, oy, out)
      out.nx = -out.nx
      out.ny = -out.ny
    }
  }

  // A circle in a box, the normal going from the box to the circle.
  private def circleBox(px: Float, py: Float, radiusOf: Float, s: ShapeList, j: Int, out: Contact): Unit =
    circleBox(px, py, radiusOf, s, j, 0f, 0f, out)

  private def circleBox(px: Float, py: Float, rc: Float, s: ShapeList, j: Int, ox: Float, oy: Float, out: Contact): Unit = {
    val dx = px - (s.cx(j) + ox)
    val dy = py - (s.cy(j) + oy)
    val ux = s.ux(j); val uy = s.uy(j); val vx = s.vx(j); val vy = s.vy(j)
    val hx = s.hx(j); val hy = s.hy(j)
    if(math.abs(ux * vx + uy * vy) < 1e-6f) {
      // A rectangle: the nearest point in its own axes.
      val lx = dx * ux + dy * uy
      val ly = dx * vx + dy * vy
      val qx = lx.max(-hx).min(hx)
      val qy = ly.max(-hy).min(hy)
      if(lx != qx || ly != qy) {
        val ex = lx - qx
        val ey = ly - qy
        val d = math.sqrt((ex * ex + ey * ey).toDouble).toFloat
        out.depth = rc - d
        out.nx = (ux * ex + vx * ey) / d
        out.ny = (uy * ex + vy * ey) / d
      } else {
        val inX = hx - math.abs(lx)
        val inY = hy - math.abs(ly)
        if(inX <= inY) {
          out.depth = rc + inX
          val sign = if(lx >= 0f) 1f else -1f
          out.nx = ux * sign; out.ny = uy * sign
        } else {
          out.depth = rc + inY
          val sign = if(ly >= 0f) 1f else -1f
          out.nx = vx * sign; out.ny = vy * sign
        }
      }
    } else {
      // A parallelogram: the separating axes, with the one to its nearest corner.
      out.depth = Float.MaxValue
      def axis(nx: Float, ny: Float): Unit = {
        val n = math.sqrt((nx * nx + ny * ny).toDouble).toFloat
        if(n > 0f) {
          val ax = nx / n
          val ay = ny / n
          val c = dx * ax + dy * ay
          val o = rc + hx * math.abs(ux * ax + uy * ay) + hy * math.abs(vx * ax + vy * ay) - math.abs(c)
          if(o < out.depth) {
            out.depth = o
            if(c >= 0f) { out.nx = ax; out.ny = ay } else { out.nx = -ax; out.ny = -ay }
          }
        }
      }
      axis(-uy, ux)
      axis(-vy, vx)
      var best = Float.MaxValue
      var bx = 0f
      var by = 0f
      var su = -1
      while(su <= 1) {
        var sv = -1
        while(sv <= 1) {
          val cxr = su * hx * ux + sv * hy * vx
          val cyr = su * hx * uy + sv * hy * vy
          val ex = dx - cxr
          val ey = dy - cyr
          val d = ex * ex + ey * ey
          if(d < best) { best = d; bx = ex; by = ey }
          sv += 2
        }
        su += 2
      }
      axis(bx, by)
      if(out.depth == Float.MaxValue) { out.depth = rc; out.nx = 0f; out.ny = -1f }
    }
  }

  /** A uniform grid over the bounds of objects, rebuilt for each use, that
    * gives the pairs of objects whose bounds share a cell, each once.
    */
  final class Grid {
    private var n = 0
    private var x0 = new Array[Float](64)
    private var y0 = new Array[Float](64)
    private var x1 = new Array[Float](64)
    private var y1 = new Array[Float](64)
    private var present = new Array[Boolean](64)
    private var cell = 64f
    // The objects too large for cells, tested against every other.
    private val big = mutable.ArrayBuffer.empty[Int]
    // Open addressing: cell key -> first entry; entries chained.
    private var keys = new Array[Long](256)
    private var heads = new Array[Int](256)
    private var used = new Array[Boolean](256)
    private var entryObject = new Array[Int](256)
    private var entryNext = new Array[Int](256)
    private var entries = 0
    private var cellList = new Array[Int](256)
    private var cells = 0
    private var stamp = new Array[Int](64)
    private var stampValue = 0

    def begin(count: Int): Unit = {
      n = count
      if(x0.length < count) {
        val c = count * 2
        x0 = new Array[Float](c); y0 = new Array[Float](c); x1 = new Array[Float](c); y1 = new Array[Float](c)
        present = new Array[Boolean](c)
        stamp = new Array[Int](c)
        stampValue = 0
      }
    }

    def set(i: Int, minX: Float, minY: Float, maxX: Float, maxY: Float, has: Boolean): Unit = {
      x0(i) = minX; y0(i) = minY; x1(i) = maxX; y1(i) = maxY
      present(i) = has && !minX.isNaN && !minY.isNaN && !maxX.isNaN && !maxY.isNaN
    }

    private def key(cx: Int, cy: Int): Long = (cx.toLong << 32) ^ (cy.toLong & 0xffffffffL)

    private def slot(k: Long): Int = {
      val mask = keys.length - 1
      var h = (java.lang.Long.hashCode(k * 0x9e3779b97f4a7c15L) & 0x7fffffff) & mask
      while(used(h) && keys(h) != k) h = (h + 1) & mask
      h
    }

    private def insert(cx: Int, cy: Int, obj: Int): Unit = {
      val k = key(cx, cy)
      val h = slot(k)
      if(!used(h)) {
        used(h) = true
        keys(h) = k
        heads(h) = -1
        if(cells == cellList.length) cellList = java.util.Arrays.copyOf(cellList, cells * 2)
        cellList(cells) = h
        cells += 1
      }
      if(entries == entryObject.length) {
        entryObject = java.util.Arrays.copyOf(entryObject, entries * 2)
        entryNext = java.util.Arrays.copyOf(entryNext, entries * 2)
      }
      entryObject(entries) = obj
      entryNext(entries) = heads(h)
      heads(h) = entries
      entries += 1
    }

    private def cellOf(v: Float): Int = {
      val c = math.floor((v / cell).toDouble)
      if(c > Int.MaxValue / 2) Int.MaxValue / 2 else if(c < Int.MinValue / 2) Int.MinValue / 2 else c.toInt
    }

    def build(): Unit = {
      // Cells about twice the usual size of an object.
      var sum = 0.0
      var count = 0
      var i = 0
      while(i < n) {
        if(present(i)) {
          sum += math.max(x1(i) - x0(i), y1(i) - y0(i)).toDouble
          count += 1
        }
        i += 1
      }
      cell = if(count == 0) 64f else (2.0 * sum / count).toFloat.max(1f)
      // A table of at least twice the cells there may be.
      var capacity = keys.length
      while(capacity < count * 8) capacity *= 2
      if(capacity != keys.length) {
        keys = new Array[Long](capacity); heads = new Array[Int](capacity); used = new Array[Boolean](capacity)
      } else {
        var c = 0
        while(c < cells) { used(cellList(c)) = false; c += 1 }
      }
      cells = 0
      entries = 0
      big.clear()
      i = 0
      while(i < n) {
        if(present(i)) {
          val cx0 = cellOf(x0(i)); val cx1 = cellOf(x1(i)); val cy0 = cellOf(y0(i)); val cy1 = cellOf(y1(i))
          if((cx1.toLong - cx0 + 1) * (cy1.toLong - cy0 + 1) > 16L) big += i
          else {
            var cx = cx0
            while(cx <= cx1) {
              var cy = cy0
              while(cy <= cy1) {
                if(cells * 2 >= keys.length) grow()
                insert(cx, cy, i)
                cy += 1
              }
              cx += 1
            }
          }
        }
        i += 1
      }
    }

    // Too many entries for the table: a larger one, filled again.
    private def grow(): Unit = {
      val oldKeys = keys
      val oldHeads = heads
      val oldUsed = used
      keys = new Array[Long](oldKeys.length * 2); heads = new Array[Int](oldKeys.length * 2); used = new Array[Boolean](oldKeys.length * 2)
      cells = 0
      var h = 0
      while(h < oldKeys.length) {
        if(oldUsed(h)) {
          val s = slot(oldKeys(h))
          used(s) = true
          keys(s) = oldKeys(h)
          heads(s) = oldHeads(h)
          if(cells == cellList.length) cellList = java.util.Arrays.copyOf(cellList, cells * 2)
          cellList(cells) = s
          cells += 1
        }
        h += 1
      }
    }

    private def boundsMeet(a: Int, b: Int): Boolean =
      x0(a) <= x1(b) && x0(b) <= x1(a) && y0(a) <= y1(b) && y0(b) <= y1(a)

    /** Calls `visit` once for each pair of objects whose bounds meet. */
    def forEachPair(visit: (Int, Int) => Unit): Unit = {
      var c = 0
      while(c < cells) {
        val h = cellList(c)
        val cx = (keys(h) >> 32).toInt
        val cy = keys(h).toInt
        var e = heads(h)
        while(e >= 0) {
          val a = entryObject(e)
          var f = entryNext(e)
          while(f >= 0) {
            val b = entryObject(f)
            // The pair is visited in the cell of the corner where their
            // bounds start to meet, only.
            if(boundsMeet(a, b) && cellOf(x0(a).max(x0(b))) == cx && cellOf(y0(a).max(y0(b))) == cy) {
              if(a < b) visit(a, b) else visit(b, a)
            }
            f = entryNext(f)
          }
          e = entryNext(e)
        }
        c += 1
      }
      var i = 0
      while(i < big.size) {
        val a = big(i)
        var b = 0
        while(b < n) {
          if(present(b) && b != a && boundsMeet(a, b)) {
            // Two large ones meet once, from the first of them.
            val other = big.indexOf(b)
            if(other < 0 || other > i) { if(a < b) visit(a, b) else visit(b, a) }
          }
          b += 1
        }
        i += 1
      }
    }

    /** Calls `visit` once for each object whose bounds meet a rectangle. */
    def query(qx0: Float, qy0: Float, qx1: Float, qy1: Float, visit: Int => Unit): Unit = {
      stampValue += 1
      if(stampValue == Int.MaxValue) { java.util.Arrays.fill(stamp, 0); stampValue = 1 }
      def meets(i: Int): Boolean = x0(i) <= qx1 && qx0 <= x1(i) && y0(i) <= qy1 && qy0 <= y1(i)
      val cx0 = cellOf(qx0); val cx1 = cellOf(qx1); val cy0 = cellOf(qy0); val cy1 = cellOf(qy1)
      if((cx1.toLong - cx0 + 1) * (cy1.toLong - cy0 + 1) > cells.toLong + 16L) {
        var i = 0
        while(i < n) { if(present(i) && meets(i)) visit(i); i += 1 }
      } else {
        var cx = cx0
        while(cx <= cx1) {
          var cy = cy0
          while(cy <= cy1) {
            val h = slot(key(cx, cy))
            if(used(h)) {
              var e = heads(h)
              while(e >= 0) {
                val o = entryObject(e)
                if(stamp(o) != stampValue) {
                  stamp(o) = stampValue
                  if(meets(o)) visit(o)
                }
                e = entryNext(e)
              }
            }
            cy += 1
          }
          cx += 1
        }
        var i = 0
        while(i < big.size) { if(meets(big(i))) visit(big(i)); i += 1 }
      }
    }
  }
}
