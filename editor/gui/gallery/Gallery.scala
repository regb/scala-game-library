package sgl.editor.gui.gallery

import scala.collection.mutable

import sgl.geometry.Vec2
import sgl.render.{Color, Texture2D}
import sgl.editor.gui._

/** A node of the demo scene: what the scene dock shows and edits. */
final class DemoNode(val id: Int, var name: String) {
  val children = mutable.ArrayBuffer.empty[DemoNode]
  var parent: DemoNode = null
  var visible = true

  def add(child: DemoNode): DemoNode = {
    child.parent = this
    children += child
    child
  }

  def isAncestorOf(other: DemoNode): Boolean = {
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
final class GalleryState(shortcuts: Shortcuts) {
  // Commands, with the chords of Godot's editor.
  val save: Command = shortcuts.register("scene.save", "Save Scene", KeyChord.parse("Ctrl+S"))
  val undo: Command = shortcuts.register("edit.undo", "Undo", whileEditingText = false, repeat = true, KeyChord.parse("Ctrl+Z"))
  val redo: Command = shortcuts.register("edit.redo", "Redo", whileEditingText = false, repeat = true, KeyChord.parse("Ctrl+Shift+Z"))
  val play: Command = shortcuts.register("game.play", "Run Project", whileEditingText = true, repeat = false, KeyChord.parse("F5"))
  val delete: Command = shortcuts.register("node.delete", "Delete Nodes", KeyChord.parse("Delete"))

  // The scene: 50 regions of 10 groups of 9 items, about 5,000 rows.
  private var nextId = 0
  private def node(name: String): DemoNode = { nextId += 1; new DemoNode(nextId, name) }
  val root: DemoNode = node("World")
  for(r <- 0 until 50) {
    val region = root.add(node(s"Region$r"))
    for(g <- 0 until 10) {
      val group = region.add(node(s"Group$g"))
      for(i <- 0 until 9) group.add(node(s"Item$i"))
    }
  }
  val byId: mutable.HashMap[Int, DemoNode] = {
    val all = mutable.HashMap.empty[Int, DemoNode]
    def walk(n: DemoNode): Unit = { all(n.id) = n; n.children.foreach(walk) }
    walk(root)
    all
  }
  def newNode(name: String): DemoNode = { val n = node(name); byId(n.id) = n; n }

  val files: Vector[(String, Int)] = Vector(
    "res://" -> 0, "res://scenes" -> 1, "res://scenes/level1.scene" -> 2, "res://scenes/coin.scene" -> 2,
    "res://scenes/player.scene" -> 2, "res://sprites" -> 1, "res://sprites/player.png" -> 2,
    "res://sprites/coin.png" -> 2, "res://sprites/tiles.png" -> 2, "res://scripts" -> 1,
    "res://scripts/Player.scala" -> 2, "res://project.sgl" -> 1
  )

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

  // Where the viewport was clicked, in its own pixels, drawn by the game.
  var marker = Vec2(240f, 135f)
  var viewportMouse = Vec2(0f, 0f)
  var viewportHovered = false
  var viewportEvents = 0

  val output: mutable.ArrayBuffer[String] = mutable.ArrayBuffer("SGL editor GUI gallery", "Every widget of the toolkit, docked as in Godot.")
  def log(line: String): Unit = {
    output += line
    if(output.length > 200) output.remove(0)
  }

  // Dialogs to open, from buttons in panels; they are declared at the top.
  var wantMessage = false
  var wantPrompt = false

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
object Gallery {
  private val StatusHeight = 24f

  def ui(gui: Gui, state: GalleryState, viewportTexture: Texture2D): Unit = {
    shortcuts(gui, state)
    menuBar(gui, state)
    toolbar(gui, state)

    val rest = gui.remaining
    val docks = Box(rest.x, rest.y, rest.width, (rest.height - StatusHeight).max(0f))
    gui.dockSpace("main", docks, DockNode.Godot) { dock =>
      state.panelBoxes.clear()
      DockNode.panels(dock.layout).foreach(name => dock.panelBox(name).foreach(state.panelBoxes(name) = _))
      dock.panel("Scene")(sceneDock(gui, state))
      dock.panel("Import")(importDock(gui, state))
      dock.panel("FileSystem")(fileDock(gui, state))
      dock.panel("Main")(mainScreen(gui, state, viewportTexture))
      dock.panel("Output")(outputPanel(gui, state))
      dock.panel("Debugger")(gui.padded(gui.theme.metrics.padding)(gui.label("No errors.", gui.theme.colors.success)))
      dock.panel("Inspector")(inspector(gui, state))
      dock.panel("Node")(nodeDock(gui))
      dock.panel("History")(historyDock(gui, state))
    }

    gui.area(Box(rest.x, docks.bottom, rest.width, StatusHeight)) {
      gui.horizontal(StatusHeight) {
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

  private def shortcuts(gui: Gui, state: GalleryState): Unit = {
    val s = gui.shortcuts
    if(s.pressed(state.save)) {
      state.scenes(state.currentScene) = state.scenes(state.currentScene)._1 -> false
      state.log(s"Saved ${state.scenes(state.currentScene)._1}")
    }
    if(s.pressed(state.undo)) state.log("Undo")
    if(s.pressed(state.redo)) state.log("Redo")
    if(s.pressed(state.play)) {
      state.playing = true
      state.log("Running the project")
    }
    if(s.pressed(state.delete)) deleteSelection(state)
  }

  private def deleteSelection(state: GalleryState): Unit = {
    state.sceneSelection.flatMap(state.byId.get).foreach { n =>
      if(n.parent != null) {
        n.parent.children -= n
        state.log(s"Deleted ${n.name}")
      }
    }
  }

  private def menuBar(gui: Gui, state: GalleryState): Unit =
    gui.menuBar() { bar =>
      bar.menu("Scene") { m =>
        if(m.item("New Scene", "Ctrl+N")) state.log("New scene")
        if(m.item("Open Scene...", "Ctrl+O")) state.log("Open scene")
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
        if(m.item("About SGL")) state.wantMessage = true
      }
    }

  private def toolbar(gui: Gui, state: GalleryState): Unit =
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      if(gui.toolButton("2D", selected = true)) state.log("2D")
      if(gui.toolButton("Script")) state.log("Script")
      gui.separator()
      if(gui.toolButton("Play", selected = state.playing && !state.paused)) gui.shortcuts.trigger(state.play)
      gui.tooltip("Run the project (F5)")
      if(gui.toolButton("Pause", selected = state.paused, enabled = state.playing)) state.paused = !state.paused
      if(gui.toolButton("Stop", enabled = state.playing)) {
        state.playing = false
        state.paused = false
        state.log("Stopped")
      }
      gui.separator()
      state.snap = gui.toggleButton("Snap", state.snap)
      gui.tooltip("Snap to the grid")
    }

  // The scene dock: a tree of about 5,000 nodes.
  private def sceneDock(gui: Gui, state: GalleryState): Unit = {
    gui.horizontal() {
      if(gui.toolButton("+")) {
        val parent = state.sceneSelection.headOption.flatMap(state.byId.get).getOrElse(state.root)
        parent.add(state.newNode("Node2D"))
      }
      gui.tooltip("Add a child node")
      if(gui.toolButton("Delete")) deleteSelection(state)
    }
    val t = gui.tree[Int]("scene") { t =>
      def walk(n: DemoNode, depth: Int): Unit = {
        val open = t.row(n.id, n.name, depth, hasChildren = n.children.nonEmpty, defaultOpen = true,
          color = if(n.visible) null else gui.theme.colors.textDisabled)
        if(t.button("V", "Toggle visibility", on = n.visible)) n.visible = !n.visible
        if(open) n.children.foreach(walk(_, depth + 1))
      }
      walk(state.root, 0)
    }
    state.sceneSelection = t.selection
    t.renamed.foreach { (id, name) =>
      state.byId.get(id).foreach(_.name = name)
      state.log(s"Renamed to $name")
    }
    t.activated.foreach(id => state.log(s"Activated ${state.byId(id).name}"))
    t.dropped.foreach(drop => reparent(state, drop))
    if(t.contextRequested.nonEmpty) gui.openPopup("scene menu")
    gui.popupMenu("scene menu") { m =>
      if(m.item("Rename", "F2")) t.cursor.foreach(t.startRename)
      if(m.item("Add Child Node", "Ctrl+A")) t.cursor.flatMap(state.byId.get).foreach(_.add(state.newNode("Node2D")))
      m.separator()
      m.item(state.delete)
    }
  }

  private def reparent(state: GalleryState, drop: TreeDrop[Int]): Unit = {
    val moved = drop.keys.flatMap(state.byId.get).filter(_.parent != null)
    val target = drop.target.flatMap(state.byId.get).getOrElse(state.root)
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

  private def importDock(gui: Gui, state: GalleryState): Unit =
    gui.padded(gui.theme.metrics.padding) {
      gui.label(state.texturePath, bold = true)
      gui.label("Import As: Texture2D", gui.theme.colors.textDim)
      gui.checkbox("Filter", true)
      gui.checkbox("Mipmaps", false, enabled = false)
      if(gui.button("Reimport")) state.log(s"Reimported ${state.texturePath}")
    }

  // The file dock: a tree of paths that opens files instead of renaming them.
  private def fileDock(gui: Gui, state: GalleryState): Unit = {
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
          val open = t.row(path, name, depth, hasChildren = folder, defaultOpen = true,
            color = if(folder) gui.theme.colors.textDim else null)
          if(folder && !open) hiddenBelow = depth
        }
        i += 1
      }
    }
    t.activated.foreach(path => state.log(s"Open $path"))
  }

  private def mainScreen(gui: Gui, state: GalleryState, texture: Texture2D): Unit = {
    val bar = gui.tabBar("scenes", state.currentScene) { b =>
      state.scenes.foreach((name, dirty) => b.tab(name, dirty = dirty))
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

  private def outputPanel(gui: Gui, state: GalleryState): Unit =
    gui.scrollArea("output") {
      gui.padded(gui.theme.metrics.padding) {
        state.output.zipWithIndex.foreach { (line, i) =>
          gui.withId(i)(gui.statusText(line, if(i == 0) gui.theme.colors.accent else null))
        }
      }
    }

  private def inspector(gui: Gui, state: GalleryState): Unit = {
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      gui.label(state.nodeName, bold = true)
    }
    gui.scrollArea("inspector") {
      gui.padded(gui.theme.metrics.spacing)(inspectorContent(gui, state))
    }
  }

  private def inspectorContent(gui: Gui, state: GalleryState): Unit = {
    gui.category("Sprite2D", gui.theme.colors.accent)
    gui.propertyGrid("sprite") { g =>
      g.property("Texture", "The image it shows") {
        state.texturePath = gui.textField("value", state.texturePath, live = false)
      }
      g.property("Speed", "A property of the script") {
        state.speed = gui.floatField("value", state.speed, step = 1f, min = 0f, max = 400f)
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
      gui.label("Signals", bold = true)
      gui.label("  ready()", gui.theme.colors.textDim)
      gui.label("  tree_entered()", gui.theme.colors.textDim)
      gui.label("  visibility_changed()", gui.theme.colors.textDim)
    }

  private def historyDock(gui: Gui, state: GalleryState): Unit =
    gui.padded(gui.theme.metrics.padding) {
      gui.label("Dialogs", bold = true)
      if(gui.button("Message...")) state.wantMessage = true
      if(gui.button("Rename Prompt...")) state.wantPrompt = true
    }

  private def dialogs(gui: Gui, state: GalleryState): Unit = {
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
