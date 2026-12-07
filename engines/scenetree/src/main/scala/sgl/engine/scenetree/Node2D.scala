package sgl.engine.scenetree

import sgl.geometry.Vec2

/** A 2D affine transform, Godot's `Transform2D`: the images of the x and y
  * axes and the origin.
  *
  * A point `p` goes to `x * p.x + y * p.y + origin`. `a * b` applies `b`
  * first, so a global transform is `parent.globalTransform * transform`.
  */
final case class Transform2D(x: Vec2, y: Vec2, origin: Vec2) {

  def apply(point: Vec2): Vec2 =
    Vec2(x.x * point.x + y.x * point.y + origin.x, x.y * point.x + y.y * point.y + origin.y)

  /** Applies the transform to a direction: no translation. */
  def basis(vector: Vec2): Vec2 = Vec2(x.x * vector.x + y.x * vector.y, x.y * vector.x + y.y * vector.y)

  def *(that: Transform2D): Transform2D = Transform2D(basis(that.x), basis(that.y), apply(that.origin))

  def determinant: Float = x.x * y.y - x.y * y.x

  def inverse: Transform2D = {
    val det = determinant
    if(det == 0f) throw new ArithmeticException("A transform that flattens space has no inverse")
    val ix = Vec2(y.y / det, -x.y / det)
    val iy = Vec2(-y.x / det, x.x / det)
    val inv = Transform2D(ix, iy, Vec2(0, 0))
    inv.copy(origin = -inv.basis(origin))
  }

  def position: Vec2 = origin

  def rotation: Float = math.atan2(x.y.toDouble, x.x.toDouble).toFloat

  /** The scale, negative on y when the transform mirrors, as in Godot. */
  def scale: Vec2 = {
    val sign = if(determinant < 0) -1f else 1f
    Vec2(x.norm, sign * y.norm)
  }
}

object Transform2D {
  val Identity: Transform2D = Transform2D(Vec2(1, 0), Vec2(0, 1), Vec2(0, 0))

  /** Scales, then rotates (radians, clockwise on screen since y goes down),
    * then translates.
    */
  def apply(position: Vec2, rotation: Float, scale: Vec2): Transform2D = {
    val c = math.cos(rotation.toDouble).toFloat
    val s = math.sin(rotation.toDouble).toFloat
    Transform2D(Vec2(c * scale.x, s * scale.x), Vec2(-s * scale.y, c * scale.y), position)
  }
}

/** Something drawn on the 2D canvas, Godot's `CanvasItem`: the common base of
  * [[Node2D]] and, later, `Control`.
  *
  * It has the visibility and the draw order. The drawing hook (`draw` with a
  * painter, `queueRedraw`) and `modulate` are added with the renderer.
  *
  * Transforms and visibility go through canvas item ancestors only: a plain
  * [[Node]] between two canvas items starts a new chain, as in Godot.
  */
class CanvasItem extends Node {
  private var visibleValue = true

  /** Draw order among siblings and the rest of the canvas: higher on top.
    * With `zAsRelative`, it adds to the parent's.
    */
  var zIndex: Int = 0

  var zAsRelative: Boolean = true

  /** Emitted when `visible` changes. */
  val visibilityChanged: Signal0 = Signal0()

  def visible: Boolean = visibleValue
  def visible_=(value: Boolean): Unit = {
    if(value != visibleValue) {
      visibleValue = value
      visibilityChanged.emit()
    }
  }

  def show(): Unit = visible = true
  def hide(): Unit = visible = false

  /** Whether this item and its canvas item ancestors are all visible, Godot's
    * `is_visible_in_tree`.
    */
  def isVisibleInTree: Boolean = visibleValue && parentItem.forall(_.isVisibleInTree)

  /** The z index after adding the parents' ones where relative. */
  def effectiveZIndex: Int =
    if(zAsRelative) zIndex + parentItem.map(_.effectiveZIndex).getOrElse(0) else zIndex

  /** The transform relative to the parent canvas item. The identity here;
    * [[Node2D]] has a position, rotation and scale.
    */
  def transform: Transform2D = Transform2D.Identity

  /** The transform from this item's space to the canvas, Godot's
    * `get_global_transform`.
    */
  def globalTransform: Transform2D = parentItem match {
    case Some(p) => p.globalTransform * transform
    case None => transform
  }

  /** The parent, if it is a canvas item. */
  def parentItem: Option[CanvasItem] = getParent match {
    case item: CanvasItem => Some(item)
    case _ => None
  }
}

object CanvasItem {
  given nodeType: NodeType[CanvasItem] = NodeType.builtin[CanvasItem]("CanvasItem", Some(Node.nodeType), () => new CanvasItem)(
    properties = Vector(
      Property[CanvasItem, Boolean]("visible", _.visible, _.visible = _),
      Property[CanvasItem, Int]("zIndex", _.zIndex, _.zIndex = _),
      Property[CanvasItem, Boolean]("zAsRelative", _.zAsRelative, _.zAsRelative = _)
    ),
    signals = Vector(SignalInfo[CanvasItem]("visibilityChanged", "Unit", _.visibilityChanged)),
    slots = Vector(
      SlotInfo[CanvasItem]("show", 0, "", (item, _) => item.show()),
      SlotInfo[CanvasItem]("hide", 0, "", (item, _) => item.hide())
    )
  )
}

/** A canvas item with a position, a rotation and a scale, Godot's `Node2D`.
  *
  * The rotation is in radians; y grows downwards, so a positive rotation
  * turns clockwise on screen.
  */
class Node2D extends CanvasItem {
  var position: Vec2 = Vec2(0, 0)
  var rotation: Float = 0f
  var scale: Vec2 = Vec2(1, 1)

  def rotationDegrees: Float = math.toDegrees(rotation.toDouble).toFloat
  def rotationDegrees_=(degrees: Float): Unit = rotation = math.toRadians(degrees.toDouble).toFloat

  override def transform: Transform2D = Transform2D(position, rotation, scale)

  def transform_=(t: Transform2D): Unit = {
    position = t.position
    rotation = t.rotation
    scale = t.scale
  }

  def globalTransform_=(t: Transform2D): Unit = transform = parentTransform.inverse * t

  def globalPosition: Vec2 = globalTransform.origin
  def globalPosition_=(p: Vec2): Unit = position = parentTransform.inverse(p)

  def globalRotation: Float = globalTransform.rotation
  def globalRotation_=(r: Float): Unit = globalTransform = Transform2D(globalPosition, r, globalScale)

  def globalScale: Vec2 = globalTransform.scale
  def globalScale_=(s: Vec2): Unit = globalTransform = Transform2D(globalPosition, globalRotation, s)

  /** Moves by `offset`, in the parent's space. */
  def translate(offset: Vec2): Unit = position = position + offset

  /** Adds to the rotation, in radians. */
  def rotate(radians: Float): Unit = rotation = rotation + radians

  /** Moves by `offset` along this node's own axes, Godot's `move_local_x/y`
    * in one call.
    */
  def moveLocal(offset: Vec2): Unit = position = position + Transform2D(Vec2(0, 0), rotation, scale).basis(offset)

  /** Turns the node so that its x axis points at a point of the canvas. */
  def lookAt(point: Vec2): Unit = {
    val d = point - globalPosition
    globalRotation = math.atan2(d.y.toDouble, d.x.toDouble).toFloat
  }

  /** A point of the canvas in this node's space. */
  def toLocal(globalPoint: Vec2): Vec2 = globalTransform.inverse(globalPoint)

  /** A point of this node's space on the canvas. */
  def toGlobal(localPoint: Vec2): Vec2 = globalTransform(localPoint)

  private def parentTransform: Transform2D = parentItem.map(_.globalTransform).getOrElse(Transform2D.Identity)

  /** Keeps the node where it is on the canvas, unless told otherwise. */
  override def reparent(newParent: Node, keepGlobalTransform: Boolean): Unit = {
    val kept = globalTransform
    super.reparent(newParent, keepGlobalTransform)
    if(keepGlobalTransform) globalTransform = kept
  }
}

object Node2D {
  given nodeType: NodeType[Node2D] = NodeType.builtin[Node2D]("Node2D", Some(CanvasItem.nodeType), () => new Node2D)(
    properties = Vector(
      Property[Node2D, Vec2]("position", _.position, _.position = _),
      Property[Node2D, Float]("rotation", _.rotation, _.rotation = _),
      Property[Node2D, Vec2]("scale", _.scale, _.scale = _)
    )
  )
}
