package sgl.editor.ui

import sgl.editor.gui._
import sgl.engine.scenetree.SourceLocation

/** Godot's Script screen, read only: a source file of the game with its
  * line numbers, at the line asked for, read again when it changes on disk.
  * Editing is for the external editor (Open in External Editor), as Godot
  * does with a C# project.
  */
object ScriptScreen {

  /** Reads the file again if it changed since it was read. */
  def refresh(ui: EditorUi): Unit = ui.script.file.foreach { path =>
    val view = ui.script
    val stamp = ui.code.sources.stamp(path)
    if(stamp != view.stamp) {
      view.stamp = stamp
      ui.code.sources.read(path) match {
        case Right(lines) =>
          view.lines = lines
          view.error = None
        case Left(e) =>
          view.lines = Vector.empty
          view.error = Some(e)
      }
    }
  }

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val view = ui.script
    refresh(ui)
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      view.file match {
        case None => gui.statusText("No script open")
        case Some(path) =>
          gui.statusText(s"${view.shown}:${view.line}")
          if(gui.button("Open in External Editor")) ui.openExternal(SourceLocation(path.toString, view.line))
          ui.code.externalEditor.command match {
            case Some((command, from)) => gui.tooltip(s"$command ($from)")
            case None => gui.tooltip("No external editor: set one in Editor > Editor Settings")
          }
      }
      if(ui.code.canBuild) {
        if(gui.toolButton(Icon.Build, "Build##script", ui.code.isBuilding, !ui.code.isBuilding)) ui.build()
        gui.tooltip("Build the game's code and load it (Alt+B)")
      }
      gui.statusText("Read only", gui.theme.colors.textDim)
    }
    view.error.foreach(e => gui.statusText(e, gui.theme.colors.error))
    view.file match {
      case None =>
        gui.padded(gui.theme.metrics.padding * 4) {
          gui.paragraph("The source of a node's class opens here: the script icon in the Scene dock, Open Script in its " +
            "context menu, a double click on a connection in the Node dock or on an error in the Output panel.")
        }
      case Some(_) =>
        gui.textView("script", view.lines, lineNumbers = true, highlight = view.line - 1, scrollTo = view.scrollTo, follow = false)
        view.scrollTo = -1
        val clicked = gui.lastItem
        if(clicked.line >= 0) view.line = clicked.line + 1
    }
  }
}
