package sgl.engine.scenetree

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.Color

/** What has collision shapes and layers, Godot's `CollisionObject2D`.
  *
  * `collisionLayer` says which layers the object is in, `collisionMask`
  * which layers it looks at, one bit per layer; both are layer 1 by default.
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

  /** The enabled shapes of its [[CollisionShape2D]] children, on the canvas. */
  private[scenetree] def worldShapes: Vector[World2D.Placed] =
    children.iterator.collect {
      case s: CollisionShape2D if !s.disabled && s.shape.isDefined => World2D.place(s.shape.get, s.globalTransform)
    }.toVector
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
    Vector.empty, Vector.empty
  )
}

/** A region that tells which other areas overlap it, Godot's `Area2D`, without
  * physics bodies.
  *
  * Its shapes are its [[CollisionShape2D]] children. At the end of each
  * physics step, after every `physicsProcess`, an area that is `monitoring`
  * finds the `monitorable` areas in a layer of its mask that overlap it, and
  * emits `areaEntered` and `areaExited` for the changes since the step
  * before. An area that leaves the tree is exited at the next step.
  */
class Area2D extends CollisionObject2D {
  var monitoring: Boolean = true
  var monitorable: Boolean = true

  val areaEntered: Signal[Area2D] = Signal[Area2D]()
  val areaExited: Signal[Area2D] = Signal[Area2D]()

  private[scenetree] var overlapping: Vector[Area2D] = Vector.empty

  /** The areas overlapping it at the last physics step, Godot's
    * `get_overlapping_areas`.
    */
  def getOverlappingAreas: Vector[Area2D] = overlapping

  def hasOverlappingAreas: Boolean = overlapping.nonEmpty

  def overlapsArea(area: Area2D): Boolean = overlapping.exists(_ eq area)

  override private[scenetree] def internalEnterTree(): Unit = tree.world2D.add(this)

  override private[scenetree] def internalExitTree(): Unit = getTree match {
    case null => ()
    case t => t.notNull.world2D.remove(this)
  }
}

object Area2D {
  given nodeType: NodeType[Area2D] = NodeType.builtin[Area2D]("Area2D", Some(CollisionObject2D.nodeType), () => new Area2D)(
    properties = Vector(
      Property[Area2D, Boolean]("monitoring", _.monitoring, _.monitoring = _),
      Property[Area2D, Boolean]("monitorable", _.monitorable, _.monitorable = _)
    ),
    signals = Vector(
      SignalInfo[Area2D]("areaEntered", "Area2D", _.areaEntered),
      SignalInfo[Area2D]("areaExited", "Area2D", _.areaExited)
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

/** The areas of a tree and their overlaps: what Godot's physics server does
  * for areas. Shapes are circles and convex quadrilaterals (rectangles under
  * any transform).
  */
private[scenetree] final class World2D(tree: SceneTree) {
  private val areas = mutable.LinkedHashSet.empty[Area2D]

  def add(area: Area2D): Unit = areas += area
  def remove(area: Area2D): Unit = areas -= area

  /** Finds the overlaps and emits what changed. */
  def step(): Unit = {
    if(areas.isEmpty && !hasLeftovers) return
    val list = areas.toVector.filter(a => (a.getTree eq tree) && !a.isFreed)
    val shapes = list.map(a => a -> a.worldShapes).toMap
    val now = mutable.LinkedHashMap.empty[Area2D, Vector[Area2D]]
    list.foreach { a =>
      val seen =
        if(!a.monitoring) Vector.empty
        else list.filter { b =>
          (b ne a) && b.monitorable && (a.collisionMask & b.collisionLayer) != 0 &&
            shapes(a).exists(sa => shapes(b).exists(sb => World2D.overlap(sa, sb)))
        }
      now(a) = seen
    }
    // Areas that left keep what they saw until they are told it ended.
    val changes = mutable.ArrayBuffer.empty[() => Unit]
    (tracked ++ list).distinct.foreach { a =>
      val before = a.overlapping
      val after = now.getOrElse(a, Vector.empty)
      a.overlapping = after
      before.filterNot(b => after.exists(_ eq b)).foreach(b => changes += (() => a.areaExited.emit(b)))
      after.filterNot(b => before.exists(_ eq b)).foreach(b => changes += (() => a.areaEntered.emit(b)))
    }
    tracked = list.filter(_.overlapping.nonEmpty)
    changes.foreach(_())
  }

  // Areas with overlaps at the last step, to clear those that left.
  private var tracked: Vector[Area2D] = Vector.empty
  private def hasLeftovers: Boolean = tracked.nonEmpty
}

private[scenetree] object World2D {
  /** A shape on the canvas. */
  sealed trait Placed
  final case class Circle(center: Vec2, radius: Float) extends Placed
  /** A convex polygon, in order around it. */
  final case class Convex(points: Vector[Vec2]) extends Placed

  def place(shape: Shape2D, transform: Transform2D): Placed = shape match {
    case CircleShape2D(r) =>
      val s = transform.scale
      Circle(transform.origin, r * math.max(math.abs(s.x), math.abs(s.y)))
    case RectangleShape2D(size) =>
      val h = size * 0.5f
      Convex(Vector(Vec2(-h.x, -h.y), Vec2(h.x, -h.y), Vec2(h.x, h.y), Vec2(-h.x, h.y)).map(transform(_)))
  }

  def overlap(a: Placed, b: Placed): Boolean = (a, b) match {
    case (Circle(c1, r1), Circle(c2, r2)) =>
      val d = c1 - c2
      d.x * d.x + d.y * d.y <= (r1 + r2) * (r1 + r2)
    case (Convex(p), Convex(q)) => !separated(p, q, axes(p) ++ axes(q))
    case (Circle(c, r), Convex(p)) => circlePolygon(c, r, p)
    case (Convex(p), Circle(c, r)) => circlePolygon(c, r, p)
  }

  private def axes(points: Vector[Vec2]): Vector[Vec2] =
    points.indices.map { i =>
      val e = points((i + 1) % points.size) - points(i)
      Vec2(-e.y, e.x)
    }.filter(_.nonZero).toVector

  private def project(points: Vector[Vec2], axis: Vec2): (Float, Float) = {
    var min = Float.MaxValue
    var max = -Float.MaxValue
    points.foreach { p =>
      val d = p.x * axis.x + p.y * axis.y
      if(d < min) min = d
      if(d > max) max = d
    }
    (min, max)
  }

  private def separated(p: Vector[Vec2], q: Vector[Vec2], axes: Vector[Vec2]): Boolean = axes.exists { axis =>
    val (minP, maxP) = project(p, axis)
    val (minQ, maxQ) = project(q, axis)
    maxP < minQ || maxQ < minP
  }

  private def circlePolygon(center: Vec2, radius: Float, polygon: Vector[Vec2]): Boolean = {
    if(polygon.isEmpty) return false
    val closest = polygon.minBy(p => (p - center).norm)
    val toCenter = center - closest
    val extra = if(toCenter.nonZero) Vector(toCenter) else Vector.empty
    !(axes(polygon) ++ extra).exists { axis =>
      val length = axis.norm
      val (min, max) = project(polygon, axis)
      val c = center.x * axis.x + center.y * axis.y
      val r = radius * length
      max < c - r || c + r < min
    }
  }
}
