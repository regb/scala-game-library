// A copy of editor/gui/gallery/Gallery.scala (the gallery is not a dependency
// of this test target), for QaGuiPerfSuite to measure an editor-like frame.
package sgl.editor.gui

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.{Color, Texture2D}

/** A node of the demo scene: what the scene dock shows and edits. */
final class QaDemoNode(val id: Int, var name: String, val kind: String = "Node2D") {
  val children = mutable.ArrayBuffer.empty[QaDemoNode]
  var parent: QaDemoNode = null
  var visible = true
  /** The glyph of its type, as Godot shows it in the scene dock. */
  val icon: Icon = Icon.forClass(kind)

  def add(child: QaDemoNode): QaDemoNode = {
    child.parent = this
    children += child
    child
  }

  def isAncestorOf(other: QaDemoNode): Boolean = {
    var p = other.parent
    var found = false
    while(p != null && !found) {
      found = p eq this
      p = p.parent
    }
    found
  }
}

/** Everything the gallery edits, kept from frame to frame as an application
  * keeps its model: the toolkit keeps only what belongs to the interface.
  */
final class QaGalleryState(shortcuts: Shortcuts) {
  // Commands, with the chords of Godot's editor.
  val save: Command = shortcuts.register("scene.save", "Save Scene", KeyChord.parse("Ctrl+S"))
  val undo: Command = shortcuts.register("edit.undo", "Undo", whileEditingText = false, repeat = true, KeyChord.parse("Ctrl+Z"))
  val redo: Command = shortcuts.register("edit.redo", "Redo", whileEditingText = false, repeat = true, KeyChord.parse("Ctrl+Shift+Z"))
  val play: Command = shortcuts.register("game.play", "Run Project", whileEditingText = true, repeat = false, KeyChord.parse("F5"))
  val delete: Command = shortcuts.register("node.delete", "Delete Nodes", KeyChord.parse("Delete"))

  // The scene: 50 regions of 10 groups of 9 items, about 5,000 rows, of the
  // common types of Godot.
  private var nextId = 0
  private def node(name: String, kind: String): QaDemoNode = { nextId += 1; new QaDemoNode(nextId, name, kind) }
  private val itemKinds = Vector("Sprite2D", "AnimatedSprite2D", "CollisionShape2D", "Area2D", "Timer",
    "AudioStreamPlayer2D", "Label", "Camera2D", "StaticBody2D")
  val root: QaDemoNode = node("World", "Node2D")
  root.add(node("Player", "CharacterBody2D"))
  root.add(node("HUD", "CanvasLayer")).add(node("Score", "Label"))
  for(r <- 0 until 50) {
    val region = root.add(node(s"Region$r", "Node2D"))
    for(g <- 0 until 10) {
      val group = region.add(node(s"Group$g", "Node"))
      for(i <- 0 until 9) group.add(node(s"Item$i", itemKinds(i)))
    }
  }
  val byId: mutable.HashMap[Int, QaDemoNode] = {
    val all = mutable.HashMap.empty[Int, QaDemoNode]
    def walk(n: QaDemoNode): Unit = { all(n.id) = n; n.children.foreach(walk) }
    walk(root)
    all
  }
  def newNode(name: String): QaDemoNode = { val n = node(name, "Node2D"); byId(n.id) = n; n }

  val files: Vector[(String, Int)] = Vector(
    "res://" -> 0, "res://scenes" -> 1, "res://scenes/level1.scene" -> 2, "res://scenes/coin.scene" -> 2,
    "res://scenes/player.scene" -> 2, "res://sprites" -> 1, "res://sprites/player.png" -> 2,
    "res://sprites/coin.png" -> 2, "res://sprites/tiles.png" -> 2, "res://scripts" -> 1,
    "res://scripts/Player.scala" -> 2, "res://project.sgl" -> 1
  )
  var fileFilter = ""
  var sceneFilter = ""

  // The inspected node.
  var nodeName = "Player"
  var position = Vec2(120f, 64f)
  var rotation = 0f
  var scale = Vec2(1f, 1f)
  var zIndex = 0
  var visible = true
  var opacity = 1f
  var modulate: Color = Color(1f, 1f, 1f, 1f)
  var blend = 0
  val blendModes: Vector[String] = Vector("Mix", "Add", "Subtract", "Multiply")
  var speed = 140f
  var texturePath = "res://sprites/player.png"
  var description = "The hero of the game.\nMoves with the arrows, jumps with Space."

  // The open scenes.
  val scenes: mutable.ArrayBuffer[(String, Boolean)] =
    mutable.ArrayBuffer("level1.scene" -> true, "coin.scene" -> false, "player.scene" -> false)
  var currentScene = 0

  // View settings, from the View menu.
  var showGrid = true
  var snap = false
  var paused = false
  var playing = false
  var maximizeViewport = false
  var tool = 0

  // Where the viewport was clicked, in its own pixels, drawn by the game.
  var marker = Vec2(240f, 135f)
  var viewportMouse = Vec2(0f, 0f)
  var viewportHovered = false
  var viewportEvents = 0

  val output: mutable.ArrayBuffer[String] = mutable.ArrayBuffer("SGL editor GUI gallery", "Every widget of the toolkit, docked as in Godot.",
    "WARNING: a texture is larger than 4096 pixels", "ERROR: res://scripts/Enemy.scala does not compile")
  def log(line: String): Unit = {
    output += line
    if(output.length > 200) output.remove(0)
  }

  // Dialogs to open, from buttons in panels; they are declared at the top.
  var wantMessage = false
  var wantPrompt = false
  /** Shows the panel of icons, for the screenshot test. */
  var showIcons = false

  // Where things were last drawn, for the screenshot test to find them.
  val panelBoxes: mutable.HashMap[String, Box] = mutable.HashMap.empty
  var nameFieldBox: Box = Box.Empty
  var rotationFieldBox: Box = Box.Empty
  var viewportBox: Box = Box.Empty
  var sceneSelection: Vector[Int] = Vector.empty
}

/** The gallery: every widget of the toolkit, in a layout like Godot's editor,
  * for checking them by hand and for the screenshot test.
  */
object QaGalleryCopy {
  private val StatusHeight = 24f

  /** Godot's layout, with a panel of every icon next to the output. */
  val Layout: DockNode = DockNode.Row(0.2f,
    DockNode.Column(0.5f, DockNode.Slot(Vector("Scene", "Import")), DockNode.Slot(Vector("FileSystem"))),
    DockNode.Row(0.75f,
      DockNode.Column(0.68f, DockNode.Slot(Vector("Main"), tabs = false), DockNode.Slot(Vector("Output", "Icons", "Debugger"))),
      DockNode.Slot(Vector("Inspector", "Node", "History"))))

  def ui(gui: Gui, state: QaGalleryState, viewportTexture: Texture2D): Unit = {
    shortcuts(gui, state)
    menuBar(gui, state)
    toolbar(gui, state)

    val rest = gui.remaining
    val docks = Box(rest.x, rest.y, rest.width, (rest.height - StatusHeight * gui.theme.scale).max(0f))
    gui.dockSpace("main", docks, Layout) { dock =>
      if(state.showIcons) {
        dock.show("Icons")
        state.showIcons = false
      }
      state.panelBoxes.clear()
      DockNode.panels(dock.layout).foreach(name => dock.panelBox(name).foreach(state.panelBoxes(name) = _))
      dock.panel("Scene")(sceneDock(gui, state))
      dock.panel("Import")(importDock(gui, state))
      dock.panel("FileSystem")(fileDock(gui, state))
      dock.panel("Main")(mainScreen(gui, state, viewportTexture))
      dock.panel("Output")(outputPanel(gui, state))
      dock.panel("Icons")(iconsPanel(gui))
      dock.panel("Debugger")(gui.padded(gui.theme.metrics.padding)(gui.label(Icon.Check, "No errors.", gui.theme.colors.success)))
      dock.panel("Inspector")(inspector(gui, state))
      dock.panel("Node")(nodeDock(gui))
      dock.panel("History")(historyDock(gui, state))
    }

    gui.area(Box(rest.x, docks.bottom, rest.width, StatusHeight * gui.theme.scale)) {
      gui.horizontal(StatusHeight * gui.theme.scale) {
        gui.space(gui.theme.metrics.padding)
        gui.statusText(s"${state.byId.size} nodes")
        gui.separator()
        gui.statusText(if(state.playing) (if(state.paused) "Paused" else "Running") else "Stopped")
        gui.separator()
        gui.statusText(state.output.last)
      }
    }

    dialogs(gui, state)
  }

  private def shortcuts(gui: Gui, state: QaGalleryState): Unit = {
    val s = gui.shortcuts
    if(s.pressed(state.save)) {
      state.scenes(state.currentScene) = state.scenes(state.currentScene)._1 -> false
      state.log(s"Saved ${state.scenes(state.currentScene)._1}")
    }
    while(s.pressed(state.undo)) state.log("Undo")
    while(s.pressed(state.redo)) state.log("Redo")
    if(s.pressed(state.play)) {
      state.playing = true
      state.log("Running the project")
    }
    if(s.pressed(state.delete)) deleteSelection(state)
  }

  private def deleteSelection(state: QaGalleryState): Unit = {
    state.sceneSelection.flatMap(state.byId.get).foreach { n =>
      if(n.parent != null) {
        n.parent.children -= n
        state.log(s"Deleted ${n.name}")
      }
    }
  }

  private def menuBar(gui: Gui, state: QaGalleryState): Unit =
    gui.menuBar() { bar =>
      bar.menu("Scene") { m =>
        if(m.item(Icon.Scene, "New Scene", "Ctrl+N", enabled = true)) state.log("New scene")
        if(m.item(Icon.Folder, "Open Scene...", "Ctrl+O", enabled = true)) state.log("Open scene")
        m.submenu("Open Recent") { r =>
          state.files.filter(_._1.endsWith(".scene")).foreach { (path, _) =>
            if(r.item(path)) state.log(s"Open $path")
          }
        }
        m.separator()
        m.item(state.save)
        m.item("Save All Scenes", "Ctrl+Shift+Alt+S", enabled = false)
        m.separator()
        if(m.item("Quit", "Ctrl+Q")) state.log("Quit")
      }
      bar.menu("Edit") { m =>
        m.item(state.undo)
        m.item(state.redo)
        m.separator()
        m.item(state.delete)
      }
      bar.menu("View") { m =>
        state.showGrid = m.check("Show Grid", state.showGrid)
        state.snap = m.check("Use Snap", state.snap)
        m.separator()
        state.maximizeViewport = m.check("Maximize Viewport", state.maximizeViewport, enabled = false)
      }
      bar.menu("Help") { m =>
        if(m.item(Icon.Search, "Search Help...", "F1", enabled = true)) state.log("Search help")
        if(m.item("About SGL")) state.wantMessage = true
      }
    }

  private val tools = Vector(Icon.ToolSelect -> "Select Mode (Q)", Icon.ToolMove -> "Move Mode (W)",
    Icon.ToolRotate -> "Rotate Mode (E)", Icon.ToolScale -> "Scale Mode (S)")

  private def toolbar(gui: Gui, state: QaGalleryState): Unit =
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      if(gui.toolButton("2D", selected = true)) state.log("2D")
      if(gui.toolButton(Icon.Script, "Script")) state.log("Script")
      gui.separator()
      var i = 0
      while(i < tools.length) {
        if(gui.withId(i)(gui.toolButton(tools(i)._1, "##tool", state.tool == i, true))) state.tool = i
        gui.tooltip(tools(i)._2)
        i += 1
      }
      gui.separator()
      state.showGrid = gui.toggleButton(Icon.Grid, "##grid", state.showGrid, true)
      gui.tooltip("Show the grid")
      state.snap = gui.toggleButton(Icon.Snap, "Snap", state.snap, true)
      gui.tooltip("Snap to the grid")
      gui.separator()
      if(gui.toolButton(Icon.Play, "##play", state.playing && !state.paused, true)) gui.shortcuts.trigger(state.play)
      gui.tooltip("Run the project (F5)")
      if(gui.toolButton(Icon.Pause, "##pause", state.paused, state.playing)) state.paused = !state.paused
      gui.tooltip("Pause the running project")
      if(gui.toolButton(Icon.Stop, "##stop", false, state.playing)) {
        state.playing = false
        state.paused = false
        state.log("Stopped")
      }
      gui.tooltip("Stop the running project (F8)")
    }

  // The scene dock: a tree of about 5,000 nodes, with the glyphs of their
  // types, filtered by name.
  private def sceneDock(gui: Gui, state: QaGalleryState): Unit = {
    gui.row(Size.Px(28f), Size.Px(28f), Size.Flex()) {
      if(gui.toolButton(Icon.Add, "##add")) {
        val parent = state.sceneSelection.headOption.flatMap(state.byId.get).getOrElse(state.root)
        parent.add(state.newNode("Node2D"))
      }
      gui.tooltip("Add a child node (Ctrl+A)")
      if(gui.toolButton(Icon.Remove, "##delete")) deleteSelection(state)
      gui.tooltip("Delete the selected nodes")
      state.sceneFilter = gui.filterField("filter", state.sceneFilter, "Filter: name")
    }
    val filter = state.sceneFilter
    val t = gui.tree[QaDemoNode]("scene", horizontal = true) { t =>
      def walk(n: QaDemoNode, depth: Int): Unit = {
        val shown = filter.isEmpty || FilterMatch.matches(filter, n.name) || n.children.exists(c => FilterMatch.matches(filter, c.name))
        if(shown) {
          val open = t.row(n, n.name, depth, hasChildren = n.children.nonEmpty, defaultOpen = depth < 2,
            color = if(n.visible) null else gui.theme.colors.textDisabled, icon = n.icon)
          if(t.button("V", "Toggle visibility", on = n.visible, icon = if(n.visible) Icon.Visible else Icon.Hidden)) n.visible = !n.visible
          if(open) n.children.foreach(walk(_, depth + 1))
        }
      }
      walk(state.root, 0)
    }
    if(t.selectionChanged) state.sceneSelection = t.selection.map(_.id)
    t.renamed.foreach { (n, name) =>
      n.name = name
      state.log(s"Renamed to $name")
    }
    t.activated.foreach(n => state.log(s"Activated ${n.name}"))
    t.dropped.foreach(drop => reparent(state, drop))
    if(t.contextRequested.nonEmpty) gui.openPopup("scene menu")
    gui.popupMenu("scene menu") { m =>
      if(m.item("Rename", "F2")) t.cursor.foreach(t.startRename)
      if(m.item(Icon.Add, "Add Child Node", "Ctrl+A", enabled = true)) t.cursor.foreach(_.add(state.newNode("Node2D")))
      m.separator()
      m.item(state.delete)
    }
  }

  private def reparent(state: QaGalleryState, drop: TreeDrop[QaDemoNode]): Unit = {
    val moved = drop.keys.filter(_.parent != null)
    val target = drop.target.getOrElse(state.root)
    if(!moved.exists(n => (n eq target) || n.isAncestorOf(target))) {
      moved.foreach(n => n.parent.children -= n)
      drop.position match {
        case DropPosition.Onto => moved.foreach(target.add)
        case position if target.parent != null =>
          val siblings = target.parent.children
          var at = siblings.indexOf(target) + (if(position == DropPosition.Below) 1 else 0)
          moved.foreach { n =>
            n.parent = target.parent
            siblings.insert(at, n)
            at += 1
          }
        case _ => moved.foreach(target.add)
      }
      state.log(s"Moved ${moved.length} node(s) ${drop.position.toString.toLowerCase} ${target.name}")
    }
  }

  private def importDock(gui: Gui, state: QaGalleryState): Unit =
    gui.padded(gui.theme.metrics.padding) {
      gui.label(Icon.File, state.texturePath)
      gui.label("Import As: Texture2D", gui.theme.colors.textDim)
      gui.checkbox("Filter", true)
      gui.checkbox("Mipmaps", false, enabled = false)
      gui.tooltip("Mipmaps are made for 3D textures only")
      if(gui.button("Reimport")) state.log(s"Reimported ${state.texturePath}")
    }

  // The file dock: a tree of paths that opens files instead of renaming them.
  private def fileDock(gui: Gui, state: QaGalleryState): Unit = {
    gui.padded(gui.theme.metrics.spacing) {
      state.fileFilter = gui.filterField("filter", state.fileFilter, "Filter Files")
    }
    val filter = state.fileFilter
    val t = gui.tree[String]("files", multiSelect = false, renameOnDoubleClick = false) { t =>
      var i = 0
      // Rows in order with their depth; a closed folder hides what is deeper.
      var hiddenBelow = Int.MaxValue
      while(i < state.files.length) {
        val (path, depth) = state.files(i)
        if(depth <= hiddenBelow) {
          hiddenBelow = Int.MaxValue
          val folder = !path.contains('.')
          val name = if(depth == 0) path else path.substring(path.lastIndexOf('/') + 1)
          if(folder || filter.isEmpty || FilterMatch.matches(filter, name)) {
            val icon = if(folder) Icon.Folder else if(name.endsWith(".scene")) Icon.Scene else if(name.endsWith(".scala")) Icon.Script else Icon.File
            val open = t.row(path, name, depth, hasChildren = folder, defaultOpen = true,
              color = if(folder) gui.theme.colors.textDim else null, icon = icon)
            if(folder && !open) hiddenBelow = depth
          }
        }
        i += 1
      }
    }
    t.activated.foreach(path => state.log(s"Open $path"))
  }

  private def mainScreen(gui: Gui, state: QaGalleryState, texture: Texture2D): Unit = {
    val bar = gui.tabBar("scenes", state.currentScene) { b =>
      state.scenes.foreach((name, dirty) => b.tab(Icon.Scene, name, dirty, true))
    }
    state.currentScene = bar.selected
    bar.moved.foreach { (from, to) =>
      val s = state.scenes.remove(from)
      state.scenes.insert(to, s)
    }
    if(bar.closeRequested >= 0 && state.scenes.length > 1) {
      state.log(s"Closed ${state.scenes(bar.closeRequested)._1}")
      state.scenes.remove(bar.closeRequested)
      state.currentScene = state.currentScene.min(state.scenes.length - 1)
    }
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      val mouse =
        if(state.viewportHovered) f"Mouse ${state.viewportMouse.x}%.0f, ${state.viewportMouse.y}%.0f" else "Mouse outside"
      gui.statusText(s"$mouse  events ${state.viewportEvents}")
    }
    val area = gui.viewport("viewport", texture)
    state.viewportBox = area.bounds
    state.viewportMouse = area.mouse
    state.viewportHovered = area.hovered
    state.viewportEvents += area.events.length
    area.events.foreach {
      case GuiEvent.MouseButton(_, true, p) if area.width > 0f && area.height > 0f =>
        // The game draws 480x270 pixels, stretched over the viewport.
        state.marker = Vec2(p.x / area.width * 480f, p.y / area.height * 270f)
      case _ => ()
    }
    area.drop.foreach(payload => state.log(s"Dropped on the viewport: $payload"))
  }

  // The output: a view of lines, selected and copied, warnings and errors in
  // their colors.
  private def outputPanel(gui: Gui, state: QaGalleryState): Unit = {
    val colors = gui.theme.colors
    gui.textView("output", state.output, lineColor = i => {
      val line = state.output(i)
      if(line.startsWith("ERROR")) colors.error else if(line.startsWith("WARNING")) colors.warning else if(i == 0) colors.accent else null
    })
  }

  // Every icon of the toolkit, named by its tooltip.
  private def iconsPanel(gui: Gui): Unit =
    gui.scrollArea("icons") {
      gui.padded(gui.theme.metrics.padding) {
        val perRow = ((gui.remaining.width / (gui.theme.metrics.rowHeight * 1.2f)).toInt).max(1)
        var i = 0
        while(i < Icon.all.length) {
          gui.withId(i) {
            gui.horizontal(gui.theme.metrics.rowHeight * 1.1f) {
              var k = 0
              while(k < perRow && i + k < Icon.all.length) {
                val icon = Icon.all(i + k)
                gui.withId(k) {
                  gui.toolButton(icon, "##icon")
                  gui.tooltip(icon.name)
                }
                k += 1
              }
            }
          }
          i += perRow
        }
      }
    }

  private def inspector(gui: Gui, state: QaGalleryState): Unit = {
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      gui.label(Icon.CharacterBody2D, state.nodeName)
    }
    gui.scrollArea("inspector") {
      gui.padded(gui.theme.metrics.spacing)(inspectorContent(gui, state))
    }
  }

  private def inspectorContent(gui: Gui, state: QaGalleryState): Unit = {
    gui.category(Icon.Sprite2D, "Sprite2D", gui.theme.colors.accent)
    gui.propertyGrid("sprite") { g =>
      g.property("Texture", "The image it shows") {
        state.texturePath = gui.textField("value", state.texturePath, live = false)
      }
      g.property("Speed", "A property of the script") {
        state.speed = gui.floatField("value", state.speed, step = 1f, min = 0f, max = 400f)
      }
      g.property("Description", "A text of several lines") {
        state.description = gui.textArea("value", state.description, height = gui.theme.metrics.textLineHeight * 3 + 8f * gui.theme.scale,
          live = false)
      }
    }
    if(gui.header("Node2D")) {
      gui.propertyGrid("node2d") { g =>
        g.property("Name") {
          state.nodeName = gui.textField("value", state.nodeName, hint = "Name", live = false)
          state.nameFieldBox = gui.lastItem.box
          if(gui.lastItem.committed) state.log(s"Name set to ${state.nodeName}")
        }
        g.property("Position") { state.position = gui.vec2Field("value", state.position, step = 0.01f) }
        g.property("Rotation") {
          state.rotation = gui.floatField("value", state.rotation, step = 0.1f, suffix = "°")
          state.rotationFieldBox = gui.lastItem.box
          if(gui.lastItem.committed) state.log(f"Rotation set to ${state.rotation}%.1f")
        }
        g.property("Scale") { state.scale = gui.vec2Field("value", state.scale, step = 0.01f) }
      }
    }
    if(gui.header("CanvasItem")) {
      gui.propertyGrid("canvas") { g =>
        g.property("Visible") { state.visible = gui.checkbox("On", state.visible) }
        g.property("Opacity") { state.opacity = gui.slider("value", state.opacity, 0f, 1f) }
        g.property("Modulate") { state.modulate = gui.colorField("value", state.modulate) }
        g.property("Z Index") { state.zIndex = gui.intField("value", state.zIndex, min = -4096, max = 4096) }
        g.property("Blend Mode") { state.blend = gui.dropdown("value", state.blend, state.blendModes) }
      }
    }
    if(gui.header("Script", defaultOpen = false)) {
      gui.paragraph("Scripts are compiled Scala classes: a change to one means a rebuild and a restart of the editor.")
    }
  }

  private def nodeDock(gui: Gui): Unit =
    gui.padded(gui.theme.metrics.padding) {
      gui.label(Icon.Signal, "Signals")
      gui.label("  ready()", gui.theme.colors.textDim)
      gui.label("  tree_entered()", gui.theme.colors.textDim)
      gui.label("  visibility_changed()", gui.theme.colors.textDim)
    }

  private def historyDock(gui: Gui, state: QaGalleryState): Unit =
    gui.padded(gui.theme.metrics.padding) {
      gui.label(Icon.Undo, "Dialogs")
      if(gui.button("Message...")) state.wantMessage = true
      if(gui.button("Rename Prompt...")) state.wantPrompt = true
      gui.button(Icon.Remove, "Clear History", false)
      gui.tooltip("Nothing to clear")
    }

  private def dialogs(gui: Gui, state: QaGalleryState): Unit = {
    if(state.wantMessage) {
      gui.openModal("about")
      state.wantMessage = false
    }
    if(state.wantPrompt) {
      gui.openPrompt("rename", state.nodeName)
      state.wantPrompt = false
    }
    gui.messageDialog("about", "About SGL",
      "SGL is a cross-platform Scala game library. This gallery shows the widgets of its editor toolkit.",
      "OK", "Cancel") match {
      case 0 => state.log("About: OK")
      case 1 => state.log("About: Cancel")
      case _ => ()
    }
    gui.promptDialog("rename", "Rename Node", "The new name of the node:") match {
      case PromptResult.Accepted(text) =>
        state.nodeName = text
        state.log(s"Renamed to $text")
      case PromptResult.Cancelled => state.log("Rename cancelled")
      case _ => ()
    }
  }
}
