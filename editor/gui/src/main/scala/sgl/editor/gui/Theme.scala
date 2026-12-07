package sgl.editor.gui

import sgl.render.Color

/** The colors of the toolkit. The defaults are close to the dark theme of the
  * Godot 4 editor: a blue grey base, darker fields, a light blue accent.
  */
final case class ThemeColors(
    /** Behind everything: around docks, the menu bar. */
    background: Color = Color(0.110f, 0.126f, 0.169f),
    /** Inside a dock panel. */
    panel: Color = Color(0.200f, 0.229f, 0.310f),
    /** Behind the tabs of a panel, and the headers of inspector sections. */
    panelDark: Color = Color(0.150f, 0.172f, 0.232f),
    /** Text fields, number fields, and other places to type in. */
    field: Color = Color(0.120f, 0.137f, 0.186f),
    fieldHover: Color = Color(0.136f, 0.156f, 0.211f),
    button: Color = Color(0.250f, 0.284f, 0.375f),
    buttonHover: Color = Color(0.300f, 0.338f, 0.437f),
    buttonPressed: Color = Color(0.170f, 0.195f, 0.263f),
    border: Color = Color(0.080f, 0.092f, 0.124f),
    accent: Color = Color(0.439f, 0.729f, 0.980f),
    /** What is selected, behind its text. */
    selection: Color = Color(0.439f, 0.729f, 0.980f, 0.28f),
    /** Behind a row or item under the mouse. */
    hover: Color = Color(1f, 1f, 1f, 0.07f),
    text: Color = Color(0.875f, 0.880f, 0.890f),
    textDim: Color = Color(0.620f, 0.640f, 0.690f),
    textDisabled: Color = Color(0.420f, 0.440f, 0.490f),
    textOnAccent: Color = Color(0.08f, 0.09f, 0.12f),
    separator: Color = Color(1f, 1f, 1f, 0.08f),
    popup: Color = Color(0.135f, 0.155f, 0.209f),
    tooltip: Color = Color(0.090f, 0.103f, 0.139f),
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
    accentWidth: Float = 2f
) {
  def scaled(factor: Float): ThemeMetrics = ThemeMetrics(
    fontSize * factor, smallFontSize * factor, rowHeight * factor, spacing * factor, padding * factor,
    indent * factor, treeRowHeight * factor, menuBarHeight * factor, menuItemHeight * factor,
    tabHeight * factor, scrollbarWidth * factor, splitterWidth * factor, checkboxSize * factor,
    (lineWidth * factor).max(1f), (accentWidth * factor).max(1f)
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
