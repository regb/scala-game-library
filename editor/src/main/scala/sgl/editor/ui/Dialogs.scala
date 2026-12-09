package sgl.editor.ui

import scala.util.control.NonFatal

import sgl.Input.Keys
import sgl.editor.gui._
import sgl.editor.model._
import sgl.engine.scenetree._

/** The editor's dialogs: Create New Node, the scene pickers, Save As, the
  * confirmations, Connect a Signal. Opened by setting a request on the
  * [[EditorUi]] during the frame; declared here, at its end, every frame.
  */
object Dialogs {

  /** What the dialogs keep between frames. */
  final class State {
    var typeFilter = ""
    var focusSearch = false
    var chosenType: Option[String] = None
    var sceneFilter = ""
    var pickForInstance = false
    var connectTarget: Option[Node] = None
    var connectSource: Option[(Node, String)] = None
    var connectMethod = ""
    var connectAdvanced = false
    var connectDeferred = false
    var connectOneShot = false
    var alert = ""
    var conflict = ""
    var settingsEditor = ""
    var settingsBuild = ""
    var settingsBuildBeforePlay = true
  }

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val st = ui.dialogs

    if(ui.wantCreateNode) {
      ui.wantCreateNode = false
      st.typeFilter = ""
      st.chosenType = None
      st.focusSearch = true
      gui.openModal("create node")
    }
    if(ui.wantInstance || ui.wantOpen) {
      st.pickForInstance = ui.wantInstance
      ui.wantInstance = false
      ui.wantOpen = false
      st.sceneFilter = ""
      st.focusSearch = true
      gui.openModal("pick scene")
    }
    ui.wantSaveAs.foreach { doc =>
      ui.wantSaveAs = None
      ui.saveAsTarget = Some(doc)
      gui.openPrompt("save as", if(doc.path.nonEmpty) doc.path else s"scenes/${doc.root.map(_.name.toLowerCase).getOrElse("scene")}.scene.json")
    }
    ui.wantClose.foreach { doc =>
      ui.wantClose = None
      ui.closeTarget = Some(doc)
      gui.openModal("close scene")
    }
    if(ui.wantQuit) {
      ui.wantQuit = false
      gui.openModal("quit")
    }
    ui.wantConnect.foreach { source =>
      ui.wantConnect = None
      st.connectSource = Some(source)
      st.connectTarget = ui.current.flatMap(_.root)
      st.connectMethod = ""
      st.connectDeferred = false
      st.connectOneShot = false
      gui.openModal("connect")
    }
    ui.wantNewSceneFile.foreach { folder =>
      ui.wantNewSceneFile = None
      gui.openPrompt("new scene file", (if(folder.isEmpty) "" else folder + "/") + "new.scene.json")
    }
    ui.wantRenameFile.foreach { path =>
      ui.wantRenameFile = None
      ui.fileTarget = path
      gui.openPrompt("rename file", path)
    }
    ui.wantDeleteFile.foreach { path =>
      ui.wantDeleteFile = None
      ui.fileTarget = path
      gui.openModal("delete file")
    }
    if(ui.saveBranchTarget.isDefined && !gui.isPopupOpen("save branch")) {
      val (doc, node) = ui.saveBranchTarget.get
      val folder = sgl.editor.project.ProjectFiles.parentOf(doc.path)
      gui.openPrompt("save branch", (if(folder.isEmpty) "" else folder + "/") + node.name.toLowerCase + ".scene.json")
    }
    gui.promptDialog("save branch", "Save Branch as Scene", "The path of the new scene file:", "Save") match {
      case PromptResult.Accepted(path) =>
        ui.saveBranchTarget.foreach((doc, node) => ui.report(ui.model.saveBranchAsScene(doc, node, path)))
        ui.saveBranchTarget = None
        ui.filePollTime = -10.0
      case PromptResult.Cancelled => ui.saveBranchTarget = None
      case _ => ()
    }
    if(ui.wantRecovery) {
      ui.wantRecovery = false
      gui.openModal("recovery")
    }
    if(gui.isPopupOpen("recovery")) {
      val kept = ui.model.recovery.map(r => if(r._1.isEmpty) "[unsaved scene]" else r._1).mkString(", ")
      gui.messageDialog("recovery", "Restore Unsaved Changes?",
        s"The editor ended with unsaved changes to: $kept. Restore them?", "Restore", "Discard") match {
        case 0 => ui.model.restoreRecovery()
        case 1 => ui.model.discardRecovery(); ui.say("Discarded the unsaved changes kept when the editor ended")
        case _ => ()
      }
    }
    ui.wantDelete.foreach { target =>
      ui.wantDelete = None
      ui.deleteTarget = Some(target)
      gui.openModal("delete nodes")
    }
    // One at a time, when no other dialog is open: the conflicts of files
    // changed on disk, then the messages.
    if(!gui.modalOpen) {
      ui.model.conflicts.headOption.foreach { path =>
        st.conflict = path
        gui.openModal("file conflict")
      }
    }
    if(!gui.modalOpen && ui.alerts.nonEmpty) {
      st.alert = ui.alerts.head
      ui.alerts = ui.alerts.tail
      gui.openModal("alert")
    }

    // A save that drops what the game's code could not make: asked first.
    ui.wantSaveDrops.foreach { target =>
      ui.wantSaveDrops = None
      ui.saveDropsTarget = Some(target)
      gui.openModal("save drops")
    }
    val dropping = ui.saveDropsTarget.map((d, _) => s"Saving ${d.title} drops from its file what the game's code no longer " +
      s"has or cannot read: ${d.dropsOnSave.mkString("; ")}. Unsaved, the scene gets them back from code that has them " +
      "again. Save anyway?").getOrElse("")
    gui.messageDialog("save drops", "Please Confirm...", dropping, "Save Anyway", "Cancel") match {
      case 0 =>
        ui.saveDropsTarget.foreach { (doc, close) =>
          if(ui.model.save(doc).isRight && close) ui.closeNow(doc)
        }
        ui.saveDropsTarget = None
      case 1 => ui.saveDropsTarget = None
      case _ => ()
    }

    if(ui.wantSettings) {
      ui.wantSettings = false
      val s = ui.model.settings
      st.settingsEditor = s.externalEditor.getOrElse("")
      st.settingsBuild = s.buildCommand
      st.settingsBuildBeforePlay = s.buildBeforePlay
      gui.openModal("editor settings")
    }

    createNode(ui, st)
    pickScene(ui, st)
    connect(ui, st)
    settings(ui, st)

    gui.promptDialog("save as", "Save Scene As", "The path of the scene file, in the project:", "Save") match {
      case PromptResult.Accepted(path) =>
        ui.filePollTime = -10.0
        ui.saveAsTarget.foreach { doc =>
          ui.model.sceneFileFor(path) match {
            case Right(target) if target != doc.path && ui.model.files.exists(target) &&
                !ui.model.documents.exists(d => (d ne doc) && d.path == target) =>
              // Godot asks before replacing a file.
              ui.overwriteTarget = Some((doc, target))
              gui.openModal("overwrite")
            case _ =>
              ui.report(ui.model.saveAs(doc, path))
              if(!doc.isDirty && ui.closeAfterSave.contains(doc)) ui.closeNow(doc)
              ui.closeAfterSave = None
          }
        }
        ui.saveAsTarget = None
      case PromptResult.Cancelled =>
        ui.saveAsTarget = None
        ui.closeAfterSave = None
      case _ => ()
    }

    val replacing = ui.overwriteTarget.map(_._2).getOrElse("")
    gui.messageDialog("overwrite", "Please Confirm...", s"$replacing already exists. Do you want to overwrite it?", "Overwrite", "Cancel") match {
      case 0 =>
        ui.overwriteTarget.foreach { (doc, target) =>
          ui.report(ui.model.saveAs(doc, target, overwrite = true))
          if(!doc.isDirty && ui.closeAfterSave.contains(doc)) ui.closeNow(doc)
        }
        ui.overwriteTarget = None
        ui.closeAfterSave = None
        ui.filePollTime = -10.0
      case 1 =>
        ui.overwriteTarget = None
        ui.closeAfterSave = None
      case _ => ()
    }

    val closing = ui.closeTarget.map(_.title).getOrElse("")
    gui.messageDialog("close scene", "Please Confirm...", s"Save changes to '$closing' before closing?", "Save & Close", "Discard", "Cancel") match {
      case 0 => ui.closeTarget.foreach { doc =>
        if(doc.path.isEmpty) { ui.closeAfterSave = Some(doc); ui.wantSaveAs = Some(doc) }
        else if(doc.dropsOnSave.nonEmpty) ui.wantSaveDrops = Some((doc, true))
        else if(ui.model.save(doc).isRight) ui.closeNow(doc)
      }
      case 1 => ui.closeTarget.foreach(ui.closeNow)
      case _ => ()
    }

    val dirty = ui.model.documents.filter(_.isDirty).map(_.title).mkString(", ")
    gui.messageDialog("quit", "Please Confirm...", s"Save changes to the following scene(s) before quitting? $dirty",
      "Save & Quit", "Quit without saving", "Cancel") match {
      case 0 =>
        ui.model.saveAll().foreach(ui.warn)
        if(!ui.model.documents.exists(_.isDirty)) ui.host.quit()
        else ui.warn("Some scenes were not saved (the Output says why): save them by hand, or Quit without saving")
      case 1 => ui.host.quit()
      case _ => ()
    }

    gui.promptDialog("new scene file", "New Scene", "The path of the new scene file:", "Create") match {
      case PromptResult.Accepted(path) =>
        ui.model.sceneFileFor(path) match {
          case Left(error) => ui.warn(error)
          case Right(target) if ui.model.files.exists(target) || ui.model.documents.exists(_.path == target) =>
            // Godot refuses, it does not replace the file.
            ui.alert(s"A file or folder with this name already exists: $target")
            ui.warn(s"$target already exists: the new scene was not made")
          case Right(target) =>
            val doc = ui.model.newScene()
            SceneEdits.addNode(doc, "Node2D").foreach { root =>
              val name = ProjectName(target).stripSuffix(".json")
              if(name.nonEmpty) root.name = name.capitalize
            }
            ui.report(ui.model.saveAs(doc, target))
        }
        ui.filePollTime = -10.0
      case _ => ()
    }

    gui.promptDialog("rename file", "Rename File", s"The new path of ${ui.fileTarget}:", "Rename") match {
      case PromptResult.Accepted(to) if to.nonEmpty && to != ui.fileTarget =>
        try ui.report(ui.model.renameFile(ui.fileTarget, to))
        catch { case NonFatal(e) => ui.warn(s"Cannot rename ${ui.fileTarget}: ${e.getMessage}") }
        ui.filePollTime = -10.0
      case _ => ()
    }

    gui.messageDialog("delete file", "Please Confirm...", s"Delete ${ui.fileTarget}? It cannot be undone.", "Delete", "Cancel") match {
      case 0 =>
        try {
          ui.model.files.delete(ui.fileTarget)
          ui.say(s"Deleted ${ui.fileTarget}")
        } catch { case NonFatal(e) => ui.warn(s"Cannot delete ${ui.fileTarget}: ${e.getMessage}") }
        ui.filePollTime = -10.0
      case _ => ()
    }

    val deleting = ui.deleteTarget.map(_._2).getOrElse(Vector.empty)
    val deleteMessage =
      if(deleting.size == 1) s"Delete node \"${deleting.head.name}\" and its children?"
      else s"Delete ${deleting.size} nodes and their children?"
    gui.messageDialog("delete nodes", "Please Confirm...", deleteMessage, "Delete", "Cancel") match {
      case 0 =>
        ui.deleteTarget.foreach((doc, nodes) => ui.report(SceneEdits.remove(doc, nodes)))
        ui.deleteTarget = None
      case 1 => ui.deleteTarget = None
      case _ => ()
    }

    gui.messageDialog("file conflict", "Files changed on disk",
      s"${st.conflict} is newer on disk, and has unsaved changes here. What action should be taken?",
      "Reload from disk", "Keep mine") match {
      case 0 =>
        ui.model.documents.find(_.path == st.conflict).foreach(d => ui.report(ui.model.reloadFromDisk(d)))
        ui.model.conflicts -= st.conflict
      case 1 => ui.model.keepMine(st.conflict)
      case _ => ()
    }

    gui.messageDialog("alert", "Alert!", st.alert, "OK") match {
      case _ => ()
    }
  }

  // Escape closes a dialog even when its search field has the keyboard, as
  // in Godot: the field would only give it up.
  private def escapeCloses(gui: sgl.editor.gui.Gui): Boolean =
    if(gui.keyPressed(Keys.Escape, repeat = false)) { gui.closePopup(); true } else false

  // Godot's Create New Node: the types by inheritance, searchable.
  private def createNode(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    val registry = ui.model.registry
    var create: Option[String] = None
    val title = ui.createMode match {
      case CreateMode.ChangeType(n) => s"Change Type of \"${n.name}\""
      case CreateMode.ReparentToNew => "Reparent to New Node"
      case CreateMode.Add => if(ui.createAsRoot) "Create Root Node" else "Create New Node"
    }
    val _ = gui.modal("create node", title, 520f) {
      if(!escapeCloses(gui)) {
      if(st.focusSearch) { gui.focus("create node search"); st.focusSearch = false }
      st.typeFilter = gui.textField("create node search", st.typeFilter, hint = "Search")
      val searchSubmitted = gui.lastItem.submitted
      val filter = st.typeFilter.trim.toLowerCase
      val types = registry.types
      def matches(t: NodeType[?]): Boolean = FilterMatch.matches(filter, SceneEdits.shortName(t.name))
      // Shown: those that match, and their ancestors.
      val shown = types.filter(t => types.exists(m => matches(m) && m.inherits(t))).map(_.name).toSet
      val tree = gui.tree[String]("types", height = 340f, multiSelect = false, renameOnDoubleClick = false, draggable = false) { t =>
        def walk(parent: Option[NodeType[?]], depth: Int): Unit =
          types.filter(x => x.parent.map(_.name) == parent.map(_.name) && shown(x.name)).foreach { x =>
            val kids = types.exists(k => k.parent.exists(_.name == x.name) && shown(k.name))
            val color = if(x.isAbstract) gui.theme.colors.textDisabled else if(matches(x) && filter.nonEmpty) gui.theme.colors.accent else null
            val icon = x.ancestry.find(!_.name.contains('.')).map(a => Icon.forClass(a.name)).getOrElse(Icon.Node)
            if(t.row(x.name, SceneEdits.shortName(x.name), depth, hasChildren = kids, defaultOpen = true, color = color, icon = icon)) walk(Some(x), depth + 1)
          }
        walk(None, 0)
        // The first match is selected while searching.
        if(filter.nonEmpty && !st.chosenType.exists(n => shown(n) && matches(registry(n)))) {
          // The best match first, as Godot: the name itself, then its start.
          def rank(x: NodeType[?]): Int = {
            val short = SceneEdits.shortName(x.name).toLowerCase
            if(short == filter) Int.MinValue else -FilterMatch.score(filter, short)
          }
          types.filter(x => matches(x) && !x.isAbstract).sortBy(rank).headOption.foreach { x => t.select(x.name); st.chosenType = Some(x.name) }
        }
      }
      if(tree.selectionChanged) st.chosenType = tree.selection.headOption
      tree.activated.foreach(n => if(!registry(n).isAbstract) create = Some(n))
      val chosen = st.chosenType.flatMap(registry.get)
      gui.statusText(chosen.map(t => s"${t.name}${t.parent.map(p => s" < ${p.name}").getOrElse("")}${if(t.isAbstract) " (abstract)" else ""}").getOrElse("Choose a type"))
      if(searchSubmitted) chosen.filterNot(_.isAbstract).foreach(t => create = Some(t.name))
      gui.row(Size.Flex(), Size.Flex()) {
        val verb = ui.createMode match {
          case CreateMode.ChangeType(_) => "Change"
          case _ => "Create"
        }
        if(gui.button(s"$verb##create", enabled = chosen.exists(!_.isAbstract))) create = chosen.map(_.name)
        if(gui.button("Cancel")) gui.closePopup()
      }
      if(create.isDefined) gui.closePopup()
      }
    }
    create.foreach { name =>
      ui.current.foreach { doc =>
        ui.createMode match {
          case CreateMode.ChangeType(node) =>
            SceneEdits.changeType(doc, node, name) match {
              case Right((_, lost)) => lost.foreach(ui.warn)
              case left => ui.report(left)
            }
          case CreateMode.ReparentToNew => ui.report(SceneEdits.reparentToNew(doc, doc.selection, name))
          case CreateMode.Add =>
            val parent = if(doc.root.isEmpty) None else doc.selection.headOption.orElse(doc.root)
            ui.report(SceneEdits.addNode(doc, name, parent))
        }
      }
      ui.createMode = CreateMode.Add
    }
  }

  // Open Scene and Instantiate Child Scene: the scene files of the project.
  private def pickScene(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    var picked: Option[String] = None
    val _ = gui.modal("pick scene", if(st.pickForInstance) "Instantiate Child Scene" else "Open Scene", 460f) {
      if(!escapeCloses(gui)) {
        if(st.focusSearch) { gui.focus("scene search"); st.focusSearch = false }
        st.sceneFilter = gui.textField("scene search", st.sceneFilter, hint = "Search")
        val scenes = ui.model.sceneFiles.filter(f => FilterMatch.matches(st.sceneFilter.trim, f))
          .sortBy(f => -FilterMatch.score(st.sceneFilter.trim, f))
        val tree = gui.tree[String]("scene files", height = 260f, multiSelect = false, renameOnDoubleClick = false, draggable = false) { t =>
          scenes.foreach(s => t.row(s, s, 0, icon = Icon.Scene))
        }
        tree.activated.foreach(p => picked = Some(p))
        gui.row(Size.Flex(), Size.Flex()) {
          if(gui.button(if(st.pickForInstance) "Instantiate" else "Open", enabled = tree.selection.nonEmpty)) picked = tree.selection.headOption
          if(gui.button("Cancel")) gui.closePopup()
        }
        if(picked.isDefined) gui.closePopup()
      }
    }
    picked.foreach { path =>
      if(st.pickForInstance) ui.current.foreach(doc => ui.report(SceneEdits.instanceScene(doc, path, doc.selection.headOption)))
      else {
        ui.report(ui.model.open(path))
        ui.workspace = Workspace.Editor2D
      }
    }
  }

  /** The label of a slot as the Connect dialog lists it. */
  def slotLabel(slot: SlotInfo[?]): String = if(slot.arity == 0) s"${slot.name}()" else s"${slot.name}(${slot.paramType})"

  // Godot's "Connect a Signal to a Method": a node of the scene, the
  // Godot's Editor Settings, for what the editor of a compiled game needs:
  // the external editor, and the build.
  private def settings(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    val _ = gui.modal("editor settings", "Editor Settings", 620f) {
      gui.propertyGrid("settings grid", 0.32f) { g =>
        g.property("External Editor") {
          val default = ui.code.externalEditor.command.filter(_._2 != "the editor settings")
            .map((c, from) => s"$c ($from)").getOrElse("none found")
          st.settingsEditor = gui.textField("external editor", st.settingsEditor, hint = default)
          gui.tooltip("Opens a file at a line: {file}, {line} and {col} are replaced. Empty: SGL_EDITOR_OPEN, else " +
            "the first of VS Code, IntelliJ IDEA and xdg-open that is installed. Yours, for every project, kept in " +
            ui.model.userSettings.describe)
        }
        g.property("Build Command") {
          st.settingsBuild = gui.textField("build command", st.settingsBuild, hint = EditorSettings.DefaultBuildCommand)
          gui.tooltip("Run in the workspace by the Build button: {flags} is the flags the editor was built with " +
            s"(${ui.code.buildFlags.args.mkString(" ")}), {labels} the game's targets. Yours, for this project, kept in " +
            ui.model.userSettings.describe)
        }
        g.property("Build Before Play") {
          st.settingsBuildBeforePlay = gui.checkbox("##build before play", st.settingsBuildBeforePlay)
          gui.tooltip("Run Project builds the game's code first, and loads it if it changed, as Godot does for C#, when " +
            s"its sources changed since the code in use was built. The project's, kept in its ${EditorSettings.Path}")
        }
      }
      gui.dialogButtons("Save", "Cancel") match {
        case 0 =>
          ui.model.changeSettings(_.copy(
            externalEditor = Some(st.settingsEditor.trim).filter(_.nonEmpty),
            buildCommand = Some(st.settingsBuild.trim).filter(_.nonEmpty).getOrElse(EditorSettings.DefaultBuildCommand),
            buildBeforePlay = st.settingsBuildBeforePlay
          ))
          ui.say(s"Editor settings saved: Build Before Play in the project's ${EditorSettings.Path}, the external editor " +
            s"and the build command in ${ui.model.userSettings.describe}")
          gui.closePopup()
        case 1 => gui.closePopup()
        case _ => ()
      }
    }
  }

  // receiver method (one of its slots that can take the signal), and under
  // Advanced, Deferred and One Shot.
  private def connect(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    val _ = gui.modal("connect", "Connect a Signal to a Method", 560f) {
      (ui.current, st.connectSource) match {
        case (Some(doc), Some((from, signal))) if doc.root.isDefined =>
          gui.label(s"From Signal: $signal of ${from.name}", bold = true)
          gui.statusText("Connect to Node:")
          val tree = gui.tree[Node]("receivers", height = 200f, multiSelect = false, renameOnDoubleClick = false, draggable = false) { t =>
            if(t.selection.isEmpty) st.connectTarget.foreach(t.select)
            def walk(n: Node, depth: Int): Unit = {
              val kids = n.children.filter(doc.isOwned)
              if(t.row(n, n.name, depth, hasChildren = kids.nonEmpty, defaultOpen = true, icon = SceneDock.iconFor(doc.registry, n))) kids.foreach(walk(_, depth + 1))
            }
            walk(doc.root.get, 0)
          }
          if(tree.selectionChanged) st.connectTarget = tree.selection.headOption
          val slots = st.connectTarget.map(to => Connections.compatibleSlots(doc, from, signal, to)).getOrElse(Vector.empty)
          if(st.connectMethod.isEmpty || !slots.exists(_.name == st.connectMethod)) {
            if(st.connectMethod.isEmpty || tree.selectionChanged) slots.headOption.foreach(s => st.connectMethod = s.name)
          }
          gui.propertyGrid("connect grid", 0.3f) { g =>
            g.property("Receiver Method") {
              gui.row(Size.Flex(), Size.Px(56)) {
                st.connectMethod = gui.textField("method", st.connectMethod, hint = "a @slot of the node")
                // Godot's Pick: the methods the signal can call.
                if(gui.button("Pick", enabled = slots.nonEmpty)) gui.openPopup("pick slot")
                gui.tooltip("The slots of the node that can take the signal")
                gui.popupMenu("pick slot") { menu =>
                  slots.foreach { slot =>
                    if(gui.withId(slot.name)(menu.item(slotLabel(slot), checked = Some(slot.name == st.connectMethod.trim)))) st.connectMethod = slot.name
                  }
                }
              }
            }
          }
          val valid = slots.exists(_.name == st.connectMethod.trim)
          val problem =
            if(st.connectTarget.isEmpty) "Choose the node to connect to"
            else if(slots.isEmpty) s"${st.connectTarget.get.name} has no @slot that can take $signal"
            else if(!valid) s"${st.connectTarget.get.name} has no @slot named '${st.connectMethod.trim}' that can take $signal"
            else ""
          if(problem.nonEmpty) gui.statusText(problem, gui.theme.colors.warning)
          st.connectAdvanced = gui.checkbox("Advanced", st.connectAdvanced)
          if(st.connectAdvanced) {
            gui.indented {
              st.connectDeferred = gui.checkbox("Deferred", st.connectDeferred)
              gui.tooltip("The slot runs at the end of the frame, Godot's CONNECT_DEFERRED")
              st.connectOneShot = gui.checkbox("One Shot", st.connectOneShot)
              gui.tooltip("Disconnects after the first emission, Godot's CONNECT_ONE_SHOT")
            }
          }
          // Enter connects, as the default button of Godot's dialog.
          val button = gui.dialogButtons("Connect", "Cancel") match {
            case -1 if gui.keyPressed(Keys.Enter, repeat = false) => 0
            case b => b
          }
          button match {
            case 0 if valid =>
              st.connectTarget.foreach { to =>
                ui.report(SceneEdits.connect(doc, SlotConnection(from, signal, to, st.connectMethod.trim, st.connectOneShot, st.connectDeferred)))
              }
              gui.closePopup()
            case 1 => gui.closePopup()
            case _ => ()
          }
        case _ => gui.closePopup()
      }
    }
  }
}
