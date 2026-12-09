package sgl.editor.ui

import sgl.editor.gui._
import sgl.editor.model._
import sgl.editor.project.ProjectFiles
import sgl.engine.scenetree._

/** Godot's Scene dock: the tree of the edited scene, or of the running game
  * (Remote) while it runs.
  */
object SceneDock {

  /** The glyph of a node, Godot's class icon: that of its type, or of the
    * nearest built-in type it extends for a type of the game.
    */
  def iconFor(registry: NodeRegistry, node: Node): Icon =
    registry.typeOf(node).flatMap(_.ancestry.find(!_.name.contains('.'))).map(t => Icon.forClass(t.name))
      .getOrElse(Icon.forClass(node.getClass.getSimpleName))

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val m = gui.theme.metrics
    val running = ui.model.play.session
    gui.horizontal() {
      if(gui.toolButton(Icon.Add, "##add node")) ui.openCreateNode()
      gui.tooltip("Add Child Node (Ctrl+A)")
      if(gui.toolButton(Icon.Link, "##instance scene", false, ui.current.exists(_.root.isDefined))) ui.wantInstance = true
      gui.tooltip("Instantiate Child Scene (Ctrl+Shift+A)")
      ui.sceneFilter = gui.filterField("filter", ui.sceneFilter, hint = "Filter: name, t:type")
    }
    if(running.isDefined) {
      gui.horizontal() {
        if(gui.toolButton("Local", selected = !ui.remote)) ui.remote = false
        gui.tooltip("The scenes as edited")
        if(gui.toolButton("Remote", selected = ui.remote)) ui.remote = true
        gui.tooltip("The tree of the running game; the inspector edits it live")
      }
    } else ui.remote = false

    (running, ui.current) match {
      case (Some(session), _) if ui.remote => remoteTree(ui, session)
      case (_, Some(doc)) if doc.unloadable.isDefined =>
        gui.padded(m.padding) {
          gui.paragraph(s"This scene cannot be made with the game's code as it is: ${doc.unloadable.get}", gui.theme.colors.warning)
        }
      case (_, Some(doc)) if doc.root.isEmpty => createRoot(ui, doc)
      case (_, Some(doc)) => gui.withId(System.identityHashCode(doc))(sceneTree(ui, doc))
      case _ =>
        gui.padded(m.padding) {
          gui.paragraph("No scene is open. Create one with Scene > New Scene, or open one from the FileSystem dock.")
        }
    }
  }

  // Godot's empty scene: buttons to create the root.
  private def createRoot(ui: EditorUi, doc: SceneDocument): Unit = {
    val gui = ui.gui
    gui.padded(gui.theme.metrics.padding) {
      gui.label("Create Root Node:", bold = true)
      if(gui.button("2D Scene")) ui.report(SceneEdits.addNode(doc, "Node2D"))
      if(gui.button("User Interface")) ui.report(SceneEdits.addNode(doc, "Control"))
      if(gui.button("Other Node")) ui.openCreateNode()
    }
  }

  private def matches(ui: EditorUi, doc: SceneDocument, node: Node): Boolean =
    ui.sceneFilter.isEmpty || {
      val f = ui.sceneFilter.trim.toLowerCase
      if(f.startsWith("t:")) doc.typeOf(node).exists(t => FilterMatch.matches(f.drop(2), SceneEdits.shortName(t.name)))
      else FilterMatch.matches(f, node.name)
    }

  private def visibleInFilter(ui: EditorUi, doc: SceneDocument, node: Node): Boolean =
    node.selfAndDescendants.exists(matches(ui, doc, _))

  private def sceneTree(ui: EditorUi, doc: SceneDocument): Unit = {
    val gui = ui.gui
    val c = gui.theme.colors
    val root = doc.root.get
    ui.sceneRows.clear()
    var visibilityToggles = Vector.empty[CanvasItem]
    var openInstance: Option[String] = None
    var openScript: Option[NodeType[?]] = None
    // Where rows are, for tests to click: the tree starts here, unscrolled.
    val top = gui.remaining
    val rowHeight = gui.theme.metrics.treeRowHeight
    var rowIndex = 0
    val t = gui.tree[Node]("scene") { t =>
      // The tree follows the document's selection (from the viewport, undo).
      val wanted = doc.selection
      if(t.selection.size != wanted.size || t.selection.zip(wanted).exists((a, b) => a ne b)) t.setSelection(wanted)
      def walk(node: Node, depth: Int): Unit = if(visibleInFilter(ui, doc, node)) {
        val inside = doc.isInsideInstance(node)
        val shown = node match {
          case _ if doc.isOwned(node) || inside => node.children.filter(ch => doc.isOwned(ch) || editable(doc, ch))
          case _ => Vector.empty
        }
        val color =
          if(!matches(ui, doc, node)) c.textDisabled
          else if(inside) c.warning
          else if(doc.isInstance(node)) c.accent
          else null
        val typeName = doc.typeOf(node).map(_.name).getOrElse(node.getClass.getSimpleName)
        val open = t.row(node, node.name, depth, hasChildren = shown.nonEmpty, defaultOpen = true, color = color,
          icon = iconFor(doc.registry, node))
        ui.sceneRows(node) = Box(top.x, top.y + rowIndex * rowHeight, top.width, rowHeight)
        rowIndex += 1
        node match {
          case item: CanvasItem =>
            if(t.button("", "Toggle Visibility", on = item.visible, icon = if(item.visible) Icon.Visible else Icon.Hidden)) visibilityToggles :+= item
          case _ => ()
        }
        if(doc.isInstance(node) && t.button("", s"Open in Editor: ${node.sceneFilePath}", icon = Icon.Scene)) openInstance = Some(node.sceneFilePath)
        // Godot's script icon: a node of a game class, which opens its
        // source in the Script screen.
        if(typeName.contains('.')) {
          val where = doc.typeOf(node).flatMap(_.source).map(s => s": ${s.file.substring(s.file.lastIndexOf('/') + 1)}:${s.line}").getOrElse("")
          if(t.button("", s"Open Script$where", icon = Icon.Script)) openScript = doc.typeOf(node)
        }
        if(open) shown.foreach(walk(_, depth + 1))
      }
      walk(root, 0)
    }
    if(t.selectionChanged) doc.select(t.selection)
    visibilityToggles.foreach { item =>
      Properties.find(doc.registry, item, "visible").foreach(p => doc.execute(new SetProperty(item, p, item.visible, !item.visible)))
    }
    openInstance.foreach(p => ui.report(ui.model.open(p)))
    openScript.foreach(ui.openScriptOf)
    t.renamed.foreach((node, name) => ui.report(SceneEdits.rename(doc, node, name)))
    t.activated.foreach { node =>
      // Godot focuses the node in the viewport on a double click.
      doc.selectOnly(node)
    }
    t.dropped.foreach { drop =>
      val target = drop.target.getOrElse(root)
      val position = if(drop.target.isEmpty) DropTarget.Onto else drop.position match {
        case DropPosition.Above => DropTarget.Above
        case DropPosition.Below => DropTarget.Below
        case DropPosition.Onto => DropTarget.Onto
      }
      ui.report(SceneEdits.move(doc, drop.keys, target, position))
    }
    t.payloadDropped.foreach { drop =>
      val parent = drop.target.getOrElse(root)
      FileSystemDock.droppedPaths(drop.payload).foreach { path =>
        if(ProjectFiles.isScene(path)) ui.report(SceneEdits.instanceScene(doc, path, Some(parent)))
        else if(ProjectFiles.isImage(path)) ui.report(SceneEdits.addSprite(doc, path, sgl.geometry.Vec2(0, 0), Some(parent)))
      }
    }
    // Cut, copy and paste of nodes, while the tree has the keyboard.
    if(gui.isFocused(t.id)) clipboardKeys(ui, doc)
    if(t.contextRequested.isDefined) gui.openPopup("scene menu")
    if(t.contextRequestedOnEmpty) gui.openPopup("scene menu")
    gui.popupMenu("scene menu")(menu => contextMenu(ui, doc, menu, n => t.startRename(n)))
  }

  /** Ctrl+X, Ctrl+C and Ctrl+V on the nodes, for the Scene dock and the
    * viewport: not commands of the whole window, so that they stay the text
    * fields' and the Output's elsewhere.
    */
  def clipboardKeys(ui: EditorUi, doc: SceneDocument): Unit = {
    val gui = ui.gui
    if(gui.keyPressed(sgl.Input.Keys.C, Modifiers.Ctrl, repeat = false)) ui.copyNodes(doc)
    if(gui.keyPressed(sgl.Input.Keys.X, Modifiers.Ctrl, repeat = false)) ui.cutNodes(doc)
    if(gui.keyPressed(sgl.Input.Keys.V, Modifiers.Ctrl, repeat = false)) ui.pasteNodes(doc)
    if(gui.keyPressed(sgl.Input.Keys.C, Modifiers.Ctrl | Modifiers.Shift, repeat = false)) ui.copyNodePath(doc)
  }

  /** Godot's context menu of the Scene dock, on the selection. */
  def contextMenu(ui: EditorUi, doc: SceneDocument, menu: Menu, startRename: Node => Unit): Unit = {
    val sel = doc.selection
    val one = sel.headOption.filter(_ => sel.size == 1)
    val notRoot = sel.nonEmpty && !sel.exists(n => doc.root.exists(_ eq n))
    def own(n: Node): Boolean = !doc.isForeign(n)
    ui.focusPanel = "Scene"
    menu.item(ui.addNode)
    menu.item(ui.instanceScene)
    menu.separator()
    if(menu.item("Cut", "Ctrl+X", enabled = notRoot && sel.forall(own))) ui.cutNodes(doc)
    if(menu.item("Copy", "Ctrl+C", enabled = notRoot)) ui.copyNodes(doc)
    if(menu.item("Paste", "Ctrl+V", enabled = ui.nodeClipboard.nonEmpty && doc.root.isDefined)) ui.pasteNodes(doc)
    menu.separator()
    if(menu.item("Rename", "F2", enabled = one.exists(own))) one.foreach(startRename)
    if(menu.item("Change Type...", enabled = one.exists(n => own(n) && !doc.isInstance(n)))) one.foreach(ui.openChangeType)
    menu.item(ui.duplicate, enabled = notRoot, checked = None)
    menu.item(ui.moveUp, enabled = one.exists(own), checked = None)
    menu.item(ui.moveDown, enabled = one.exists(own), checked = None)
    if(menu.item("Reparent to New Node...", enabled = notRoot && sel.forall(own))) ui.openReparentToNew()
    if(menu.item("Make Scene Root", enabled = one.exists(n => own(n) && !doc.isInstance(n) && !doc.root.exists(_ eq n))))
      one.foreach(n => ui.report(SceneEdits.makeRoot(doc, n)))
    menu.separator()
    if(menu.item("Save Branch as Scene...", enabled = one.exists(n => own(n) && !doc.isInstance(n) && !doc.root.exists(_ eq n))))
      one.foreach(ui.openSaveBranch)
    if(menu.item("Copy Node Path", "Ctrl+Shift+C", enabled = one.isDefined)) ui.copyNodePath(doc)
    menu.separator()
    // The source of the node's class: the game's code, or the engine's.
    val oneType = one.flatMap(doc.typeOf).filter(_.source.isDefined)
    if(menu.item("Open Script", enabled = oneType.isDefined)) oneType.foreach(ui.openScriptOf)
    if(menu.item("Open Script in External Editor", enabled = oneType.isDefined)) oneType.foreach(ui.openExternalOf)
    one.filter(doc.isInstance).foreach { inst =>
      menu.separator()
      val editable = doc.editableInstances
      if(menu.check("Editable Children", editable.contains(inst)) != editable.contains(inst)) {
        if(editable.contains(inst)) editable -= inst else editable += inst
      }
      if(menu.item("Open in Editor")) ui.report(ui.model.open(inst.sceneFilePath))
      if(menu.item("Make Local")) ui.report(SceneEdits.makeLocal(doc, inst))
    }
    menu.separator()
    menu.item(ui.deleteNodes, enabled = sel.nonEmpty, checked = None)
  }

  // Whether a node made by an instance is shown: its instance has Editable
  // Children on.
  private def editable(doc: SceneDocument, node: Node): Boolean = {
    var current: Node | Null = node.getParent
    var found = false
    while(current != null && !found) {
      val n = current.nn
      if(doc.isInstance(n) && doc.editableInstances.contains(n) && node.owner.exists(_ eq n)) found = true
      if(doc.isOwned(n)) current = null else current = n.getParent
    }
    found
  }

  // The live tree of the running game, Godot's remote tree.
  private def remoteTree(ui: EditorUi, session: PlaySession): Unit = {
    val gui = ui.gui
    val t = gui.tree[Node]("remote", multiSelect = false, renameOnDoubleClick = false, draggable = false) { t =>
      def walk(node: Node, depth: Int): Unit = {
        val open = t.row(node, node.name, depth, hasChildren = node.children.nonEmpty, defaultOpen = depth < 2,
          icon = iconFor(ui.model.registry, node))
        if(open) node.children.foreach(walk(_, depth + 1))
      }
      walk(session.tree.root, 0)
    }
    if(t.selectionChanged) ui.remoteSelection = t.selection.headOption
    if(ui.remoteSelection.exists(n => n.isFreed || !n.isInsideTree)) ui.remoteSelection = None
  }
}
