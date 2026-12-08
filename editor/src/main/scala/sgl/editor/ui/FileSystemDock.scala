package sgl.editor.ui

import sgl.editor.gui._
import sgl.editor.project.ProjectFiles

/** Godot's FileSystem dock: the files of the project under `res://`.
  * Scenes open with a double click; files are dragged to the viewport, the
  * Scene dock and the inspector's resource fields.
  */
object FileSystemDock {

  /** The key of the root row. */
  val Root = "res://"

  private var treeId = 0L

  /** The paths in something dropped, if it was dragged from this dock. */
  def droppedPaths(payload: Any): Vector[String] = payload match {
    case TreeRows(id, keys) if id == treeId => keys.collect { case p: String if p != Root => p }
    case _ => Vector.empty
  }

  private def kindTag(path: String): String =
    if(ProjectFiles.isScene(path)) "Scn"
    else if(ProjectFiles.isImage(path)) "Img"
    else if(ProjectFiles.isAudio(path)) "Snd"
    else ""

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val c = gui.theme.colors
    // Polls the files about every second, as Godot rescans.
    if(gui.now - ui.filePollTime > 1.0) {
      ui.filePollTime = gui.now
      val changed = ui.model.pollFiles()
      if(changed.nonEmpty) ui.say(s"Files changed: ${changed.toVector.sorted.take(5).mkString(", ")}${if(changed.size > 5) ", ..." else ""}")
      // The listing is read with the poll, not in every frame.
      ui.fileList = ui.model.files.list()
    }
    val files = ui.fileList
    val folders = files.flatMap { f =>
      val parts = f.split('/').toVector.init
      parts.indices.map(i => parts.take(i + 1).mkString("/"))
    }.distinct

    def childrenOf(folder: String): (Vector[String], Vector[String]) = {
      def under(p: String) = ProjectFiles.parentOf(p) == folder
      (folders.filter(under).sorted, files.filter(under).sorted)
    }

    // Where rows are, for tests to drag from: the tree starts here, unscrolled.
    val top = gui.remaining
    val rowHeight = gui.theme.metrics.treeRowHeight
    ui.fileRows.clear()
    var rows = 0
    val t = gui.tree[String]("files", multiSelect = false, renameOnDoubleClick = false) { t =>
      def walk(folder: String, depth: Int): Unit = {
        val (subFolders, subFiles) = childrenOf(folder)
        subFolders.foreach { f =>
          rows += 1
          val open = t.row(f, ProjectFiles.nameOf(f), depth, hasChildren = true, defaultOpen = true, color = c.textDim, icon = Icon.Folder)
          if(open) walk(f, depth + 1)
        }
        subFiles.foreach { f =>
          ui.fileRows(f) = Box(top.x, top.y + rows * rowHeight, top.width, rowHeight)
          rows += 1
          val _ = t.row(f, ProjectFiles.nameOf(f), depth, icon = if(ProjectFiles.isScene(f)) Icon.Scene else Icon.File)
          val tag = kindTag(f)
          if(tag.nonEmpty) { val _ = t.button(tag, ProjectFiles.resourceKind(f).getOrElse("")) }
        }
      }
      rows += 1
      if(t.row(Root, Root, 0, hasChildren = true, defaultOpen = true, icon = Icon.Folder)) walk("", 1)
    }
    treeId = t.id
    ui.revealFile.foreach { path =>
      ui.revealFile = None
      t.setSelection(Seq(path))
      gui.dockLayout(ui.DockLabel).foreach(l => gui.setDockLayout(ui.DockLabel, Docking.select(l, "FileSystem")))
    }
    t.activated.foreach { path =>
      if(ProjectFiles.isScene(path)) {
        ui.report(ui.model.open(path))
        ui.workspace = Workspace.Editor2D
      }
    }
    t.contextRequested.foreach { path =>
      ui.fileMenuPath = path
      gui.openPopup("file menu")
    }
    gui.popupMenu("file menu") { menu =>
      val isFile = files.contains(ui.fileMenuPath)
      val folder = if(isFile) ProjectFiles.parentOf(ui.fileMenuPath) else if(ui.fileMenuPath == Root) "" else ui.fileMenuPath
      if(menu.item("New Scene...")) ui.wantNewSceneFile = Some(folder)
      if(isFile && ProjectFiles.isScene(ui.fileMenuPath) && menu.item("Open")) ui.report(ui.model.open(ui.fileMenuPath))
      if(isFile && ProjectFiles.isScene(ui.fileMenuPath) && menu.item("Instantiate in Scene")) {
        ui.current.foreach(d => ui.report(sgl.editor.model.SceneEdits.instanceScene(d, ui.fileMenuPath)))
      }
      menu.separator()
      if(menu.item("Rename...", enabled = isFile)) ui.wantRenameFile = Some(ui.fileMenuPath)
      if(menu.item("Delete", enabled = isFile)) ui.wantDeleteFile = Some(ui.fileMenuPath)
    }
  }
}
