package sgl.engine.scenetree

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2
import sgl.render.{Color, Text2D}

/** The built-in node types listed after the first ones of
  * [[NodeTypes.builtin]]: the other controls and the physics bodies.
  */
private[scenetree] object VisualNodeTypes {
  def more: Vector[NodeType[?]] = Vector(
    BaseButton.nodeType, CheckBox.nodeType, TextureButton.nodeType, LineEdit.nodeType,
    ValueRange.nodeType, ProgressBar.nodeType, Slider.nodeType, HSlider.nodeType, VSlider.nodeType,
    PanelContainer.nodeType, GridContainer.nodeType, ScrollContainer.nodeType,
    PhysicsBody2D.nodeType, StaticBody2D.nodeType, CharacterBody2D.nodeType
  )
}

// -----------------------------------------------------------------------------
// Buttons.

/** A button with a box that is ticked, Godot's `CheckBox`: a [[Button]] in
  * toggle mode.
  */
class CheckBox extends Button {
  toggleMode = true
  alignment = HorizontalAlignment.Left
  flat = true
  var checkColor: Color = Color(0.875f, 0.875f, 0.875f)

  private def boxSize: Float = Text2D.lineHeight(fontSize) * 0.8f

  override def getMinimumSize: Vec2 = {
    val base = super.getMinimumSize
    Vec2(base.x + boxSize + 4f, base.y.max(boxSize))
  }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = size
    val b = boxSize
    val box = Rect2(4f, (area.y - b) / 2f, b, b)
    val back = drawMode match {
      case Button.DrawMode.Hover => hoverColor
      case Button.DrawMode.Disabled => disabledColor
      case _ => normalColor
    }
    if(!flat) canvas.rect(Rect2(Vec2(0, 0), area), back)
    canvas.rect(box, back.withAlpha(1f))
    canvas.rect(box, checkColor, filled = false, width = 1f)
    if(buttonPressed) canvas.rect(Rect2(box.x + b * 0.25f, box.y + b * 0.25f, b * 0.5f, b * 0.5f), checkColor)
    val color = if(disabled) fontColor.withAlpha(fontColor.alpha * 0.5f) else fontColor
    canvas.string(text, Vec2(box.end.x + 4f, (area.y - Text2D.lineHeight(fontSize)) / 2f), fontSize, color)
  }
}

object CheckBox {
  given nodeType: NodeType[CheckBox] = NodeType.builtin[CheckBox]("CheckBox", Some(Button.nodeType), () => new CheckBox)(
    properties = Vector(Property[CheckBox, Color]("checkColor", _.checkColor, _.checkColor = _))
  )
}

/** A button drawn with textures, Godot's `TextureButton`: the normal one,
  * and those for its other states when given. Its minimum size is the
  * normal texture's, unless `ignoreTextureSize`.
  */
class TextureButton extends BaseButton {
  private var textureNormalValue: Option[Texture2D] = None
  private var ignoreTextureSizeValue = false

  def textureNormal: Option[Texture2D] = textureNormalValue
  def textureNormal_=(value: Option[Texture2D]): Unit = if(value != textureNormalValue) { textureNormalValue = value; updateMinimumSize() }
  var texturePressed: Option[Texture2D] = None
  var textureHover: Option[Texture2D] = None
  var textureDisabled: Option[Texture2D] = None
  var textureFocused: Option[Texture2D] = None
  def ignoreTextureSize: Boolean = ignoreTextureSizeValue
  def ignoreTextureSize_=(value: Boolean): Unit = if(value != ignoreTextureSizeValue) { ignoreTextureSizeValue = value; updateMinimumSize() }
  var flipH: Boolean = false
  var flipV: Boolean = false

  override protected def minimumSizeIsStable: Boolean = ignoreTextureSizeValue || textureNormalValue.forall(_.isLoaded)

  override def getMinimumSize: Vec2 =
    if(ignoreTextureSizeValue) Vec2(0, 0) else textureNormalValue.map(_.getSize).getOrElse(Vec2(0, 0))

  // A texture of its own shows the focus.
  override protected def drawsFocus: Boolean = textureFocused.isEmpty

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val shown = drawMode match {
      case Button.DrawMode.Disabled => textureDisabled.orElse(textureNormalValue)
      case Button.DrawMode.Pressed => texturePressed.orElse(textureHover).orElse(textureNormalValue)
      case Button.DrawMode.Hover => textureHover.orElse(textureNormalValue)
      case Button.DrawMode.Normal => textureNormalValue
    }
    val area = Rect2(Vec2(0, 0), size)
    shown.foreach(canvas.texture(_, area, Color.White, None, flipH, flipV))
    if(hasFocus) textureFocused.foreach(canvas.texture(_, area, Color.White, None, flipH, flipV))
  }
}

object TextureButton {
  given nodeType: NodeType[TextureButton] = NodeType.builtin[TextureButton]("TextureButton", Some(BaseButton.nodeType), () => new TextureButton)(
    properties = Vector(
      Property[TextureButton, Option[Texture2D]]("textureNormal", _.textureNormal, _.textureNormal = _),
      Property[TextureButton, Option[Texture2D]]("texturePressed", _.texturePressed, _.texturePressed = _),
      Property[TextureButton, Option[Texture2D]]("textureHover", _.textureHover, _.textureHover = _),
      Property[TextureButton, Option[Texture2D]]("textureDisabled", _.textureDisabled, _.textureDisabled = _),
      Property[TextureButton, Option[Texture2D]]("textureFocused", _.textureFocused, _.textureFocused = _),
      Property[TextureButton, Boolean]("ignoreTextureSize", _.ignoreTextureSize, _.ignoreTextureSize = _),
      Property[TextureButton, Boolean]("flipH", _.flipH, _.flipH = _),
      Property[TextureButton, Boolean]("flipV", _.flipV, _.flipV = _)
    )
  )
}

// -----------------------------------------------------------------------------
// Text input.

/** One line of text the user types, Godot's `LineEdit`: a name, a number, a
  * code.
  *
  * It takes the keyboard focus when clicked (or with [[grabFocus]]), then
  * gets the text typed ([[InputEvent.Text]]) and the editing keys: left and
  * right (with Shift to select), Home, End, Backspace, Delete, Ctrl+A to
  * select all, Enter to submit (`textSubmitted`). A click places the caret.
  * Every change emits `textChanged`. There is no clipboard.
  */
class LineEdit extends Control {
  private var textValue = ""
  private var fontSizeValue = CanvasContext.DefaultFontSize

  def text: String = textValue
  /** Sets the text, without `textChanged`, as Godot's `set_text`. */
  def text_=(value: String): Unit = if(value != textValue) {
    textValue = if(maxLength > 0) value.take(maxLength) else value
    caret = caret.min(textValue.length)
    deselect()
  }
  /** Shown, dimmed, while the text is empty. */
  var placeholderText: String = ""
  def fontSize: Float = fontSizeValue
  def fontSize_=(value: Float): Unit = if(value != fontSizeValue) { fontSizeValue = value; updateMinimumSize() }
  var editable: Boolean = true
  /** The most characters it takes, 0 for no limit. */
  var maxLength: Int = 0
  /** Shows `secretCharacter` for each character, for a password. */
  var secret: Boolean = false
  var secretCharacter: String = "*"
  var fontColor: Color = Color(0.875f, 0.875f, 0.875f)
  var placeholderColor: Color = Color(0.875f, 0.875f, 0.875f, 0.6f)
  var bgColor: Color = Color(0.1f, 0.1f, 0.12f, 1f)
  var selectionColor: Color = Color(0.5f, 0.5f, 1f, 0.4f)
  var caretColor: Color = Color(0.95f, 0.95f, 0.95f)

  val textChanged: Signal[String] = Signal[String]()
  val textSubmitted: Signal[String] = Signal[String]()

  focusMode = FocusMode.All
  mouseFilter = MouseFilter.Stop

  private var caret = 0
  // The other end of the selection, -1 without one.
  private var anchor = -1
  private var scroll = 0f
  private var dragging = false
  private val Padding = 4f

  /** The position of the caret, between characters, Godot's `caret_column`. */
  def caretColumn: Int = caret
  def caretColumn_=(value: Int): Unit = caret = value.max(0).min(textValue.length)

  def hasSelection: Boolean = anchor >= 0 && anchor != caret
  def getSelectionFromColumn: Int = if(hasSelection) anchor.min(caret) else caret
  def getSelectionToColumn: Int = if(hasSelection) anchor.max(caret) else caret
  def getSelectedText: String = textValue.substring(getSelectionFromColumn, getSelectionToColumn)

  /** Selects from one column to another, Godot's `select`. */
  def select(from: Int = 0, to: Int = -1): Unit = {
    val end = if(to < 0) textValue.length else to.min(textValue.length)
    anchor = from.max(0).min(end)
    caret = end
  }
  def selectAll(): Unit = select(0, -1)
  def deselect(): Unit = anchor = -1

  /** Inserts text at the caret, in place of the selection, Godot's
    * `insert_text_at_caret`.
    */
  def insertTextAtCaret(value: String): Unit = {
    val clean = value.filter(c => c != '\n' && c != '\r')
    val from = getSelectionFromColumn
    val to = getSelectionToColumn
    var inserted = textValue.substring(0, from) + clean + textValue.substring(to)
    if(maxLength > 0 && inserted.length > maxLength) inserted = inserted.take(maxLength)
    val next = (from + clean.length).min(inserted.length)
    change(inserted, next)
  }

  /** Empties the text, Godot's `clear`. */
  def clear(): Unit = change("", 0)

  private def change(value: String, newCaret: Int): Unit = {
    anchor = -1
    caret = newCaret
    if(value != textValue) {
      textValue = value
      textChanged.emit(value)
    }
  }

  private def shownText: String = if(secret) secretCharacter * textValue.length else textValue

  private def xOf(column: Int): Float = Text2D.width(shownText.substring(0, column.min(shownText.length)), fontSizeValue)

  private def columnAt(x: Float): Int = {
    val shown = shownText
    var best = 0
    var bestDistance = Float.MaxValue
    var i = 0
    while(i <= shown.length) {
      val d = math.abs(Padding - scroll + xOf(i) - x)
      if(d < bestDistance) { bestDistance = d; best = i }
      i += 1
    }
    best
  }

  override def getMinimumSize: Vec2 = Vec2(Padding * 2f + Text2D.width("M", fontSizeValue) * 2f, Text2D.lineHeight(fontSizeValue) + Padding * 2f)

  private def shift: Boolean = isInsideTree && (tree.input.isKeyPressed(Keys.LeftShift) || tree.input.isKeyPressed(Keys.RightShift))
  private def control: Boolean = isInsideTree && (tree.input.isKeyPressed(Keys.LeftControl) || tree.input.isKeyPressed(Keys.RightControl))

  private def moveCaret(to: Int): Unit = {
    if(shift) { if(anchor < 0) anchor = caret }
    else anchor = -1
    caret = to.max(0).min(textValue.length)
  }

  override private[scenetree] def internalGuiInput(event: InputEvent): Unit = event match {
    case InputEvent.MouseButton(MouseButtons.Left, true, at) =>
      acceptEvent()
      val column = columnAt(at.x)
      if(shift) { if(anchor < 0) anchor = caret } else anchor = column
      caret = column
      dragging = true
    case InputEvent.MouseButton(MouseButtons.Left, false, _) =>
      acceptEvent()
      dragging = false
      if(anchor == caret) anchor = -1
    case InputEvent.MouseMotion(at, _) if dragging =>
      acceptEvent()
      caret = columnAt(at.x)
    case InputEvent.Touch(_, true, at) =>
      acceptEvent()
      caret = columnAt(at.x)
      anchor = -1
    case InputEvent.Text(typed) if hasFocus =>
      acceptEvent()
      if(editable && !control) insertTextAtCaret(typed)
    case InputEvent.Key(key, true, _) if hasFocus =>
      key match {
        case Keys.Left => acceptEvent(); moveCaret(if(hasSelection && !shift) getSelectionFromColumn else caret - 1)
        case Keys.Right => acceptEvent(); moveCaret(if(hasSelection && !shift) getSelectionToColumn else caret + 1)
        case Keys.Home => acceptEvent(); moveCaret(0)
        case Keys.End => acceptEvent(); moveCaret(textValue.length)
        case Keys.Backspace =>
          acceptEvent()
          if(editable) {
            if(hasSelection) insertTextAtCaret("")
            else if(caret > 0) change(textValue.substring(0, caret - 1) + textValue.substring(caret), caret - 1)
          }
        case Keys.Delete =>
          acceptEvent()
          if(editable) {
            if(hasSelection) insertTextAtCaret("")
            else if(caret < textValue.length) change(textValue.substring(0, caret) + textValue.substring(caret + 1), caret)
          }
        case Keys.A if control => acceptEvent(); selectAll()
        case Keys.Enter | Keys.NumpadEnter => acceptEvent(); textSubmitted.emit(textValue)
        case Keys.Escape => acceptEvent(); releaseFocus()
        // Keys that type text arrive as Text events too: they are taken, so
        // that the actions bound to them (ui_accept on Space) do not run.
        case _ if !control && !Gui.isNavigationKey(key) => acceptEvent()
        case _ => ()
      }
    case InputEvent.Key(key, false, _) if hasFocus && !Gui.isNavigationKey(key) => acceptEvent()
    case _ => ()
  }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = size
    canvas.rect(Rect2(Vec2(0, 0), area), bgColor)
    val lineHeight = Text2D.lineHeight(fontSizeValue)
    val top = (area.y - lineHeight) / 2f
    val inner = (area.x - Padding * 2f).max(0f)
    // The caret stays in view.
    val caretX = xOf(caret)
    if(caretX - scroll > inner) scroll = caretX - inner
    if(caretX - scroll < 0f) scroll = caretX
    val a = canvas.transform(Vec2(Padding, 0))
    val b = canvas.transform(Vec2(area.x - Padding, area.y))
    canvas.painter.clip(a.pmin(b), Vec2(math.abs(b.x - a.x), math.abs(b.y - a.y))) {
      if(textValue.isEmpty) canvas.string(placeholderText, Vec2(Padding, top), fontSizeValue, placeholderColor)
      else {
        if(hasSelection) {
          val x0 = Padding - scroll + xOf(getSelectionFromColumn)
          val x1 = Padding - scroll + xOf(getSelectionToColumn)
          canvas.rect(Rect2(x0, top, x1 - x0, lineHeight), selectionColor)
        }
        canvas.string(shownText, Vec2(Padding - scroll, top), fontSizeValue, fontColor)
      }
      if(hasFocus && editable) canvas.rect(Rect2(Padding - scroll + caretX, top, 1.5f, lineHeight), caretColor)
    }
  }
}

object LineEdit {
  given nodeType: NodeType[LineEdit] = NodeType.builtin[LineEdit]("LineEdit", Some(Control.nodeType), () => new LineEdit)(
    properties = Vector(
      Property[LineEdit, String]("text", _.text, _.text = _),
      Property[LineEdit, String]("placeholderText", _.placeholderText, _.placeholderText = _),
      Property[LineEdit, Float]("fontSize", _.fontSize, _.fontSize = _, PropertyHints(range = Some((1, 512, 1)))),
      Property[LineEdit, Boolean]("editable", _.editable, _.editable = _),
      Property[LineEdit, Int]("maxLength", _.maxLength, _.maxLength = _),
      Property[LineEdit, Boolean]("secret", _.secret, _.secret = _),
      Property[LineEdit, String]("secretCharacter", _.secretCharacter, _.secretCharacter = _),
      Property[LineEdit, Color]("fontColor", _.fontColor, _.fontColor = _),
      Property[LineEdit, Color]("placeholderColor", _.placeholderColor, _.placeholderColor = _),
      Property[LineEdit, Color]("bgColor", _.bgColor, _.bgColor = _),
      Property[LineEdit, Color]("selectionColor", _.selectionColor, _.selectionColor = _),
      Property[LineEdit, Color]("caretColor", _.caretColor, _.caretColor = _)
    ),
    signals = Vector(
      SignalInfo[LineEdit]("textChanged", "String", _.textChanged, Some(classOf[String])),
      SignalInfo[LineEdit]("textSubmitted", "String", _.textSubmitted, Some(classOf[String]))
    ),
    slots = Vector(
      SlotInfo[LineEdit]("clear", 0, "", (l, _) => l.clear()),
      SlotInfo[LineEdit]("selectAll", 0, "", (l, _) => l.selectAll())
    )
  )
}

// -----------------------------------------------------------------------------
// Ranges.

/** A number between two bounds, Godot's `Range`: the base of progress bars
  * and sliders. The value is kept within the bounds and rounded to `step`
  * (unless it is 0); `valueChanged` says when it changes.
  */
abstract class ValueRange extends Control {
  private var minValueValue = 0f
  private var maxValueValue = 100f
  private var stepValue = 1f
  private var valueValue = 0f

  def minValue: Float = minValueValue
  def minValue_=(v: Float): Unit = { minValueValue = v; value = valueValue }
  def maxValue: Float = maxValueValue
  def maxValue_=(v: Float): Unit = { maxValueValue = v; value = valueValue }
  def step: Float = stepValue
  def step_=(v: Float): Unit = { stepValue = v; value = valueValue }

  val valueChanged: Signal[Float] = Signal[Float]()

  def value: Float = valueValue
  def value_=(v: Float): Unit = {
    var x = v
    if(stepValue > 0f) x = minValueValue + math.round((x - minValueValue) / stepValue) * stepValue
    x = x.min(maxValueValue).max(minValueValue)
    if(x != valueValue) {
      valueValue = x
      valueChanged.emit(x)
    }
  }

  /** Sets the value without `valueChanged`, Godot's `set_value_no_signal`. */
  def setValueNoSignal(v: Float): Unit = valueValue = v.min(maxValueValue).max(minValueValue)

  /** Where the value is between the bounds, 0 to 1, Godot's `ratio`. */
  def ratio: Float = if(maxValueValue <= minValueValue) 0f else (valueValue - minValueValue) / (maxValueValue - minValueValue)
  def ratio_=(r: Float): Unit = value = minValueValue + r * (maxValueValue - minValueValue)
}

object ValueRange {
  given nodeType: NodeType[ValueRange] = new NodeType.Impl[ValueRange](
    "Range", Some(Control.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("Range is abstract"),
    _.isInstanceOf[ValueRange],
    Vector(
      Property[ValueRange, Float]("minValue", _.minValue, _.minValue = _),
      Property[ValueRange, Float]("maxValue", _.maxValue, _.maxValue = _),
      Property[ValueRange, Float]("step", _.step, _.step = _),
      Property[ValueRange, Float]("value", _.value, _.value = _)
    ),
    Vector(SignalInfo[ValueRange]("valueChanged", "Float", _.valueChanged, Some(classOf[Float]))),
    Vector.empty,
    source = Some(SourceLocation.ofClass[ValueRange])
  )
}

/** A bar filled as far as its value, Godot's `ProgressBar`, with the
  * percentage written over it.
  */
class ProgressBar extends ValueRange {
  private var showPercentageValue = true
  def showPercentage: Boolean = showPercentageValue
  def showPercentage_=(v: Boolean): Unit = if(v != showPercentageValue) { showPercentageValue = v; updateMinimumSize() }
  var fontSize: Float = CanvasContext.DefaultFontSize
  var bgColor: Color = Color(0.1f, 0.1f, 0.12f, 0.8f)
  var fillColor: Color = Color(0.4f, 0.6f, 1f)
  var fontColor: Color = Color(0.95f, 0.95f, 0.95f)

  step = 0.01f
  mouseFilter = MouseFilter.Stop

  override def getMinimumSize: Vec2 =
    if(showPercentageValue) Vec2(Text2D.width("100%", fontSize), Text2D.lineHeight(fontSize)) else Vec2(0, 0)

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = size
    canvas.rect(Rect2(Vec2(0, 0), area), bgColor)
    canvas.rect(Rect2(0, 0, area.x * ratio, area.y), fillColor)
    if(showPercentageValue) {
      val label = s"${math.round(ratio * 100)}%"
      canvas.string(label, Vec2((area.x - Text2D.width(label, fontSize)) / 2f, (area.y - Text2D.lineHeight(fontSize)) / 2f), fontSize, fontColor)
    }
  }
}

object ProgressBar {
  given nodeType: NodeType[ProgressBar] = NodeType.builtin[ProgressBar]("ProgressBar", Some(ValueRange.nodeType), () => new ProgressBar)(
    properties = Vector(
      Property[ProgressBar, Boolean]("showPercentage", _.showPercentage, _.showPercentage = _),
      Property[ProgressBar, Float]("fontSize", _.fontSize, _.fontSize = _),
      Property[ProgressBar, Color]("bgColor", _.bgColor, _.bgColor = _),
      Property[ProgressBar, Color]("fillColor", _.fillColor, _.fillColor = _),
      Property[ProgressBar, Color]("fontColor", _.fontColor, _.fontColor = _)
    )
  )
}

/** A value picked by dragging a grabber, Godot's `Slider`: [[HSlider]] and
  * [[VSlider]]. A press moves the grabber there, a drag follows the
  * pointer, `ui_left`/`ui_right` (`ui_down`/`ui_up` for a vertical one)
  * move it by a step while it has the focus, and the wheel by a step.
  */
abstract class Slider(val vertical: Boolean) extends ValueRange {
  var editable: Boolean = true
  /** Whether the wheel changes it. */
  var scrollable: Boolean = true
  var trackColor: Color = Color(0.2f, 0.2f, 0.24f)
  var fillColor: Color = Color(0.4f, 0.6f, 1f)
  var grabberColor: Color = Color(0.9f, 0.9f, 0.95f)

  val dragStarted: Signal0 = Signal0()
  /** Emitted when a drag ends, with whether the value changed. */
  val dragEnded: Signal[Boolean] = Signal[Boolean]()

  focusMode = FocusMode.All
  mouseFilter = MouseFilter.Stop

  private val Grabber = 16f
  private var dragging = false
  private var dragStart = 0f

  override def getMinimumSize: Vec2 = if(vertical) Vec2(Grabber, Grabber * 2) else Vec2(Grabber * 2, Grabber)

  private def increment: Float = if(step > 0f) step else (maxValue - minValue) / 100f

  private def ratioAt(at: Vec2): Float = {
    val area = size
    val length = (if(vertical) area.y else area.x) - Grabber
    if(length <= 0f) 0f
    else {
      val r = ((if(vertical) at.y else at.x) - Grabber / 2f) / length
      val clamped = r.max(0f).min(1f)
      if(vertical) 1f - clamped else clamped
    }
  }

  override private[scenetree] def internalGuiInput(event: InputEvent): Unit = if(editable) event match {
    case InputEvent.MouseButton(MouseButtons.Left, true, at) =>
      acceptEvent()
      dragging = true
      dragStart = value
      dragStarted.emit()
      ratio = ratioAt(at)
    case InputEvent.MouseButton(MouseButtons.Left, false, _) if dragging =>
      acceptEvent()
      dragging = false
      dragEnded.emit(value != dragStart)
    case InputEvent.MouseMotion(at, _) if dragging =>
      acceptEvent()
      ratio = ratioAt(at)
    case InputEvent.Touch(_, true, at) =>
      acceptEvent()
      dragging = true
      dragStart = value
      dragStarted.emit()
      ratio = ratioAt(at)
    case InputEvent.Touch(_, false, _) if dragging =>
      acceptEvent()
      dragging = false
      dragEnded.emit(value != dragStart)
    case InputEvent.Drag(_, at, _) if dragging =>
      acceptEvent()
      ratio = ratioAt(at)
    case InputEvent.Scroll(delta, _, _) if scrollable && delta.y != 0f =>
      acceptEvent()
      value = value - math.signum(delta.y) * increment
    case _ if isInsideTree && hasFocus && event.isPressed =>
      val input = tree.input
      def is(action: String): Boolean = input.hasAction(action) && input.isActionPressed(event, action, allowEcho = true)
      val (less, more) = if(vertical) ("ui_down", "ui_up") else ("ui_left", "ui_right")
      if(is(less)) { acceptEvent(); value = value - increment }
      else if(is(more)) { acceptEvent(); value = value + increment }
    case _ => ()
  }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val area = size
    val r = ratio
    if(vertical) {
      val x = (area.x - 4f) / 2f
      canvas.rect(Rect2(x, Grabber / 2f, 4f, area.y - Grabber), trackColor)
      val y = Grabber / 2f + (1f - r) * (area.y - Grabber)
      canvas.rect(Rect2(x, y, 4f, area.y - Grabber / 2f - y), fillColor)
      canvas.rect(Rect2((area.x - Grabber) / 2f, y - Grabber / 2f, Grabber, Grabber), grabberColor)
    } else {
      val y = (area.y - 4f) / 2f
      canvas.rect(Rect2(Grabber / 2f, y, area.x - Grabber, 4f), trackColor)
      val x = Grabber / 2f + r * (area.x - Grabber)
      canvas.rect(Rect2(Grabber / 2f, y, x - Grabber / 2f, 4f), fillColor)
      canvas.rect(Rect2(x - Grabber / 2f, (area.y - Grabber) / 2f, Grabber, Grabber), grabberColor)
    }
  }
}

object Slider {
  given nodeType: NodeType[Slider] = new NodeType.Impl[Slider](
    "Slider", Some(ValueRange.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("Slider is abstract"),
    _.isInstanceOf[Slider],
    Vector(
      Property[Slider, Boolean]("editable", _.editable, _.editable = _),
      Property[Slider, Boolean]("scrollable", _.scrollable, _.scrollable = _),
      Property[Slider, Color]("trackColor", _.trackColor, _.trackColor = _),
      Property[Slider, Color]("fillColor", _.fillColor, _.fillColor = _),
      Property[Slider, Color]("grabberColor", _.grabberColor, _.grabberColor = _)
    ),
    Vector(
      SignalInfo[Slider]("dragStarted", "Unit", _.dragStarted),
      SignalInfo[Slider]("dragEnded", "Boolean", _.dragEnded, Some(classOf[Boolean]))
    ),
    Vector.empty,
    source = Some(SourceLocation.ofClass[Slider])
  )
}

/** A horizontal slider, Godot's `HSlider`. */
class HSlider extends Slider(vertical = false)

object HSlider {
  given nodeType: NodeType[HSlider] = NodeType.builtin[HSlider]("HSlider", Some(Slider.nodeType), () => new HSlider)()
}

/** A vertical slider, Godot's `VSlider`: the top is the maximum. */
class VSlider extends Slider(vertical = true)

object VSlider {
  given nodeType: NodeType[VSlider] = NodeType.builtin[VSlider]("VSlider", Some(Slider.nodeType), () => new VSlider)()
}

// -----------------------------------------------------------------------------
// Containers.

/** Children over its panel, inside its border, Godot's `PanelContainer`. */
class PanelContainer extends Container {
  var bgColor: Color = Color(0.1f, 0.1f, 0.12f, 0.8f)
  var borderColor: Color = Color(0.3f, 0.3f, 0.35f, 1f)
  private var borderWidthValue = 0f
  def borderWidth: Float = borderWidthValue
  def borderWidth_=(v: Float): Unit = if(v != borderWidthValue) { borderWidthValue = v; updateMinimumSize() }

  mouseFilter = MouseFilter.Stop

  override def getMinimumSize: Vec2 =
    sortedChildren.map(_.getCombinedMinimumSize).foldLeft(Vec2(0, 0))(_.pmax(_)) + Vec2(borderWidthValue * 2f, borderWidthValue * 2f)

  protected def sortChildren(): Unit = {
    val area = size
    val b = borderWidthValue
    sortedChildren.foreach(fitChildInRect(_, Rect2(b, b, area.x - 2 * b, area.y - 2 * b)))
  }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit = {
    val rect = Rect2(Vec2(0, 0), size)
    canvas.rect(rect, bgColor)
    if(borderWidthValue > 0f) Panel.border(canvas, rect, borderColor, borderWidthValue)
  }
}

object PanelContainer {
  given nodeType: NodeType[PanelContainer] = NodeType.builtin[PanelContainer]("PanelContainer", Some(Container.nodeType), () => new PanelContainer)(
    properties = Vector(
      Property[PanelContainer, Color]("bgColor", _.bgColor, _.bgColor = _),
      Property[PanelContainer, Color]("borderColor", _.borderColor, _.borderColor = _),
      Property[PanelContainer, Float]("borderWidth", _.borderWidth, _.borderWidth = _)
    )
  )
}

/** Children in a grid of `columns` columns, row after row, Godot's
  * `GridContainer`. A column is as wide as its widest child, a row as high
  * as its highest; the columns (rows) with a child that expands share what
  * is left, equally.
  */
class GridContainer extends Container {
  private var columnsValue = 1
  private var hSeparationValue = 4f
  private var vSeparationValue = 4f

  def columns: Int = columnsValue
  def columns_=(v: Int): Unit = if(v.max(1) != columnsValue) { columnsValue = v.max(1); updateMinimumSize() }
  def hSeparation: Float = hSeparationValue
  def hSeparation_=(v: Float): Unit = if(v != hSeparationValue) { hSeparationValue = v; updateMinimumSize() }
  def vSeparation: Float = vSeparationValue
  def vSeparation_=(v: Float): Unit = if(v != vSeparationValue) { vSeparationValue = v; updateMinimumSize() }

  private def measure(kids: Vector[Control]): (Array[Float], Array[Float]) = {
    val cols = columnsValue.min(kids.size.max(1))
    val rows = (kids.size + columnsValue - 1) / columnsValue
    val widths = new Array[Float](cols)
    val heights = new Array[Float](rows)
    kids.indices.foreach { i =>
      val m = kids(i).getCombinedMinimumSize
      val c = i % columnsValue
      val r = i / columnsValue
      widths(c) = widths(c).max(m.x)
      heights(r) = heights(r).max(m.y)
    }
    (widths, heights)
  }

  override def getMinimumSize: Vec2 = {
    val kids = sortedChildren
    if(kids.isEmpty) Vec2(0, 0)
    else {
      val (widths, heights) = measure(kids)
      Vec2(widths.sum + hSeparationValue * (widths.length - 1), heights.sum + vSeparationValue * (heights.length - 1))
    }
  }

  // Shares `total` among the expanding ones, minimums as lower bounds.
  private def share(mins: Array[Float], expand: Array[Boolean], total: Float): Array[Float] = {
    val out = mins.clone()
    val stretching = expand.clone()
    var done = false
    while(!done) {
      done = true
      val count = stretching.count(identity)
      if(count > 0) {
        val fixed = mins.indices.filterNot(stretching(_)).map(mins(_)).sum
        val each = (total - fixed) / count
        mins.indices.foreach { i =>
          if(stretching(i)) {
            if(each < mins(i)) { stretching(i) = false; out(i) = mins(i); done = false }
            else out(i) = each
          }
        }
      }
    }
    out
  }

  protected def sortChildren(): Unit = {
    val kids = sortedChildren
    if(kids.nonEmpty) {
      val (widths, heights) = measure(kids)
      val area = size
      val expandCols = Array.tabulate(widths.length)(c => kids.indices.exists(i => i % columnsValue == c && (kids(i).sizeFlagsHorizontal & Control.SizeExpand) != 0))
      val expandRows = Array.tabulate(heights.length)(r => kids.indices.exists(i => i / columnsValue == r && (kids(i).sizeFlagsVertical & Control.SizeExpand) != 0))
      val w = share(widths, expandCols, area.x - hSeparationValue * (widths.length - 1))
      val h = share(heights, expandRows, area.y - vSeparationValue * (heights.length - 1))
      kids.indices.foreach { i =>
        val c = i % columnsValue
        val r = i / columnsValue
        val x = (0 until c).map(w(_) + hSeparationValue).sum
        val y = (0 until r).map(h(_) + vSeparationValue).sum
        fitChildInRect(kids(i), Rect2(x, y, w(c), h(r)))
      }
    }
  }
}

object GridContainer {
  given nodeType: NodeType[GridContainer] = NodeType.builtin[GridContainer]("GridContainer", Some(Container.nodeType), () => new GridContainer)(
    properties = Vector(
      Property[GridContainer, Int]("columns", _.columns, _.columns = _, PropertyHints(range = Some((1, 1024, 1)))),
      Property[GridContainer, Float]("hSeparation", _.hSeparation, _.hSeparation = _),
      Property[GridContainer, Float]("vSeparation", _.vSeparation, _.vSeparation = _)
    )
  )
}

/** When a [[ScrollContainer]] scrolls along an axis, Godot's `ScrollMode`. */
enum ScrollMode {
  /** Never: the content's minimum size is the container's along that axis. */
  case Disabled
  /** When the content is larger, with a bar. */
  case Auto
  /** When the content is larger, with a bar always shown. */
  case AlwaysShow
  /** When the content is larger, without a bar. */
  case NeverShow
}

/** Shows a part of its child, Godot's `ScrollContainer`: the child is at
  * its minimum size (stretched to the container where it expands), moved by
  * `scrollHorizontal` and `scrollVertical` (kept within the content), and
  * clipped. The wheel scrolls (with Shift, sideways), and so does dragging
  * a finger. No scroll bar is drawn: `AlwaysShow` and `NeverShow` scroll as
  * `Auto` does.
  */
class ScrollContainer extends Container {
  private var scrollHorizontalValue = 0f
  private var scrollVerticalValue = 0f
  private var horizontalModeValue = ScrollMode.Auto
  private var verticalModeValue = ScrollMode.Auto

  def horizontalScrollMode: ScrollMode = horizontalModeValue
  def horizontalScrollMode_=(v: ScrollMode): Unit = if(v != horizontalModeValue) { horizontalModeValue = v; updateMinimumSize() }
  def verticalScrollMode: ScrollMode = verticalModeValue
  def verticalScrollMode_=(v: ScrollMode): Unit = if(v != verticalModeValue) { verticalModeValue = v; updateMinimumSize() }
  /** Pixels a wheel notch scrolls. */
  var scrollStep: Float = 40f

  val scrollStarted: Signal0 = Signal0()
  val scrollEnded: Signal0 = Signal0()

  clipContents = true
  mouseFilter = MouseFilter.Stop

  private def content: Option[Control] = sortedChildren.headOption

  // How far the content can scroll, once laid out.
  private def maxScroll: Vec2 = content match {
    case Some(c) => (c.size - size).pmax(Vec2(0, 0))
    case None => Vec2(0, 0)
  }

  /** How far the content is scrolled sideways, in pixels. */
  def scrollHorizontal: Float = scrollHorizontalValue
  def scrollHorizontal_=(v: Float): Unit = {
    val x = v.max(0f)
    if(x != scrollHorizontalValue) { scrollHorizontalValue = x; layoutChanged() }
  }
  /** How far the content is scrolled down, in pixels. */
  def scrollVertical: Float = scrollVerticalValue
  def scrollVertical_=(v: Float): Unit = {
    val y = v.max(0f)
    if(y != scrollVerticalValue) { scrollVerticalValue = y; layoutChanged() }
  }

  /** Scrolls so that a descendant control is in view, Godot's `ensure_control_visible`. */
  def ensureControlVisible(control: Control): Unit = {
    val t = globalTransform.inverse * control.globalTransform
    val at = t(Vec2(0, 0)) + Vec2(scrollHorizontalValue, scrollVerticalValue)
    val s = control.size
    val area = size
    if(at.y < scrollVerticalValue) scrollVertical = at.y
    else if(at.y + s.y > scrollVerticalValue + area.y) scrollVertical = at.y + s.y - area.y
    if(at.x < scrollHorizontalValue) scrollHorizontal = at.x
    else if(at.x + s.x > scrollHorizontalValue + area.x) scrollHorizontal = at.x + s.x - area.x
  }

  override def getMinimumSize: Vec2 = {
    val m = content.map(_.getCombinedMinimumSize).getOrElse(Vec2(0, 0))
    Vec2(if(horizontalModeValue == ScrollMode.Disabled) m.x else 0f, if(verticalModeValue == ScrollMode.Disabled) m.y else 0f)
  }

  protected def sortChildren(): Unit = {
    val area = size
    sortedChildren.foreach { c =>
      val m = c.getCombinedMinimumSize
      val w = if((c.sizeFlagsHorizontal & Control.SizeExpand) != 0 || horizontalModeValue == ScrollMode.Disabled) area.x.max(m.x) else m.x
      val h = if((c.sizeFlagsVertical & Control.SizeExpand) != 0 || verticalModeValue == ScrollMode.Disabled) area.y.max(m.y) else m.y
      if(horizontalModeValue == ScrollMode.Disabled) scrollHorizontalValue = 0f
      if(verticalModeValue == ScrollMode.Disabled) scrollVerticalValue = 0f
      scrollHorizontalValue = scrollHorizontalValue.min((w - area.x).max(0f))
      scrollVerticalValue = scrollVerticalValue.min((h - area.y).max(0f))
      val x = -scrollHorizontalValue
      val y = -scrollVerticalValue
      c.anchorLeft = 0f; c.anchorTop = 0f; c.anchorRight = 0f; c.anchorBottom = 0f
      c.offsetLeft = x; c.offsetTop = y; c.offsetRight = x + w; c.offsetBottom = y + h
    }
  }

  private var dragging = false

  override private[scenetree] def internalGuiInput(event: InputEvent): Unit = event match {
    case InputEvent.Scroll(delta, unit, _) =>
      val amount = unit match {
        case sgl.Input.ScrollUnits.Pixels => delta
        case sgl.Input.ScrollUnits.Pages => delta * size.y
        case _ => delta * scrollStep
      }
      val shift = isInsideTree && (tree.input.isKeyPressed(Keys.LeftShift) || tree.input.isKeyPressed(Keys.RightShift))
      val (dx, dy) = if(shift) (amount.y, amount.x) else (amount.x, amount.y)
      val max = maxScroll
      val x = (scrollHorizontalValue + dx).max(0f).min(max.x)
      val y = (scrollVerticalValue + dy).max(0f).min(max.y)
      // A wheel that cannot scroll this one goes on to the one around it.
      if(x != scrollHorizontalValue || y != scrollVerticalValue) {
        acceptEvent()
        scrollHorizontal = x
        scrollVertical = y
      }
    case InputEvent.Touch(_, true, _) =>
      dragging = true
      scrollStarted.emit()
    case InputEvent.Touch(_, false, _) if dragging =>
      dragging = false
      scrollEnded.emit()
    case InputEvent.Drag(_, _, relative) =>
      acceptEvent()
      val max = maxScroll
      scrollHorizontal = (scrollHorizontalValue - relative.x).min(max.x)
      scrollVertical = (scrollVerticalValue - relative.y).min(max.y)
    case _ => ()
  }
}

object ScrollContainer {
  given nodeType: NodeType[ScrollContainer] = NodeType.builtin[ScrollContainer]("ScrollContainer", Some(Container.nodeType), () => new ScrollContainer)(
    properties = Vector(
      Property[ScrollContainer, ScrollMode]("horizontalScrollMode", _.horizontalScrollMode, _.horizontalScrollMode = _),
      Property[ScrollContainer, ScrollMode]("verticalScrollMode", _.verticalScrollMode, _.verticalScrollMode = _),
      Property[ScrollContainer, Float]("scrollHorizontal", _.scrollHorizontal, _.scrollHorizontal = _),
      Property[ScrollContainer, Float]("scrollVertical", _.scrollVertical, _.scrollVertical = _),
      Property[ScrollContainer, Float]("scrollStep", _.scrollStep, _.scrollStep = _)
    ),
    signals = Vector(
      SignalInfo[ScrollContainer]("scrollStarted", "Unit", _.scrollStarted),
      SignalInfo[ScrollContainer]("scrollEnded", "Unit", _.scrollEnded)
    )
  )
}
