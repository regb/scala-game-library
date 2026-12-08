package sgl.editor.ui

import sgl.editor.model.LogLevel

/** Godot's Output panel: what the editor and the game say, newest last. */
object OutputPanel {

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val c = gui.theme.colors
    val lines = ui.model.log.lines
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      if(gui.toolButton("Clear")) ui.model.log.clear()
      gui.tooltip("Clear Output")
      gui.statusText(s"${lines.size} lines")
    }
    // Read only, selectable, copied with Ctrl+C; it stays at its end.
    val texts = lines.map { line =>
      line.level match {
        case LogLevel.Error => s"ERROR: ${line.text}"
        case LogLevel.Warning => s"WARNING: ${line.text}"
        case LogLevel.Info => line.text
      }
    }
    gui.textView("output", texts, lineColor = i => lines(i).level match {
      case LogLevel.Error => c.error
      case LogLevel.Warning => c.warning
      case LogLevel.Info => null
    })
  }
}
