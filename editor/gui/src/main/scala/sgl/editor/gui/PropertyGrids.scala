package sgl.editor.gui

import sgl.render.Color

/** Rows of a label and an editor, made by [[Gui.propertyGrid]]. */
final class PropertyGrid private[gui] (gui: Gui) {
  private[gui] var gridId = 0L
  private[gui] var x = 0f
  private[gui] var width = 0f
  private[gui] var st: PropertyGrids.GridState = null

  /** One property: `label` on the left, what `editor` lays out on the right,
    * in a column as wide as the right side. Widgets in it are identified
    * under the label, so every property can name its field "value".
    *
    * @param tooltip shown when the mouse rests on the label.
    * @param labelColor of the label, dimmed text by default.
    */
  def property(label: String, tooltip: String = "", labelColor: Color = null)(editor: => Unit): Unit =
    gui.propertyRow(this, label, tooltip, labelColor)(editor)

  /** The share of the width that labels take. */
  def ratio: Float = st.ratio

  /** The width of the column of the editors, in pixels. */
  def editorWidth: Float = (width - (width * st.ratio).max(0f) - gui.theme.metrics.spacing * 3).max(0f)
}

/** The two columns of Godot's inspector: labels and editors, with a split
  * between them that is dragged.
  */
trait PropertyGrids { this: Gui =>
  import GuiCore._

  private val grid = new PropertyGrid(this)

  /** Lays out properties, one per row, in the width of the layout:
    *
    * {{{
    * gui.propertyGrid("node2d") { g =>
    *   g.property("Position") { position = gui.vec2Field("value", position) }
    *   g.property("Rotation") { rotation = gui.floatField("value", rotation, step = 0.1f, suffix = "°") }
    * }
    * }}}
    *
    * The split between labels and editors is kept by the toolkit for the
    * label of the grid: grids of the same label share it.
    *
    * @param ratio the share of the width that labels take at first.
    * @param labels when given, the labels take the room of the widest of
    *   them (between a quarter and 55% of the width), until the split is
    *   dragged: ordinary labels are not cut, as in Godot's inspector.
    */
  def propertyGrid(label: String, ratio: Float = 0.42f, labels: Seq[String] = Nil)(body: PropertyGrid => Unit): Unit = {
    val id = idOf(label)
    val space = remaining
    // What an enclosing grid had, in locals: a tuple would box them.
    val savedId = grid.gridId
    val savedX = grid.x
    val savedWidth = grid.width
    val savedState = grid.st
    grid.gridId = id
    grid.x = space.x
    grid.width = space.width
    grid.st = state(id)(new PropertyGrids.GridState(ratio))
    if(labels.nonEmpty && !grid.st.dragged && space.width > 0f) {
      var widest = 0f
      labels.foreach(l => widest = widest.max(TextMetrics.width(shown(l), theme.metrics.fontSize)))
      grid.st.ratio = ((widest + theme.metrics.padding * 2) / space.width).max(0.25f).min(0.55f)
    }
    pushId(id)
    try column(body(grid))
    finally {
      popId()
      grid.gridId = savedId
      grid.x = savedX
      grid.width = savedWidth
      grid.st = savedState
    }
  }

  private[gui] def propertyRow(g: PropertyGrid, label: String, tooltip: String, labelColor: Color)(editor: => Unit): Unit = {
    val m = theme.metrics
    val c = theme.colors
    val space = remaining
    val gap = m.spacing * 2
    val labelWidth = (g.width * g.st.ratio).max(0f)
    val editorX = g.x + labelWidth + gap
    // A margin on the right, so editors do not touch the edge of a panel.
    val editorWidth = (g.x + g.width - m.spacing - editorX).max(0f)

    // The split, dragged from the gap of any row.
    val handle = Box(g.x + labelWidth - 1f, space.y, gap + 2f, m.rowHeight)
    val splitId = hashLong(g.gridId, 0x73)
    val bits = behavior(splitId, handle)
    if((bits & (Hovered | Held)) != 0) {
      wantCursor(CursorShape.ResizeHorizontal)
      drawRect(handle.centerX, handle.y, m.lineWidth, handle.height, faded(c.accent, 0.5f))
    }
    if((bits & Held) != 0 && g.width > 0f) {
      g.st.ratio = ((mouseX - g.x - gap / 2f) / g.width).max(0.15f).min(0.85f)
      g.st.dragged = true
    }

    // The editor, in a column of its own.
    pushLayout(Layout.Vertical, editorX, space.y, editorWidth, space.height)
    pushId(hashString(currentIdSeed, label))
    var used = 0f
    try editor
    finally {
      popId()
      used = popLayout().usedHeight
    }
    val height = used.max(m.rowHeight)

    val labelBox = Box(g.x, space.y, labelWidth, m.rowHeight)
    val text = TextMetrics.ellipsize(shown(label), labelWidth - m.padding, m.fontSize)
    clipped(labelBox) {
      drawTextIn(labelBox, text, if(labelColor == null) c.textDim else labelColor, m.padding)
    }
    if(tooltip.nonEmpty) {
      val tipId = hashLong(hashString(g.gridId, label), 0x74)
      val hovered = hovers(tipId, labelBox)
      if(hovered) hoveredThisFrame = tipId
      item.reset(tipId, labelBox)
      item._hovered = hovered
      this.tooltip(tooltip)
    }
    layout.advance(g.width, height)
  }
}

object PropertyGrids {
  private[gui] final class GridState(var ratio: Float) {
    var dragged = false
  }
}
