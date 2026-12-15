package sgl.editor.ui

import java.nio.file.Path

import scala.collection.mutable

import sgl.editor.code.{BuildState, GameCode, ReloadReport}
import sgl.editor.gui._
import sgl.editor.model._
import sgl.engine.scenetree.{Json, Node, NodeType, SourceLocation}
import sgl.geometry.Vec2
import sgl.render.Texture2D

/** What the interface needs from the program around it: the textures the
  * viewports show, running the game, quitting. The editor app provides it
  * with OpenGL; the interface never touches a renderer.
  */
trait EditorHost {
  /** What the 2D viewport shows: the edited scene, drawn by the host with
    * [[ViewportPanel.paint]]. Null before there is one.
    */
  def editTexture: Texture2D

  /** What the Game view shows: the running game. Null when none runs. */
  def gameTexture: Texture2D

  /** Runs a scene in a new tree, Run Project and Run Current Scene. */
  def runScene(path: String): Unit

  def quit(): Unit
}

/** The main screens: the 2D editor, the source of the game's code (read
  * only), and the game embedded, Godot 4.4's 2D, Script and Game.
  */
enum Workspace {
  case Editor2D, Script, Game
}

/** What the Script screen shows: a source file of the game, read only, at a
  * line, read again when it changes on disk.
  */
final class ScriptView {
  /** The file, None before one is opened. */
  var file: Option[Path] = None
  /** As it is shown, relative to the workspace. */
  var shown: String = ""
  /** The line to show, from 1. */
  var line: Int = 1
  var lines: Vector[String] = Vector.empty
  var stamp: (Long, Long) = (-1L, -1L)
  /** Why the file cannot be shown, if it cannot. */
  var error: Option[String] = None
  /** The line to scroll to in the next frame, from 0, -1 for none. */
  var scrollTo: Int = -1
}

/** The editor's interface: Godot's window, made of the toolkit's widgets
  * over an [[EditorModel]]. It keeps what belongs to the interface (the
  * tool, the cameras, the dialogs open); everything else is in the model,
  * and every change goes through its commands.
  *
  * @param code the game's code: its sources, the Build button, loading it
  *   again. By default, the code linked into the editor, which cannot be
  *   built.
  */
final class EditorUi(val gui: Gui, val model: EditorModel, val host: EditorHost, val code: GameCode) {

  def this(gui: Gui, model: EditorModel, host: EditorHost) = this(gui, model, host, GameCode.linked(model))

  // ---------------------------------------------------------------------------
  // Commands and their chords, as in Godot.

  private val s = gui.shortcuts
  private def chord(text: String): KeyChord = KeyChord.parse(text)

  val newScene: Command = s.register("scene.new", "New Scene", chord("Ctrl+N"))
  val openScene: Command = s.register("scene.open", "Open Scene...", chord("Ctrl+O"))
  val saveScene: Command = s.register("scene.save", "Save Scene", whileEditingText = true, repeat = false, chord("Ctrl+S"))
  val saveSceneAs: Command = s.register("scene.save_as", "Save Scene As...", chord("Ctrl+Shift+S"))
  val saveAll: Command = s.register("scene.save_all", "Save All Scenes", chord("Ctrl+Shift+Alt+S"))
  val closeScene: Command = s.register("scene.close", "Close Scene", chord("Ctrl+Shift+W"))
  val quitEditor: Command = s.register("editor.quit", "Quit", chord("Ctrl+Q"))
  val undo: Command = s.register("edit.undo", "Undo", whileEditingText = false, repeat = true, chord("Ctrl+Z"))
  val redo: Command = s.register("edit.redo", "Redo", whileEditingText = false, repeat = true, chord("Ctrl+Shift+Z"), chord("Ctrl+Y"))
  val runProject: Command = s.register("game.run", "Run Project", whileEditingText = true, repeat = false, chord("F5"))
  val runCurrent: Command = s.register("game.run_current", "Run Current Scene", whileEditingText = true, repeat = false, chord("F6"))
  val pauseGame: Command = s.register("game.pause", "Pause Running Project", whileEditingText = true, repeat = false, chord("F7"))
  val stopGame: Command = s.register("game.stop", "Stop Running Project", whileEditingText = true, repeat = false, chord("F8"))
  val stepGame: Command = s.register("game.step", "Next Frame", whileEditingText = true, repeat = true, chord("F9"))
  val addNode: Command = s.register("node.add", "Add Child Node...", chord("Ctrl+A"))
  val instanceScene: Command = s.register("node.instance", "Instantiate Child Scene...", chord("Ctrl+Shift+A"))
  val duplicate: Command = s.register("node.duplicate", "Duplicate", chord("Ctrl+D"))
  val deleteNodes: Command = s.register("node.delete", "Delete", chord("Delete"))
  val moveUp: Command = s.register("node.move_up", "Move Up", chord("Ctrl+Up"))
  val moveDown: Command = s.register("node.move_down", "Move Down", chord("Ctrl+Down"))
  val buildCode: Command = s.register("code.build", "Build", whileEditingText = true, repeat = false, chord("Alt+B"))

  // ---------------------------------------------------------------------------
  // The state of the interface.

  var workspace: Workspace = Workspace.Editor2D
  /** The mouse in the 2D viewport. */
  val viewport: ViewportState = new ViewportState
  var tool: Tool2D = Tool2D.Select
  var snap: Boolean = false
  var showGrid: Boolean = true
  val gridStep: Float = 8f

  /** What the Script screen shows. */
  val script: ScriptView = new ScriptView

  /** The time in seconds, for builds and the watch on the game's jars. */
  var clock: () => Double = () => java.lang.System.nanoTime() / 1e9

  /** A scene to run once the build started by Play is done. */
  var pendingRun: Option[String] = None

  /** Shows the running tree in the Scene dock, Godot's "Remote". */
  var remote: Boolean = false
  /** The node of the running game shown in the inspector. */
  var remoteSelection: Option[Node] = None

  /** The instances of the current scene whose own nodes the Scene dock
    * shows, Godot's "Editable Children": see [[SceneDocument.editableInstances]].
    */
  def editableChildren: mutable.Set[Node] = current.map(_.editableInstances).getOrElse(mutable.Set.empty)

  /** The panel the user clicked in last, which has the keyboard: the
    * commands of the Scene dock (Delete, Duplicate, Move Up and Down) work
    * only while it is the Scene dock or the 2D viewport ("Main" in the 2D
    * screen). While the running game has the keyboard (Game screen), keys
    * are the game's, but for the run commands (F5 to F9) and saving.
    */
  var focusPanel: String = "Scene"

  private val cameras = mutable.HashMap.empty[SceneDocument, ViewCamera]
  private val framed = mutable.Set.empty[SceneDocument]
  /** Views restored from the session, by path, used when a scene is shown. */
  val restoredViews: mutable.HashMap[String, ViewState] = mutable.HashMap.empty

  def camera(doc: SceneDocument): ViewCamera = cameras.getOrElseUpdate(doc, {
    val c = new ViewCamera()
    restoredViews.get(doc.path) match {
      case Some(v) => c.restore(v); framed += doc
      case None => ()
    }
    c
  })

  /** Frames the game's viewport the first time a scene is shown. */
  private[ui] def frameFirstTime(doc: SceneDocument, size: Vec2): Unit =
    if(!framed.contains(doc) && size.x > 0f && size.y > 0f) {
      framed += doc
      camera(doc).frame(sgl.engine.scenetree.Rect2(Vec2(0, 0), model.viewportSize), size)
    }

  /** Where the viewports were drawn in the last frame, for the host to size
    * its targets, and for tests to click in.
    */
  var editBox: Box = Box.Empty
  var gameBox: Box = Box.Empty
  val panelBoxes: mutable.HashMap[String, Box] = mutable.HashMap.empty
  /** The box of each property editor of the inspector, by property name. */
  val propertyBoxes: mutable.HashMap[String, Box] = mutable.HashMap.empty
  /** Where each row of the Scene dock is, by node. */
  val sceneRows: mutable.LinkedHashMap[Node, Box] = mutable.LinkedHashMap.empty
  /** Where each file row of the FileSystem dock is, by path. */
  val fileRows: mutable.LinkedHashMap[String, Box] = mutable.LinkedHashMap.empty

  // Dialogs to open at the end of the frame, and what they act on.
  private[ui] var wantCreateNode = false
  private[ui] var createAsRoot = false
  private[ui] var wantInstance = false
  private[ui] var wantOpen = false
  private[ui] var wantSaveAs: Option[SceneDocument] = None
  private[ui] var wantClose: Option[SceneDocument] = None
  private[ui] var closeAfterSave: Option[SceneDocument] = None
  private[ui] var wantQuit = false
  private[ui] var wantConnect: Option[(Node, String)] = None
  private[ui] var wantNewSceneFile: Option[String] = None
  private[ui] var wantRenameFile: Option[String] = None
  private[ui] var wantDeleteFile: Option[String] = None
  private[ui] val dialogs = new Dialogs.State
  private[ui] var saveAsTarget: Option[SceneDocument] = None
  private[ui] var closeTarget: Option[SceneDocument] = None
  private[ui] var fileTarget = ""
  private[ui] var groupName = ""
  private[ui] var filePollTime = -10.0
  private[ui] var fileMenuPath = ""
  private[ui] var fileList: Vector[String] = Vector.empty
  private[ui] var sceneFilter = ""
  private[ui] var overwriteTarget: Option[(SceneDocument, String)] = None
  private[ui] var wantDelete: Option[(SceneDocument, Vector[Node])] = None
  /** Asks whether to restore the unsaved changes kept when the editor ended. */
  var wantRecovery = false
  /** Opens Editor Settings. */
  var wantSettings = false
  private[ui] var deleteTarget: Option[(SceneDocument, Vector[Node])] = None
  private[ui] var alerts: Vector[String] = Vector.empty
  /** The filter of the Output panel, and the levels it shows. */
  var outputFilter: String = ""
  var outputLevels: Set[LogLevel] = LogLevel.values.toSet

  /** The tab of the Node dock: 0 for Signals, 1 for Groups. */
  var nodeTab: Int = 0
  /** A file for the FileSystem dock to select, "Show in FileSystem". */
  var revealFile: Option[String] = None
  /** Where the Pick button of a NodePath was drawn, and the rows of its
    * popup, for tests to click.
    */
  var pickNodeBox: Box = Box.Empty
  val pickRows: mutable.LinkedHashMap[Node, Box] = mutable.LinkedHashMap.empty
  private[ui] var gameViewportId = 0L

  def say(text: String): Unit = model.log.info(text)
  def warn(text: String): Unit = model.log.warning(text)

  /** Reports an error of an edit, in the Output panel as Godot does; one
    * that refuses to change another scene's nodes in a dialog too, as
    * Godot's "Can't operate on nodes from a foreign scene!".
    */
  def report(result: Either[String, Any]): Unit = result.left.foreach { message =>
    warn(message)
    if(message.startsWith("Can't operate")) alert(message)
  }

  /** Shows a message in a dialog with OK, Godot's `AcceptDialog`. */
  def alert(message: String): Unit = alerts :+= message

  // ---------------------------------------------------------------------------
  // The frame.

  private val StatusHeight = 24f
  val DockLabel = "docks"

  /** The layout of Godot's docks: Scene over FileSystem on the left, the
    * main screen over the bottom panel, Inspector and Node on the right.
    */
  val defaultLayout: DockNode = DockNode.Row(0.2f,
    DockNode.Column(0.52f, DockNode.Slot(Vector("Scene")), DockNode.Slot(Vector("FileSystem"))),
    DockNode.Row(0.72f,
      DockNode.Column(0.76f, DockNode.Slot(Vector("Main"), tabs = false), DockNode.Slot(Vector("Output"))),
      DockNode.Slot(Vector("Inspector", "Node"))))

  /** The whole interface, in a frame of the toolkit. */
  def ui(): Unit = {
    codeFrame()
    trackFocus()
    shortcuts()
    TopBar.draw(this)
    val rest = gui.remaining
    val docks = Box(rest.x, rest.y, rest.width, (rest.height - StatusHeight).max(0f))
    gui.dockSpace(DockLabel, docks, defaultLayout) { dock =>
      panelBoxes.clear()
      DockNode.panels(dock.layout).foreach(name => dock.panelBox(name).foreach(panelBoxes(name) = _))
      dock.panel("Scene")(SceneDock.draw(this))
      dock.panel("FileSystem")(FileSystemDock.draw(this))
      dock.panel("Main")(MainScreen.draw(this))
      dock.panel("Output")(OutputPanel.draw(this))
      dock.panel("Inspector")(InspectorPanel.draw(this))
      dock.panel("Node")(NodePanel.draw(this))
    }
    statusBar(Box(rest.x, docks.bottom, rest.width, StatusHeight))
    Dialogs.draw(this)
  }

  private def statusBar(box: Box): Unit = gui.area(box) {
    gui.horizontal(StatusHeight) {
      gui.space(gui.theme.metrics.padding)
      val state = model.play.session match {
        case None => "Stopped"
        case Some(s) if s.error.isDefined => "Stopped on an error"
        case Some(s) if s.paused => "Paused"
        case Some(_) => "Running"
      }
      gui.statusText(state)
      gui.separator()
      code.buildState match {
        case BuildState.Running(_, _) =>
          gui.statusText(if(code.buildProgress.isEmpty) "Building..." else s"Building: ${code.buildProgress}", gui.theme.colors.warning)
          gui.separator()
        case _ => ()
      }
      model.log.last.foreach { line =>
        gui.statusText(line.text, if(line.level == LogLevel.Error) gui.theme.colors.error else null)
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Commands.

  def current: Option[SceneDocument] = model.current

  /** The nodes the commands of the scene dock act on. */
  def selection: Vector[Node] = current.map(_.selection).getOrElse(Vector.empty)

  // The panel of the last press of a button, from where panels were drawn
  // in the frame before; a press outside of them (menus, the top bar)
  // changes nothing.
  private def trackFocus(): Unit = {
    val buttons = Seq(sgl.Input.MouseButtons.Left, sgl.Input.MouseButtons.Right, sgl.Input.MouseButtons.Middle)
    buttons.find(b => gui.wasMousePressed(b)).foreach { b =>
      if(!gui.modalOpen) {
        val at = gui.pressPosition(b)
        panelBoxes.collectFirst { case (name, box) if box.contains(at) => name }.foreach(focusPanel = _)
      }
    }
  }

  /** Whether the keys of the Scene dock's commands are for it: the Scene
    * dock or the 2D viewport was clicked last.
    */
  def sceneHasFocus: Boolean = focusPanel == "Scene" || (focusPanel == "Main" && workspace == Workspace.Editor2D)

  /** Whether the running game, in the Game screen, has the keyboard. */
  def gameHasFocus: Boolean = workspace == Workspace.Game && gameViewportId != 0L && gui.isFocused(gameViewportId)

  private def shortcuts(): Unit = {
    if(s.pressed(newScene)) { model.newScene(); workspace = Workspace.Editor2D }
    if(s.pressed(openScene)) wantOpen = true
    if(s.pressed(saveScene)) current.foreach(save)
    if(s.pressed(saveSceneAs)) current.foreach(d => wantSaveAs = Some(d))
    if(s.pressed(saveAll)) saveEverything()
    if(s.pressed(closeScene)) current.foreach(requestClose)
    if(s.pressed(quitEditor)) requestQuit()
    // The game has the keyboard: these keys were its own (the toolkit gives
    // them to it); a menu or a button still runs them.
    // Undo during a drag in the viewport cancels the drag first, as Godot:
    // its live values would be taken for the state before it.
    if(s.isPending(undo) || s.isPending(redo)) cancelDrag()
    while(s.pressed(undo)) model.undo()
    while(s.pressed(redo)) model.redo()
    if(s.pressed(runProject)) run(model.mainScene)
    if(s.pressed(runCurrent)) current.foreach { d =>
      if(d.path.isEmpty) warn("Save the scene before running it") else run(d.path)
    }
    if(s.pressed(buildCode)) build()
    if(s.pressed(pauseGame)) model.play.togglePause()
    if(s.pressed(stopGame)) stop()
    while(s.pressed(stepGame)) model.play.session.foreach { session =>
      session.paused = true
      session.step(1f / 60f)
    }
    if(s.pressed(addNode)) openCreateNode()
    if(s.pressed(instanceScene)) if(current.exists(_.root.isDefined)) wantInstance = true
    // The commands of the Scene dock, for the Scene dock and the viewport.
    val sceneKeys = sceneHasFocus
    if(s.pressed(duplicate) && sceneKeys) current.foreach(d => report(SceneEdits.duplicate(d, d.selection)))
    if(s.pressed(deleteNodes) && sceneKeys) current.foreach(d => if(d.selection.nonEmpty) requestDelete(d, d.selection))
    if(s.pressed(moveUp) && sceneKeys) current.foreach(d => d.selection.headOption.foreach(n => report(SceneEdits.moveBy(d, n, -1))))
    if(s.pressed(moveDown) && sceneKeys) current.foreach(d => d.selection.headOption.foreach(n => report(SceneEdits.moveBy(d, n, 1))))
  }

  /** What Create New Node is opened for. */
  private[ui] var createMode: CreateMode = CreateMode.Add

  /** Nodes copied or cut, Godot's clipboard of the Scene dock. */
  var nodeClipboard: Vector[Node] = Vector.empty
  private[ui] var saveBranchTarget: Option[(SceneDocument, Node)] = None

  def copyNodes(doc: SceneDocument): Unit =
    SceneEdits.copy(doc, doc.selection) match {
      case Right(copies) => nodeClipboard = copies
      case Left(e) => warn(e)
    }

  def cutNodes(doc: SceneDocument): Unit = {
    val sel = doc.selection
    SceneEdits.copy(doc, sel) match {
      case Right(copies) =>
        SceneEdits.remove(doc, sel) match {
          case Right(_) => nodeClipboard = copies
          case left => report(left)
        }
      case Left(e) => warn(e)
    }
  }

  /** Pastes under the selected node, the root if none, as Godot. */
  def pasteNodes(doc: SceneDocument): Unit =
    report(SceneEdits.paste(doc, nodeClipboard, doc.selection.headOption.filter(_ => doc.selection.size == 1).orElse(doc.root)))

  /** Copies the path of the selected node from the root, Godot's "Copy Node
    * Path".
    */
  def copyNodePath(doc: SceneDocument): Unit = doc.selection.headOption.foreach { n =>
    val path = doc.pathOf(n)
    gui.clipboard.copyText(path)
    say(s"Copied the path $path")
  }

  /** Create New Node, for Change Type of a node. */
  def openChangeType(node: Node): Unit = { createMode = CreateMode.ChangeType(node); wantCreateNode = true; createAsRoot = false }

  /** Create New Node, for Reparent to New Node of the selection. */
  def openReparentToNew(): Unit = { createMode = CreateMode.ReparentToNew; wantCreateNode = true; createAsRoot = false }

  /** Asks the path of the scene a branch is saved as. */
  def openSaveBranch(node: Node): Unit = current.foreach(d => saveBranchTarget = Some((d, node)))

  /** Drops the drag of the viewport, if one goes on, putting the nodes back. */
  def cancelDrag(): Unit = {
    viewport.drag.foreach(_.cancel())
    viewport.drag = None
  }

  /** Deletes nodes, asking first when one has children of its own, as
    * Godot's "Delete node X and its children?".
    */
  def requestDelete(doc: SceneDocument, nodes: Seq[Node]): Unit = {
    val tops = SceneEdits.topmost(doc, nodes)
    if(tops.exists(n => n.children.exists(doc.isOwned) || doc.isInstance(n))) wantDelete = Some((doc, tops))
    else report(SceneEdits.remove(doc, tops))
  }

  /** Opens the Create New Node dialog, for a child or for the root. */
  def openCreateNode(): Unit = current.foreach { d =>
    createAsRoot = d.root.isEmpty
    createMode = CreateMode.Add
    wantCreateNode = true
  }

  def save(doc: SceneDocument): Unit =
    if(doc.path.isEmpty) wantSaveAs = Some(doc)
    else if(doc.dropsOnSave.nonEmpty) wantSaveDrops = Some((doc, false))
    else report(model.save(doc))

  /** Asks before a save that drops what the game's code could not make
    * (then closes the scene, if asked).
    */
  private[ui] var wantSaveDrops: Option[(SceneDocument, Boolean)] = None
  private[ui] var saveDropsTarget: Option[(SceneDocument, Boolean)] = None

  def saveEverything(): Unit = {
    model.saveAll().foreach(warn)
    model.documents.find(d => d.path.isEmpty && d.root.isDefined).foreach(d => wantSaveAs = Some(d))
  }

  /** Closes a scene, asking first if it has changes. */
  def requestClose(doc: SceneDocument): Unit =
    if(doc.isDirty) wantClose = Some(doc) else closeNow(doc)

  private[ui] def closeNow(doc: SceneDocument): Unit = {
    cameras.remove(doc)
    framed -= doc
    model.close(doc)
  }

  def requestQuit(): Unit =
    if(model.documents.exists(_.isDirty)) wantQuit = true else host.quit()

  /** The window is asked to close (its close button): true if it can close
    * now; with unsaved scenes, false, and the Quit dialog asks first, as
    * Godot does.
    */
  def closeRequested(): Boolean =
    if(model.documents.exists(_.isDirty)) { wantQuit = true; false }
    else true

  /** Runs a scene, saving the scenes with changes first, as Godot does. A
    * scene that cannot be saved does not stop the run (it runs as the editor
    * has it): the Output says why.
    *
    * With Build Before Play (the default, as Godot does for C#), the game's
    * code is built first, and loaded again if it changed; the scene runs
    * once that is done, and not if the build fails. Not when the code in use
    * was built from the sources as they are: the scene runs at once.
    */
  def run(path: String): Unit = {
    lazy val why = if(model.settings.buildBeforePlay && code.canBuild && !code.isBuilding) code.whyBuildBeforePlay else None
    if(path.isEmpty) warn("The game has no main scene: its code could not be loaded")
    else if(why.isDefined) {
      code.build(clock(), why) match {
        case Right(()) =>
          pendingRun = Some(path)
          reloadFailed = false
        case Left(_) => runNow(path)
      }
    } else if(code.isBuilding || code.reloadWanted.isDefined) {
      // New code waits (for the game to stop): it is loaded first.
      if(pendingRun.isEmpty) reloadFailed = false
      pendingRun = Some(path)
    }
    else runNow(path)
  }

  private def runNow(path: String): Unit = {
    remote = false
    remoteSelection = None
    cancelDrag()
    model.saveAll().foreach(e => warn(s"Not saved before running: $e"))
    host.runScene(path)
    if(model.play.isRunning) workspace = Workspace.Game
  }

  // ---------------------------------------------------------------------------
  // The game's code: builds, loading it again, its source.

  /** Builds the game's code, Godot's Build button (Alt+B). */
  def build(): Unit = report(code.build(clock()))

  /** Whether new code can be swapped in now: not in the middle of a drag or
    * of a dialog, which hold what the old code made.
    */
  def canReloadNow: Boolean =
    !gui.modalOpen && viewport.drag.isEmpty &&
      !Seq(sgl.Input.MouseButtons.Left, sgl.Input.MouseButtons.Right, sgl.Input.MouseButtons.Middle).exists(gui.isMouseDown)

  private var reloadWaitTold = false
  // Whether new code failed to load since Play asked for a build.
  private var reloadFailed = false

  // At the start of each frame, before any widget holds a node.
  private def codeFrame(): Unit = {
    code.poll(clock())
    code.reloadWanted.foreach { why =>
      // The running game is not stopped by a build it did not ask for (one
      // from a terminal, the Build button): the code waits for its end.
      // Play, which restarts it, takes the new code at once.
      val playing = model.play.isRunning && pendingRun.isEmpty
      if(canReloadNow && !playing) {
        reloadWaitTold = false
        if(reloadCode(why).isLeft) reloadFailed = true
      } else if(!reloadWaitTold) {
        reloadWaitTold = true
        say(if(playing) "New code for the game: it is loaded when the game stops"
          else "New code for the game: it is loaded when the dialog closes or the drag ends")
      }
    }
    pendingRun.foreach { path =>
      if(!code.isBuilding && code.reloadWanted.isEmpty) {
        pendingRun = None
        code.buildState match {
          case BuildState.Failed(_, _) => warn(s"Not running $path: the build failed")
          // Not the old code as if it were the new.
          case _ if reloadFailed => warn(s"Not running $path: the code just built cannot be loaded (see the Output)")
          case _ => runNow(path)
        }
      }
    }
  }

  /** Loads the game's code again now, and moves the interface to the scenes
    * made again: their cameras follow, and what held nodes of the old code
    * (the node clipboard, the remote tree, the toolkit's trees) lets go.
    */
  def reloadCode(why: String): Either[String, ReloadReport] = {
    cancelDrag()
    val result = code.reload(why)
    result.foreach { report =>
      report.replaced.foreach { (old, fresh) =>
        cameras.remove(old).foreach(c => cameras(fresh) = c)
        if(framed.remove(old)) framed += fresh
      }
      if(nodeClipboard.nonEmpty) {
        nodeClipboard = Vector.empty
        say("The node clipboard is emptied: it held nodes of the old code")
      }
      remote = false
      remoteSelection = None
      if(workspace == Workspace.Game && !model.play.isRunning) workspace = Workspace.Editor2D
      wantConnect = None
      wantDelete = None
      deleteTarget = None
      saveBranchTarget = None
      createMode = CreateMode.Add
      wantClose = None
      closeTarget = None
      wantSaveAs = None
      saveAsTarget = None
      closeAfterSave = None
      overwriteTarget = None
      wantSaveDrops = None
      saveDropsTarget = None
      dialogs.connectSource = None
      dialogs.connectTarget = None
      sceneRows.clear()
      pickRows.clear()
      gui.forgetTrees()
    }
    result
  }

  /** Shows a place of the source in the Script screen. */
  def openScript(location: SourceLocation): Unit =
    code.sources.resolve(location.file) match {
      case Left(why) => warn(s"Cannot show the source: $why")
      case Right(path) =>
        if(!script.file.contains(path)) {
          script.file = Some(path)
          script.shown = code.sources.shown(path)
          script.stamp = (-2L, -2L)
        }
        script.line = location.line.max(1)
        script.scrollTo = script.line - 1
        workspace = Workspace.Script
    }

  /** The source of a node type in the Script screen, Godot's script icon. */
  def openScriptOf(nodeType: NodeType[?]): Unit = nodeType.source match {
    case Some(location) => openScript(location)
    case None => warn(s"${nodeType.name} has no recorded source")
  }

  /** The source of a node type in the external editor. */
  def openExternalOf(nodeType: NodeType[?]): Unit = nodeType.source match {
    case Some(location) => openExternal(location)
    case None => warn(s"${nodeType.name} has no recorded source")
  }

  /** A place of the source in the external editor. */
  def openExternal(location: SourceLocation): Unit =
    code.sources.resolve(location.file) match {
      case Left(why) => warn(s"Cannot open the source: $why")
      case Right(path) => val _ = code.openExternal(path, location.line)
    }

  /** Where a slot of a node is defined: its own line, or its class's. */
  def slotSource(node: Node, slot: String): Option[SourceLocation] =
    model.registry.nodeTypeOf(node).flatMap { t =>
      t.slot(slot).flatMap(_.source).orElse(t.ancestry.find(_.ownSlots.exists(_.name == slot)).flatMap(_.source))
    }

  def stop(): Unit = {
    model.play.stop()
    remote = false
    remoteSelection = None
    workspace = Workspace.Editor2D
  }

  /** The session to save: open scenes, the tab, the docks, the views, the
    * recent scenes.
    */
  def session: Session = Session(
    model.documents.filter(_.path.nonEmpty).map(_.path),
    model.documents.filter(_.path.nonEmpty).indexWhere(d => model.current.contains(d)).max(0),
    gui.dockLayout(DockLabel).map(LayoutJson.write),
    model.documents.filter(_.path.nonEmpty).flatMap(d => cameras.get(d).map(c => d.path -> c.state)).toMap,
    model.recent
  )

  /** Puts a saved session back: opens its scenes, the docks, the views. A
    * scene that is gone, or a path that is not one of the project, is
    * skipped.
    */
  def restore(saved: Session): Unit = {
    restoredViews ++= saved.views
    saved.layout.flatMap(LayoutJson.read).foreach(l => gui.setDockLayout(DockLabel, l))
    val paths = saved.openScenes.map(p => p -> sgl.editor.project.ProjectFiles.clean(p).toOption)
    paths.foreach {
      case (_, Some(p)) if model.files.exists(p) => val _ = model.open(p)
      case (p, _) => warn(s"The session names $p, which is not a scene of the project any more")
    }
    // The tab that was active, by its path.
    paths.lift(saved.active).flatMap(_._2).flatMap(p => model.documents.find(_.path == p)).foreach(model.select)
    model.setRecent((saved.recent ++ model.recent).flatMap(p => sgl.editor.project.ProjectFiles.clean(p).toOption))
  }
}

/** What the Create New Node dialog makes. */
enum CreateMode {
  /** A child of the selected node, or the root of an empty scene. */
  case Add
  /** A node of another type in the place of this one. */
  case ChangeType(node: Node)
  /** A new parent for the selected nodes. */
  case ReparentToNew
}

/** The dock layout as JSON, for the session. */
object LayoutJson {
  def write(node: DockNode): Json = node match {
    case DockNode.Row(r, a, b) => Json.obj("row" -> Json.Num(r.toDouble), "a" -> write(a), "b" -> write(b))
    case DockNode.Column(r, a, b) => Json.obj("column" -> Json.Num(r.toDouble), "a" -> write(a), "b" -> write(b))
    case DockNode.Slot(panels, selected, tabs) =>
      Json.obj("panels" -> Json.Arr(panels.map(Json.Str(_))), "selected" -> Json.Num(selected), "tabs" -> Json.Bool(tabs))
  }

  def read(json: Json): Option[DockNode] = {
    def num(key: String): Option[Float] = json.field(key).collect { case Json.Num(n) => n.toFloat }
    (num("row"), num("column"), json.field("panels")) match {
      case (Some(r), _, _) => for(a <- json.field("a").flatMap(read); b <- json.field("b").flatMap(read)) yield DockNode.Row(r, a, b)
      case (_, Some(r), _) => for(a <- json.field("a").flatMap(read); b <- json.field("b").flatMap(read)) yield DockNode.Column(r, a, b)
      case (_, _, Some(Json.Arr(values))) =>
        val panels = values.collect { case Json.Str(p) => p }
        Some(DockNode.Slot(panels, num("selected").map(_.toInt).getOrElse(0), json.field("tabs") != Some(Json.Bool(false))))
      case _ => None
    }
  }
}
