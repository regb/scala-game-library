package sgl.editor.gui

import scala.collection.mutable

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2
import sgl.render.{Color, Texture2D}

/** An immediate-mode GUI toolkit, in the manner of Dear ImGui, drawn with the
  * shared 2D renderer: the interface of the editor.
  *
  * The host gives it the input and runs a frame of it in each of its own:
  *
  * {{{
  * val gui = new Gui(Theme.GodotDark, Clipboard(Window.copyText, () => Window.pasteText()))
  * sgl.Input.setInputProcessor(new GuiInputProcessor(gui))
  *
  * def frame(dt: Double): Unit = {
  *   gui.frame(Vec2(Window.width, Window.height), dt) {
  *     gui.area(Box(10, 10, 300, 400)) {
  *       gui.label("Speed")
  *       speed = gui.floatField("speed", speed, step = 0.1f)
  *       if(gui.button("Reset")) speed = 0f
  *     }
  *   }
  *   renderer.draw(Frame(clear = Some(gui.theme.colors.background))) {
  *     renderer.render2D.screen()(gui.paint)
  *   }
  * }
  * }}}
  *
  * Widgets are methods called anew every frame: they draw, and return what
  * the user did (clicked, the new value). The application keeps its values;
  * the toolkit keeps only what belongs to the interface (scrolling, open tree
  * nodes, the caret, the dock layout), under the identifier of each widget.
  * See [[withId]] for identifiers, and [[lastItem]] for the state of the last
  * widget, such as when an edit is committed.
  *
  * Widgets are laid out by the enclosing layout ([[column]], [[row]],
  * [[horizontal]], [[area]], [[scrollArea]], docks, popups), which hands out
  * a box to each. Popups, menus and tooltips draw in layers over the rest and
  * take the mouse first.
  *
  * The interface is drawn at the size given to each frame, in pixels. For a
  * screen of a high density, scale the theme: `gui.theme = Theme.GodotDark.withScale(2f)`.
  *
  * It is used from the thread of the frame only.
  */
final class Gui(initialTheme: Theme = Theme.GodotDark, clipboard: Clipboard = new Clipboard.InMemory)
    extends GuiCore(initialTheme, clipboard)
    with ScrollAreas
    with TextFields
    with NumberFields
    with Popups
    with Trees
    with PropertyGrids
    with TabBars
    with Docking
    with ColorPickers
    with TextAreas {
  import GuiCore._

  private def m = theme.metrics
  private def c = theme.colors

  // ---------------------------------------------------------------------------
  // Text

  /** A line of text, cut with "…" where the layout is narrower. */
  def label(text: String, color: Color = null, bold: Boolean = false): Unit = {
    val shownText = shown(text)
    val box = nextBox(TextMetrics.width(shownText, m.fontSize, bold) + m.spacing, 0f)
    item.reset(0L, box)
    drawTextFit(box, shownText, if(color == null) c.text else color, 0f, bold, rightInset = 0f)
  }

  /** A line of text after an icon. */
  def label(icon: Icon, text: String): Unit = label(icon, text, null)

  def label(icon: Icon, text: String, color: Color): Unit = {
    val shownText = shown(text)
    val s = m.iconSize
    val box = nextBox(s + m.spacing * 2 + TextMetrics.width(shownText, m.fontSize), 0f)
    item.reset(0L, box)
    drawIcon(icon, box.x, box.y + (box.height - s) / 2f, s)
    drawTextFit(box, shownText, if(color == null) c.text else color, s + m.spacing, rightInset = 0f)
  }

  /** An icon alone, in its own color or in `color`. */
  def icon(icon: Icon, color: Color = null): Unit = {
    val s = m.iconSize
    val box = nextBox(s, 0f)
    item.reset(0L, box)
    drawIcon(icon, box.x, box.y + (box.height - s) / 2f, s, color)
  }

  // The lines of the last paragraphs, by text and width: wrapping allocates.
  private val wrapTexts = new Array[String](32)
  private val wrapWidths = new Array[Float](32)
  private val wrapSizes = new Array[Float](32)
  private val wrapLines = new Array[Vector[String]](32)

  private[gui] def wrapped(text: String, width: Float, size: Float): Vector[String] = {
    val slot = (text.hashCode * 31 + java.lang.Float.floatToIntBits(width)) & 31
    val known = wrapTexts(slot)
    if(known != null && wrapWidths(slot) == width && wrapSizes(slot) == size && ((known eq text) || known == text)) wrapLines(slot)
    else {
      val lines = sgl.render.Text2D.wrap(text, width, size)
      wrapTexts(slot) = text
      wrapWidths(slot) = width
      wrapSizes(slot) = size
      wrapLines(slot) = lines
      lines
    }
  }

  /** A text broken into lines that fit the width of the layout. */
  def paragraph(text: String, color: Color = null): Unit = {
    val width = remaining.width.max(m.fontSize * 4f)
    val lineHeight = TextMetrics.lineHeight(m.fontSize)
    val lines = wrapped(text, width, m.fontSize)
    val box = nextBox(width, (lines.length * lineHeight).max(lineHeight))
    item.reset(0L, box)
    var y = box.y
    var i = 0
    while(i < lines.length) {
      drawText(lines(i), box.x, y, if(color == null) c.text else color)
      y += lineHeight
      i += 1
    }
  }

  /** A dimmer text, for what a status bar says. */
  def statusText(text: String, color: Color = null): Unit = label(text, if(color == null) c.textDim else color)

  /** Shows a tooltip for the last widget when the mouse rests on it, also
    * when it is disabled.
    */
  def tooltip(text: String): Unit = if(tooltipDue) showTooltip(text)

  // ---------------------------------------------------------------------------
  // Buttons

  private def buttonWidth(text: String): Float = TextMetrics.width(text, m.fontSize) + 3 * m.padding

  private def buttonBack(bits: Int, on: Boolean, enabled: Boolean): Color =
    if(!enabled) c.buttonPressed
    else if((bits & Held) != 0 || on) c.buttonPressed
    else if((bits & Hovered) != 0) c.buttonHover
    else c.button

  /** Activates a focused widget with Enter or Space. */
  private[gui] def keyActivated(id: Long): Boolean =
    focusedId == id && (keyPressed(Keys.Enter, repeat = false) || keyPressed(Keys.Space, repeat = false) || keyPressed(Keys.NumpadEnter, repeat = false))

  // The behavior of a widget, or for a disabled one, its hover alone, for its tooltip.
  private def pressable(id: Long, box: Box, enabled: Boolean): Int =
    if(enabled) behavior(id, box)
    else {
      item.reset(id, box)
      passiveHover(id, box)
      0
    }

  /** A button with a text. Returns whether it was clicked. */
  def button(label: String, enabled: Boolean = true): Boolean = button(null, label, enabled)

  /** A button with an icon, left of the text if there is one: a label that
    * is only "##name" makes a button of the icon alone.
    */
  def button(icon: Icon, label: String): Boolean = button(icon, label, true)

  def button(icon: Icon, label: String, enabled: Boolean): Boolean = buttonOf(icon, label, enabled, 0f)

  /** A button at least `minWidth` wide, as those of dialogs. */
  private[gui] def sizedButton(label: String, minWidth: Float): Boolean = buttonOf(null, label, true, minWidth)

  private def buttonOf(icon: Icon, label: String, enabled: Boolean, minWidth: Float): Boolean = {
    val text = shown(label)
    val id = widgetId(label)
    val iconRoom = iconRoomOf(icon, text)
    val box = nextBox((if(text.isEmpty && icon != null) m.rowHeight else buttonWidth(text) + iconRoom).max(minWidth), 0f)
    if(enabled) focusable(id)
    val bits = pressable(id, box, enabled)
    val clicked = enabled && ((bits & Clicked) != 0 || keyActivated(id))
    drawRoundRect(box, buttonBack(bits, on = false, enabled), if(focusedId == id && focusByKeyboard) c.accent else null)
    drawContent(box, icon, text, if(enabled) c.text else c.textDisabled, null)
    item._clicked = clicked
    clicked
  }

  private def iconRoomOf(icon: Icon, text: String): Float =
    if(icon == null) 0f else if(text.isEmpty) m.iconSize else m.iconSize + m.spacing

  // An icon and a text centered in a box, the text cut with "…" if it must.
  private def drawContent(box: Box, icon: Icon, text: String, color: Color, iconColor: Color): Unit =
    if(icon == null) {
      val w = TextMetrics.width(text, m.fontSize)
      if(w <= box.width - m.padding) drawTextCentered(box, text, color)
      else drawTextFit(box, text, color, m.padding / 2f)
    } else {
      val s = m.iconSize.min(box.height)
      val room = iconRoomOf(icon, text)
      val w = (room + TextMetrics.width(text, m.fontSize)).min(box.width - m.padding)
      val x = box.x + (box.width - w) / 2f
      val ic = if(iconColor != null) iconColor else if(color eq c.textDisabled) c.textDisabled else null
      drawIcon(icon, x, box.y + (box.height - s) / 2f, s, ic)
      if(text.nonEmpty) drawTextFit(Box(x + room, box.y, (box.right - x - room).max(0f), box.height), text, color, 0f, rightInset = m.padding / 2f)
    }

  /** A button that stays down while `on`. Returns the new state. */
  def toggleButton(label: String, on: Boolean, enabled: Boolean = true): Boolean = toggleButton(null, label, on, enabled)

  def toggleButton(icon: Icon, label: String, on: Boolean, enabled: Boolean): Boolean = {
    val text = shown(label)
    val id = widgetId(label)
    val box = nextBox(if(text.isEmpty && icon != null) m.rowHeight else buttonWidth(text) + iconRoomOf(icon, text), 0f)
    if(enabled) focusable(id)
    val bits = pressable(id, box, enabled)
    val clicked = enabled && ((bits & Clicked) != 0 || keyActivated(id))
    drawRoundRect(box, buttonBack(bits, on, enabled), if(focusedId == id && focusByKeyboard) c.accent else null)
    if(on) drawRect(box.x + m.cornerRadius, box.bottom - m.accentWidth, box.width - 2 * m.cornerRadius, m.accentWidth, c.accent)
    val color = if(!enabled) c.textDisabled else if(on) c.accent else c.text
    drawContent(box, icon, text, color, if(on && enabled) c.accent else null)
    item._clicked = clicked
    if(clicked) { item._edited = true; !on } else on
  }

  /** A flat button, for toolbars: no background until the mouse is over it,
    * the accent color while `selected`. Returns whether it was clicked.
    */
  def toolButton(label: String, selected: Boolean = false, enabled: Boolean = true): Boolean =
    toolButton(null, label, selected, enabled)

  /** A flat button with an icon, as Godot's toolbars: `toolButton(Icon.Play, "##play")`. */
  def toolButton(icon: Icon, label: String): Boolean = toolButton(icon, label, false, true)

  def toolButton(icon: Icon, label: String, selected: Boolean, enabled: Boolean): Boolean = {
    val text = shown(label)
    val id = widgetId(label)
    val natural =
      if(text.isEmpty && icon != null) m.iconSize + m.padding * 1.5f
      else TextMetrics.width(text, m.fontSize) + 2 * m.padding + iconRoomOf(icon, text)
    val box = nextBox(natural, 0f)
    val bits = pressable(id, box, enabled)
    val clicked = enabled && (bits & Clicked) != 0
    if((bits & Held) != 0) drawRoundRect(box, c.buttonPressed)
    else if((bits & Hovered) != 0 || selected) drawRoundRect(box, c.hover)
    val color = if(!enabled) c.textDisabled else if(selected) c.accent else c.text
    drawContent(box, icon, text, color, if(selected && enabled) c.accent else null)
    clicked
  }

  /** A box to tick, with a label right of it. Returns the new value. */
  def checkbox(label: String, value: Boolean, enabled: Boolean = true): Boolean = {
    val text = shown(label)
    val id = widgetId(label)
    val size = m.checkboxSize
    val box = nextBox(size + m.spacing * 2 + TextMetrics.width(text, m.fontSize), 0f)
    if(enabled) focusable(id)
    val bits = pressable(id, box, enabled)
    val toggled = enabled && ((bits & Clicked) != 0 || keyActivated(id))
    val now = if(toggled) !value else value
    val tick = Box(box.x + px(2f), box.y + (box.height - size) / 2f, size, size)
    if(now) {
      drawRoundRect(tick, if(enabled) c.accent else c.textDisabled, if(focusedId == id && focusByKeyboard) c.text else null)
      drawCheck(tick.inset(px(2f)), c.textOnAccent)
    } else
      drawRoundRect(tick, if((bits & Hovered) != 0) c.fieldHover else c.field,
        if(focusedId == id && focusByKeyboard) c.accent else c.textDisabled)
    drawTextFit(box, text, if(enabled) c.text else c.textDisabled, size + px(2f) + m.spacing * 2, rightInset = 0f)
    item._edited = toggled
    item._committed = toggled
    now
  }

  /** A thin line across a column, or down a flow. */
  def separator(): Unit = {
    if(layout.kind == Layout.Horizontal) {
      val box = nextBox(m.spacing * 2 + px(1f), 0f)
      drawRect(box.centerX, box.y + px(3f), m.lineWidth, box.height - px(6f), c.separator)
    } else {
      val box = nextBox(0f, m.spacing * 2 + px(1f))
      drawRect(box.x, box.centerY, box.width, m.lineWidth, c.separator)
    }
  }

  // ---------------------------------------------------------------------------
  // Sections

  private final class OpenState(var open: Boolean)

  /** A bar with an arrow that opens and closes a section, Godot's inspector
    * groups. Returns whether it is open; what follows is the caller's to
    * draw or not.
    */
  def header(label: String, defaultOpen: Boolean = true): Boolean = {
    val text = shown(label)
    val id = widgetId(label)
    val st = state(id)(new OpenState(defaultOpen))
    val box = nextBox(TextMetrics.width(text, m.fontSize, bold = true) + m.indent + m.padding * 2, 0f)
    val bits = behavior(id, box)
    if((bits & Clicked) != 0) st.open = !st.open
    drawRoundRect(box, if((bits & Hovered) != 0) c.buttonHover else faded(c.button, 0.6f))
    drawArrow(box.x + m.padding + m.indent / 2f - px(2f), box.centerY, m.fontSize * 0.55f, st.open, c.textDim)
    drawTextFit(box, text, c.text, m.padding + m.indent, bold = true, rightInset = m.padding)
    item._edited = (bits & Clicked) != 0
    st.open
  }

  /** A bar with a centered title, Godot's inspector categories (the class of
    * the properties below it).
    */
  def category(title: String, accent: Color = null): Unit = category(null, title, accent)

  /** A category with the icon of the class. */
  def category(icon: Icon, title: String, accent: Color): Unit = {
    val box = nextBox(TextMetrics.width(title, m.fontSize, bold = true) + 2 * m.padding, 0f)
    item.reset(0L, box)
    drawRoundRect(box, c.panelDark)
    if(accent != null) drawRect(box.x, box.y, m.accentWidth * 2, box.height, accent)
    if(icon == null) drawTextCentered(box, title, c.text, bold = true)
    else {
      val s = m.iconSize
      val w = s + m.spacing + TextMetrics.width(title, m.fontSize, bold = true)
      val x = box.x + (box.width - w) / 2f
      drawIcon(icon, x, box.y + (box.height - s) / 2f, s)
      drawText(title, x + s + m.spacing, box.y + (box.height - TextMetrics.lineHeight(m.fontSize, bold = true)) / 2f, c.text, bold = true)
    }
  }

  // ---------------------------------------------------------------------------
  // Slider

  /** A horizontal slider from `min` to `max`. Returns the new value. */
  def slider(label: String, value: Float, min: Float, max: Float): Float = {
    val id = widgetId(label)
    val box = nextBox(m.rowHeight * 5, 0f)
    focusable(id)
    val bits = behavior(id, box)
    val grab = m.rowHeight * 0.5f
    val track = Box(box.x + grab / 2f, box.centerY - px(2f), (box.width - grab).max(1f), px(4f))
    var v = value
    if((bits & (Pressed | Held)) != 0) {
      val t = ((mouseX - track.x) / track.width).max(0f).min(1f)
      v = min + t * (max - min)
      wantCursor(CursorShape.ResizeHorizontal)
    }
    if(focusedId == id) {
      val step = (max - min) / 20f
      if(keyPressed(Keys.Left)) v = (v - step).max(min)
      if(keyPressed(Keys.Right)) v = (v + step).min(max)
    }
    val t = if(max > min) ((v - min) / (max - min)).max(0f).min(1f) else 0f
    drawRoundRect(track, c.field)
    drawRoundRect(track.x, track.y, track.width * t, track.height, faded(c.accent, 0.6f), null)
    val gx = track.x + track.width * t
    drawRoundRect(gx - grab / 2f, box.centerY - grab / 2f, grab, grab,
      if((bits & (Hovered | Held)) != 0 || focusedId == id) c.text else c.textDim, null, grab / 2f)
    item._edited = v != value
    item._committed = (bits & Released) != 0 || (focusedId == id && v != value)
    v
  }
  // ---------------------------------------------------------------------------
  // Images and viewports

  /** A texture of the given size; `null` draws its background alone. */
  def image(texture: Texture2D, width: Float, height: Float, tint: Color = Color.White): Box = {
    val box = nextBox(width, height)
    item.reset(0L, box)
    if(texture != null) drawImage(texture, Box(box.x, box.y, width.min(box.width), height), tint)
    box
  }

  private val viewports = mutable.HashMap.empty[Long, ViewportArea]

  /** A rectangle that shows a texture, such as what a game drew into a
    * render target, and hands out the input it receives.
    *
    * A press in it captures the mouse until the release, and gives it the
    * keyboard. The result has the box it occupies, where the mouse is in it,
    * and the events that fell in it in this frame, relative to its top left;
    * they are taken from other widgets.
    *
    * @param texture shown stretched over the whole box; `null` for the
    *   background alone, while there is nothing to show.
    * @param height of the box, all that is left of the layout by default.
    * @param captureKeys while it has the keyboard, keys are its own as they
    *   are a text field's: only the commands that work while editing text
    *   ([[Command.whileEditingText]]) run, as a running game embedded in an
    *   editor wants.
    */
  def viewport(label: String, texture: Texture2D = null, height: Float = Fill.Remaining, background: Color = Color.Black,
      captureKeys: Boolean = false): ViewportArea = {
    val id = widgetId(label)
    if(captureKeys) keyCaptureId = id
    val area = viewports.getOrElseUpdate(id, new ViewportArea(id))
    val box = nextBox(remaining.width, height)
    area.box = box
    area.forwarded.clear()
    focusable(id)
    item.reset(id, box)

    val inside = mouseIn(box) && (activeId == 0L || activeId == id)
    area.isHovered = inside
    if(inside) hoveredThisFrame = id
    var b = 0
    while(b < 3) {
      if(inside && buttonPressed(b) && !pressTaken) {
        pressTaken = true
        if(activeId == 0L) setActive(id, b)
        setFocus(id, byKeyboard = false)
      }
      b += 1
    }
    val captured = activeId == id
    if(captured) keepActive()
    var i = 0
    while(i < events.length) {
      if(!eventTaken(i)) {
        val forward = events(i) match {
          case GuiEvent.MouseMotion(p, _) => captured || (inside && box.contains(p))
          case GuiEvent.MouseButton(_, _, p) => captured || (inside && box.contains(p))
          case GuiEvent.Scroll(_, _, p) => (captured || inside) && box.contains(p)
          case _: GuiEvent.Key | _: GuiEvent.Text => focusedId == id
          case GuiEvent.FocusLost => true
        }
        if(forward) {
          eventTaken(i) = true
          area.forwarded += events(i).translate(-box.x, -box.y)
          events(i) match {
            case _: GuiEvent.Scroll => wheelTaken = true
            case _ => ()
          }
        }
      }
      i += 1
    }
    if(captured && !buttonDown(activeButton)) clearActive()
    area.mouseLocal = Vec2(mouseX - box.x, mouseY - box.y)
    area.dropped = acceptDrop(box)
    item._hovered = inside
    item._active = captured

    drawRect(box, background)
    if(texture != null) drawImage(texture, box)
    area
  }

}

/** What a [[Gui.viewport]] occupies and received in this frame. Reused from
  * frame to frame: read it in the frame it is returned in.
  */
final class ViewportArea private[gui] (val id: Long) {
  private[gui] var box: Box = Box.Empty
  private[gui] var isHovered = false
  private[gui] var mouseLocal: Vec2 = Vec2(0f, 0f)
  private[gui] val forwarded = mutable.ArrayBuffer.empty[GuiEvent]
  private[gui] var dropped: Option[Any] = None

  /** Where it is on the screen. */
  def bounds: Box = box
  def width: Float = box.width
  def height: Float = box.height
  /** Whether the mouse is over it, or held by it. */
  def hovered: Boolean = isHovered
  /** Where the mouse is, relative to its top left; meaningful while
    * [[hovered]], and anything before the mouse first moves.
    */
  def mouse: Vec2 = mouseLocal
  /** The events that went to it in this frame, relative to its top left. */
  def events: collection.IndexedSeq[GuiEvent] = forwarded
  /** What was dragged from another widget and dropped on it in this frame. */
  def drop: Option[Any] = dropped

  /** Whether a button was pressed on it in this frame. */
  def pressed(button: MouseButtons.MouseButton): Boolean =
    forwarded.exists { case GuiEvent.MouseButton(b, true, _) => b == button; case _ => false }
}
