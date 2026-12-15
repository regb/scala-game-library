package sgl.engine.scenetree

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.{Color, Painter2D, Text2D}

/** What a [[CanvasItem]] draws with, during its drawing: Godot's `draw_*`
  * methods, in the item's own space.
  *
  * Points are in the space of the item (after [[CanvasItem.drawSetTransform]]),
  * and the colors are multiplied by the item's modulate and self modulate.
  * The underlying [[painter]] works in pixels of the target; [[transform]]
  * takes the item's space there.
  */
final class CanvasContext private[scenetree] (val painter: Painter2D) {
  private var baseTransform: Transform2D = Transform2D.Identity
  private var current: Transform2D = Transform2D.Identity
  private var tint: Color = Color.White

  private[scenetree] def begin(itemToTarget: Transform2D, modulate: Color): Unit = {
    baseTransform = itemToTarget
    current = itemToTarget
    tint = modulate
  }

  /** From the item's drawing space to pixels of the target. */
  def transform: Transform2D = current

  /** What every color is multiplied by. */
  def modulate: Color = tint

  private[scenetree] def setLocalTransform(local: Transform2D): Unit = current = baseTransform * local

  private def colored(color: Color): Color = color * tint

  // A width in the item's units in pixels; a negative one is one pixel.
  private def pixels(width: Float): Float = if(width < 0f) 1f else (width * current.uniformScale).max(0.0001f)

  def line(from: Vec2, to: Vec2, color: Color, width: Float = -1f): Unit = {
    val a = current(from)
    val b = current(to)
    painter.line(a.x, a.y, b.x, b.y, pixels(width), colored(color))
  }

  def polyline(points: IndexedSeq[Vec2], color: Color, width: Float = -1f, closed: Boolean = false): Unit = {
    var i = 0
    while(i + 1 < points.size) {
      line(points(i), points(i + 1), color, width)
      i += 1
    }
    if(closed && points.size > 2) line(points.last, points.head, color, width)
  }

  def rect(rect: Rect2, color: Color, filled: Boolean = true, width: Float = -1f): Unit = {
    val r = rect.abs
    if(filled) {
      if(current.isAxisAligned) {
        val a = current(r.position)
        val b = current(r.end)
        painter.rect(a.x min b.x, a.y min b.y, math.abs(b.x - a.x), math.abs(b.y - a.y), colored(color))
      } else {
        painter.quad(current(r.position), current(Vec2(r.end.x, r.y)), current(r.end), current(Vec2(r.x, r.end.y)), colored(color))
      }
    } else {
      polyline(Vector(r.position, Vec2(r.end.x, r.y), r.end, Vec2(r.x, r.end.y)), color, width, closed = true)
    }
  }

  def circle(center: Vec2, radius: Float, color: Color, filled: Boolean = true, width: Float = -1f): Unit = {
    val segments = CanvasContext.circleSegments(radius * current.uniformScale)
    val points = Vector.tabulate(segments) { i =>
      val angle = 2 * math.Pi * i / segments
      Vec2(center.x + radius * math.cos(angle).toFloat, center.y + radius * math.sin(angle).toFloat)
    }
    if(filled) {
      val c = current(center)
      val shown = colored(color)
      var i = 0
      while(i < segments) {
        painter.triangle(c, current(points(i)), current(points((i + 1) % segments)), shown)
        i += 1
      }
    } else polyline(points, color, width, closed = true)
  }

  /** An arc from `startAngle` to `endAngle`, radians, Godot's `draw_arc`. */
  def arc(center: Vec2, radius: Float, startAngle: Float, endAngle: Float, pointCount: Int, color: Color, width: Float = -1f): Unit = {
    val count = pointCount.max(2)
    val points = Vector.tabulate(count) { i =>
      val angle = startAngle + (endAngle - startAngle) * i / (count - 1)
      Vec2(center.x + radius * math.cos(angle.toDouble).toFloat, center.y + radius * math.sin(angle.toDouble).toFloat)
    }
    polyline(points, color, width)
  }

  /** A filled polygon, convex or not, Godot's `draw_colored_polygon`. */
  def polygon(points: IndexedSeq[Vec2], color: Color): Unit = {
    val triangles = Geometry2D.triangulatePolygon(points)
    val shown = colored(color)
    var i = 0
    while(i + 2 < triangles.size) {
      painter.triangle(current(points(triangles(i))), current(points(triangles(i + 1))), current(points(triangles(i + 2))), shown)
      i += 3
    }
  }

  /** A texture, or a part of it, stretched over a rectangle.
    *
    * @param region the part shown, in pixels of the texture; all of it by
    *   default.
    */
  def texture(
    texture: Texture2D,
    rect: Rect2,
    modulate: Color = Color.White,
    region: Option[Rect2] = None,
    flipH: Boolean = false,
    flipV: Boolean = false
  ): Unit = if(texture.isMissing) missing(rect, modulate) else (texture.handle, texture.size) match {
    case (Some(handle), Some(size)) if size.x > 0 && size.y > 0 =>
      val src = region.getOrElse(Rect2(Vec2(0, 0), size))
      var u0 = src.x / size.x
      var v0 = src.y / size.y
      var u1 = src.end.x / size.x
      var v1 = src.end.y / size.y
      if(flipH) { val t = u0; u0 = u1; u1 = t }
      if(flipV) { val t = v0; v0 = v1; v1 = t }
      val p = rect.position
      val e = rect.end
      painter.image(handle, current(p), current(Vec2(e.x, p.y)), current(e), current(Vec2(p.x, e.y)), u0, v0, u1, v1, colored(modulate))
    case _ => ()
  }

  // What a texture that failed to load shows: a magenta and black checker,
  // as Godot shows a missing texture.
  private def missing(rect: Rect2, modulate: Color): Unit = {
    val r = rect.abs
    val cells = 4
    val w = r.width / cells
    val h = r.height / cells
    var j = 0
    while(j < cells) {
      var i = 0
      while(i < cells) {
        val color = if((i + j) % 2 == 0) CanvasContext.MissingColor else Color.Black
        val p = Vec2(r.x + i * w, r.y + j * h)
        painter.quad(current(p), current(Vec2(p.x + w, p.y)), current(Vec2(p.x + w, p.y + h)), current(Vec2(p.x, p.y + h)), colored(color * modulate))
        i += 1
      }
      j += 1
    }
  }

  /** A filled triangle. */
  def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit =
    painter.triangle(current(a), current(b), current(c), colored(color))

  /** A filled quadrilateral, its corners in order around it. */
  def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit =
    painter.quad(current(a), current(b), current(c), current(d), colored(color))

  /** One line of text with the built-in font, `position` being the top left
    * of its line. It follows the position and the scale of the transform, not
    * its rotation.
    */
  def string(text: String, position: Vec2, fontSize: Float = CanvasContext.DefaultFontSize, color: Color = Color.White, bold: Boolean = false): Unit =
    if(text.nonEmpty) painter.text(text, current(position), fontSize * current.uniformScale, colored(color), bold)
}

object CanvasContext {
  /** The size of text when none is given, Godot's default font size. */
  val DefaultFontSize: Float = 16f

  /** What a texture that could not be loaded is drawn with, with black. */
  val MissingColor: Color = Color(1f, 0f, 1f)

  /** From the top of a line of text to its baseline, for a font size. */
  def ascent(fontSize: Float): Float =
    sgl.PortableFont.face(false).ascent * (fontSize / sgl.PortableFont.SourcePixelSize)

  /** The width of a text with the built-in font. */
  def textWidth(text: String, fontSize: Float): Float = Text2D.width(text, fontSize)

  private def circleSegments(pixelRadius: Float): Int = (pixelRadius / 2f).toInt.max(12).min(64)
}

/** Draws its children over or under the rest of the canvas, unmoved by the
  * camera, Godot's `CanvasLayer`: the way to put a HUD above a game.
  *
  * The main canvas is layer 0, seen through the current [[Camera2D]]. A
  * canvas layer has its own transform from `offset`, `rotation` and `scale`
  * instead; layers draw in the order of `layer`, after all of a lower one.
  */
class CanvasLayer extends Node {
  /** The order of the layer: higher on top. The main canvas is 0. */
  var layer: Int = 1
  var offset: Vec2 = Vec2(0, 0)
  var rotation: Float = 0f
  var scale: Vec2 = Vec2(1, 1)
  /** Hides what the layer holds. */
  var visible: Boolean = true
  /** Moves with the camera, as the main canvas does, Godot's `follow_viewport_enabled`. */
  var followViewportEnabled: Boolean = false

  def show(): Unit = visible = true
  def hide(): Unit = visible = false

  /** From the layer's space to the viewport. */
  def transform: Transform2D = {
    val own = Transform2D(offset, rotation, scale)
    if(followViewportEnabled && isInsideTree) tree.canvasTransform * own else own
  }
}

object CanvasLayer {
  given nodeType: NodeType[CanvasLayer] = NodeType.builtin[CanvasLayer]("CanvasLayer", Some(Node.nodeType), () => new CanvasLayer)(
    properties = Vector(
      Property[CanvasLayer, Int]("layer", _.layer, _.layer = _, PropertyHints(range = Some((-128, 128, 1)))),
      Property[CanvasLayer, Boolean]("visible", _.visible, _.visible = _),
      Property[CanvasLayer, Vec2]("offset", _.offset, _.offset = _),
      Property[CanvasLayer, Float]("rotation", _.rotation, _.rotation = _),
      Property[CanvasLayer, Vec2]("scale", _.scale, _.scale = _),
      Property[CanvasLayer, Boolean]("followViewportEnabled", _.followViewportEnabled, _.followViewportEnabled = _)
    ),
    slots = Vector(
      SlotInfo[CanvasLayer]("show", 0, "", (l, _) => l.show()),
      SlotInfo[CanvasLayer]("hide", 0, "", (l, _) => l.hide())
    )
  )
}

/** Draws the canvas items of a tree, in Godot's order:
  *
  *  - canvas layers in the order of their `layer`, the main canvas being 0;
  *  - within a layer, by z index (`zIndex`, added to the parent's when
  *    `zAsRelative`);
  *  - for the same z index, in tree order: a parent before its children,
  *    so children are drawn on top.
  *
  * A hidden canvas item hides what is below it, except the canvas layers
  * below it, as in Godot. Modulate is passed from a canvas item to its
  * children; a plain `Node` in between starts afresh, as do transforms and
  * clipping. A control with `clipContents` clips its drawing and that of its
  * children (to the rectangle around it on screen when it is rotated).
  *
  * `draw` is called every frame for every visible item: there is no cache
  * of what was drawn, so `queueRedraw` is not needed.
  */
object CanvasDrawer {

  /** A canvas item to draw, with where it is drawn.
    *
    * @param clip the part of the viewport it is drawn in, if a control above
    *   it (or itself) clips its contents.
    */
  final case class Entry(item: CanvasItem, layer: Int, zIndex: Int, canvas: Transform2D, modulate: Color, clip: Option[Rect2] = None)

  /** Godot clamps z indices to this range. */
  val MaxZ: Int = 4096

  /** The visible canvas items, in the order they are drawn.
    *
    * @param world the transform of the main canvas to the viewport: the
    *   camera's.
    */
  def entries(tree: SceneTree, world: Transform2D): Vector[Entry] = {
    val out = mutable.ArrayBuffer.empty[Entry]
    def visit(node: Node, layer: Int, canvas: Transform2D, parentModulate: Color, clip: Option[Rect2]): Unit = node match {
      case item: CanvasItem =>
        if(item.visible) {
          val modulate = parentModulate * item.modulate
          val z = item.effectiveZIndex.max(-MaxZ).min(MaxZ)
          val ownClip = item match {
            case c: Control if c.clipContents =>
              val r = clipRect(c, canvas)
              Some(clip.fold(r)(intersection(_, r)))
            case _ => clip
          }
          out += Entry(item, layer, z, canvas, modulate, ownClip)
          item.children.foreach(visit(_, layer, canvas, modulate, ownClip))
        } else layersBelow(item)
      case l: CanvasLayer =>
        if(l.visible) l.children.foreach(visit(_, l.layer, l.transform, Color.White, None))
      case other =>
        other.children.foreach(visit(_, layer, canvas, Color.White, None))
    }
    // The canvas layers under a hidden item still draw.
    def layersBelow(node: Node): Unit = node.children.foreach {
      case l: CanvasLayer => visit(l, 0, world, Color.White, None)
      case other => layersBelow(other)
    }
    visit(tree.root, 0, world, Color.White, None)
    // Stable: tree order among equals.
    out.toVector.sortBy(e => (e.layer, e.zIndex))
  }

  /** Draws the tree with `painter`, whose units are pixels of the target.
    *
    * @param view from the viewport to the target: a scale for a viewport
    *   stretched over a larger target, an offset for letterboxing.
    * @param world the transform of the main canvas, the camera's by default.
    */
  def draw(tree: SceneTree, painter: Painter2D, view: Transform2D = Transform2D.Identity, world: Option[Transform2D] = None): Unit = {
    tree.gui.layout()
    val context = new CanvasContext(painter)
    val all = entries(tree, world.getOrElse(tree.canvasTransform))
    def drawEntry(entry: Entry): Unit = {
      val item = entry.item
      context.begin(view * entry.canvas * item.globalTransform, entry.modulate * item.selfModulate)
      item.drawing = context
      try {
        item.internalDraw(context)
        if(tree.runsCallbacks(item)) item.runDraw()
        item match {
          case c: Control if c.showsFocus && c.hasFocus =>
            context.setLocalTransform(Transform2D.Identity)
            context.rect(Rect2(Vec2(0, 0), c.size), FocusColor, filled = false, width = 2f)
          case _ => ()
        }
      } finally item.drawing = null
    }
    // Entries that follow each other with the same clip are drawn in one.
    var i = 0
    while(i < all.size) {
      all(i).clip match {
        case None =>
          drawEntry(all(i))
          i += 1
        case Some(clip) =>
          var j = i + 1
          while(j < all.size && all(j).clip.exists(c => (c eq clip) || c == clip)) j += 1
          val a = view(clip.position)
          val b = view(clip.end)
          val from = i
          painter.clip(a.pmin(b), Vec2(math.abs(b.x - a.x), math.abs(b.y - a.y))) {
            var k = from
            while(k < j) { drawEntry(all(k)); k += 1 }
          }
          i = j
      }
    }
  }

  /** The outline of the control that has the keyboard focus. */
  val FocusColor: Color = Color(0.9f, 0.9f, 1f, 0.75f)

  // The rectangle of the viewport a control covers, around it if rotated.
  private def clipRect(c: Control, canvas: Transform2D): Rect2 = {
    val t = canvas * c.globalTransform
    val s = c.size
    val p0 = t(Vec2(0, 0))
    val p1 = t(Vec2(s.x, 0))
    val p2 = t(s)
    val p3 = t(Vec2(0, s.y))
    val min = p0.pmin(p1).pmin(p2).pmin(p3)
    val max = p0.pmax(p1).pmax(p2).pmax(p3)
    Rect2(min, max - min)
  }

  private def intersection(a: Rect2, b: Rect2): Rect2 = {
    val p = a.position.pmax(b.position)
    val e = a.end.pmin(b.end)
    Rect2(p, (e - p).pmax(Vec2(0, 0)))
  }

  /** The width of a text with the built-in font. */
  def textWidth(text: String, fontSize: Float): Float = Text2D.width(text, fontSize)
}
