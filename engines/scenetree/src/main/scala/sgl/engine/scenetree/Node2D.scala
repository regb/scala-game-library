package sgl.engine.scenetree

import sgl.geometry.Vec2
import sgl.render.Color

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

  /** How much lengths grow on average: the square root of the area ratio. */
  def uniformScale: Float = math.sqrt(math.abs(determinant).toDouble).toFloat

  /** Whether the axes stay along the screen's: no rotation nor skew. */
  def isAxisAligned: Boolean = x.y == 0f && y.x == 0f

  /** Moved by `offset` after the transform. */
  def translated(offset: Vec2): Transform2D = copy(origin = origin + offset)

  /** The angle between the axes minus 90 degrees, in radians, Godot's
    * `get_skew`: 0 unless the transform shears.
    */
  def skew: Float = {
    val xn = x.norm
    val yn = y.norm
    if(xn == 0f || yn == 0f) 0f
    else {
      val sign = if(determinant < 0) -1f else 1f
      val dot = ((x.x * y.x + x.y * y.y) * sign / (xn * yn)).max(-1f).min(1f)
      (math.acos(dot.toDouble) - math.Pi / 2).toFloat
    }
  }
}

object Transform2D {
  val Identity: Transform2D = Transform2D(Vec2(1, 0), Vec2(0, 1), Vec2(0, 0))

  def translation(offset: Vec2): Transform2D = Transform2D(Vec2(1, 0), Vec2(0, 1), offset)

  def scaling(factor: Vec2): Transform2D = Transform2D(Vec2(factor.x, 0), Vec2(0, factor.y), Vec2(0, 0))

  /** Scales, then rotates (radians, clockwise on screen since y goes down),
    * then translates.
    */
  def apply(position: Vec2, rotation: Float, scale: Vec2): Transform2D = {
    val c = math.cos(rotation.toDouble).toFloat
    val s = math.sin(rotation.toDouble).toFloat
    Transform2D(Vec2(c * scale.x, s * scale.x), Vec2(-s * scale.y, c * scale.y), position)
  }

  /** Scales, skews, then rotates, then translates, Godot's
    * `Transform2D(rotation, scale, skew, position)`: the y axis is turned by
    * `skew` radians more than the x axis.
    */
  def apply(position: Vec2, rotation: Float, scale: Vec2, skew: Float): Transform2D =
    if(skew == 0f) apply(position, rotation, scale)
    else {
      val c = math.cos(rotation.toDouble).toFloat
      val s = math.sin(rotation.toDouble).toFloat
      val cy = math.cos((rotation + skew).toDouble).toFloat
      val sy = math.sin((rotation + skew).toDouble).toFloat
      Transform2D(Vec2(c * scale.x, s * scale.x), Vec2(-sy * scale.y, cy * scale.y), position)
    }
}

/** Something drawn on the 2D canvas, Godot's `CanvasItem`: the common base of
  * [[Node2D]] and [[Control]].
  *
  * It has the visibility, the draw order, the colors and the drawing hook.
  * A class draws by overriding `draw()` and calling the `draw*` methods from
  * it, in its own space, as Godot's `_draw`:
  *
  * {{{
  * class Ring extends Node2D {
  *   override def draw(): Unit = drawCircle(Vec2(0, 0), 20, Color.White, filled = false, width = 2)
  * }
  * }}}
  *
  * Unlike Godot, `draw` runs every frame while the item is visible: there is
  * no cache, and `queueRedraw` does nothing. As in Godot, the `draw` of a
  * game class runs in the editor only for a [[Tool]]; built-in nodes always
  * draw.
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

  /** Multiplies the colors of this item and of its children. */
  var modulate: Color = Color.White

  /** Multiplies the colors of this item only. */
  var selfModulate: Color = Color.White

  /** Emitted when `visible` changes. */
  val visibilityChanged: Signal0 = Signal0()

  def visible: Boolean = visibleValue
  def visible_=(value: Boolean): Unit = {
    if(value != visibleValue) {
      visibleValue = value
      internalVisibilityChanged()
      visibilityChanged.emit()
    }
  }

  /** What the built-in classes do when `visible` changes, before the signal. */
  private[scenetree] def internalVisibilityChanged(): Unit = getTree match {
    case null => ()
    case t =>
      t.notNull.gui.invalidateLayout()
      if(!visibleValue) t.notNull.gui.itemHidden(this)
  }

  def show(): Unit = visible = true
  def hide(): Unit = visible = false

  /** Whether this item and its canvas item ancestors are all visible, and
    * its canvas layer too, Godot's `is_visible_in_tree`.
    */
  def isVisibleInTree: Boolean =
    visibleValue && (parentItem match {
      case Some(p) => p.isVisibleInTree
      case None => getCanvasLayerNode.forall(_.visible)
    })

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

  // ---------------------------------------------------------------------------
  // Canvas.

  /** The canvas layer this item is drawn in, None for the main canvas. */
  def getCanvasLayerNode: Option[CanvasLayer] = {
    var current = getParent
    while(current != null) {
      current match {
        case layer: CanvasLayer => return Some(layer)
        case other => current = other.notNull.getParent
      }
    }
    None
  }

  /** From the canvas this item is in to the viewport: the camera's transform
    * for the main canvas, the layer's for a canvas layer. The item must be
    * inside a tree.
    */
  def getCanvasTransform: Transform2D = getCanvasLayerNode match {
    case Some(layer) => layer.transform
    case None => tree.canvasTransform
  }

  /** From this item's space to the viewport. */
  def getGlobalTransformWithCanvas: Transform2D = getCanvasTransform * globalTransform

  /** The area of the viewport, from (0, 0). */
  def getViewportRect: Rect2 = Rect2(Vec2(0, 0), tree.viewportSize)

  /** The mouse in the canvas this item is in, Godot's `get_global_mouse_position`. */
  def getGlobalMousePosition: Vec2 = getCanvasTransform.inverse(tree.input.mousePosition)

  /** The mouse in this item's space. */
  def getLocalMousePosition: Vec2 = getGlobalTransformWithCanvas.inverse(tree.input.mousePosition)

  /** The rectangle of what the item shows, in its own space, for the editor
    * to pick it. None for an item that has no extent. Godot's
    * `_edit_get_rect`.
    */
  def editorBounds: Option[Rect2] = None

  // ---------------------------------------------------------------------------
  // Drawing.

  /** Draws the item with the `draw*` methods, Godot's `_draw`. Called every
    * frame while visible.
    */
  protected def draw(): Unit = ()

  /** What the built-in classes draw, before `draw`, in every mode. */
  private[scenetree] def internalDraw(canvas: CanvasContext): Unit = ()

  private[scenetree] final def runDraw(): Unit = draw()

  /** Asks to be drawn again, Godot's `queue_redraw`. Items are drawn every
    * frame, so this does nothing.
    */
  def queueRedraw(): Unit = ()

  private[scenetree] var drawing: CanvasContext | Null = null

  /** What `draw` draws with. Only available while drawing. */
  protected final def canvas: CanvasContext = drawing match {
    case null => throw new IllegalStateException(s"$this can only draw from draw()")
    case c: CanvasContext => c
  }

  /** Moves what the next `draw*` calls draw, in this item's space, Godot's
    * `draw_set_transform`.
    */
  def drawSetTransform(position: Vec2, rotation: Float = 0f, scale: Vec2 = Vec2(1, 1)): Unit =
    canvas.setLocalTransform(Transform2D(position, rotation, scale))

  def drawSetTransformMatrix(transform: Transform2D): Unit = canvas.setLocalTransform(transform)

  /** A line; a negative width is one pixel thin whatever the scale. */
  def drawLine(from: Vec2, to: Vec2, color: Color, width: Float = -1f): Unit = canvas.line(from, to, color, width)

  def drawPolyline(points: IndexedSeq[Vec2], color: Color, width: Float = -1f): Unit = canvas.polyline(points, color, width)

  def drawRect(rect: Rect2, color: Color, filled: Boolean = true, width: Float = -1f): Unit =
    canvas.rect(rect, color, filled, width)

  def drawCircle(position: Vec2, radius: Float, color: Color, filled: Boolean = true, width: Float = -1f): Unit =
    canvas.circle(position, radius, color, filled, width)

  def drawArc(center: Vec2, radius: Float, startAngle: Float, endAngle: Float, pointCount: Int, color: Color, width: Float = -1f): Unit =
    canvas.arc(center, radius, startAngle, endAngle, pointCount, color, width)

  /** A filled polygon of one color, Godot's `draw_colored_polygon`. */
  def drawColoredPolygon(points: IndexedSeq[Vec2], color: Color): Unit = canvas.polygon(points, color)

  /** A texture with its top left corner at `position`, at its size. */
  def drawTexture(texture: Texture2D, position: Vec2, modulate: Color = Color.White): Unit =
    canvas.texture(texture, Rect2(position, texture.getSize), modulate)

  /** A texture stretched over a rectangle, or repeated with `tile`. */
  def drawTextureRect(texture: Texture2D, rect: Rect2, tile: Boolean = false, modulate: Color = Color.White): Unit =
    if(!tile) canvas.texture(texture, rect, modulate)
    else CanvasItem.tiles(texture, rect).foreach((part, region) => canvas.texture(texture, part, modulate, Some(region)))

  /** A part of a texture, `sourceRect` in its pixels, stretched over `rect`. */
  def drawTextureRectRegion(texture: Texture2D, rect: Rect2, sourceRect: Rect2, modulate: Color = Color.White): Unit =
    canvas.texture(texture, rect, modulate, Some(sourceRect))

  /** A line of text with the built-in font. Unlike Godot's `draw_string`,
    * whose position is on the baseline, `position` is the top left of the
    * line, and there is no font argument.
    */
  def drawString(position: Vec2, text: String, fontSize: Float = CanvasContext.DefaultFontSize, modulate: Color = Color.White): Unit =
    canvas.string(text, position, fontSize, modulate)

  /** A line of text with the built-in font placed as Godot's `draw_string`
    * places it: `position` is on the baseline, at the start of the text, or
    * of the `width` it is aligned in when `width` is positive.
    */
  def drawStringBaseline(
    position: Vec2,
    text: String,
    alignment: HorizontalAlignment = HorizontalAlignment.Left,
    width: Float = -1f,
    fontSize: Float = CanvasContext.DefaultFontSize,
    modulate: Color = Color.White
  ): Unit = {
    val textWidth = if(width > 0f && alignment != HorizontalAlignment.Left) CanvasContext.textWidth(text, fontSize) else 0f
    val x = if(width <= 0f) 0f else alignment match {
      case HorizontalAlignment.Left | HorizontalAlignment.Fill => 0f
      case HorizontalAlignment.Center => (width - textWidth) / 2f
      case HorizontalAlignment.Right => width - textWidth
    }
    canvas.string(text, Vec2(position.x + x, position.y - CanvasContext.ascent(fontSize)), fontSize, modulate)
  }
}

object CanvasItem {
  given nodeType: NodeType[CanvasItem] = NodeType.builtin[CanvasItem]("CanvasItem", Some(Node.nodeType), () => new CanvasItem)(
    properties = Vector(
      Property[CanvasItem, Boolean]("visible", _.visible, _.visible = _),
      Property[CanvasItem, Int]("zIndex", _.zIndex, _.zIndex = _, PropertyHints(range = Some((-4096, 4096, 1)))),
      Property[CanvasItem, Boolean]("zAsRelative", _.zAsRelative, _.zAsRelative = _)
    ),
    signals = Vector(SignalInfo[CanvasItem]("visibilityChanged", "Unit", _.visibilityChanged)),
    slots = Vector(
      SlotInfo[CanvasItem]("show", 0, "", (item, _) => item.show()),
      SlotInfo[CanvasItem]("hide", 0, "", (item, _) => item.hide())
    )
  )

  /** `modulate` and `selfModulate`. They belong to every canvas item, but
    * are listed by [[Node2D]] and [[Control]], after their own transform, so
    * that the properties of `CanvasItem` stay the first ones listed.
    */
  private[scenetree] def colorProperties[A <: CanvasItem]: Vector[Property[A, ?]] = Vector(
    Property[A, Color]("modulate", _.modulate, _.modulate = _),
    Property[A, Color]("selfModulate", _.selfModulate, _.selfModulate = _)
  )

  // The parts of a rectangle that a repeated texture covers, and the region
  // of the texture each shows.
  private[scenetree] def tiles(texture: Texture2D, rect: Rect2): Vector[(Rect2, Rect2)] = texture.size match {
    case Some(size) if size.x > 0 && size.y > 0 =>
      val r = rect.abs
      val out = Vector.newBuilder[(Rect2, Rect2)]
      var y = r.y
      while(y < r.end.y) {
        val h = size.y.min(r.end.y - y)
        var x = r.x
        while(x < r.end.x) {
          val w = size.x.min(r.end.x - x)
          out += ((Rect2(x, y, w, h), Rect2(0, 0, w, h)))
          x += size.x
        }
        y += size.y
      }
      out.result()
    case _ => Vector.empty
  }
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
  /** Shears the node: its y axis turns by this many radians more than its x
    * axis, Godot's `skew`.
    */
  var skew: Float = 0f

  def rotationDegrees: Float = math.toDegrees(rotation.toDouble).toFloat
  def rotationDegrees_=(degrees: Float): Unit = rotation = math.toRadians(degrees.toDouble).toFloat

  override def transform: Transform2D = Transform2D(position, rotation, scale, skew)

  def transform_=(t: Transform2D): Unit = {
    position = t.position
    rotation = t.rotation
    scale = t.scale
    skew = t.skew
  }

  def globalTransform_=(t: Transform2D): Unit = transform = parentTransform.inverse * t

  def globalPosition: Vec2 = globalTransform.origin
  def globalPosition_=(p: Vec2): Unit = position = parentTransform.inverse(p)

  def globalRotation: Float = globalTransform.rotation
  def globalRotation_=(r: Float): Unit = globalTransform = Transform2D(globalPosition, r, globalScale, globalSkew)

  def globalScale: Vec2 = globalTransform.scale
  def globalScale_=(s: Vec2): Unit = globalTransform = Transform2D(globalPosition, globalRotation, s, globalSkew)

  def globalSkew: Float = globalTransform.skew
  def globalSkew_=(k: Float): Unit = globalTransform = Transform2D(globalPosition, globalRotation, globalScale, k)

  /** Moves by `offset`, in the parent's space. */
  def translate(offset: Vec2): Unit = position = position + offset

  /** Adds to the rotation, in radians. */
  def rotate(radians: Float): Unit = rotation = rotation + radians

  /** Moves by `offset` along this node's own axes, Godot's `move_local_x/y`
    * in one call.
    */
  def moveLocal(offset: Vec2): Unit = position = position + Transform2D(Vec2(0, 0), rotation, scale, skew).basis(offset)

  /** Moves by `delta` along this node's x axis, Godot's `move_local_x`:
    * `delta` units, or `delta` times the x scale with `scaled`.
    */
  def moveLocalX(delta: Float, scaled: Boolean = false): Unit = {
    val length = if(scaled) delta * scale.x else delta
    position = position + Vec2(math.cos(rotation.toDouble).toFloat, math.sin(rotation.toDouble).toFloat) * length
  }

  /** Moves by `delta` along this node's y axis, Godot's `move_local_y`. */
  def moveLocalY(delta: Float, scaled: Boolean = false): Unit = {
    val length = if(scaled) delta * scale.y else delta
    position = position + Vec2(-math.sin(rotation.toDouble).toFloat, math.cos(rotation.toDouble).toFloat) * length
  }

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
      Property[Node2D, Vec2]("scale", _.scale, _.scale = _),
      Property[Node2D, Float]("skew", _.skew, _.skew = _)
    ) ++ CanvasItem.colorProperties[Node2D]
  )
}
