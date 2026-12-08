package sgl.editor.model

import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The pan and zoom of the 2D viewport: from the canvas of the scene to
  * pixels of the viewport.
  */
final class ViewCamera(var pan: Vec2 = Vec2(40, 40), var zoom: Float = 1f) {
  def transform: Transform2D = Transform2D(Vec2(zoom, 0), Vec2(0, zoom), pan)

  def toWorld(screen: Vec2): Vec2 = Vec2((screen.x - pan.x) / zoom, (screen.y - pan.y) / zoom)

  def toScreen(world: Vec2): Vec2 = Vec2(world.x * zoom + pan.x, world.y * zoom + pan.y)

  /** Zooms by `factor` keeping the point under `screen` where it is, as the
    * wheel does in Godot.
    */
  def zoomAt(screen: Vec2, factor: Float): Unit = {
    val world = toWorld(screen)
    zoom = (zoom * factor).max(ViewCamera.MinZoom).min(ViewCamera.MaxZoom)
    pan = Vec2(screen.x - world.x * zoom, screen.y - world.y * zoom)
  }

  /** Shows `rect` of the canvas in the middle of a view of `size`, with a
    * margin: Godot's "Frame Selection" (F) and the first view of a scene.
    */
  def frame(rect: Rect2, size: Vec2): Unit = {
    val w = rect.width.max(1f)
    val h = rect.height.max(1f)
    zoom = ((size.x * 0.8f / w).min(size.y * 0.8f / h)).max(ViewCamera.MinZoom).min(ViewCamera.MaxZoom)
    if(rect.width <= 1f && rect.height <= 1f) zoom = 1f
    val c = rect.center
    pan = Vec2(size.x / 2f - c.x * zoom, size.y / 2f - c.y * zoom)
  }

  def state: ViewState = ViewState(pan, zoom)

  def restore(s: ViewState): Unit = {
    pan = s.pan
    zoom = s.zoom.max(ViewCamera.MinZoom).min(ViewCamera.MaxZoom)
  }
}

object ViewCamera {
  val MinZoom = 1f / 64f
  val MaxZoom = 64f
}

/** The tools of Godot's 2D toolbar. */
enum Tool2D(val key: String) {
  case Select extends Tool2D("Q")
  case Move extends Tool2D("W")
  case Rotate extends Tool2D("E")
  case Scale extends Tool2D("S")
}

/** A part of the gizmo the mouse can hold. */
enum Handle {
  case FreeMove, MoveX, MoveY, Rotate, ScaleX, ScaleY, ScaleBoth
}

/** Where canvas items are on the canvas, and which one is under a point:
  * what the viewport picks with, from `CanvasItem.editorBounds`.
  */
object Picking {

  /** From the item's own space to the canvas, as the drawing places it:
    * through its canvas layer if it is in one.
    */
  def itemToCanvas(item: CanvasItem): Transform2D =
    item.getCanvasLayerNode.map(_.transform).getOrElse(Transform2D.Identity) * item.globalTransform

  /** The rectangle of an item in its own space, as the viewport selects and
    * frames it: what it draws ([[CanvasItem.editorBounds]]); for a collision
    * object that draws nothing, its shapes (an Area2D is selected by its
    * collision shapes, as in Godot); none for the others.
    */
  def localBounds(item: CanvasItem): Option[Rect2] = item.editorBounds.orElse {
    item match {
      case body: CollisionObject2D =>
        val boxes = body.children.collect { case shape: CollisionShape2D => shape }.flatMap { shape =>
          shape.editorBounds.map { r =>
            val b = r.abs
            val points = Vector(b.position, Vec2(b.end.x, b.y), b.end, Vec2(b.x, b.end.y)).map(shape.transform(_))
            val min = points.reduce(_.pmin(_))
            Rect2(min, points.reduce(_.pmax(_)) - min)
          }
        }
        if(boxes.isEmpty) None else Some(boxes.reduce(_.merge(_)))
      case _ => None
    }
  }

  /** The frame of a camera on the canvas, in its own space: the size the
    * game is made for over its zoom, around it or from it as its anchor
    * says. Godot draws it for every Camera2D.
    */
  def cameraFrame(camera: Camera2D, viewportSize: Vec2): Rect2 = {
    val zoom = Vec2(if(camera.zoom.x == 0f) 1f else camera.zoom.x, if(camera.zoom.y == 0f) 1f else camera.zoom.y)
    val size = Vec2(viewportSize.x / zoom.x, viewportSize.y / zoom.y)
    camera.anchorMode match {
      case AnchorMode.DragCenter => Rect2(camera.offset - size * 0.5f, size)
      case _ => Rect2(camera.offset, size)
    }
  }

  /** The size of the marker of an item without bounds, in pixels of the
    * viewport: an icon, as Godot's.
    */
  val MarkerSize = 16f

  /** The corners of an item's bounds on the canvas, if it has bounds. */
  def corners(item: CanvasItem): Option[Vector[Vec2]] = localBounds(item).map { r =>
    val t = itemToCanvas(item)
    val b = r.abs
    Vector(b.position, Vec2(b.end.x, b.y), b.end, Vec2(b.x, b.end.y)).map(t(_))
  }

  /** The corners of a rectangle of an item's space on the canvas. */
  def cornersOf(item: CanvasItem, r: Rect2): Vector[Vec2] = {
    val t = itemToCanvas(item)
    val b = r.abs
    Vector(b.position, Vec2(b.end.x, b.y), b.end, Vec2(b.x, b.end.y)).map(t(_))
  }

  /** The smallest rectangle around an item on the canvas: its bounds, or its
    * origin.
    */
  def boundingBox(item: CanvasItem): Rect2 = corners(item) match {
    case Some(points) =>
      val min = points.reduce(_.pmin(_))
      val max = points.reduce(_.pmax(_))
      Rect2(min, max - min)
    case None => Rect2(itemToCanvas(item).origin, Vec2(0, 0))
  }

  private def inside(points: Vector[Vec2], p: Vec2): Boolean = {
    // Convex quad: same side of every edge.
    var sign = 0
    var ok = true
    var i = 0
    while(ok && i < points.size) {
      val a = points(i)
      val b = points((i + 1) % points.size)
      val cross = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)
      val s = if(cross > 0f) 1 else if(cross < 0f) -1 else 0
      if(s != 0) {
        if(sign == 0) sign = s else if(s != sign) ok = false
      }
      i += 1
    }
    ok
  }

  /** The canvas items of the scene under a point of the canvas, the one drawn
    * on top first, each given as the node a click selects. An item without
    * bounds is hit near its origin, `radius` canvas units around it.
    */
  def nodesAt(doc: SceneDocument, point: Vec2, radius: Float): Vector[Node] = {
    val drawn = CanvasDrawer.entries(doc.tree, Transform2D.Identity).map(_.item).filter(doc.contains)
    val hits = drawn.reverseIterator.filter { item =>
      corners(item) match {
        case Some(points) => inside(points, point)
        case None =>
          item match {
            case cam: Camera2D =>
              // Its marker, or the edge of its frame: inside, the scene is
              // picked.
              (itemToCanvas(cam).origin - point).norm <= radius ||
                nearEdge(cornersOf(cam, cameraFrame(cam, doc.tree.host.viewportSize)), point, radius)
            case n: Node2D => (itemToCanvas(n).origin - point).norm <= radius
            case _ => false
          }
      }
    }
    hits.flatMap(doc.selectableFor).toVector.distinct
  }

  private def nearEdge(points: Vector[Vec2], p: Vec2, radius: Float): Boolean =
    points.indices.exists { i =>
      val a = points(i)
      val b = points((i + 1) % points.size)
      val ab = b - a
      val length2 = ab.x * ab.x + ab.y * ab.y
      val t = if(length2 <= 0f) 0f else (((p.x - a.x) * ab.x + (p.y - a.y) * ab.y) / length2).max(0f).min(1f)
      (a + ab * t - p).norm <= radius
    }

  /** The nodes a rubber band selects: those of the scene whose origin is in
    * the rectangle.
    */
  def nodesIn(doc: SceneDocument, rect: Rect2): Vector[Node] = {
    val r = rect.abs
    CanvasDrawer.entries(doc.tree, Transform2D.Identity).map(_.item)
      .filter(item => doc.contains(item) && doc.isOwned(item) && r.hasPoint(itemToCanvas(item).origin))
      .distinct
  }

  /** What `nodes` cover on the canvas, for Frame Selection: their bounds and
    * those of the nodes below them (an instance is framed by what it
    * draws), the frame of a camera, else their origins.
    */
  def bounds(nodes: Seq[Node], viewportSize: Vec2 = Vec2(0, 0)): Option[Rect2] = {
    def box(points: Vector[Vec2]): Rect2 = {
      val min = points.reduce(_.pmin(_))
      Rect2(min, points.reduce(_.pmax(_)) - min)
    }
    val items = nodes.collect { case i: CanvasItem => i }
    val drawn = items.flatMap(_.selfAndDescendants.collect { case i: CanvasItem => i }).flatMap {
      case cam: Camera2D if viewportSize.x > 0f => Some(box(cornersOf(cam, cameraFrame(cam, viewportSize))))
      case i => corners(i).map(box)
    }
    val boxes = if(drawn.nonEmpty) drawn else items.map(boundingBox)
    if(boxes.isEmpty) None else Some(boxes.reduce(_.merge(_)))
  }

  /** The point the gizmo is drawn at: the origin of the first selected item. */
  def pivot(nodes: Seq[Node]): Option[Vec2] = nodes.collectFirst {
    case n: Node2D => itemToCanvas(n).origin
    case c: Control => itemToCanvas(c).origin
  }
}

/** One drag of the selection in the viewport: moved, rotated or scaled
  * live, then made one command when the mouse is released, so that the whole
  * drag is one undo step.
  *
  * Node2D are moved by their position, rotation and scale; controls by their
  * offsets (rotation and scale too).
  */
final class TransformDrag(doc: SceneDocument, val handle: Handle, nodes: Seq[Node], val pivot: Vec2, val start: Vec2) {

  private val names: Vector[String] = Vector("position", "rotation", "scale", "offsetLeft", "offsetTop", "offsetRight", "offsetBottom")

  // A node below another one dragged moves with it, not by itself too.
  private val targets: Vector[Node] = {
    val movable = nodes.filter(n => doc.contains(n) && (n.isInstanceOf[Node2D] || n.isInstanceOf[Control])).toVector.distinct
    movable.filterNot(n => movable.exists(o => (o ne n) && o.isAncestorOf(n)))
  }

  // The values of the properties when the drag started.
  private val before: Vector[(Node, Property[Node, Any], Any)] = targets.flatMap { n =>
    names.flatMap(name => Properties.find(doc.registry, n, name)).map(p => (n, p, p.get(n)))
  }

  private val startGlobal: Map[Node, Transform2D] = targets.collect { case n: Node2D => (n: Node) -> n.globalTransform }.toMap

  def isEmpty: Boolean = targets.isEmpty

  private def restore(): Unit = before.foreach((n, p, v) => p.set(n, v))

  private def snapped(v: Vec2, step: Float): Vec2 =
    if(step <= 0f) v else Vec2((v.x / step).round * step, (v.y / step).round * step)

  private def rotate(v: Vec2, angle: Float): Vec2 = {
    val c = math.cos(angle.toDouble).toFloat
    val s = math.sin(angle.toDouble).toFloat
    Vec2(v.x * c - v.y * s, v.x * s + v.y * c)
  }

  // From the canvas to the space of the parent of a node.
  private def canvasToParent(n: CanvasItem): Transform2D = {
    val layer = n.getCanvasLayerNode.map(_.transform).getOrElse(Transform2D.Identity)
    val parent = n.parentItem.map(_.globalTransform).getOrElse(Transform2D.Identity)
    (layer * parent).inverse
  }

  /** Applies the drag with the mouse at `current` on the canvas.
    *
    * @param snap a grid step for positions, 0 for none.
    */
  def update(current: Vec2, snap: Float = 0f): Unit = {
    restore()
    handle match {
      case Handle.FreeMove | Handle.MoveX | Handle.MoveY =>
        val raw = current - start
        val delta = handle match {
          case Handle.MoveX => Vec2(raw.x, 0)
          case Handle.MoveY => Vec2(0, raw.y)
          case _ => raw
        }
        // The pivot snaps to the grid; the others follow it. A mouse that
        // has not moved moves nothing: a click does not snap.
        val moved =
          if(snap <= 0f || (raw.x == 0f && raw.y == 0f)) delta
          else {
            val d = snapped(pivot + delta, snap) - pivot
            handle match {
              case Handle.MoveX => Vec2(d.x, 0)
              case Handle.MoveY => Vec2(0, d.y)
              case _ => d
            }
          }
        targets.foreach {
          case n: Node2D =>
            val g = startGlobal(n)
            val inLayer = n.getCanvasLayerNode.map(_.transform.inverse).getOrElse(Transform2D.Identity)
            n.globalPosition = g.origin + inLayer.basis(moved)
          case c: Control =>
            val d = canvasToParent(c).basis(moved)
            c.offsetLeft += d.x; c.offsetRight += d.x
            c.offsetTop += d.y; c.offsetBottom += d.y
          case _ => ()
        }
      case Handle.Rotate =>
        val a0 = math.atan2((start.y - pivot.y).toDouble, (start.x - pivot.x).toDouble)
        val a1 = math.atan2((current.y - pivot.y).toDouble, (current.x - pivot.x).toDouble)
        var angle = (a1 - a0).toFloat
        // With snapping, by steps of 15 degrees as Godot's default.
        if(snap > 0f) angle = (math.round(angle / (math.Pi / 12)) * (math.Pi / 12)).toFloat
        targets.foreach {
          case n: Node2D =>
            val g = startGlobal(n)
            val inLayer = n.getCanvasLayerNode.map(_.transform.inverse).getOrElse(Transform2D.Identity)
            val pivotInLayer = inLayer(pivot)
            n.globalPosition = pivotInLayer + rotate(g.origin - pivotInLayer, angle)
            n.globalRotation = g.rotation + angle
          case c: Control => c.rotation = c.rotation + angle
          case _ => ()
        }
      case Handle.ScaleX | Handle.ScaleY | Handle.ScaleBoth =>
        def ratio(a: Float, b: Float): Float = if(math.abs(a) < 1e-3f) 1f else b / a
        targets.foreach { n =>
          val angle = n match {
            case n2: Node2D => startGlobal(n2).rotation
            case c: Control => c.rotation
            case _ => 0f
          }
          val s0 = rotate(start - pivot, -angle)
          val s1 = rotate(current - pivot, -angle)
          val factor = handle match {
            case Handle.ScaleX => Vec2(ratio(s0.x, s1.x), 1f)
            case Handle.ScaleY => Vec2(1f, ratio(s0.y, s1.y))
            case _ =>
              val r = if(s0.norm < 1e-3f) 1f else s1.norm / s0.norm
              Vec2(r, r)
          }
          n match {
            case n2: Node2D => n2.scale = Vec2(n2.scale.x * factor.x, n2.scale.y * factor.y)
            case c: Control => c.scale = Vec2(c.scale.x * factor.x, c.scale.y * factor.y)
            case _ => ()
          }
        }
    }
  }

  /** Puts everything back as it was. */
  def cancel(): Unit = restore()

  /** Ends the drag: the change as one command, run and kept for undo, or
    * nothing if nothing changed.
    */
  def finish(): Option[EditCommand] = {
    val changes = before.flatMap { (n, p, old) =>
      val now = p.get(n)
      if(p.codec.same(old, now)) None else Some(new SetProperty(n, p, old, now))
    }
    if(changes.isEmpty) None
    else {
      val verb = handle match {
        case Handle.Rotate => "Rotate"
        case Handle.ScaleX | Handle.ScaleY | Handle.ScaleBoth => "Scale"
        case _ => "Move"
      }
      val command = new Batch(s"$verb ${if(targets.size == 1) targets.head.name else s"${targets.size} nodes"}", changes)
      doc.execute(command)
      Some(command)
    }
  }
}

/** Moves the selection by a few canvas units, as arrow keys do. */
object Nudge {
  def apply(doc: SceneDocument, nodes: Seq[Node], by: Vec2): Option[EditCommand] = {
    val drag = new TransformDrag(doc, Handle.FreeMove, nodes, Picking.pivot(nodes).getOrElse(Vec2(0, 0)), Vec2(0, 0))
    if(drag.isEmpty) None
    else {
      drag.update(by)
      drag.finish()
    }
  }
}
