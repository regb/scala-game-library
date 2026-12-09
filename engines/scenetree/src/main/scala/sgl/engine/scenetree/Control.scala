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

/** How a control takes the keyboard focus, Godot's `FocusMode`. */
enum FocusMode {
  /** Never. */
  case None
  /** When clicked or touched, not by keyboard navigation. */
  case Click
  /** When clicked, and by keyboard navigation (Tab, arrows). */
  case All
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
  * Layout is cached as in Godot: the minimum size of a control is computed
  * once, until [[updateMinimumSize]] says it changed (the built-in controls
  * call it when a property that changes it is set, and a class that
  * overrides `getMinimumSize` must call it when what it measures changes),
  * and containers place their children only when something of the layout
  * changed.
  *
  * Controls get the pointer events over them before `unhandledInput`, see
  * [[Gui]], and the keys while they have the keyboard focus. A container
  * ([[BoxContainer]], [[CenterContainer]], [[MarginContainer]]...) places
  * its children itself, by their size flags.
  */
class Control extends CanvasItem {
  private var anchorLeftValue = 0f
  private var anchorTopValue = 0f
  private var anchorRightValue = 0f
  private var anchorBottomValue = 0f
  private var offsetLeftValue = 0f
  private var offsetTopValue = 0f
  private var offsetRightValue = 0f
  private var offsetBottomValue = 0f
  private var growHorizontalValue = GrowDirection.End
  private var growVerticalValue = GrowDirection.End
  private var customMinimumSizeValue = Vec2(0, 0)
  private var sizeFlagsHorizontalValue = Control.SizeFill
  private var sizeFlagsVerticalValue = Control.SizeFill
  private var sizeFlagsStretchRatioValue = 1f
  private var focusModeValue = FocusMode.None
  // The cached combined minimum size.
  private var minValid = false
  private var minValue = Vec2(0, 0)

  def anchorLeft: Float = anchorLeftValue
  def anchorLeft_=(value: Float): Unit = if(value != anchorLeftValue) { anchorLeftValue = value; layoutChanged() }
  def anchorTop: Float = anchorTopValue
  def anchorTop_=(value: Float): Unit = if(value != anchorTopValue) { anchorTopValue = value; layoutChanged() }
  def anchorRight: Float = anchorRightValue
  def anchorRight_=(value: Float): Unit = if(value != anchorRightValue) { anchorRightValue = value; layoutChanged() }
  def anchorBottom: Float = anchorBottomValue
  def anchorBottom_=(value: Float): Unit = if(value != anchorBottomValue) { anchorBottomValue = value; layoutChanged() }
  def offsetLeft: Float = offsetLeftValue
  def offsetLeft_=(value: Float): Unit = if(value != offsetLeftValue) { offsetLeftValue = value; layoutChanged() }
  def offsetTop: Float = offsetTopValue
  def offsetTop_=(value: Float): Unit = if(value != offsetTopValue) { offsetTopValue = value; layoutChanged() }
  def offsetRight: Float = offsetRightValue
  def offsetRight_=(value: Float): Unit = if(value != offsetRightValue) { offsetRightValue = value; layoutChanged() }
  def offsetBottom: Float = offsetBottomValue
  def offsetBottom_=(value: Float): Unit = if(value != offsetBottomValue) { offsetBottomValue = value; layoutChanged() }
  def growHorizontal: GrowDirection = growHorizontalValue
  def growHorizontal_=(value: GrowDirection): Unit =
    if(value != growHorizontalValue) { growHorizontalValue = value; layoutChanged() }
  def growVertical: GrowDirection = growVerticalValue
  def growVertical_=(value: GrowDirection): Unit = if(value != growVerticalValue) { growVerticalValue = value; layoutChanged() }

  var rotation: Float = 0f
  var scale: Vec2 = Vec2(1, 1)
  /** The point rotation and scale go around, from the top left. */
  var pivotOffset: Vec2 = Vec2(0, 0)

  def customMinimumSize: Vec2 = customMinimumSizeValue
  def customMinimumSize_=(value: Vec2): Unit =
    if(value != customMinimumSizeValue) { customMinimumSizeValue = value; updateMinimumSize() }

  var mouseFilter: MouseFilter = MouseFilter.Stop

  /** How a container sizes this control across, [[Control.SizeFill]] and the others. */
  def sizeFlagsHorizontal: Int = sizeFlagsHorizontalValue
  def sizeFlagsHorizontal_=(value: Int): Unit =
    if(value != sizeFlagsHorizontalValue) { sizeFlagsHorizontalValue = value; layoutChanged() }
  def sizeFlagsVertical: Int = sizeFlagsVerticalValue
  def sizeFlagsVertical_=(value: Int): Unit =
    if(value != sizeFlagsVerticalValue) { sizeFlagsVerticalValue = value; layoutChanged() }
  /** The share of the length of a box among its expanding children. */
  def sizeFlagsStretchRatio: Float = sizeFlagsStretchRatioValue
  def sizeFlagsStretchRatio_=(value: Float): Unit =
    if(value != sizeFlagsStretchRatioValue) { sizeFlagsStretchRatioValue = value; layoutChanged() }

  /** Draws only what is inside its rectangle, for this control and its
    * children; the pointer does not reach what is clipped either. A rotated
    * control clips to the rectangle around it on screen.
    */
  var clipContents: Boolean = false

  /** How the control takes the keyboard focus. Losing [[FocusMode.None]]
    * drops the focus it has.
    */
  def focusMode: FocusMode = focusModeValue
  def focusMode_=(value: FocusMode): Unit = {
    focusModeValue = value
    if(value == FocusMode.None) releaseFocus()
  }

  val mouseEntered: Signal0 = Signal0()
  val mouseExited: Signal0 = Signal0()
  /** The events the control got, after `guiInput`. */
  val guiInputSignal: Signal[InputEvent] = Signal[InputEvent]()
  val resized: Signal0 = Signal0()
  val minimumSizeChanged: Signal0 = Signal0()
  /** Emitted when the control takes the keyboard focus. */
  val focusEntered: Signal0 = Signal0()
  /** Emitted when the control loses the keyboard focus. */
  val focusExited: Signal0 = Signal0()

  private var lastSize: Option[Vec2] = None

  // ---------------------------------------------------------------------------
  // Layout.

  // Something the layout depends on changed: the tree lays out again.
  private[scenetree] final def layoutChanged(): Unit = getTree match {
    case null => ()
    case t => t.notNull.gui.invalidateLayout()
  }

  /** Says that the minimum size changed, Godot's `update_minimum_size`: the
    * cached one is dropped, the containers above are told, and the tree is
    * laid out again. A class that overrides [[getMinimumSize]] calls it when
    * what it measures changes.
    */
  def updateMinimumSize(): Unit = {
    minValid = false
    getParent match {
      case c: Container => c.updateMinimumSize()
      case _ => ()
    }
    layoutChanged()
    minimumSizeChanged.emit()
  }

  /** Whether [[getMinimumSize]] can be cached now: false while it depends on
    * something that is loading, such as a texture. Such a control is
    * measured again each time, until it is stable.
    */
  protected def minimumSizeIsStable: Boolean = true

  private[scenetree] final def stableMinimumSize: Boolean = minimumSizeIsStable

  /** The rectangle the anchors are relative to, in the parent's space. */
  def getParentAnchorableRect: Rect2 = getParent match {
    case c: Control => Rect2(Vec2(0, 0), c.size)
    case _: CanvasItem => Rect2.Zero
    case _ => if(isInsideTree) Rect2(Vec2(0, 0), tree.viewportSize) else Rect2.Zero
  }

  /** The rectangle in the parent's space, Godot's `get_rect`. */
  def getRect: Rect2 = {
    val parent = getParentAnchorableRect
    val left = parent.x + anchorLeftValue * parent.width + offsetLeftValue
    val top = parent.y + anchorTopValue * parent.height + offsetTopValue
    val right = parent.x + anchorRightValue * parent.width + offsetRightValue
    val bottom = parent.y + anchorBottomValue * parent.height + offsetBottomValue
    val min = getCombinedMinimumSize
    val (l, w) = Control.grow(left, right, min.x, growHorizontalValue)
    val (t, h) = Control.grow(top, bottom, min.y, growVerticalValue)
    Rect2(l, t, w, h)
  }

  /** The top left corner in the parent's space. */
  def position: Vec2 = getRect.position

  /** Moves the control, keeping its size, by moving its offsets. */
  def position_=(value: Vec2): Unit = {
    val delta = value - position
    offsetLeft = offsetLeftValue + delta.x
    offsetRight = offsetRightValue + delta.x
    offsetTop = offsetTopValue + delta.y
    offsetBottom = offsetBottomValue + delta.y
  }

  def size: Vec2 = getRect.size

  /** Resizes the control from its top left corner, by moving its right and
    * bottom offsets.
    */
  def size_=(value: Vec2): Unit = {
    val rect = getRect
    val parent = getParentAnchorableRect
    offsetLeft = rect.x - parent.x - anchorLeftValue * parent.width
    offsetTop = rect.y - parent.y - anchorTopValue * parent.height
    offsetRight = rect.x + value.x - parent.x - anchorRightValue * parent.width
    offsetBottom = rect.y + value.y - parent.y - anchorBottomValue * parent.height
  }

  /** Sets the rectangle in the parent's space, keeping the anchors. */
  def setRect(rect: Rect2): Unit = {
    val parent = getParentAnchorableRect
    offsetLeft = rect.x - parent.x - anchorLeftValue * parent.width
    offsetTop = rect.y - parent.y - anchorTopValue * parent.height
    offsetRight = rect.end.x - parent.x - anchorRightValue * parent.width
    offsetBottom = rect.end.y - parent.y - anchorBottomValue * parent.height
  }

  /** The rectangle on the canvas, ignoring rotation, Godot's `get_global_rect`. */
  def getGlobalRect: Rect2 = Rect2(globalTransform.origin, Geometry2D.mul(size, globalTransform.scale))

  /** Whether a point of the control's own space is inside it, Godot's `_has_point`. */
  def hasPoint(point: Vec2): Boolean = Rect2(Vec2(0, 0), size).hasPoint(point)

  /** What the content needs, Godot's `_get_minimum_size`. Cached: see
    * [[updateMinimumSize]].
    */
  def getMinimumSize: Vec2 = Vec2(0, 0)

  /** The larger of [[getMinimumSize]] and `customMinimumSize`, Godot's
    * `get_combined_minimum_size`.
    */
  def getCombinedMinimumSize: Vec2 = {
    if(!minValid) {
      minValue = getMinimumSize.pmax(customMinimumSizeValue)
      if(minimumSizeIsStable) minValid = true
      else getTree match {
        case null => ()
        case t => t.notNull.gui.watchMinimumSize(this)
      }
    }
    minValue
  }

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

  /** Gets the pointer events over the control, and the keys while it has the
    * keyboard focus, in its own space, Godot's `_gui_input`. Call
    * [[acceptEvent]] to stop one.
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

  /** Takes the keyboard focus, Godot's `grab_focus`. Does nothing for a
    * control whose `focusMode` is `None`, or outside a tree.
    */
  def grabFocus(): Unit = if(focusModeValue != FocusMode.None && isInsideTree) tree.gui.setKeyFocus(this)

  /** Whether the control has the keyboard focus, Godot's `has_focus`. */
  def hasFocus: Boolean = getTree match {
    case null => false
    case t => t.notNull.gui.keyFocused.exists(_ eq this)
  }

  /** Gives up the keyboard focus, Godot's `release_focus`. */
  def releaseFocus(): Unit = if(hasFocus) tree.gui.setKeyFocus(null)

  /** Whether the focus outline is drawn over the control while it has the
    * focus, Godot's `focus` style box. The built-in controls that take the
    * focus draw it.
    */
  protected def drawsFocus: Boolean = true

  private[scenetree] final def showsFocus: Boolean = drawsFocus

  private[scenetree] def checkResized(): Unit = {
    val now = size
    if(!lastSize.contains(now)) {
      val first = lastSize.isEmpty
      lastSize = Some(now)
      sizeChanged(now)
      if(!first) resized.emit()
    }
  }

  // Called when the layout gives the control another size.
  private[scenetree] def sizeChanged(size: Vec2): Unit = ()

  override def editorBounds: Option[Rect2] = Some(Rect2(Vec2(0, 0), size))

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = ()

  override private[scenetree] def internalEnterTree(): Unit = {
    // A control measured outside the tree measures again: a texture may load.
    if(!minimumSizeIsStable) minValid = false
    layoutChanged()
  }

  override private[scenetree] def internalExitTree(): Unit = getTree match {
    case null => ()
    case t =>
      t.notNull.gui.controlRemoved(this)
      t.notNull.gui.invalidateLayout()
  }

  override private[scenetree] def internalVisibilityChanged(): Unit = {
    super.internalVisibilityChanged()
    getParent match {
      case c: Container => c.updateMinimumSize()
      case _ => ()
    }
  }
}

object Control {
  // Godot's SizeFlags.
  val SizeShrinkBegin: Int = 0
  val SizeFill: Int = 1
  val SizeExpand: Int = 2
  val SizeExpandFill: Int = 3
  val SizeShrinkCenter: Int = 4
  val SizeShrinkEnd: Int = 8

  // The start and length of a side that is at least `minimum` long.
  private def grow(begin: Float, end: Float, minimum: Float, direction: GrowDirection): (Float, Float) =
    if(end - begin >= minimum) (begin, end - begin)
    else direction match {
      case GrowDirection.End => (begin, minimum)
      case GrowDirection.Begin => (end - minimum, minimum)
      case GrowDirection.Both => ((begin + end) / 2f - minimum / 2f, minimum)
    }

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
    Property[A, FocusMode]("focusMode", _.focusMode, _.focusMode = _),
    Property[A, Int]("sizeFlagsHorizontal", _.sizeFlagsHorizontal, _.sizeFlagsHorizontal = _, PropertyHints(range = Some((0, 15, 1)))),
    Property[A, Int]("sizeFlagsVertical", _.sizeFlagsVertical, _.sizeFlagsVertical = _, PropertyHints(range = Some((0, 15, 1)))),
    Property[A, Float]("sizeFlagsStretchRatio", _.sizeFlagsStretchRatio, _.sizeFlagsStretchRatio = _)
  ) ++ CanvasItem.colorProperties[A]

  given nodeType: NodeType[Control] = NodeType.builtin[Control]("Control", Some(CanvasItem.nodeType), () => new Control)(
    properties = controlProperties[Control],
    signals = Vector(
      SignalInfo[Control]("mouseEntered", "Unit", _.mouseEntered),
      SignalInfo[Control]("mouseExited", "Unit", _.mouseExited),
      SignalInfo[Control]("guiInput", "InputEvent", _.guiInputSignal, Some(classOf[InputEvent])),
      SignalInfo[Control]("resized", "Unit", _.resized),
      SignalInfo[Control]("minimumSizeChanged", "Unit", _.minimumSizeChanged),
      SignalInfo[Control]("focusEntered", "Unit", _.focusEntered),
      SignalInfo[Control]("focusExited", "Unit", _.focusExited)
    ),
    slots = Vector(
      SlotInfo[Control]("grabFocus", 0, "", (c, _) => c.grabFocus()),
      SlotInfo[Control]("releaseFocus", 0, "", (c, _) => c.releaseFocus())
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
  *
  * `visibleCharacters` (or `visibleRatio`) shows only the start of the
  * text, for a typewriter effect; the lines are those of the whole text, so
  * that the text does not move as it appears (Godot's
  * `VC_CHARS_AFTER_SHAPING`).
  */
class Label extends Control {
  private var textValue = ""
  private var fontSizeValue = CanvasContext.DefaultFontSize
  private var autowrapModeValue = AutowrapMode.Off
  private var uppercaseValue = false
  private var clipTextValue = false
  private var visibleCharactersValue = -1
  private var visibleRatioValue = 1f

  def text: String = textValue
  def text_=(value: String): Unit = if(value != textValue) {
    textValue = value
    if(visibleRatioValue < 1f) visibleCharactersValue = (value.length * visibleRatioValue).toInt
    updateMinimumSize()
  }

  def fontSize: Float = fontSizeValue
  def fontSize_=(value: Float): Unit = if(value != fontSizeValue) { fontSizeValue = value; updateMinimumSize() }

  var fontColor: Color = Color.White
  var horizontalAlignment: HorizontalAlignment = HorizontalAlignment.Left
  var verticalAlignment: VerticalAlignment = VerticalAlignment.Top

  def autowrapMode: AutowrapMode = autowrapModeValue
  def autowrapMode_=(value: AutowrapMode): Unit = if(value != autowrapModeValue) { autowrapModeValue = value; updateMinimumSize() }

  /** Shows the text in capitals. */
  def uppercase: Boolean = uppercaseValue
  def uppercase_=(value: Boolean): Unit = if(value != uppercaseValue) { uppercaseValue = value; updateMinimumSize() }

  /** Cuts the text at the edges, and does not ask for its width. */
  def clipText: Boolean = clipTextValue
  def clipText_=(value: Boolean): Unit = if(value != clipTextValue) { clipTextValue = value; updateMinimumSize() }

  /** How many characters are shown, -1 for all, Godot's `visible_characters`. */
  def visibleCharacters: Int = visibleCharactersValue
  def visibleCharacters_=(value: Int): Unit = {
    visibleCharactersValue = value
    val total = getTotalCharacterCount
    visibleRatioValue = if(value < 0 || total == 0) 1f else (value.toFloat / total).min(1f)
  }

  /** The part of the characters shown, from 0 to 1, Godot's `visible_ratio`. */
  def visibleRatio: Float = visibleRatioValue
  def visibleRatio_=(value: Float): Unit = {
    visibleRatioValue = value
    visibleCharactersValue = if(value >= 1f) -1 else (getTotalCharacterCount * value.max(0f)).toInt
  }

  /** The number of characters of the text, Godot's `get_total_character_count`. */
  def getTotalCharacterCount: Int = textValue.length

  mouseFilter = MouseFilter.Ignore

  // The width the text is wrapped to: the width the layout gave.
  private var wrapWidth = 0f

  // The text shown and its lines for a width, measured once.
  private var shownFor: String | Null = null
  private var shownUpper = false
  private var shownValue = ""
  private var memoText: String | Null = null
  private var memoWidth = -1f
  private var memoSize = -1f
  private var memoMode = AutowrapMode.Off
  private var memoLines: Vector[String] = Vector.empty
  private var memoWidths: Array[Float] = Array.emptyFloatArray

  private def shown: String = {
    if(!(shownFor eq textValue) || shownUpper != uppercaseValue) {
      shownFor = textValue
      shownUpper = uppercaseValue
      shownValue = if(uppercaseValue) textValue.toUpperCase else textValue
    }
    shownValue
  }

  private def measure(width: Float): Unit = {
    val s = shown
    val wraps = autowrapModeValue != AutowrapMode.Off && width > 0f
    val w = if(wraps) width else 0f
    if(!(memoText eq s) || w != memoWidth || fontSizeValue != memoSize || autowrapModeValue != memoMode) {
      memoText = s
      memoWidth = w
      memoSize = fontSizeValue
      memoMode = autowrapModeValue
      memoLines =
        if(s.isEmpty) Vector.empty
        else if(!wraps) s.split("\n", -1).toVector
        else Text2D.wrap(s, w, fontSizeValue)
      memoWidths = memoLines.iterator.map(Text2D.width(_, fontSizeValue)).toArray
    }
  }

  /** The lines as drawn, for a width. */
  def lines(width: Float): Vector[String] = {
    measure(width)
    memoLines
  }

  def getLineCount: Int = lines(size.x).size

  override def getMinimumSize: Vec2 = {
    val lineHeight = Text2D.lineHeight(fontSizeValue)
    if(autowrapModeValue != AutowrapMode.Off) {
      val width = wrapWidth.max(customMinimumSize.x)
      Vec2(0, (if(width > 0f) lines(width).size else 1).max(1) * lineHeight)
    } else {
      measure(0f)
      val width = if(clipTextValue) 0f else memoWidths.foldLeft(0f)(_ max _)
      Vec2(width, memoLines.size.max(1) * lineHeight)
    }
  }

  // A wrapping label is as high as its lines at the width the layout gives
  // it: the containers place it again in the same layout.
  override private[scenetree] def sizeChanged(now: Vec2): Unit =
    if(autowrapModeValue != AutowrapMode.Off && now.x != wrapWidth) {
      wrapWidth = now.x
      updateMinimumSize()
    }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = size
    measure(area.x)
    val all = memoLines
    val widths = memoWidths
    val lineHeight = Text2D.lineHeight(fontSizeValue)
    val height = all.size * lineHeight
    val top = verticalAlignment match {
      case VerticalAlignment.Top | VerticalAlignment.Fill => 0f
      case VerticalAlignment.Center => (area.y - height) / 2f
      case VerticalAlignment.Bottom => area.y - height
    }
    def body(): Unit = {
      var remaining = if(visibleCharactersValue < 0) Int.MaxValue else visibleCharactersValue
      var i = 0
      while(i < all.size && remaining > 0) {
        val line = all(i)
        val width = widths(i)
        val x = horizontalAlignment match {
          case HorizontalAlignment.Left | HorizontalAlignment.Fill => 0f
          case HorizontalAlignment.Center => (area.x - width) / 2f
          case HorizontalAlignment.Right => area.x - width
        }
        val part = if(line.length <= remaining) line else line.substring(0, remaining)
        canvas.string(part, Vec2(x, top + i * lineHeight), fontSizeValue, fontColor)
        // The break between two lines counts as a character.
        remaining -= line.length + 1
        i += 1
      }
    }
    if(clipTextValue) {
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
      Property[Label, Boolean]("clipText", _.clipText, _.clipText = _),
      Property[Label, Int]("visibleCharacters", _.visibleCharacters, _.visibleCharacters = _),
      Property[Label, Float]("visibleRatio", _.visibleRatio, _.visibleRatio = _, PropertyHints(range = Some((0, 1, 0))))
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
  private var textureValue: Option[Texture2D] = None
  private var ignoreTextureSizeValue = false

  def texture: Option[Texture2D] = textureValue
  def texture_=(value: Option[Texture2D]): Unit = if(value != textureValue) { textureValue = value; updateMinimumSize() }

  var stretchMode: StretchMode = StretchMode.Scale
  var flipH: Boolean = false
  var flipV: Boolean = false

  /** Whether the minimum size ignores the texture's size. Godot's
    * `expand_mode` reduced to its first two values.
    */
  def ignoreTextureSize: Boolean = ignoreTextureSizeValue
  def ignoreTextureSize_=(value: Boolean): Unit =
    if(value != ignoreTextureSizeValue) { ignoreTextureSizeValue = value; updateMinimumSize() }

  mouseFilter = MouseFilter.Pass

  override protected def minimumSizeIsStable: Boolean = ignoreTextureSizeValue || textureValue.forall(_.isLoaded)

  override def getMinimumSize: Vec2 =
    if(ignoreTextureSizeValue) Vec2(0, 0) else textureValue.map(_.getSize).getOrElse(Vec2(0, 0))

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = textureValue.foreach { t =>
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

/** What every button does, Godot's `BaseButton`.
  *
  * It is pressed with the left mouse button, the first finger on the screen
  * (Godot emulates the mouse with it; other fingers do not press buttons),
  * or `ui_accept` while it has the keyboard focus: `buttonDown` on the
  * press, then `pressed` and `buttonUp` on the release over it (or on the
  * press with [[ActionMode.ButtonPress]]). With `toggleMode` it stays down,
  * and `toggled` says how. A button that is hidden, or whose press is
  * dropped (the app paused), comes up without `pressed`.
  */
abstract class BaseButton extends Control {
  var disabled: Boolean = false
  var toggleMode: Boolean = false
  /** Whether a toggle button is down. */
  var buttonPressed: Boolean = false
  var actionMode: ActionMode = ActionMode.ButtonRelease

  val pressed: Signal0 = Signal0()
  val buttonDown: Signal0 = Signal0()
  val buttonUp: Signal0 = Signal0()
  val toggled: Signal[Boolean] = Signal[Boolean]()

  focusMode = FocusMode.All

  private var pressing = false

  /** Whether the pointer holds it down now. */
  def isPressing: Boolean = pressing

  /** How it looks now, Godot's `get_draw_mode`. */
  def drawMode: Button.DrawMode =
    if(disabled) Button.DrawMode.Disabled
    else if((pressing && (isHovered || !pointerPress)) || (toggleMode && buttonPressed)) Button.DrawMode.Pressed
    else if(isHovered) Button.DrawMode.Hover
    else Button.DrawMode.Normal

  // Whether the press being held is from the pointer, not from ui_accept.
  private var pointerPress = true

  private def fire(): Unit = {
    if(toggleMode) {
      buttonPressed = !buttonPressed
      toggled.emit(buttonPressed)
    }
    pressed.emit()
  }

  // A press or a release; `at` is where the pointer is, None for a key.
  private def press(down: Boolean, at: Option[Vec2]): Unit =
    if(!disabled) {
      if(down) {
        if(!pressing) {
          pressing = true
          pointerPress = at.isDefined
          buttonDown.emit()
          if(actionMode == ActionMode.ButtonPress) fire()
        }
      } else if(pressing) {
        pressing = false
        buttonUp.emit()
        val dropped = isInsideTree && tree.gui.isDropping
        val inside = at.forall(hasPoint)
        if(actionMode == ActionMode.ButtonRelease && inside && !dropped && isVisibleInTree) fire()
      }
    }

  override private[scenetree] def internalGuiInput(event: InputEvent): Unit = event match {
    case InputEvent.MouseButton(sgl.Input.MouseButtons.Left, down, at) =>
      acceptEvent()
      press(down, Some(at))
    case InputEvent.Touch(index, down, at) if isInsideTree && tree.gui.emulatesMouse(index) =>
      acceptEvent()
      press(down, Some(at))
    case InputEvent.Key(_, _, true) => ()
    case _ if isInsideTree && tree.input.isAction(event, "ui_accept") && (event.isPressed || event.isReleased) =>
      acceptEvent()
      if(event.isPressed || !pointerPress) press(event.isPressed, None)
    case _ => ()
  }

  override private[scenetree] def internalExitTree(): Unit = {
    super.internalExitTree()
    pressing = false
  }

  override private[scenetree] def internalVisibilityChanged(): Unit = {
    super.internalVisibilityChanged()
    if(!visible) pressing = false
  }
}

object BaseButton {
  given nodeType: NodeType[BaseButton] = new NodeType.Impl[BaseButton](
    "BaseButton", Some(Control.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("BaseButton is abstract"),
    _.isInstanceOf[BaseButton],
    Vector(
      Property[BaseButton, Boolean]("disabled", _.disabled, _.disabled = _),
      Property[BaseButton, Boolean]("toggleMode", _.toggleMode, _.toggleMode = _),
      Property[BaseButton, Boolean]("buttonPressed", _.buttonPressed, _.buttonPressed = _),
      Property[BaseButton, ActionMode]("actionMode", _.actionMode, _.actionMode = _)
    ),
    Vector(
      SignalInfo[BaseButton]("pressed", "Unit", _.pressed),
      SignalInfo[BaseButton]("buttonDown", "Unit", _.buttonDown),
      SignalInfo[BaseButton]("buttonUp", "Unit", _.buttonUp),
      SignalInfo[BaseButton]("toggled", "Boolean", _.toggled, Some(classOf[Boolean]))
    ),
    Vector.empty,
    source = Some(SourceLocation.ofClass[BaseButton])
  )
}

/** A button with a text, Godot's `Button`. See [[BaseButton]]. */
class Button extends BaseButton {
  private var textValue = ""
  private var iconValue: Option[Texture2D] = None
  private var fontSizeValue = CanvasContext.DefaultFontSize

  def text: String = textValue
  def text_=(value: String): Unit = if(value != textValue) { textValue = value; updateMinimumSize() }
  def icon: Option[Texture2D] = iconValue
  def icon_=(value: Option[Texture2D]): Unit = if(value != iconValue) { iconValue = value; updateMinimumSize() }
  def fontSize: Float = fontSizeValue
  def fontSize_=(value: Float): Unit = if(value != fontSizeValue) { fontSizeValue = value; updateMinimumSize() }

  var flat: Boolean = false
  var alignment: HorizontalAlignment = HorizontalAlignment.Center
  var fontColor: Color = Color(0.875f, 0.875f, 0.875f)
  var normalColor: Color = Color(0.2f, 0.2f, 0.24f)
  var hoverColor: Color = Color(0.26f, 0.26f, 0.32f)
  var pressedColor: Color = Color(0.12f, 0.12f, 0.15f)
  var disabledColor: Color = Color(0.2f, 0.2f, 0.24f, 0.5f)

  private val Padding = Vec2(8, 4)

  // The width of the text, measured once per text and size.
  private var measuredText: String | Null = null
  private var measuredSize = -1f
  private var measuredWidth = 0f

  private def textWidth: Float = {
    if(!(measuredText eq textValue) || measuredSize != fontSizeValue) {
      measuredText = textValue
      measuredSize = fontSizeValue
      measuredWidth = if(textValue.isEmpty) 0f else Text2D.width(textValue, fontSizeValue)
    }
    measuredWidth
  }

  override protected def minimumSizeIsStable: Boolean = iconValue.forall(_.isLoaded)

  override def getMinimumSize: Vec2 = {
    val textSize = Vec2(textWidth, Text2D.lineHeight(fontSizeValue))
    val iconSize = iconValue.map(_.getSize).getOrElse(Vec2(0, 0))
    val gap = if(textValue.nonEmpty && iconValue.isDefined) 4f else 0f
    Vec2(textSize.x + iconSize.x + gap, textSize.y.max(iconSize.y)) + Padding * 2f
  }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = Rect2(Vec2(0, 0), size)
    val (background, text) = drawMode match {
      case Button.DrawMode.Disabled => (disabledColor, fontColor.withAlpha(fontColor.alpha * 0.5f))
      case Button.DrawMode.Pressed => (pressedColor, fontColor)
      case Button.DrawMode.Hover => (hoverColor, fontColor)
      case Button.DrawMode.Normal => (normalColor, fontColor)
    }
    if(!flat) canvas.rect(area, background)
    val iconSize = iconValue.map(_.getSize).getOrElse(Vec2(0, 0))
    val gap = if(textValue.nonEmpty && iconValue.isDefined) 4f else 0f
    val content = textWidth + iconSize.x + gap
    val x = alignment match {
      case HorizontalAlignment.Left | HorizontalAlignment.Fill => Padding.x
      case HorizontalAlignment.Center => (area.width - content) / 2f
      case HorizontalAlignment.Right => area.width - Padding.x - content
    }
    iconValue.foreach(i => canvas.texture(i, Rect2(Vec2(x, (area.height - iconSize.y) / 2f), iconSize)))
    canvas.string(textValue, Vec2(x + iconSize.x + gap, (area.height - Text2D.lineHeight(fontSizeValue)) / 2f), fontSizeValue, text)
  }
}

object Button {
  enum DrawMode {
    case Normal, Pressed, Hover, Disabled
  }

  private[scenetree] def buttonProperties[A <: Button]: Vector[Property[A, ?]] = Vector(
    Property[A, String]("text", _.text, _.text = _),
    Property[A, Option[Texture2D]]("icon", _.icon, _.icon = _),
    Property[A, Float]("fontSize", _.fontSize, _.fontSize = _, PropertyHints(range = Some((1, 512, 1)))),
    Property[A, Boolean]("flat", _.flat, _.flat = _),
    Property[A, HorizontalAlignment]("alignment", _.alignment, _.alignment = _),
    Property[A, Color]("fontColor", _.fontColor, _.fontColor = _),
    Property[A, Color]("normalColor", _.normalColor, _.normalColor = _),
    Property[A, Color]("hoverColor", _.hoverColor, _.hoverColor = _),
    Property[A, Color]("pressedColor", _.pressedColor, _.pressedColor = _),
    Property[A, Color]("disabledColor", _.disabledColor, _.disabledColor = _)
  )

  given nodeType: NodeType[Button] = NodeType.builtin[Button]("Button", Some(BaseButton.nodeType), () => new Button)(
    properties = buttonProperties[Button]
  )
}

/** A control that places its children, Godot's `Container`. Its children's
  * anchors and offsets are set by it, from their minimum sizes and size
  * flags, whenever the layout changed.
  */
abstract class Container extends Control {
  mouseFilter = MouseFilter.Pass

  // A child added, removed or moved changes what the container needs.
  childOrderChanged.connect(() => updateMinimumSize())

  /** Places the children, Godot's `NOTIFICATION_SORT_CHILDREN`. */
  protected def sortChildren(): Unit

  private[scenetree] final def runSortChildren(): Unit = sortChildren()

  /** Asks for the children to be placed again, Godot's `queue_sort`. */
  def queueSort(): Unit = layoutChanged()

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
    _.isInstanceOf[Container], Vector.empty, Vector.empty, Vector.empty,
    source = Some(SourceLocation.ofClass[Container])
  )
}

/** Where a box puts its children when they do not fill it. */
enum AlignmentMode {
  case Begin, Center, End
}

/** Children in a row or a column, Godot's `BoxContainer`.
  *
  * As in Godot, the children that expand share the whole length of the box
  * by their `sizeFlagsStretchRatio`, their minimum sizes being lower bounds:
  * one whose share is smaller than its minimum keeps its minimum, and the
  * others share the rest.
  */
abstract class BoxContainer(val vertical: Boolean) extends Container {
  private var separationValue = 4f
  private var alignmentValue = AlignmentMode.Begin

  /** Pixels between two children, Godot's theme constant `separation`. */
  def separation: Float = separationValue
  def separation_=(value: Float): Unit = if(value != separationValue) { separationValue = value; updateMinimumSize() }

  def alignment: AlignmentMode = alignmentValue
  def alignment_=(value: AlignmentMode): Unit = if(value != alignmentValue) { alignmentValue = value; layoutChanged() }

  private def along(v: Vec2): Float = if(vertical) v.y else v.x
  private def across(v: Vec2): Float = if(vertical) v.x else v.y

  override def getMinimumSize: Vec2 = {
    val kids = sortedChildren
    var length = 0f
    var thickness = 0f
    kids.foreach { c =>
      val m = c.getCombinedMinimumSize
      length += along(m)
      thickness = thickness.max(across(m))
    }
    length += separationValue * (kids.size - 1).max(0)
    if(vertical) Vec2(thickness, length) else Vec2(length, thickness)
  }

  // Godot's BoxContainer::_resort.
  protected def sortChildren(): Unit = {
    val kids = sortedChildren
    val n = kids.size
    if(n > 0) {
      val area = size
      val total = along(area)
      val mins = new Array[Float](n)
      val finals = new Array[Float](n)
      val stretch = new Array[Boolean](n)
      def flags(c: Control): Int = if(vertical) c.sizeFlagsVertical else c.sizeFlagsHorizontal
      var stretchMin = 0f
      var stretchAvail = 0f
      var ratioTotal = 0f
      var i = 0
      while(i < n) {
        val c = kids(i)
        mins(i) = along(c.getCombinedMinimumSize)
        finals(i) = mins(i)
        stretchMin += mins(i)
        stretch(i) = (flags(c) & Control.SizeExpand) != 0
        if(stretch(i)) {
          stretchAvail += mins(i)
          ratioTotal += c.sizeFlagsStretchRatio
        }
        i += 1
      }
      val stretchDiff = (total - separationValue * (n - 1) - stretchMin).max(0f)
      stretchAvail += stretchDiff
      val hasStretched = ratioTotal > 0f
      // Children whose share is below their minimum stop stretching, until
      // the shares of the others fit.
      var refit = false
      while(ratioTotal > 0f && !refit) {
        refit = true
        i = 0
        while(i < n && refit) {
          if(stretch(i)) {
            val share = stretchAvail * kids(i).sizeFlagsStretchRatio / ratioTotal
            if(share < mins(i)) {
              stretch(i) = false
              ratioTotal -= kids(i).sizeFlagsStretchRatio
              stretchAvail -= mins(i)
              finals(i) = mins(i)
              refit = false
            } else finals(i) = share
          }
          i += 1
        }
      }
      var at =
        if(hasStretched) 0f
        else alignmentValue match {
          case AlignmentMode.Begin => 0f
          case AlignmentMode.Center => stretchDiff / 2f
          case AlignmentMode.End => stretchDiff
        }
      i = 0
      while(i < n) {
        if(i > 0) at += separationValue
        // The last child, if it stretches, ends at the end, whatever the rounding.
        val end = if(stretch(i) && i == n - 1) total else at + finals(i)
        val rect =
          if(vertical) Rect2(0f, at, area.x, end - at)
          else Rect2(at, 0f, end - at, area.y)
        fitChildInRect(kids(i), rect)
        at = end
        i += 1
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
    _.isInstanceOf[BoxContainer], boxProperties[BoxContainer], Vector.empty, Vector.empty,
    source = Some(SourceLocation.ofClass[BoxContainer])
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
  private var marginLeftValue = 0f
  private var marginTopValue = 0f
  private var marginRightValue = 0f
  private var marginBottomValue = 0f

  def marginLeft: Float = marginLeftValue
  def marginLeft_=(value: Float): Unit = if(value != marginLeftValue) { marginLeftValue = value; updateMinimumSize() }
  def marginTop: Float = marginTopValue
  def marginTop_=(value: Float): Unit = if(value != marginTopValue) { marginTopValue = value; updateMinimumSize() }
  def marginRight: Float = marginRightValue
  def marginRight_=(value: Float): Unit = if(value != marginRightValue) { marginRightValue = value; updateMinimumSize() }
  def marginBottom: Float = marginBottomValue
  def marginBottom_=(value: Float): Unit = if(value != marginBottomValue) { marginBottomValue = value; updateMinimumSize() }

  override def getMinimumSize: Vec2 =
    sortedChildren.map(_.getCombinedMinimumSize).foldLeft(Vec2(0, 0))(_.pmax(_)) +
      Vec2(marginLeftValue + marginRightValue, marginTopValue + marginBottomValue)

  protected def sortChildren(): Unit = {
    val area = size
    val rect = Rect2(marginLeftValue, marginTopValue, area.x - marginLeftValue - marginRightValue, area.y - marginTopValue - marginBottomValue)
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
