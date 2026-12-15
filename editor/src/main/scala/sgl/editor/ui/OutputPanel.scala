package sgl.editor.ui

import sgl.editor.gui._
import sgl.editor.model.{LogLevel, LogLine}

/** Godot's Output panel: what the editor and the game say, newest last,
  * with its filter of messages and its toggles of messages, warnings and
  * errors (with their counts). A line about a place in the source (an error
  * of the build) opens it in the Script screen on a double click.
  */
object OutputPanel {

  /** The lines shown for a filter and the levels on. */
  def shown(lines: Vector[LogLine], filter: String, levels: Set[LogLevel]): Vector[LogLine] = {
    val f = filter.trim.toLowerCase
    lines.filter(l => levels.contains(l.level) && (f.isEmpty || l.text.toLowerCase.contains(f)))
  }

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val c = gui.theme.colors
    val lines = ui.model.log.lines
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      if(gui.toolButton("Clear")) ui.model.log.clear()
      gui.tooltip("Clear Output")
      ui.outputFilter = gui.filterField("output filter", ui.outputFilter, hint = "Filter Messages")
      def toggle(level: LogLevel, icon: Icon, name: String): Unit = {
        val count = lines.count(_.level == level)
        val on = ui.outputLevels.contains(level)
        if(gui.toolButton(icon, s"$count##$name", on, true)) {
          ui.outputLevels = if(on) ui.outputLevels - level else ui.outputLevels + level
        }
        gui.tooltip(s"Toggle visibility of $name")
      }
      toggle(LogLevel.Info, Icon.File, "standard messages")
      toggle(LogLevel.Warning, Icon.Warning, "warnings")
      toggle(LogLevel.Error, Icon.Error, "errors")
    }
    val visible = shown(lines, ui.outputFilter, ui.outputLevels)
    // Read only, selectable, copied with Ctrl+C; it stays at its end.
    // The lines of a build are shown as it prints them.
    val texts = visible.map { line =>
      line.level match {
        case _ if line.source == "build" => line.text
        case LogLevel.Error => s"ERROR: ${line.text}"
        case LogLevel.Warning => s"WARNING: ${line.text}"
        case LogLevel.Info => line.text
      }
    }
    gui.textView("output", texts, lineColor = i => visible(i).level match {
      case LogLevel.Error => c.error
      case LogLevel.Warning => c.warning
      case LogLevel.Info => if(visible(i).location.isDefined) c.accent else null
    })
    val view = gui.lastItem
    if(view.line >= 0) visible.lift(view.line).flatMap(_.location).foreach { location =>
      if(view.doubleClicked) ui.openScript(location)
    }
  }
}
