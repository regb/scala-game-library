package sgl.editor.gui

import sgl.render.Color

/** The colors of the toolkit. The defaults are those of the default dark
  * theme of the Godot 4 editor: shades of its base color #363d4a, darker
  * towards black for what is behind and what is typed in, and its accent
  * #70bafa.
  */
final case class ThemeColors(
    /** Behind everything: around docks, the menu bar. Godot's "dark color 2". */
    background: Color = Color(0.116f, 0.132f, 0.160f),
    /** Inside a dock panel: Godot's base color, #363d4a. */
    panel: Color = Color(0.212f, 0.239f, 0.290f),
    /** Behind the tabs of a panel, and inspector categories: "dark color 1". */
    panelDark: Color = Color(0.148f, 0.167f, 0.203f),
    /** Text fields, number fields, trees, and other places to type in. */
    field: Color = Color(0.159f, 0.179f, 0.218f),
    fieldHover: Color = Color(0.176f, 0.199f, 0.241f),
    button: Color = Color(0.251f, 0.277f, 0.326f),
    buttonHover: Color = Color(0.306f, 0.331f, 0.375f),
    buttonPressed: Color = Color(0.148f, 0.167f, 0.203f),
    /** Of popups and of what has a frame: "dark color 3". */
    border: Color = Color(0.085f, 0.096f, 0.116f),
    accent: Color = Color(0.439f, 0.729f, 0.980f),
    /** What is selected, behind its text. */
    selection: Color = Color(0.439f, 0.729f, 0.980f, 0.26f),
    /** Behind a row or item under the mouse. */
    hover: Color = Color(1f, 1f, 1f, 0.07f),
    text: Color = Color(0.875f, 0.878f, 0.886f),
    textDim: Color = Color(0.651f, 0.667f, 0.698f),
    textDisabled: Color = Color(0.420f, 0.443f, 0.482f),
    textOnAccent: Color = Color(0.085f, 0.096f, 0.116f),
    separator: Color = Color(1f, 1f, 1f, 0.08f),
    popup: Color = Color(0.180f, 0.203f, 0.247f),
    tooltip: Color = Color(0.116f, 0.132f, 0.160f),
    /** Over what is below a modal dialog. */
    modalDim: Color = Color(0f, 0f, 0f, 0.45f),
    shadow: Color = Color(0f, 0f, 0f, 0.30f),
    scrollbar: Color = Color(1f, 1f, 1f, 0.16f),
    scrollbarHover: Color = Color(1f, 1f, 1f, 0.28f),
    axisX: Color = Color(0.960f, 0.330f, 0.370f),
    axisY: Color = Color(0.530f, 0.840f, 0.010f),
    axisZ: Color = Color(0.340f, 0.600f, 1.000f),
    warning: Color = Color(1.000f, 0.800f, 0.360f),
    error: Color = Color(1.000f, 0.420f, 0.420f),
    success: Color = Color(0.450f, 0.900f, 0.550f)
)

/** Sizes of the toolkit, in pixels. */
final case class ThemeMetrics(
    fontSize: Float = 14f,
    smallFontSize: Float = 12f,
    /** Of a field, a button, a property: one line of controls. */
    rowHeight: Float = 26f,
    /** Between two widgets of a layout. */
    spacing: Float = 4f,
    /** Inside panels, buttons and popups. */
    padding: Float = 6f,
    /** Of a level of a tree. */
    indent: Float = 16f,
    treeRowHeight: Float = 24f,
    menuBarHeight: Float = 28f,
    menuItemHeight: Float = 24f,
    tabHeight: Float = 28f,
    scrollbarWidth: Float = 10f,
    splitterWidth: Float = 6f,
    checkboxSize: Float = 16f,
    /** Of the lines around fields, and of the caret. */
    lineWidth: Float = 1f,
    /** Of the accent line on the selected tab. */
    accentWidth: Float = 2f,
    /** Of the rounded corners of buttons, fields, tabs and popups; 0 for square ones. */
    cornerRadius: Float = 3f,
    /** Of icons in buttons, rows, menus and tabs. */
    iconSize: Float = 16f,
    /** From a line of a text view or a log to the next. */
    textLineHeight: Float = 19f
) {
  def scaled(factor: Float): ThemeMetrics = ThemeMetrics(
    fontSize * factor, smallFontSize * factor, rowHeight * factor, spacing * factor, padding * factor,
    indent * factor, treeRowHeight * factor, menuBarHeight * factor, menuItemHeight * factor,
    tabHeight * factor, scrollbarWidth * factor, splitterWidth * factor, checkboxSize * factor,
    (lineWidth * factor).max(1f), (accentWidth * factor).max(1f), cornerRadius * factor, iconSize * factor,
    textLineHeight * factor
  )
}

/** Colors and sizes, and the scale for a screen of a high density.
  *
  * Sizes are given for a scale of 1, and read scaled through [[metrics]]:
  * `Theme.GodotDark.withScale(2f)` for a screen of twice the usual density.
  * The timing of the toolkit (double click, tooltips) is also here.
  */
final case class Theme(
    colors: ThemeColors = ThemeColors(),
    baseMetrics: ThemeMetrics = ThemeMetrics(),
    scale: Float = 1f,
    /** Longest time between the clicks of a double click, in seconds. */
    doubleClickTime: Float = 0.35f,
    /** How long the mouse rests over a widget before its tooltip shows. */
    tooltipDelay: Float = 0.5f,
    /** How far the mouse moves with a button down before it is a drag. */
    dragThreshold: Float = 4f
) {
  /** The sizes, scaled. */
  val metrics: ThemeMetrics = if(scale == 1f) baseMetrics else baseMetrics.scaled(scale)

  def withScale(factor: Float): Theme = copy(scale = factor)
}

object Theme {
  val GodotDark: Theme = Theme()
}
