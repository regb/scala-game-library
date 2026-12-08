package sgl.editor.ui

import scala.collection.mutable

import sgl.editor.gui._
import sgl.editor.model._
import sgl.engine.scenetree.{Json, Node}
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

/** The two main screens: the 2D editor, and the game embedded, Godot 4.4's
  * "Game" workspace.
  */
enum Workspace {
  case Editor2D, Game
}

/** The editor's interface: Godot's window, made of the toolkit's widgets
  * over an [[EditorModel]]. It keeps what belongs to the interface (the
  * tool, the cameras, the dialogs open); everything else is in the model,
  * and every change goes through its commands.
  */
final class EditorUi(val gui: Gui, val model: EditorModel, val host: EditorHost) {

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
  val stepGame: Command = s.register("game.step", "Next Frame", whileEditingText = false, repeat = true, chord("F9"))
  val addNode: Command = s.register("node.add", "Add Child Node...", chord("Ctrl+A"))
  val instanceScene: Command = s.register("node.instance", "Instantiate Child Scene...", chord("Ctrl+Shift+A"))
  val duplicate: Command = s.register("node.duplicate", "Duplicate", chord("Ctrl+D"))
  val deleteNodes: Command = s.register("node.delete", "Delete", chord("Delete"))
  val moveUp: Command = s.register("node.move_up", "Move Up", chord("Ctrl+Up"))
  val moveDown: Command = s.register("node.move_down", "Move Down", chord("Ctrl+Down"))

  // ---------------------------------------------------------------------------
  // The state of the interface.

  var workspace: Workspace = Workspace.Editor2D
  /** The mouse in the 2D viewport. */
  val viewport: ViewportState = new ViewportState
  var tool: Tool2D = Tool2D.Select
  var snap: Boolean = false
  var showGrid: Boolean = true
  val gridStep: Float = 8f

  /** Shows the running tree in the Scene dock, Godot's "Remote". */
  var remote: Boolean = false
  /** The node of the running game shown in the inspector. */
  var remoteSelection: Option[Node] = None

  /** Instances whose own nodes the Scene dock shows, Godot's "Editable
    * Children" (not saved in the scene: the engine has no field for it).
    */
  val editableChildren: mutable.Set[Node] = mutable.Set.empty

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

  def say(text: String): Unit = model.log.info(text)
  def warn(text: String): Unit = model.log.warning(text)

  /** Reports an error of an edit, in the Output panel as Godot does. */
  def report(result: Either[String, Any]): Unit = result.left.foreach(warn)

  // ---------------------------------------------------------------------------
  // The frame.

  private val StatusHeight = 24f
  val DockLabel = "docks"

  /** The layout of Godot's docks: Scene over FileSystem on the left, the
    * main screen over the bottom panel, Inspector and Node on the right.
    */
  val defaultLayout: DockNode = DockNode.Row(0.19f,
    DockNode.Column(0.52f, DockNode.Slot(Vector("Scene")), DockNode.Slot(Vector("FileSystem"))),
    DockNode.Row(0.76f,
      DockNode.Column(0.76f, DockNode.Slot(Vector("Main"), tabs = false), DockNode.Slot(Vector("Output"))),
      DockNode.Slot(Vector("Inspector", "Node"))))

  /** The whole interface, in a frame of the toolkit. */
  def ui(): Unit = {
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

  private def shortcuts(): Unit = {
    if(s.pressed(newScene)) { model.newScene(); workspace = Workspace.Editor2D }
    if(s.pressed(openScene)) wantOpen = true
    if(s.pressed(saveScene)) current.foreach(save)
    if(s.pressed(saveSceneAs)) current.foreach(d => wantSaveAs = Some(d))
    if(s.pressed(saveAll)) saveEverything()
    if(s.pressed(closeScene)) current.foreach(requestClose)
    if(s.pressed(quitEditor)) requestQuit()
    while(s.pressed(undo)) model.undo()
    while(s.pressed(redo)) model.redo()
    if(s.pressed(runProject)) run(model.mainScene)
    if(s.pressed(runCurrent)) current.foreach { d =>
      if(d.path.isEmpty) warn("Save the scene before running it") else run(d.path)
    }
    if(s.pressed(pauseGame)) model.play.togglePause()
    if(s.pressed(stopGame)) stop()
    while(s.pressed(stepGame)) model.play.session.foreach { session =>
      session.paused = true
      session.step(1f / 60f)
    }
    if(s.pressed(addNode)) openCreateNode()
    if(s.pressed(instanceScene)) if(current.exists(_.root.isDefined)) wantInstance = true
    if(s.pressed(duplicate)) current.foreach(d => report(SceneEdits.duplicate(d, d.selection)))
    if(s.pressed(deleteNodes)) current.foreach(d => if(d.selection.nonEmpty) report(SceneEdits.remove(d, d.selection)))
    if(s.pressed(moveUp)) current.foreach(d => d.selection.headOption.foreach(n => report(SceneEdits.moveBy(d, n, -1))))
    if(s.pressed(moveDown)) current.foreach(d => d.selection.headOption.foreach(n => report(SceneEdits.moveBy(d, n, 1))))
  }

  /** Opens the Create New Node dialog, for a child or for the root. */
  def openCreateNode(): Unit = current.foreach { d =>
    createAsRoot = d.root.isEmpty
    wantCreateNode = true
  }

  def save(doc: SceneDocument): Unit =
    if(doc.path.isEmpty) wantSaveAs = Some(doc)
    else report(model.save(doc))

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

  def run(path: String): Unit = {
    remote = false
    remoteSelection = None
    host.runScene(path)
    if(model.play.isRunning) workspace = Workspace.Game
  }

  def stop(): Unit = {
    model.play.stop()
    remote = false
    remoteSelection = None
    workspace = Workspace.Editor2D
  }

  /** The session to save: open scenes, the tab, the docks, the views. */
  def session: Session = Session(
    model.documents.filter(_.path.nonEmpty).map(_.path),
    model.documents.filter(_.path.nonEmpty).indexWhere(d => model.current.contains(d)).max(0),
    gui.dockLayout(DockLabel).map(LayoutJson.write),
    model.documents.filter(_.path.nonEmpty).flatMap(d => cameras.get(d).map(c => d.path -> c.state)).toMap
  )

  /** Puts a saved session back: opens its scenes, the docks, the views. */
  def restore(saved: Session): Unit = {
    restoredViews ++= saved.views
    saved.layout.flatMap(LayoutJson.read).foreach(l => gui.setDockLayout(DockLabel, l))
    saved.openScenes.foreach(p => if(model.files.exists(p)) { val _ = model.open(p) })
    val opened = model.documents.filter(d => saved.openScenes.contains(d.path))
    opened.lift(saved.active).foreach(model.select)
  }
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
