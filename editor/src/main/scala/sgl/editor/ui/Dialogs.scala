package sgl.editor.ui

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
      st.connectTarget = None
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

    createNode(ui, st)
    pickScene(ui, st)
    connect(ui, st)

    gui.promptDialog("save as", "Save Scene As", "The path of the scene file, in the project:", "Save") match {
      case PromptResult.Accepted(path) =>
        ui.filePollTime = -10.0
        ui.saveAsTarget.foreach { doc =>
          ui.report(ui.model.saveAs(doc, path))
          if(!doc.isDirty && ui.closeAfterSave.contains(doc)) ui.closeNow(doc)
        }
        ui.closeAfterSave = None
        ui.saveAsTarget = None
      case PromptResult.Cancelled =>
        ui.saveAsTarget = None
        ui.closeAfterSave = None
      case _ => ()
    }

    val closing = ui.closeTarget.map(_.title).getOrElse("")
    gui.messageDialog("close scene", "Please Confirm...", s"Save changes to '$closing' before closing?", "Save & Close", "Discard", "Cancel") match {
      case 0 => ui.closeTarget.foreach { doc =>
        if(doc.path.isEmpty) { ui.closeAfterSave = Some(doc); ui.wantSaveAs = Some(doc) }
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
        else ui.warn("Some scenes were not saved: save them with Save Scene As")
      case 1 => ui.host.quit()
      case _ => ()
    }

    gui.promptDialog("new scene file", "New Scene", "The path of the new scene file:", "Create") match {
      case PromptResult.Accepted(path) =>
        val doc = ui.model.newScene()
        SceneEdits.addNode(doc, "Node2D").foreach { root =>
          val name = path.substring(path.lastIndexOf('/') + 1).stripSuffix(".scene.json").stripSuffix(".json")
          if(name.nonEmpty) root.name = name.capitalize
        }
        ui.report(ui.model.saveAs(doc, path))
        ui.filePollTime = -10.0
      case _ => ()
    }

    gui.promptDialog("rename file", "Rename File", s"The new path of ${ui.fileTarget}:", "Rename") match {
      case PromptResult.Accepted(to) if to.nonEmpty && to != ui.fileTarget =>
        if(ui.model.files.exists(to)) ui.warn(s"$to already exists")
        else {
          ui.model.files.rename(ui.fileTarget, to)
          ui.filePollTime = -10.0
          ui.say(s"Renamed ${ui.fileTarget} to $to; scenes that refer to the old path must be fixed by hand")
        }
      case _ => ()
    }

    gui.messageDialog("delete file", "Please Confirm...", s"Delete ${ui.fileTarget}? It cannot be undone.", "Delete", "Cancel") match {
      case 0 =>
        ui.model.files.delete(ui.fileTarget)
        ui.filePollTime = -10.0
        ui.say(s"Deleted ${ui.fileTarget}")
      case _ => ()
    }
  }

  // Godot's Create New Node: the types by inheritance, searchable.
  private def createNode(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    val registry = ui.model.registry
    var create: Option[String] = None
    val _ = gui.modal("create node", if(ui.createAsRoot) "Create Root Node" else "Create New Node", 520f) {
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
        if(gui.button("Create", enabled = chosen.exists(!_.isAbstract))) create = chosen.map(_.name)
        if(gui.button("Cancel")) gui.closePopup()
      }
      if(create.isDefined) gui.closePopup()
    }
    create.foreach { name =>
      ui.current.foreach { doc =>
        val parent = if(doc.root.isEmpty) None else doc.selection.headOption.orElse(doc.root)
        ui.report(SceneEdits.addNode(doc, name, parent))
      }
    }
  }

  // Open Scene and Instantiate Child Scene: the scene files of the project.
  private def pickScene(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    var picked: Option[String] = None
    val _ = gui.modal("pick scene", if(st.pickForInstance) "Instantiate Child Scene" else "Open Scene", 460f) {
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
    picked.foreach { path =>
      if(st.pickForInstance) ui.current.foreach(doc => ui.report(SceneEdits.instanceScene(doc, path, doc.selection.headOption)))
      else {
        ui.report(ui.model.open(path))
        ui.workspace = Workspace.Editor2D
      }
    }
  }

  // Godot's "Connect a Signal to a Method": a node of the scene, then one of
  // its slots that can take the signal.
  private def connect(ui: EditorUi, st: State): Unit = {
    val gui = ui.gui
    val _ = gui.modal("connect", "Connect a Signal to a Method", 520f) {
      (ui.current, st.connectSource) match {
        case (Some(doc), Some((from, signal))) if doc.root.isDefined =>
          gui.label(s"From ${from.name}, signal $signal, to:", bold = true)
          val tree = gui.tree[Node]("receivers", height = 240f, multiSelect = false, renameOnDoubleClick = false, draggable = false) { t =>
            def walk(n: Node, depth: Int): Unit = {
              val kids = n.children.filter(doc.isOwned)
              if(t.row(n, n.name, depth, hasChildren = kids.nonEmpty, defaultOpen = true, icon = SceneDock.iconFor(doc.registry, n))) kids.foreach(walk(_, depth + 1))
            }
            walk(doc.root.get, 0)
          }
          if(tree.selectionChanged) st.connectTarget = tree.selection.headOption
          st.connectTarget.foreach { to =>
            val slots = Connections.compatibleSlots(doc, from, signal, to)
            if(slots.isEmpty) gui.statusText(s"${to.name} has no @slot that can take $signal")
            slots.foreach { slot =>
              val label = if(slot.arity == 0) s"${slot.name}()" else s"${slot.name}(${slot.paramType})"
              if(gui.withId(slot.name)(gui.button(label))) {
                ui.report(SceneEdits.connect(doc, SlotConnection(from, signal, to, slot.name)))
                gui.closePopup()
              }
            }
          }
          if(gui.button("Cancel")) gui.closePopup()
        case _ => gui.closePopup()
      }
    }
  }
}
