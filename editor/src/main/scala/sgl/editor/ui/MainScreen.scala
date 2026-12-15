package sgl.editor.ui

import sgl.editor.gui._
import sgl.editor.gui.scenetree.SceneTreeEvents
import sgl.editor.model._

/** The middle of Godot's window: the tabs of the open scenes over the 2D
  * editor, the source of the game in the Script screen, or the running game
  * in the Game screen.
  */
object MainScreen {

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val docs = ui.model.documents
    if(docs.nonEmpty) {
      val bar = gui.tabBar("scenes", ui.model.currentTab) { b =>
        docs.foreach(d => b.tab(d.title, dirty = d.isDirty))
      }
      if(bar.selected != ui.model.currentTab) {
        ui.model.select(bar.selected)
        ui.workspace = Workspace.Editor2D
      }
      bar.moved.foreach((from, to) => ui.model.moveTab(from, to))
      if(bar.closeRequested >= 0) docs.lift(bar.closeRequested).foreach(ui.requestClose)
    }
    ui.workspace match {
      case Workspace.Editor2D =>
        ui.gameBox = Box.Empty
        ui.current match {
          case Some(doc) if doc.unloadable.isDefined =>
            ui.editBox = Box.Empty
            gui.padded(gui.theme.metrics.padding * 4) {
              gui.label("This scene cannot be made with the game's code as it is", bold = true)
              gui.paragraph(doc.unloadable.get, gui.theme.colors.warning)
              gui.paragraph("It keeps its text, with its unsaved changes, until code that can make it is loaded: " +
                "fix the code and build (Alt+B), or close the scene without saving.")
              if(ui.code.canBuild && gui.button("Build")) ui.build()
            }
          case Some(doc) => ViewportPanel.draw(ui, doc)
          case None =>
            ui.editBox = Box.Empty
            gui.padded(gui.theme.metrics.padding * 4) {
              gui.label("No scene", bold = true)
              gui.paragraph("Open a scene from the FileSystem dock (double click), or create one with Scene > New Scene (Ctrl+N).")
              if(gui.button("New Scene")) gui.shortcuts.trigger(ui.newScene)
              if(gui.button("Open Main Scene")) ui.report(ui.model.open(ui.model.mainScene))
            }
        }
      case Workspace.Script =>
        ui.gameBox = Box.Empty
        ui.editBox = Box.Empty
        ScriptScreen.draw(ui)
      case Workspace.Game => game(ui)
    }
  }

  // Godot 4.4's Game screen: the running game, with its input.
  private def game(ui: EditorUi): Unit = {
    val gui = ui.gui
    ui.editBox = Box.Empty
    val session = ui.model.play.session
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      session match {
        case None => gui.statusText("The game is not running. Run Project (F5) or Run Current Scene (F6).")
        case Some(s) =>
          gui.statusText(s"${s.scenePath}  frame ${s.frames}${if(s.paused) "  (paused)" else ""}")
          s.error.foreach(e => gui.statusText(e, gui.theme.colors.error))
      }
    }
    // While the game has the keyboard, keys are its own but for F5 to F9.
    val area = gui.viewport("game", ui.host.gameTexture, captureKeys = true)
    ui.gameBox = area.bounds
    ui.gameViewportId = area.id
    session.foreach(s => area.events.foreach(e => SceneTreeEvents.toInputEvent(e).foreach(s.dispatch)))
  }
}
