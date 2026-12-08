package sgl.editor

import java.nio.file.Paths

import scala.util.control.NonFatal

import sgl.editor.gui.{Clipboard, Gui, GuiInputProcessor, Theme}
import sgl.editor.model._
import sgl.editor.project.{JvmProjectFiles, ProjectFiles}
import sgl.editor.ui.{EditorHost, EditorUi, ViewportPanel}
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.{Color, Frame, RenderTarget, Texture2D, TextureTarget}

/** The editor, mixed into a game's app, last:
  *
  * {{{
  * object EditorMain extends LwjglApp with game.AbstractApp with EditorApp
  * }}}
  *
  * which the `sgl_editor` Bazel macro generates. The game's trait says what
  * the game is made of (node types, main scene, input actions, stretch); the
  * editor takes over the lifecycle of [[SceneTreeApp]]: `create` keeps the
  * renderer and the resources the game would have, but the window shows the
  * editor, and the game runs only on Play, in a second tree drawn into a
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

  /** The size the game is made for when it has no stretch: Godot's default. */
  def editorDefaultViewportSize: Vec2 = Vec2(1152, 648)

  /** Seconds between two saves of the session. */
  def editorSessionInterval: Double = 5.0

  private var guiValue: Gui | Null = null
  private var modelValue: EditorModel | Null = null
  private var uiValue: EditorUi | Null = null
  private var editTarget: TextureTarget | Null = null
  private var gameTarget: TextureTarget | Null = null
  private var gameView: Option[SceneView] = None
  private var sessionTime = 0.0
  private var lastSession: Option[Session] = None

  def editorGui: Gui = guiValue.nn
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
    // The renderer and the resources of the game; its own view is not used.
    super.create()
    val gui = new Gui(Theme.GodotDark, Clipboard(text => Window.copyText(text), () => Window.pasteText()))
    guiValue = gui
    sgl.Input.setInputProcessor(new GuiInputProcessor(gui))
    val output = this match {
      case logging: EditorLoggingProvider => logging.editorOutput
      case _ => new OutputLog
    }
    val files = editorProjectFiles
    val model = new EditorModel(files, nodeTypes, sceneAssets.sceneLoader.resources,
      stretch.map(_.baseSize).getOrElse(editorDefaultViewportSize), mainScene, output)
    modelValue = model
    val ui = new EditorUi(gui, model, host)
    uiValue = ui
    model.log.info(s"SGL editor on ${files.describe}")
    Session.load(files) match {
      case Some(saved) if saved.openScenes.nonEmpty => ui.restore(saved)
      case _ => if(files.exists(mainScene)) ui.report(model.open(mainScene))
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
    editorModel.play.start(path, loader => {
      val view = new SceneView(sceneRenderer, loader, target, size, TreeMode.Run, sceneAssets.audio)
      view.stretch = stretch
      view.clearColor = clearColor
      configureInput(view.tree.input)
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
    super.dispose()
  }
}
