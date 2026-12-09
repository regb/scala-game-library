package sgl.editor.ui

import sgl.editor.gui._

/** Godot's top bar: the menus on the left, the main screens in the middle
  * (2D, Script, Game), the Build button of a C# project and the run buttons
  * on the right.
  */
object TopBar {

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val m = gui.theme.metrics
    val play = ui.model.play
    val running = play.isRunning
    val doc = ui.current
    gui.menuBar() { bar =>
      bar.menu("Scene") { menu =>
        menu.item(ui.newScene)
        menu.item(ui.openScene)
        menu.submenu("Open Recent", enabled = ui.model.recent.nonEmpty) { r =>
          ui.model.recent.foreach(f => if(r.item(f)) { ui.report(ui.model.open(f)); ui.workspace = Workspace.Editor2D })
          r.separator()
          if(r.item("Clear Recent Scenes")) ui.model.setRecent(Nil)
        }
        menu.separator()
        menu.item(ui.saveScene, enabled = doc.exists(_.root.isDefined), checked = None)
        menu.item(ui.saveSceneAs, enabled = doc.exists(_.root.isDefined), checked = None)
        menu.item(ui.saveAll)
        menu.separator()
        menu.item(ui.closeScene, enabled = doc.isDefined, checked = None)
        menu.separator()
        menu.item(ui.quitEditor)
      }
      bar.menu("Edit") { menu =>
        val history = doc.map(_.history)
        menu.item(ui.undo, enabled = history.exists(_.canUndo), checked = None)
        menu.item(ui.redo, enabled = history.exists(_.canRedo), checked = None)
        menu.separator()
        menu.item(ui.addNode, enabled = doc.isDefined, checked = None)
        menu.item(ui.instanceScene, enabled = doc.exists(_.root.isDefined), checked = None)
        // From a menu, the commands of the Scene dock act on the selection.
        if(menu.item(ui.duplicate, enabled = ui.selection.nonEmpty, checked = None)) ui.focusPanel = "Scene"
        if(menu.item(ui.deleteNodes, enabled = ui.selection.nonEmpty, checked = None)) ui.focusPanel = "Scene"
      }
      bar.menu("Project") { menu =>
        menu.item(ui.runProject)
        menu.item(ui.runCurrent, enabled = doc.exists(_.path.nonEmpty), checked = None)
        menu.separator()
        if(menu.item("Reload Files")) {
          val changed = ui.model.pollFiles()
          ui.say(if(changed.isEmpty) "No file changed" else s"${changed.size} file(s) changed")
        }
        menu.separator()
        menu.item(ui.buildCode, enabled = ui.code.canBuild && !ui.code.isBuilding, checked = None)
        if(menu.item("Cancel Build", enabled = ui.code.isBuilding)) ui.code.cancelBuild()
        if(menu.item("Reload Game Code", enabled = !ui.code.isBuilding && ui.code.source.watched().nonEmpty))
          ui.code.requestReload("asked from the Project menu")
      }
      bar.menu("Debug") { menu =>
        menu.item(ui.runProject)
        menu.item(ui.runCurrent, enabled = doc.exists(_.path.nonEmpty), checked = None)
        menu.item(ui.pauseGame, enabled = running, checked = play.session.map(_.paused))
        menu.item(ui.stepGame, enabled = running, checked = None)
        menu.item(ui.stopGame, enabled = running, checked = None)
      }
      bar.menu("Editor") { menu =>
        if(menu.item("Editor Settings...")) ui.wantSettings = true
      }
      bar.menu("Help") { menu =>
        if(menu.item("About SGL Editor")) ui.say("SGL editor: a Godot-like editor for the SGL node engine, built per project.")
      }

      // The main screens, in the middle.
      val iconButton = m.iconSize + m.padding * 1.5f + m.spacing
      val runWidth = 6 * iconButton
      val screens = Seq("2D", "Script", "Game").map(t => TextMetrics.width(t, m.fontSize) + 2 * m.padding + m.spacing).sum
      val free = gui.remaining.width
      gui.space(((free - screens) / 2f - m.spacing).max(0f))
      if(gui.toolButton("2D", selected = ui.workspace == Workspace.Editor2D)) ui.workspace = Workspace.Editor2D
      if(gui.toolButton("Script", selected = ui.workspace == Workspace.Script)) ui.workspace = Workspace.Script
      gui.tooltip("The source of the game's code, read only")
      if(gui.toolButton("Game", selected = ui.workspace == Workspace.Game)) ui.workspace = Workspace.Game
      gui.tooltip("The running game, embedded")

      // The run buttons, on the right, as Godot's.
      gui.space((gui.remaining.width - runWidth - m.padding).max(0f))
      // Godot's Build button of a C# project, left of the run buttons.
      if(gui.toolButton(Icon.Build, "##build", ui.code.isBuilding, ui.code.canBuild && !ui.code.isBuilding)) gui.shortcuts.trigger(ui.buildCode)
      gui.tooltip(
        if(ui.code.isBuilding) "Building the game's code..."
        else if(ui.code.canBuild) "Build the game's code and load it (Alt+B)"
        else "The game's code is linked into the editor: it cannot be built from here")
      val paused = play.session.exists(_.paused)
      if(gui.toolButton(Icon.Play, "##run project", running && !paused, true)) gui.shortcuts.trigger(ui.runProject)
      gui.tooltip("Run Project (F5)")
      if(gui.toolButton(Icon.Pause, "##pause", paused, running)) gui.shortcuts.trigger(ui.pauseGame)
      gui.tooltip("Pause Running Project (F7)")
      if(gui.toolButton(Icon.Stop, "##stop", false, running)) gui.shortcuts.trigger(ui.stopGame)
      gui.tooltip("Stop Running Project (F8)")
      if(gui.toolButton(Icon.Step, "##step", false, running)) gui.shortcuts.trigger(ui.stepGame)
      gui.tooltip("Next Frame, while paused (F9)")
      if(gui.toolButton(Icon.Scene, "##run current", false, doc.exists(_.path.nonEmpty))) gui.shortcuts.trigger(ui.runCurrent)
      gui.tooltip("Run Current Scene (F6)")
    }
  }
}
