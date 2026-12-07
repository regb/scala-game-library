package sgl.engine.scenetree

import sgl.geometry.Vec2
import sgl.render.{Color, Text2D}

/** Whether a control takes the pointer, Godot's `MouseFilter`. */
enum MouseFilter {
  /** Gets pointer events and stops them. */
  case Stop
  /** Gets pointer events, then they go on to the parent control. */
  case Pass
  /** Is not under the pointer: events go to what is below. */
  case Ignore
}

/** Which way a control grows when its minimum size is larger than its
  * offsets allow, Godot's `GrowDirection`.
  */
enum GrowDirection {
  case Begin, End, Both
}

/** Positions of anchors and offsets in one call, Godot's `LayoutPreset`. */
enum LayoutPreset {
  case TopLeft, TopRight, BottomLeft, BottomRight
  case CenterLeft, CenterTop, CenterRight, CenterBottom, Center
  case LeftWide, TopWide, RightWide, BottomWide, VCenterWide, HCenterWide
  case FullRect
}

enum HorizontalAlignment {
  case Left, Center, Right, Fill
}

enum VerticalAlignment {
  case Top, Center, Bottom, Fill
}

/** How a [[Label]] breaks its text into lines, Godot's `AutowrapMode`. Every
  * mode but `Off` breaks between words.
  */
enum AutowrapMode {
  case Off, Arbitrary, Word, WordSmart
}

/** A rectangle of the user interface, Godot's `Control`.
  *
  * Its rectangle is set as in Godot by anchors and offsets: each edge is at
  * a fraction (the anchor, 0 to 1) of the parent's rectangle, plus an offset
  * in pixels. The parent rectangle is the parent control's, or the
  * viewport's for a control at the top of a canvas layer or of the scene
  * (none under a [[Node2D]], where offsets are positions). `position` and
  * `size` are read from them and change them. A control is never smaller
  * than its minimum size: the larger of `customMinimumSize` and what its
  * content needs.
  *
  * Controls get the pointer events over them before `unhandledInput`, see
  * [[Gui]]. A container ([[BoxContainer]], [[CenterContainer]],
  * [[MarginContainer]]) places its children itself, by their size flags.
  */
class Control extends CanvasItem {
  var anchorLeft: Float = 0f
  var anchorTop: Float = 0f
  var anchorRight: Float = 0f
  var anchorBottom: Float = 0f
  var offsetLeft: Float = 0f
  var offsetTop: Float = 0f
  var offsetRight: Float = 0f
  var offsetBottom: Float = 0f
  var growHorizontal: GrowDirection = GrowDirection.End
  var growVertical: GrowDirection = GrowDirection.End
  var rotation: Float = 0f
  var scale: Vec2 = Vec2(1, 1)
  /** The point rotation and scale go around, from the top left. */
  var pivotOffset: Vec2 = Vec2(0, 0)
  var customMinimumSize: Vec2 = Vec2(0, 0)
  var mouseFilter: MouseFilter = MouseFilter.Stop
  /** How a container sizes this control across, [[Control.SizeFill]] and the others. */
  var sizeFlagsHorizontal: Int = Control.SizeFill
  var sizeFlagsVertical: Int = Control.SizeFill
  /** The share of the free space among expanding siblings. */
  var sizeFlagsStretchRatio: Float = 1f
  /** Draws only what is inside its rectangle, for this control and its children. */
  var clipContents: Boolean = false

  val mouseEntered: Signal0 = Signal0()
  val mouseExited: Signal0 = Signal0()
  /** The events the control got, after `guiInput`. */
  val guiInputSignal: Signal[InputEvent] = Signal[InputEvent]()
  val resized: Signal0 = Signal0()
  val minimumSizeChanged: Signal0 = Signal0()

  private var lastSize: Option[Vec2] = None

  // ---------------------------------------------------------------------------
  // Layout.

  /** The rectangle the anchors are relative to, in the parent's space. */
  def getParentAnchorableRect: Rect2 = getParent match {
    case c: Control => Rect2(Vec2(0, 0), c.size)
    case _: CanvasItem => Rect2.Zero
    case _ => if(isInsideTree) Rect2(Vec2(0, 0), tree.viewportSize) else Rect2.Zero
  }

  /** The rectangle in the parent's space, Godot's `get_rect`. */
  def getRect: Rect2 = {
    val parent = getParentAnchorableRect
    var left = parent.x + anchorLeft * parent.width + offsetLeft
    var top = parent.y + anchorTop * parent.height + offsetTop
    var right = parent.x + anchorRight * parent.width + offsetRight
    var bottom = parent.y + anchorBottom * parent.height + offsetBottom
    val min = getCombinedMinimumSize
    def grow(begin: Float, end: Float, minimum: Float, direction: GrowDirection): (Float, Float) =
      if(end - begin >= minimum) (begin, end)
      else direction match {
        case GrowDirection.End => (begin, begin + minimum)
        case GrowDirection.Begin => (end - minimum, end)
        case GrowDirection.Both =>
          val middle = (begin + end) / 2f
          (middle - minimum / 2f, middle + minimum / 2f)
      }
    val (l, r) = grow(left, right, min.x, growHorizontal)
    val (t, b) = grow(top, bottom, min.y, growVertical)
    left = l; right = r; top = t; bottom = b
    Rect2(left, top, right - left, bottom - top)
  }

  /** The top left corner in the parent's space. */
  def position: Vec2 = getRect.position

  /** Moves the control, keeping its size, by moving its offsets. */
  def position_=(value: Vec2): Unit = {
    val delta = value - position
    offsetLeft += delta.x
    offsetRight += delta.x
    offsetTop += delta.y
    offsetBottom += delta.y
  }

  def size: Vec2 = getRect.size

  /** Resizes the control from its top left corner, by moving its right and
    * bottom offsets.
    */
  def size_=(value: Vec2): Unit = {
    val rect = getRect
    val parent = getParentAnchorableRect
    offsetLeft = rect.x - parent.x - anchorLeft * parent.width
    offsetTop = rect.y - parent.y - anchorTop * parent.height
    offsetRight = rect.x + value.x - parent.x - anchorRight * parent.width
    offsetBottom = rect.y + value.y - parent.y - anchorBottom * parent.height
  }

  /** Sets the rectangle in the parent's space, keeping the anchors. */
  def setRect(rect: Rect2): Unit = {
    val parent = getParentAnchorableRect
    offsetLeft = rect.x - parent.x - anchorLeft * parent.width
    offsetTop = rect.y - parent.y - anchorTop * parent.height
    offsetRight = rect.end.x - parent.x - anchorRight * parent.width
    offsetBottom = rect.end.y - parent.y - anchorBottom * parent.height
  }

  /** The rectangle on the canvas, ignoring rotation, Godot's `get_global_rect`. */
  def getGlobalRect: Rect2 = Rect2(globalTransform.origin, Geometry2D.mul(size, globalTransform.scale))

  /** Whether a point of the control's own space is inside it, Godot's `_has_point`. */
  def hasPoint(point: Vec2): Boolean = Rect2(Vec2(0, 0), size).hasPoint(point)

  /** What the content needs, Godot's `_get_minimum_size`. */
  def getMinimumSize: Vec2 = Vec2(0, 0)

  def getCombinedMinimumSize: Vec2 = getMinimumSize.pmax(customMinimumSize)

  override def transform: Transform2D = {
    val p = position
    if(rotation == 0f && scale == Vec2(1, 1)) Transform2D.translation(p)
    else Transform2D.translation(p + pivotOffset) * Transform2D(Vec2(0, 0), rotation, scale) * Transform2D.translation(-pivotOffset)
  }

  /** Sets the anchors to a preset, Godot's `set_anchors_preset`. The offsets
    * stay as they are unless `keepOffsets` is false, when they are moved so
    * that the rectangle does not move.
    */
  def setAnchorsPreset(preset: LayoutPreset, keepOffsets: Boolean = false): Unit = {
    val rect = if(keepOffsets) None else Some(getRect)
    val (l, t, r, b) = Control.anchorsOf(preset)
    anchorLeft = l; anchorTop = t; anchorRight = r; anchorBottom = b
    rect.foreach(setRect)
  }

  /** Sets the anchors to a preset and the offsets so that the control is at
    * its minimum size at that place, `margin` from the edges, Godot's
    * `set_anchors_and_offsets_preset`.
    */
  def setAnchorsAndOffsetsPreset(preset: LayoutPreset, margin: Float = 0f): Unit = {
    val (l, t, r, b) = Control.anchorsOf(preset)
    anchorLeft = l; anchorTop = t; anchorRight = r; anchorBottom = b
    val min = getCombinedMinimumSize
    val current = size.pmax(min)
    def edges(anchorBegin: Float, anchorEnd: Float, length: Float): (Float, Float, GrowDirection) =
      if(anchorBegin != anchorEnd) (margin, -margin, GrowDirection.Both)
      else if(anchorBegin == 0f) (margin, margin + length, GrowDirection.End)
      else if(anchorBegin == 1f) (-margin - length, -margin, GrowDirection.Begin)
      else (-length / 2f, length / 2f, GrowDirection.Both)
    val (ol, or, gh) = edges(l, r, current.x)
    val (ot, ob, gv) = edges(t, b, current.y)
    offsetLeft = ol; offsetRight = or; offsetTop = ot; offsetBottom = ob
    growHorizontal = gh; growVertical = gv
  }

  // ---------------------------------------------------------------------------
  // Input.

  /** Gets the pointer events over the control, in its own space, Godot's
    * `_gui_input`. Call [[acceptEvent]] to stop one.
    */
  protected def guiInput(event: InputEvent): Unit = ()

  /** What the built-in controls do with an event, before `guiInput`. */
  private[scenetree] def internalGuiInput(event: InputEvent): Unit = ()

  private[scenetree] final def runGuiInput(event: InputEvent): Unit = {
    internalGuiInput(event)
    if(isInsideTree && tree.runsCallbacks(this)) guiInput(event)
    guiInputSignal.emit(event)
  }

  /** Stops the event being handed on, Godot's `accept_event`. */
  def acceptEvent(): Unit = if(isInsideTree) tree.gui.accept()

  /** Whether the pointer is over this control. */
  def isHovered: Boolean = isInsideTree && tree.gui.hovered.exists(_ eq this)

  private[scenetree] def checkResized(): Unit = {
    val now = size
    if(!lastSize.contains(now)) {
      val first = lastSize.isEmpty
      lastSize = Some(now)
      if(!first) resized.emit()
    }
  }

  override def editorBounds: Option[Rect2] = Some(Rect2(Vec2(0, 0), size))

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = ()
}

object Control {
  // Godot's SizeFlags.
  val SizeShrinkBegin: Int = 0
  val SizeFill: Int = 1
  val SizeExpand: Int = 2
  val SizeExpandFill: Int = 3
  val SizeShrinkCenter: Int = 4
  val SizeShrinkEnd: Int = 8

  private[scenetree] def anchorsOf(preset: LayoutPreset): (Float, Float, Float, Float) = preset match {
    case LayoutPreset.TopLeft => (0f, 0f, 0f, 0f)
    case LayoutPreset.TopRight => (1f, 0f, 1f, 0f)
    case LayoutPreset.BottomLeft => (0f, 1f, 0f, 1f)
    case LayoutPreset.BottomRight => (1f, 1f, 1f, 1f)
    case LayoutPreset.CenterLeft => (0f, 0.5f, 0f, 0.5f)
    case LayoutPreset.CenterTop => (0.5f, 0f, 0.5f, 0f)
    case LayoutPreset.CenterRight => (1f, 0.5f, 1f, 0.5f)
    case LayoutPreset.CenterBottom => (0.5f, 1f, 0.5f, 1f)
    case LayoutPreset.Center => (0.5f, 0.5f, 0.5f, 0.5f)
    case LayoutPreset.LeftWide => (0f, 0f, 0f, 1f)
    case LayoutPreset.TopWide => (0f, 0f, 1f, 0f)
    case LayoutPreset.RightWide => (1f, 0f, 1f, 1f)
    case LayoutPreset.BottomWide => (0f, 1f, 1f, 1f)
    case LayoutPreset.VCenterWide => (0.5f, 0f, 0.5f, 1f)
    case LayoutPreset.HCenterWide => (0f, 0.5f, 1f, 0.5f)
    case LayoutPreset.FullRect => (0f, 0f, 1f, 1f)
  }

  /** The properties of every control. */
  private[scenetree] def controlProperties[A <: Control]: Vector[Property[A, ?]] = Vector(
    Property[A, Float]("anchorLeft", _.anchorLeft, _.anchorLeft = _),
    Property[A, Float]("anchorTop", _.anchorTop, _.anchorTop = _),
    Property[A, Float]("anchorRight", _.anchorRight, _.anchorRight = _),
    Property[A, Float]("anchorBottom", _.anchorBottom, _.anchorBottom = _),
    Property[A, Float]("offsetLeft", _.offsetLeft, _.offsetLeft = _),
    Property[A, Float]("offsetTop", _.offsetTop, _.offsetTop = _),
    Property[A, Float]("offsetRight", _.offsetRight, _.offsetRight = _),
    Property[A, Float]("offsetBottom", _.offsetBottom, _.offsetBottom = _),
    Property[A, GrowDirection]("growHorizontal", _.growHorizontal, _.growHorizontal = _),
    Property[A, GrowDirection]("growVertical", _.growVertical, _.growVertical = _),
    Property[A, Float]("rotation", _.rotation, _.rotation = _),
    Property[A, Vec2]("scale", _.scale, _.scale = _),
    Property[A, Vec2]("pivotOffset", _.pivotOffset, _.pivotOffset = _),
    Property[A, Vec2]("customMinimumSize", _.customMinimumSize, _.customMinimumSize = _),
    Property[A, Boolean]("clipContents", _.clipContents, _.clipContents = _),
    Property[A, MouseFilter]("mouseFilter", _.mouseFilter, _.mouseFilter = _),
    Property[A, Int]("sizeFlagsHorizontal", _.sizeFlagsHorizontal, _.sizeFlagsHorizontal = _, PropertyHints(range = Some((0, 15, 1)))),
    Property[A, Int]("sizeFlagsVertical", _.sizeFlagsVertical, _.sizeFlagsVertical = _, PropertyHints(range = Some((0, 15, 1)))),
    Property[A, Float]("sizeFlagsStretchRatio", _.sizeFlagsStretchRatio, _.sizeFlagsStretchRatio = _)
  ) ++ CanvasItem.colorProperties[A]

  given nodeType: NodeType[Control] = NodeType.builtin[Control]("Control", Some(CanvasItem.nodeType), () => new Control)(
    properties = controlProperties[Control],
    signals = Vector(
      SignalInfo[Control]("mouseEntered", "Unit", _.mouseEntered),
      SignalInfo[Control]("mouseExited", "Unit", _.mouseExited),
      SignalInfo[Control]("guiInput", "InputEvent", _.guiInputSignal),
      SignalInfo[Control]("resized", "Unit", _.resized),
      SignalInfo[Control]("minimumSizeChanged", "Unit", _.minimumSizeChanged)
    )
  )
}

/** A rectangle of one color, Godot's `ColorRect`. */
class ColorRect extends Control {
  var color: Color = Color.White

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    canvas.rect(Rect2(Vec2(0, 0), size), color)
}

object ColorRect {
  given nodeType: NodeType[ColorRect] = NodeType.builtin[ColorRect]("ColorRect", Some(Control.nodeType), () => new ColorRect)(
    properties = Vector(Property[ColorRect, Color]("color", _.color, _.color = _))
  )
}

/** A background, Godot's `Panel` with a flat style box. */
class Panel extends Control {
  var bgColor: Color = Color(0.1f, 0.1f, 0.12f, 0.8f)
  var borderColor: Color = Color(0.3f, 0.3f, 0.35f, 1f)
  var borderWidth: Float = 0f

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val rect = Rect2(Vec2(0, 0), size)
    canvas.rect(rect, bgColor)
    if(borderWidth > 0f) Panel.border(canvas, rect, borderColor, borderWidth)
  }
}

object Panel {
  private[scenetree] def border(canvas: CanvasContext, rect: Rect2, color: Color, width: Float): Unit = {
    val w = width.min(rect.width / 2f).min(rect.height / 2f)
    canvas.rect(Rect2(rect.x, rect.y, rect.width, w), color)
    canvas.rect(Rect2(rect.x, rect.end.y - w, rect.width, w), color)
    canvas.rect(Rect2(rect.x, rect.y + w, w, rect.height - 2 * w), color)
    canvas.rect(Rect2(rect.end.x - w, rect.y + w, w, rect.height - 2 * w), color)
  }

  given nodeType: NodeType[Panel] = NodeType.builtin[Panel]("Panel", Some(Control.nodeType), () => new Panel)(
    properties = Vector(
      Property[Panel, Color]("bgColor", _.bgColor, _.bgColor = _),
      Property[Panel, Color]("borderColor", _.borderColor, _.borderColor = _),
      Property[Panel, Float]("borderWidth", _.borderWidth, _.borderWidth = _)
    )
  )
}

/** Text, Godot's `Label`, with the built-in font. It ignores the mouse by
  * default.
  */
class Label extends Control {
  var text: String = ""
  var fontSize: Float = CanvasContext.DefaultFontSize
  var fontColor: Color = Color.White
  var horizontalAlignment: HorizontalAlignment = HorizontalAlignment.Left
  var verticalAlignment: VerticalAlignment = VerticalAlignment.Top
  var autowrapMode: AutowrapMode = AutowrapMode.Off
  var uppercase: Boolean = false
  var clipText: Boolean = false

  mouseFilter = MouseFilter.Ignore

  // The width the text was last wrapped to, which the minimum height of a
  // wrapping label follows (its width depends on its minimum size).
  private var wrapWidth = 0f

  private def shown: String = if(uppercase) text.toUpperCase else text

  /** The lines as drawn, for a width. */
  def lines(width: Float): Vector[String] =
    if(shown.isEmpty) Vector.empty
    else if(autowrapMode == AutowrapMode.Off || width <= 0f) shown.split("\n", -1).toVector
    else Text2D.wrap(shown, width, fontSize)

  def getLineCount: Int = lines(size.x).size

  override def getMinimumSize: Vec2 = {
    val lineHeight = Text2D.lineHeight(fontSize)
    if(autowrapMode != AutowrapMode.Off) {
      val width = wrapWidth.max(customMinimumSize.x)
      Vec2(0, (if(width > 0f) lines(width).size else 1).max(1) * lineHeight)
    } else {
      val all = lines(0f)
      val width = if(clipText) 0f else all.map(Text2D.width(_, fontSize)).foldLeft(0f)(_ max _)
      Vec2(width, all.size.max(1) * lineHeight)
    }
  }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = size
    wrapWidth = area.x
    val all = lines(area.x)
    val lineHeight = Text2D.lineHeight(fontSize)
    val height = all.size * lineHeight
    val top = verticalAlignment match {
      case VerticalAlignment.Top | VerticalAlignment.Fill => 0f
      case VerticalAlignment.Center => (area.y - height) / 2f
      case VerticalAlignment.Bottom => area.y - height
    }
    def body(): Unit = all.iterator.zipWithIndex.foreach { (line, i) =>
      val width = Text2D.width(line, fontSize)
      val x = horizontalAlignment match {
        case HorizontalAlignment.Left | HorizontalAlignment.Fill => 0f
        case HorizontalAlignment.Center => (area.x - width) / 2f
        case HorizontalAlignment.Right => area.x - width
      }
      canvas.string(line, Vec2(x, top + i * lineHeight), fontSize, fontColor)
    }
    if(clipText) {
      val a = canvas.transform(Vec2(0, 0))
      val b = canvas.transform(area)
      canvas.painter.clip(a.pmin(b), Vec2(math.abs(b.x - a.x), math.abs(b.y - a.y)))(body())
    } else body()
  }
}

object Label {
  given nodeType: NodeType[Label] = NodeType.builtin[Label]("Label", Some(Control.nodeType), () => new Label)(
    properties = Vector(
      Property[Label, String]("text", _.text, _.text = _, PropertyHints(multiline = true)),
      Property[Label, Float]("fontSize", _.fontSize, _.fontSize = _, PropertyHints(range = Some((1, 512, 1)))),
      Property[Label, Color]("fontColor", _.fontColor, _.fontColor = _),
      Property[Label, HorizontalAlignment]("horizontalAlignment", _.horizontalAlignment, _.horizontalAlignment = _),
      Property[Label, VerticalAlignment]("verticalAlignment", _.verticalAlignment, _.verticalAlignment = _),
      Property[Label, AutowrapMode]("autowrapMode", _.autowrapMode, _.autowrapMode = _),
      Property[Label, Boolean]("uppercase", _.uppercase, _.uppercase = _),
      Property[Label, Boolean]("clipText", _.clipText, _.clipText = _)
    )
  )
}

/** An image in a control, Godot's `TextureRect`. */
enum StretchMode {
  /** Stretched over the control. */
  case Scale
  /** Repeated over the control. */
  case Tile
  /** At its size, from the top left. */
  case Keep
  /** At its size, in the middle. */
  case KeepCentered
  /** As large as fits, keeping its aspect, from the top left. */
  case KeepAspect
  /** As large as fits, keeping its aspect, in the middle. */
  case KeepAspectCentered
  /** Covering the control, keeping its aspect, cut at the edges. */
  case KeepAspectCovered
}

class TextureRect extends Control {
  var texture: Option[Texture2D] = None
  var stretchMode: StretchMode = StretchMode.Scale
  var flipH: Boolean = false
  var flipV: Boolean = false
  /** Whether the minimum size ignores the texture's size. Godot's
    * `expand_mode` reduced to its first two values.
    */
  var ignoreTextureSize: Boolean = false

  mouseFilter = MouseFilter.Pass

  override def getMinimumSize: Vec2 =
    if(ignoreTextureSize) Vec2(0, 0) else texture.map(_.getSize).getOrElse(Vec2(0, 0))

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = texture.foreach { t =>
    t.size.foreach { image =>
      val area = size
      def fitted(scale: Float, centered: Boolean): Rect2 = {
        val s = image * scale
        Rect2(if(centered) (area - s) * 0.5f else Vec2(0, 0), s)
      }
      stretchMode match {
        case StretchMode.Scale => canvas.texture(t, Rect2(Vec2(0, 0), area), Color.White, None, flipH, flipV)
        case StretchMode.Tile =>
          CanvasItem.tiles(t, Rect2(Vec2(0, 0), area)).foreach((part, region) => canvas.texture(t, part, Color.White, Some(region), flipH, flipV))
        case StretchMode.Keep => canvas.texture(t, fitted(1f, centered = false), Color.White, None, flipH, flipV)
        case StretchMode.KeepCentered => canvas.texture(t, fitted(1f, centered = true), Color.White, None, flipH, flipV)
        case StretchMode.KeepAspect | StretchMode.KeepAspectCentered if image.x > 0 && image.y > 0 =>
          val scale = (area.x / image.x).min(area.y / image.y)
          canvas.texture(t, fitted(scale, stretchMode == StretchMode.KeepAspectCentered), Color.White, None, flipH, flipV)
        case StretchMode.KeepAspectCovered if image.x > 0 && image.y > 0 =>
          val scale = (area.x / image.x).max(area.y / image.y)
          // The part of the image that shows, in its middle.
          val shown = area * (1f / scale)
          val region = Rect2((image - shown) * 0.5f, shown)
          canvas.texture(t, Rect2(Vec2(0, 0), area), Color.White, Some(region), flipH, flipV)
        case _ => ()
      }
    }
  }
}

object TextureRect {
  given nodeType: NodeType[TextureRect] = NodeType.builtin[TextureRect]("TextureRect", Some(Control.nodeType), () => new TextureRect)(
    properties = Vector(
      Property[TextureRect, Option[Texture2D]]("texture", _.texture, _.texture = _),
      Property[TextureRect, StretchMode]("stretchMode", _.stretchMode, _.stretchMode = _),
      Property[TextureRect, Boolean]("ignoreTextureSize", _.ignoreTextureSize, _.ignoreTextureSize = _),
      Property[TextureRect, Boolean]("flipH", _.flipH, _.flipH = _),
      Property[TextureRect, Boolean]("flipV", _.flipV, _.flipV = _)
    )
  )
}

/** When a button reacts, Godot's `ActionMode`. */
enum ActionMode {
  case ButtonPress, ButtonRelease
}

/** A button with a text, Godot's `Button` (and `BaseButton`).
  *
  * It is pressed with the left mouse button or a touch: `buttonDown` on
  * the press, then `pressed` and `buttonUp` on the release over it (or on
  * the press with [[ActionMode.ButtonPress]]). With `toggleMode` it stays
  * down, and `toggled` says how.
  */
class Button extends Control {
  var text: String = ""
  var icon: Option[Texture2D] = None
  var fontSize: Float = CanvasContext.DefaultFontSize
  var disabled: Boolean = false
  var toggleMode: Boolean = false
  /** Whether a toggle button is down. */
  var buttonPressed: Boolean = false
  var actionMode: ActionMode = ActionMode.ButtonRelease
  var flat: Boolean = false
  var alignment: HorizontalAlignment = HorizontalAlignment.Center
  var fontColor: Color = Color(0.875f, 0.875f, 0.875f)
  var normalColor: Color = Color(0.2f, 0.2f, 0.24f)
  var hoverColor: Color = Color(0.26f, 0.26f, 0.32f)
  var pressedColor: Color = Color(0.12f, 0.12f, 0.15f)
  var disabledColor: Color = Color(0.2f, 0.2f, 0.24f, 0.5f)

  val pressed: Signal0 = Signal0()
  val buttonDown: Signal0 = Signal0()
  val buttonUp: Signal0 = Signal0()
  val toggled: Signal[Boolean] = Signal[Boolean]()

  private var pressing = false

  /** Whether the pointer holds it down now. */
  def isPressing: Boolean = pressing

  /** How it looks now, Godot's `get_draw_mode`. */
  def drawMode: Button.DrawMode =
    if(disabled) Button.DrawMode.Disabled
    else if((pressing && isHovered) || (toggleMode && buttonPressed)) Button.DrawMode.Pressed
    else if(isHovered) Button.DrawMode.Hover
    else Button.DrawMode.Normal

  private val Padding = Vec2(8, 4)

  override def getMinimumSize: Vec2 = {
    val textSize = Vec2(if(text.isEmpty) 0f else Text2D.width(text, fontSize), Text2D.lineHeight(fontSize))
    val iconSize = icon.map(_.getSize).getOrElse(Vec2(0, 0))
    val gap = if(text.nonEmpty && icon.isDefined) 4f else 0f
    Vec2(textSize.x + iconSize.x + gap, textSize.y.max(iconSize.y)) + Padding * 2f
  }

  private def fire(): Unit = {
    if(toggleMode) {
      buttonPressed = !buttonPressed
      toggled.emit(buttonPressed)
    }
    pressed.emit()
  }

  override private[scenetree] def internalGuiInput(event: InputEvent): Unit = {
    val press: Option[(Boolean, Vec2)] = event match {
      case InputEvent.MouseButton(sgl.Input.MouseButtons.Left, down, at) => Some((down, at))
      case InputEvent.Touch(_, down, at) => Some((down, at))
      case _ => None
    }
    press.foreach { (down, at) =>
      acceptEvent()
      if(!disabled) {
        if(down) {
          if(!pressing) {
            pressing = true
            buttonDown.emit()
            if(actionMode == ActionMode.ButtonPress) fire()
          }
        } else if(pressing) {
          pressing = false
          buttonUp.emit()
          if(actionMode == ActionMode.ButtonRelease && hasPoint(at)) fire()
        }
      }
    }
  }

  override private[scenetree] def internalExitTree(): Unit = pressing = false

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = Rect2(Vec2(0, 0), size)
    val (background, text) = drawMode match {
      case Button.DrawMode.Disabled => (disabledColor, fontColor.withAlpha(fontColor.alpha * 0.5f))
      case Button.DrawMode.Pressed => (pressedColor, fontColor)
      case Button.DrawMode.Hover => (hoverColor, fontColor)
      case Button.DrawMode.Normal => (normalColor, fontColor)
    }
    if(!flat) canvas.rect(area, background)
    val textWidth = if(this.text.isEmpty) 0f else Text2D.width(this.text, fontSize)
    val iconSize = icon.map(_.getSize).getOrElse(Vec2(0, 0))
    val gap = if(this.text.nonEmpty && icon.isDefined) 4f else 0f
    val content = textWidth + iconSize.x + gap
    val x = alignment match {
      case HorizontalAlignment.Left | HorizontalAlignment.Fill => Padding.x
      case HorizontalAlignment.Center => (area.width - content) / 2f
      case HorizontalAlignment.Right => area.width - Padding.x - content
    }
    icon.foreach(i => canvas.texture(i, Rect2(Vec2(x, (area.height - iconSize.y) / 2f), iconSize)))
    canvas.string(this.text, Vec2(x + iconSize.x + gap, (area.height - Text2D.lineHeight(fontSize)) / 2f), fontSize, text)
  }
}

object Button {
  enum DrawMode {
    case Normal, Pressed, Hover, Disabled
  }

  given nodeType: NodeType[Button] = NodeType.builtin[Button]("Button", Some(Control.nodeType), () => new Button)(
    properties = Vector(
      Property[Button, String]("text", _.text, _.text = _),
      Property[Button, Option[Texture2D]]("icon", _.icon, _.icon = _),
      Property[Button, Float]("fontSize", _.fontSize, _.fontSize = _, PropertyHints(range = Some((1, 512, 1)))),
      Property[Button, Boolean]("disabled", _.disabled, _.disabled = _),
      Property[Button, Boolean]("toggleMode", _.toggleMode, _.toggleMode = _),
      Property[Button, Boolean]("buttonPressed", _.buttonPressed, _.buttonPressed = _),
      Property[Button, ActionMode]("actionMode", _.actionMode, _.actionMode = _),
      Property[Button, Boolean]("flat", _.flat, _.flat = _),
      Property[Button, HorizontalAlignment]("alignment", _.alignment, _.alignment = _),
      Property[Button, Color]("fontColor", _.fontColor, _.fontColor = _),
      Property[Button, Color]("normalColor", _.normalColor, _.normalColor = _),
      Property[Button, Color]("hoverColor", _.hoverColor, _.hoverColor = _),
      Property[Button, Color]("pressedColor", _.pressedColor, _.pressedColor = _),
      Property[Button, Color]("disabledColor", _.disabledColor, _.disabledColor = _)
    ),
    signals = Vector(
      SignalInfo[Button]("pressed", "Unit", _.pressed),
      SignalInfo[Button]("buttonDown", "Unit", _.buttonDown),
      SignalInfo[Button]("buttonUp", "Unit", _.buttonUp),
      SignalInfo[Button]("toggled", "Boolean", _.toggled)
    )
  )
}

/** A control that places its children, Godot's `Container`. Its children's
  * anchors and offsets are set by it, from their minimum sizes and size
  * flags, every frame.
  */
abstract class Container extends Control {
  mouseFilter = MouseFilter.Pass

  /** Places the children, Godot's `NOTIFICATION_SORT_CHILDREN`. */
  protected def sortChildren(): Unit

  private[scenetree] final def runSortChildren(): Unit = sortChildren()

  /** The children it places: the visible controls. */
  protected def sortedChildren: Vector[Control] = children.iterator.collect { case c: Control if c.visible => c }.toVector

  /** Puts a child in a rectangle of this container's space, by its size
    * flags, Godot's `fit_child_in_rect`.
    */
  protected def fitChildInRect(child: Control, rect: Rect2): Unit = {
    val min = child.getCombinedMinimumSize
    def place(start: Float, length: Float, minimum: Float, flags: Int): (Float, Float) =
      if((flags & Control.SizeFill) != 0) (start, length)
      else if((flags & Control.SizeShrinkCenter) != 0) (start + (length - minimum) / 2f, minimum)
      else if((flags & Control.SizeShrinkEnd) != 0) (start + length - minimum, minimum)
      else (start, minimum)
    val (x, w) = place(rect.x, rect.width, min.x, child.sizeFlagsHorizontal)
    val (y, h) = place(rect.y, rect.height, min.y, child.sizeFlagsVertical)
    child.anchorLeft = 0f; child.anchorTop = 0f; child.anchorRight = 0f; child.anchorBottom = 0f
    child.offsetLeft = x; child.offsetTop = y; child.offsetRight = x + w; child.offsetBottom = y + h
  }
}

object Container {
  given nodeType: NodeType[Container] = new NodeType.Impl[Container](
    "Container", Some(Control.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("Container is abstract"),
    _.isInstanceOf[Container], Vector.empty, Vector.empty, Vector.empty
  )
}

/** Where a box puts its children when they do not fill it. */
enum AlignmentMode {
  case Begin, Center, End
}

/** Children in a row or a column, Godot's `BoxContainer`. */
abstract class BoxContainer(val vertical: Boolean) extends Container {
  /** Pixels between two children, Godot's theme constant `separation`. */
  var separation: Float = 4f
  var alignment: AlignmentMode = AlignmentMode.Begin

  private def along(v: Vec2): Float = if(vertical) v.y else v.x
  private def across(v: Vec2): Float = if(vertical) v.x else v.y

  override def getMinimumSize: Vec2 = {
    val kids = sortedChildren
    val mins = kids.map(_.getCombinedMinimumSize)
    val length = mins.map(along).sum + separation * (kids.size - 1).max(0)
    val thickness = mins.map(across).foldLeft(0f)(_ max _)
    if(vertical) Vec2(thickness, length) else Vec2(length, thickness)
  }

  protected def sortChildren(): Unit = {
    val kids = sortedChildren
    if(kids.nonEmpty) {
      val area = size
      val total = along(area)
      val mins = kids.map(c => along(c.getCombinedMinimumSize))
      def flags(c: Control): Int = if(vertical) c.sizeFlagsVertical else c.sizeFlagsHorizontal
      val expanding = kids.indices.filter(i => (flags(kids(i)) & Control.SizeExpand) != 0)
      val free = (total - mins.sum - separation * (kids.size - 1)).max(0f)
      val ratios = expanding.map(i => kids(i).sizeFlagsStretchRatio.max(0f)).sum
      val lengths = kids.indices.map { i =>
        if(expanding.contains(i) && ratios > 0f) mins(i) + free * kids(i).sizeFlagsStretchRatio.max(0f) / ratios else mins(i)
      }
      val used = lengths.sum + separation * (kids.size - 1)
      var at =
        if(expanding.nonEmpty) 0f
        else alignment match {
          case AlignmentMode.Begin => 0f
          case AlignmentMode.Center => (total - used) / 2f
          case AlignmentMode.End => total - used
        }
      kids.indices.foreach { i =>
        val rect =
          if(vertical) Rect2(0f, at, area.x, lengths(i))
          else Rect2(at, 0f, lengths(i), area.y)
        fitChildInRect(kids(i), rect)
        at += lengths(i) + separation
      }
    }
  }
}

object BoxContainer {
  private[scenetree] def boxProperties[A <: BoxContainer]: Vector[Property[A, ?]] = Vector(
    Property[A, Float]("separation", _.separation, _.separation = _),
    Property[A, AlignmentMode]("alignment", _.alignment, _.alignment = _)
  )

  given nodeType: NodeType[BoxContainer] = new NodeType.Impl[BoxContainer](
    "BoxContainer", Some(Container.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("BoxContainer is abstract"),
    _.isInstanceOf[BoxContainer], boxProperties[BoxContainer], Vector.empty, Vector.empty
  )
}

/** Children in a column, Godot's `VBoxContainer`. */
class VBoxContainer extends BoxContainer(vertical = true)

object VBoxContainer {
  given nodeType: NodeType[VBoxContainer] =
    NodeType.builtin[VBoxContainer]("VBoxContainer", Some(BoxContainer.nodeType), () => new VBoxContainer)()
}

/** Children in a row, Godot's `HBoxContainer`. */
class HBoxContainer extends BoxContainer(vertical = false)

object HBoxContainer {
  given nodeType: NodeType[HBoxContainer] =
    NodeType.builtin[HBoxContainer]("HBoxContainer", Some(BoxContainer.nodeType), () => new HBoxContainer)()
}

/** Children at their minimum size in its middle, Godot's `CenterContainer`. */
class CenterContainer extends Container {
  override def getMinimumSize: Vec2 =
    sortedChildren.map(_.getCombinedMinimumSize).foldLeft(Vec2(0, 0))(_.pmax(_))

  protected def sortChildren(): Unit = {
    val area = size
    sortedChildren.foreach { child =>
      val min = child.getCombinedMinimumSize
      val corner = Vec2(math.floor((area.x - min.x) / 2f).toFloat, math.floor((area.y - min.y) / 2f).toFloat)
      child.anchorLeft = 0f; child.anchorTop = 0f; child.anchorRight = 0f; child.anchorBottom = 0f
      child.offsetLeft = corner.x; child.offsetTop = corner.y
      child.offsetRight = corner.x + min.x; child.offsetBottom = corner.y + min.y
    }
  }
}

object CenterContainer {
  given nodeType: NodeType[CenterContainer] =
    NodeType.builtin[CenterContainer]("CenterContainer", Some(Container.nodeType), () => new CenterContainer)()
}

/** Children over all of it but its margins, Godot's `MarginContainer`. */
class MarginContainer extends Container {
  var marginLeft: Float = 0f
  var marginTop: Float = 0f
  var marginRight: Float = 0f
  var marginBottom: Float = 0f

  override def getMinimumSize: Vec2 =
    sortedChildren.map(_.getCombinedMinimumSize).foldLeft(Vec2(0, 0))(_.pmax(_)) +
      Vec2(marginLeft + marginRight, marginTop + marginBottom)

  protected def sortChildren(): Unit = {
    val area = size
    val rect = Rect2(marginLeft, marginTop, area.x - marginLeft - marginRight, area.y - marginTop - marginBottom)
    sortedChildren.foreach(fitChildInRect(_, rect))
  }
}

object MarginContainer {
  given nodeType: NodeType[MarginContainer] =
    NodeType.builtin[MarginContainer]("MarginContainer", Some(Container.nodeType), () => new MarginContainer)(
      properties = Vector(
        Property[MarginContainer, Float]("marginLeft", _.marginLeft, _.marginLeft = _),
        Property[MarginContainer, Float]("marginTop", _.marginTop, _.marginTop = _),
        Property[MarginContainer, Float]("marginRight", _.marginRight, _.marginRight = _),
        Property[MarginContainer, Float]("marginBottom", _.marginBottom, _.marginBottom = _)
      )
    )
}
