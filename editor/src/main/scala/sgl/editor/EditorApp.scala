package sgl.editor

import java.nio.file.{Path, Paths}

import scala.util.control.NonFatal

import sgl.assets.DrawableAsset
import sgl.editor.code._
import sgl.editor.gui.{Clipboard, Gui, GuiInputProcessor, Theme}
import sgl.editor.model._
import sgl.editor.project.{JvmProjectFiles, ProjectFiles}
import sgl.editor.ui.{EditorHost, EditorUi, ViewportPanel}
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.{Color, Frame, RenderTarget, Texture2D, TextureTarget}

/** The editor of a game made with the node engine, an app of its own:
  *
  * {{{
  * object EditorMain extends LwjglApp with EditorApp
  * }}}
  *
  * which the `sgl_editor` Bazel macro generates. The game's code is not part
  * of it: the editor loads the game's jars in a class loader of its own and
  * finds the game's [[SceneTreeProject]] by name ([[editorCodeManifest]]),
  * so that after a build it can drop them and load the new ones, as Godot
  * does with the assembly of a C# project ([[GameCode]]).
  *
  * Without a manifest, the code is the one linked in: the game's app trait
  * mixed in before `EditorApp`, as the tests do. It cannot be built or
  * loaded again then.
  *
  * The editor takes over the lifecycle of [[SceneTreeApp]]: `create` makes
  * the renderer and the resources a game would have, but the window shows
  * the editor, and the game runs only on Play, in a second tree drawn into a
  * texture. The app instance lives for the whole session; game state lives
  * in the nodes, made on Play and dropped on Stop.
  *
  * The editor reads and writes the scenes in the source tree
  * ([[editorProjectFiles]]), not in the packaged assets, which give it the
  * textures and sounds.
  */
trait EditorApp extends SceneTreeApp {

  /** The asset folder of the game, relative to the workspace:
    * `engines/scenetree/examples/dodge/assets`. Set by `sgl_editor`.
    */
  def editorAssetDirectory: String

  /** The files the editor works on: the asset folder in the source tree,
    * found from `BUILD_WORKSPACE_DIRECTORY`, which `bazel run` sets.
    */
  def editorProjectFiles: ProjectFiles = {
    val workspace = Option(java.lang.System.getenv("BUILD_WORKSPACE_DIRECTORY")).filter(_.nonEmpty).getOrElse(".")
    new JvmProjectFiles(Paths.get(workspace).resolve(editorAssetDirectory).toAbsolutePath.normalize())
  }

  /** The manifest of the game's code, a path in the runfiles, set by
    * `sgl_editor`; None for the code linked into the editor.
    */
  def editorCodeManifest: Option[String] = None

  /** The sources of the game: the workspace of `bazel run`. */
  def editorSourceFiles: SourceFiles = SourceFiles.fromEnvironment()

  /** How builds run: processes of the system. */
  def editorBuildRunner: BuildRunner = BuildRunner.system

  /** How the external editor is started: a process of the system. */
  def editorLauncher: ProcessLauncher = ProcessLauncher.system

  /** Where the user's settings are kept, those that run a program (the
    * build command, the external editor), which a project's files never
    * set: `$XDG_CONFIG_HOME/sgl-editor/settings.json`, else
    * `~/.config/sgl-editor/settings.json`. Tests give their own.
    */
  def editorUserSettings: SettingsStore =
    SettingsStore.userFile().map(SettingsStore.file).getOrElse(new SettingsStore.Memory())

  /** Where the copies of the game's jars go while they are loaded. */
  def editorShadowDirectory: Path = {
    // Locked while the editor runs; those of editors killed before they
    // could delete theirs are deleted now.
    val dir = JarCodeSource.shadowFolder(Paths.get(java.lang.System.getProperty("java.io.tmpdir")))
    // Gone with the editor when it ends (a window closed, Ctrl+C, a TERM).
    Runtime.getRuntime.addShutdownHook(new Thread(() => JarCodeSource.deleteTree(dir), "sgl-editor-code-cleanup"))
    dir
  }

  /** Where the game's code comes from: the jars of the manifest, else the
    * project of the app linked in.
    */
  def editorCodeSource: CodeSource = editorCodeManifest match {
    case Some(short) =>
      CodeManifest.findInRunfiles(short) match {
        case Some(manifest) =>
          val shadow = editorShadowDirectory
          new JarCodeSource(() => CodeManifest.read(manifest), classOf[EditorApp].getClassLoader, shadow)
        case None => new CodeSource {
          def describe: String = s"the code manifest $short, not found"
          def load(generation: Int): Either[String, LoadedCode] = Left(s"The code manifest $short is not in the runfiles")
          def watched(): Vector[Path] = Vector.empty
          def buildLabels: Vector[String] = Vector.empty
        }
      }
    case None => CodeSource.linked(super.project.getOrElse(linkedProject))
  }

  // The description of an app that overrides SceneTreeApp's methods itself.
  private def linkedProject: SceneTreeProject = new SceneTreeProject {
    override def nodeTypes: NodeRegistry = EditorApp.this.nodeTypes
    def mainScene: String = EditorApp.this.mainScene
    override def preloadScenes: Seq[String] = EditorApp.this.preloadScenes
    override def configureInput(input: InputMap): Unit = EditorApp.this.configureInput(input)
    override def stretch: Option[Stretch] = EditorApp.this.stretch
    override def clearColor: Color = EditorApp.this.clearColor
  }

  /** A drawable of the game's generated assets provider, through the code
    * loaded. The main that `sgl_editor` generates makes it the app's
    * `drawableAssetFromUri`.
    */
  def editorDrawable(uri: String): DrawableAsset =
    (if(codeValue == null) None else codeValue.nn.current.drawable(uri))
      .getOrElse(throw new NoSuchElementException(s"No drawable asset registered for URI $uri"))

  /** Seconds between two saves of the session. */
  def editorSessionInterval: Double = 5.0

  private var guiValue: Gui | Null = null
  private var codeValue: GameCode | Null = null
  private var modelValue: EditorModel | Null = null
  private var uiValue: EditorUi | Null = null
  private var editTarget: TextureTarget | Null = null
  private var gameTarget: TextureTarget | Null = null
  private var gameView: Option[SceneView] = None
  private var sessionTime = 0.0
  private var lastSession: Option[Session] = None

  def editorGui: Gui = guiValue.nn
  def editorCode: GameCode = codeValue.nn
  def editorModel: EditorModel = modelValue.nn
  def editorUi: EditorUi = uiValue.nn

  /** The view of the game while it runs. */
  def editorGameView: Option[SceneView] = gameView

  private object host extends EditorHost {
    def editTexture: Texture2D = if(editTarget == null) null.asInstanceOf[Texture2D] else editTarget.nn.texture
    def gameTexture: Texture2D =
      if(gameTarget == null || gameView.isEmpty) null.asInstanceOf[Texture2D] else gameTarget.nn.texture
    def runScene(path: String): Unit = startGame(path)
    def quit(): Unit = {
      saveSession()
      System.exit()
    }
  }

  override def create(): Unit = {
    // The renderer and the resources of the game, without its view. Its
    // scenes come from the files of the project, made with the node types
    // of the code loaded below.
    val _ = createResources(NodeTypes.builtin)
    val gui = new Gui(Theme.GodotDark, Clipboard(text => Window.copyText(text), () => Window.pasteText()))
    guiValue = gui
    sgl.Input.setInputProcessor(new GuiInputProcessor(gui))
    val output = this match {
      case logging: EditorLoggingProvider => logging.editorOutput
      case _ => new OutputLog
    }
    val files = editorProjectFiles
    val source = editorCodeSource
    val initial = source.load(1) match {
      case Right(c) => c
      case Left(error) =>
        output.error(s"$error. The editor starts with the engine's node types only: fix the game's code and build (Alt+B)")
        LoadedCode.none(1)
    }
    val project = initial.project
    val model = new EditorModel(files, project.nodeTypes, sceneAssets.sceneLoader.resources,
      GameCode.viewportOf(project), project.mainScene, output, new UserSettings(editorUserSettings, files.describe))
    modelValue = model
    val code = new GameCode(initial, model, source, editorSourceFiles, editorBuildRunner, editorLauncher)
    codeValue = code
    val ui = new EditorUi(gui, model, host, code)
    uiValue = ui
    model.log.info(s"SGL editor on ${files.describe}")
    model.log.info(s"Game code: ${source.describe}")
    initial.warnings.foreach(w => model.log.warning(w))
    Session.load(files) match {
      case Some(saved) if saved.openScenes.nonEmpty => ui.restore(saved)
      case _ => if(model.mainScene.nonEmpty && files.exists(model.mainScene)) ui.report(model.open(model.mainScene))
    }
    // Unsaved changes kept when the editor ended last: offered back.
    if(model.recovery.nonEmpty) ui.wantRecovery = true
    editTarget = sceneRenderer.createRenderTarget(64, 64)
  }

  /** The window is asked to close, by its close button: whether it may. With
    * unsaved scenes it may not, and the editor asks first, as its Quit does
    * (Save & Quit, Quit without saving, Cancel). Core has no hook for this:
    * the main that `sgl_editor` generates calls it from GLFW's close
    * callback.
    */
  def editorCloseRequested(): Boolean = uiValue == null || editorUi.closeRequested()

  /** `tree.quit()` in the game's own view, which the editor never runs: a
    * running game's quit stops Play instead ([[PlayController.frame]]).
    */
  override protected def quitRequested(exitCode: Int): Unit =
    editorModel.log.info(s"The game asked to quit, exit code $exitCode")

  private def startGame(path: String): Unit = {
    stopGame()
    val target = gameTarget match {
      case null =>
        val t = sceneRenderer.createRenderTarget(64, 64)
        gameTarget = t
        t
      case t => t.nn
    }
    val size = Vec2(target.width.toFloat, target.height.toFloat)
    // The game as its code is now.
    val project = editorCode.current.project
    editorModel.play.start(path, loader => {
      val view = new SceneView(sceneRenderer, loader, target, size, TreeMode.Run, sceneAssets.audio)
      view.stretch = project.stretch
      view.clearColor = project.clearColor
      project.configureInput(view.tree.input)
      gameView = Some(view)
      view.tree
    }) match {
      case Right(session) => gameView.foreach(v => session.deliver = event => { val _ = v.dispatchInput(event) })
      case Left(_) => gameView = None
    }
  }

  private def stopGame(): Unit = {
    editorModel.play.stop()
    gameView = None
  }

  // Keeps a render target the size of the box it is shown in.
  private def fit(target: TextureTarget, width: Int, height: Int): Unit =
    if(width > 0 && height > 0 && (target.width != width || target.height != height))
      sceneRenderer.resizeRenderTarget(target, width, height)

  override def frame(dt: Double): Unit = {
    AssetReloads.drain()
    sceneAssets.update()
    val model = editorModel
    val ui = editorUi
    val delta = dt.max(0.0).min(maxFrameTime).toFloat

    // The game runs on the editor's clock; Stop from the interface drops it.
    model.play.frame(delta)
    if(!model.play.isRunning && gameView.isDefined) {
      gameView = None
      ui.workspace = sgl.editor.ui.Workspace.Editor2D
    }

    editorGui.frame(Vec2(Window.width.toFloat, Window.height.toFloat), dt)(ui.ui())

    // The viewports, into their textures, before the screen shows them.
    (model.current, editTarget) match {
      case (Some(doc), target: TextureTarget) if ui.editBox.width >= 1f && ui.editBox.height >= 1f =>
        fit(target, ui.editBox.width.toInt, ui.editBox.height.toInt)
        val size = Vec2(target.width.toFloat, target.height.toFloat)
        sceneRenderer.draw(Frame(target, Some(ViewportPanel.Colors.Background))) {
          sceneRenderer.render2D.screen() { painter =>
            try ViewportPanel.paint(ui, doc, painter, size)
            catch { case NonFatal(e) => model.log.error(s"Drawing the scene failed: $e") }
          }
        }
      case _ => ()
    }
    for(view <- gameView; session <- model.play.session) {
      val target = gameTarget.nn
      if(ui.gameBox.width >= 1f && ui.gameBox.height >= 1f) {
        fit(target, ui.gameBox.width.toInt, ui.gameBox.height.toInt)
        view.resize(target.width.toFloat, target.height.toFloat)
      }
      val bars = view.stretch.exists(_.aspect == StretchAspect.Keep)
      sceneRenderer.draw(Frame(target, Some(if(bars) Color.Black else view.clearColor))) {
        sceneRenderer.render2D.screen()(painter => session.guarded("draw")(view.paint(painter)))
      }
    }

    sceneRenderer.draw(Frame(RenderTarget.Screen, Some(editorGui.theme.colors.background))) {
      sceneRenderer.render2D.screen()(editorGui.paint)
    }

    sessionTime += dt
    if(sessionTime >= editorSessionInterval) {
      sessionTime = 0.0
      saveSession()
    }
  }

  /** Writes the session if it changed. */
  def saveSession(): Unit = if(uiValue != null) {
    val session = editorUi.session
    if(!lastSession.contains(session)) {
      try {
        Session.save(editorModel.files, session)
        lastSession = Some(session)
      } catch { case NonFatal(e) => editorModel.log.warning(s"Cannot save the session: ${e.getMessage}") }
    }
  }

  override def dispose(): Unit = {
    saveSession()
    // Ended with unsaved scenes (not by Quit, which asks): they are kept
    // aside, and offered back at the next start.
    if(modelValue != null && editorModel.documents.exists(_.isDirty)) {
      try {
        val kept = editorModel.writeRecovery()
        if(kept.nonEmpty) java.lang.System.err.println(s"SGL editor: unsaved changes kept in ${EditorModel.RecoveryFolder}: ${kept.mkString(", ")}")
      } catch { case NonFatal(e) => java.lang.System.err.println(s"SGL editor: cannot keep the unsaved changes: $e") }
    }
    gameView = None
    if(modelValue != null) editorModel.play.stop()
    if(codeValue != null) editorCode.dispose()
    super.dispose()
  }
}
