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
    with ColorPickers {
  import GuiCore._

  private def m = theme.metrics
  private def c = theme.colors

  // ---------------------------------------------------------------------------
  // Text

  /** A line of text. */
  def label(text: String, color: Color = null, bold: Boolean = false): Unit = {
    val shownText = shown(text)
    val box = nextBox(TextMetrics.width(shownText, m.fontSize, bold) + m.spacing, 0f)
    item.reset(0L, box)
    drawTextIn(box, shownText, if(color == null) c.text else color, 0f, bold)
  }

  /** A text broken into lines that fit the width of the layout. */
  def paragraph(text: String, color: Color = null): Unit = {
    val width = remaining.width.max(m.fontSize * 4f)
    val lineHeight = TextMetrics.lineHeight(m.fontSize)
    val lines = sgl.render.Text2D.wrap(text, width, m.fontSize)
    val box = nextBox(width, (lines.length * lineHeight).max(lineHeight))
    item.reset(0L, box)
    var y = box.y
    lines.foreach { line =>
      drawText(line, box.x, y, if(color == null) c.text else color)
      y += lineHeight
    }
  }

  /** A dimmer text, for what a status bar says. */
  def statusText(text: String, color: Color = null): Unit = label(text, if(color == null) c.textDim else color)

  /** Shows a tooltip for the last widget when the mouse rests on it. */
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

  /** A button with a text. Returns whether it was clicked. */
  def button(label: String, enabled: Boolean = true): Boolean = {
    val text = shown(label)
    val id = idOf(label)
    val box = nextBox(buttonWidth(text), 0f)
    if(enabled) focusable(id)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val clicked = enabled && ((bits & Clicked) != 0 || keyActivated(id))
    drawRect(box, buttonBack(bits, on = false, enabled))
    if(focusedId == id && focusByKeyboard) drawFrame(box, c.accent)
    drawTextCentered(box, text, if(enabled) c.text else c.textDisabled)
    item._clicked = clicked
    clicked
  }

  /** A button that stays down while `on`. Returns the new state. */
  def toggleButton(label: String, on: Boolean, enabled: Boolean = true): Boolean = {
    val text = shown(label)
    val id = idOf(label)
    val box = nextBox(buttonWidth(text), 0f)
    if(enabled) focusable(id)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val clicked = enabled && ((bits & Clicked) != 0 || keyActivated(id))
    drawRect(box, buttonBack(bits, on, enabled))
    if(on) drawRect(box.x, box.bottom - m.accentWidth, box.width, m.accentWidth, c.accent)
    if(focusedId == id && focusByKeyboard) drawFrame(box, c.accent)
    drawTextCentered(box, text, if(!enabled) c.textDisabled else if(on) c.accent else c.text)
    item._clicked = clicked
    if(clicked) { item._edited = true; !on } else on
  }

  /** A flat button, for toolbars: no background until the mouse is over it,
    * the accent color while `selected`. Returns whether it was clicked.
    */
  def toolButton(label: String, selected: Boolean = false, enabled: Boolean = true): Boolean = {
    val text = shown(label)
    val id = idOf(label)
    val box = nextBox(TextMetrics.width(text, m.fontSize) + 2 * m.padding, 0f)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val clicked = enabled && (bits & Clicked) != 0
    if((bits & Held) != 0) drawRect(box, c.buttonPressed)
    else if((bits & Hovered) != 0 || selected) drawRect(box, c.hover)
    drawTextCentered(box, text, if(!enabled) c.textDisabled else if(selected) c.accent else c.text)
    clicked
  }

  /** A box to tick, with a label right of it. Returns the new value. */
  def checkbox(label: String, value: Boolean, enabled: Boolean = true): Boolean = {
    val text = shown(label)
    val id = idOf(label)
    val size = m.checkboxSize
    val box = nextBox(size + m.spacing * 2 + TextMetrics.width(text, m.fontSize), 0f)
    if(enabled) focusable(id)
    val bits = if(enabled) behavior(id, box) else { item.reset(id, box); 0 }
    val toggled = enabled && ((bits & Clicked) != 0 || keyActivated(id))
    val now = if(toggled) !value else value
    val tick = Box(box.x + 2f, box.y + (box.height - size) / 2f, size, size)
    drawRect(tick, if((bits & Hovered) != 0) c.fieldHover else c.field)
    drawFrame(tick, if(focusedId == id && focusByKeyboard) c.accent else c.border)
    if(now) {
      drawRect(tick.inset(2f), if(enabled) c.accent else c.textDisabled)
      drawCheck(tick.inset(2f), c.textOnAccent)
    }
    drawTextIn(box, text, if(enabled) c.text else c.textDisabled, size + 2f + m.spacing * 2)
    item._edited = toggled
    item._committed = toggled
    now
  }

  /** A thin line across a column, or down a flow. */
  def separator(): Unit = {
    if(layout.kind == Layout.Horizontal) {
      val box = nextBox(m.spacing * 2 + 1f, 0f)
      drawRect(box.centerX, box.y + 3f, m.lineWidth, box.height - 6f, c.separator)
    } else {
      val box = nextBox(0f, m.spacing * 2 + 1f)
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
    val id = idOf(label)
    val st = state(id)(new OpenState(defaultOpen))
    val box = nextBox(TextMetrics.width(text, m.fontSize, bold = true) + m.indent + m.padding * 2, 0f)
    val bits = behavior(id, box)
    if((bits & Clicked) != 0) st.open = !st.open
    drawRect(box, if((bits & Hovered) != 0) c.buttonHover.withAlpha(0.6f) else c.panelDark)
    drawArrow(box.x + m.padding + m.indent / 2f - 2f, box.centerY, m.fontSize * 0.55f, st.open, c.textDim)
    drawTextIn(box, text, c.text, m.padding + m.indent, bold = true)
    item._edited = (bits & Clicked) != 0
    st.open
  }

  /** A bar with a centered title, Godot's inspector categories (the class of
    * the properties below it).
    */
  def category(title: String, accent: Color = null): Unit = {
    val box = nextBox(TextMetrics.width(title, m.fontSize, bold = true) + 2 * m.padding, 0f)
    item.reset(0L, box)
    drawRect(box, c.panelDark)
    if(accent != null) drawRect(box.x, box.y, m.accentWidth * 2, box.height, accent)
    drawTextCentered(box, title, c.text, bold = true)
  }

  // ---------------------------------------------------------------------------
  // Slider

  /** A horizontal slider from `min` to `max`. Returns the new value. */
  def slider(label: String, value: Float, min: Float, max: Float): Float = {
    val id = idOf(label)
    val box = nextBox(m.rowHeight * 5, 0f)
    focusable(id)
    val bits = behavior(id, box)
    val grab = m.rowHeight * 0.5f
    val track = Box(box.x + grab / 2f, box.centerY - 2f, (box.width - grab).max(1f), 4f)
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
    drawRect(track, c.field)
    drawRect(track.x, track.y, track.width * t, track.height, c.accent.withAlpha(0.6f))
    val gx = track.x + track.width * t
    drawRect(gx - grab / 2f, box.centerY - grab / 2f, grab, grab,
      if((bits & (Hovered | Held)) != 0 || focusedId == id) c.text else c.textDim)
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
    */
  def viewport(label: String, texture: Texture2D = null, height: Float = Fill.Remaining, background: Color = Color.Black): ViewportArea = {
    val id = idOf(label)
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
