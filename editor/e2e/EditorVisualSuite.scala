package sgl.editor.ui

import java.nio.file.{Files, Path, Paths, StandardCopyOption}

import scala.jdk.CollectionConverters._

import org.scalatest.funsuite.AnyFunSuite

import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.Input.{Keys, MouseButtons}
import sgl.desktop.DesktopFrameIO
import sgl.editor.{EditorApp, EditorLoggingProvider}
import sgl.editor.code.{BuildRunner, RunningBuild, SourceFiles}
import sgl.editor.gui.Docking
import sgl.editor.model._
import sgl.editor.project.{JvmProjectFiles, ProjectFiles}
import sgl.engine.scenetree._
import sgl.headless.opengl.HeadlessOpenGLApp

/** Screenshots of the editor in the states a review looks at: the dialogs,
  * the menus, the Node dock, the tools, the remote tree, a paused game, an
  * error, the Script screen, a failed build, the code loaded again. In the
  * package of the interface, to open its dialogs directly.
  *
  * The editor is made as `sgl_editor` makes it: the game's code is not on
  * the class path of the test, it is loaded from the jars of the dodge
  * example's `editor_code` manifest, and the assets from its `editor_assets`.
  */
class EditorVisualSuite extends AnyFunSuite {

  private val Step = 1.0 / 60.0

  private def copyProject(): Path = {
    val source = Paths.get("engines/scenetree/examples/dodge/assets")
    val target = Files.createTempDirectory("sgl-editor-visual")
    val stream = Files.walk(source)
    try stream.iterator().asScala.filter(Files.isRegularFile(_)).foreach { file =>
      val to = target.resolve(source.relativize(file).toString)
      Files.createDirectories(to.getParent)
      Files.copy(file, to, StandardCopyOption.REPLACE_EXISTING)
    } finally stream.close()
    target
  }

  /** A build that prints what the test gives, and ends when told. */
  private final class ScriptedBuilds extends BuildRunner {
    var lines: Vector[String] = Vector.empty
    var exit = 1
    var done = false
    def start(command: Vector[String], directory: Path): Either[String, RunningBuild] = {
      done = false
      val out = lines
      Right(new RunningBuild {
        private var pending = out
        def drain(): Vector[String] = { val l = pending; pending = Vector.empty; l }
        def exitCode: Option[Int] = if(done && pending.isEmpty) Some(exit) else None
        def cancel(): Unit = done = true
      })
    }
  }

  private final class App(project: Path) extends HeadlessOpenGLApp
      with DesktopSystemProvider
      with EditorApp
      with EditorLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 800)
    override def editorAssetDirectory: String = project.toString
    override def editorProjectFiles: ProjectFiles = new JvmProjectFiles(project)
    // Never the user's own settings file.
    override def editorUserSettings: SettingsStore = new SettingsStore.Memory()
    override def editorCodeManifest: Option[String] = Some("engines/scenetree/examples/dodge/editor_code.json")
    override def drawableAssetFromUri(uri: String): sgl.assets.DrawableAsset = editorDrawable(uri)
    // The runfiles are the workspace: the game's App.scala is there.
    override def editorSourceFiles: SourceFiles = new SourceFiles(Some(Paths.get("").toAbsolutePath))
    val builds = new ScriptedBuilds
    override def editorBuildRunner: BuildRunner = builds

    def steps(n: Int): Unit = (0 until n).foreach(_ => step(Step))

    def capture(): CapturedFrame = {
      val pending = captureNextFrame()
      step(Step)
      pending.value.flatMap(_.toOption).get
    }

    def move(x: Float, y: Float): Unit = {
      Controller.mouseMoved(x.toInt, y.toInt)
      step(Step)
    }

    def click(x: Float, y: Float, button: MouseButtons.MouseButton = MouseButtons.Left): Unit = {
      move(x, y)
      Controller.mouseDown(x.toInt, y.toInt, button)
      Controller.mouseUp(x.toInt, y.toInt, button)
      steps(3)
    }

    def tap(key: Keys.Key): Unit = {
      Controller.keyDown(key)
      Controller.keyUp(key)
      steps(2)
    }

    def chord(modifiers: Keys.Key*)(key: Keys.Key): Unit = {
      modifiers.foreach(Controller.keyDown)
      Controller.keyDown(key)
      Controller.keyUp(key)
      modifiers.reverse.foreach(Controller.keyUp)
      steps(2)
    }

    def typeText(text: String): Unit = {
      Controller.textInput(text)
      step(Step)
    }
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(java.lang.System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { dir =>
      val _ = DesktopFrameIO.writePng(frame, Paths.get(dir, s"visual-$name.png"))
    }

  test("screenshots of dialogs, menus, docks, tools, the remote tree, a paused game and an error") {
    val project = copyProject()
    val app = new App(project)
    app.start()
    try {
      val problems = scala.collection.mutable.ArrayBuffer.empty[String]
      app.editorGui.diagnostics = problems += _
      app.steps(15)
      val ui = app.editorUi
      val model = app.editorModel
      val gui = app.editorGui
      def shot(name: String): Unit = { app.steps(2); save(app.capture(), name) }
      def showPanel(name: String): Unit =
        gui.dockLayout(ui.DockLabel).foreach(l => gui.setDockLayout(ui.DockLabel, Docking.select(l, name)))

      val main = model.current.getOrElse(fail("no scene open"))
      // The builds of this test are scripted: Play does not build first.
      model.changeSettings(_.copy(buildBeforePlay = false))
      shot("01-open")

      // An empty new scene, and Create Root Node.
      app.chord(Keys.LeftControl)(Keys.N)
      val empty = model.current.get
      assert(empty.root.isEmpty)
      shot("02-empty-new-scene")
      app.chord(Keys.LeftControl)(Keys.A)
      assert(gui.isPopupOpen("create node"))
      shot("03-create-root-node")
      app.typeText("sprite")
      shot("04-create-node-search")
      app.tap(Keys.Escape)
      ui.requestClose(empty)
      model.select(main)
      app.steps(3)

      // Create New Node as a child, with the whole list.
      main.selectOnly(main.root.get)
      app.chord(Keys.LeftControl)(Keys.A)
      shot("05-create-new-node")
      app.tap(Keys.Escape)

      // The context menus of the Scene and FileSystem docks.
      val playerRow = ui.sceneRows(main.nodeAt("Player").get)
      app.click(playerRow.x + 60f, playerRow.centerY, MouseButtons.Right)
      shot("06-scene-context-menu")
      app.tap(Keys.Escape)
      val fileRow = ui.fileRows("scenes/player.scene.json")
      app.click(fileRow.x + 60f, fileRow.centerY, MouseButtons.Right)
      shot("07-filesystem-context-menu")
      app.tap(Keys.Escape)

      // The Node dock: signals with their connections, then Connect.
      val mobTimer = main.nodeAt("MobTimer").get
      main.selectOnly(mobTimer)
      showPanel("Node")
      shot("08-node-tab-signals")
      main.selectOnly(main.nodeAt("Player").get)
      shot("09-node-tab-player")
      ui.wantConnect = Some((main.nodeAt("Player").get, "hit"))
      shot("10-connect-dialog")
      app.tap(Keys.Escape)
      showPanel("Inspector")

      // Inspectors of a few kinds of nodes.
      main.selectOnly(main.root.get)
      shot("11-inspector-root")
      main.selectOnly(main.nodeAt("ColorRect").get)
      shot("12-inspector-control")
      main.selectOnly(main.nodeAt("Player").get)
      shot("13-inspector-instance")

      // Several nodes selected, with the tools.
      main.select(Seq(main.nodeAt("StartPosition").get, main.nodeAt("Player").get, main.nodeAt("Camera2D").get))
      ui.tool = Tool2D.Move
      shot("14-multi-select-move")
      ui.tool = Tool2D.Rotate
      shot("15-rotate-tool")
      ui.tool = Tool2D.Scale
      shot("16-scale-tool")
      ui.tool = Tool2D.Select

      // The player instance framed: is its sprite drawn?
      main.selectOnly(main.nodeAt("Player").get)
      ViewportPanel.frameSelection(ui, main)
      shot("17-player-framed")
      ui.editableChildren += main.nodeAt("Player").get
      shot("18-editable-children")
      ui.editableChildren.clear()
      main.clearSelection()
      ViewportPanel.frameSelection(ui, main)

      // The mob scene alone.
      model.open("scenes/mob.scene.json")
      app.steps(5)
      shot("19-mob-scene")
      model.open("scenes/hud.scene.json")
      app.steps(5)
      shot("20-hud-scene")
      model.select(main)

      // A change, then Close: the confirmation; Quit: the other one.
      main.execute(SetProperty(main, main.nodeAt("StartPosition").get, "rotation", 0.3f))
      app.chord(Keys.LeftControl, Keys.LeftShift)(Keys.W)
      assert(gui.isPopupOpen("close scene"))
      shot("21-confirm-close")
      app.tap(Keys.Escape)
      app.chord(Keys.LeftControl)(Keys.Q)
      shot("22-confirm-quit")
      app.tap(Keys.Escape)
      app.chord(Keys.LeftControl, Keys.LeftShift)(Keys.S)
      shot("23-save-as")
      app.tap(Keys.Escape)
      app.chord(Keys.LeftControl)(Keys.O)
      shot("24-open-scene")
      app.tap(Keys.Escape)

      // The Scene menu of the menu bar.
      app.click(24f, 12f)
      shot("25-scene-menu")
      app.tap(Keys.Escape)

      // An error in the Output.
      val broken = "{ \"format\": 1, \"nodes\": [ {\"name\": \"X\", \"type\": \"NoSuchType\"} ] }"
      Files.write(project.resolve("scenes/broken.scene.json"), broken.getBytes("UTF-8"))
      model.open("scenes/broken.scene.json")
      shot("26-error-in-output")

      model.select(main)
      app.steps(2)

      // The Node dock's Groups tab, and Connect with its Advanced options.
      main.selectOnly(main.nodeAt("MobTimer").get)
      showPanel("Node")
      ui.nodeTab = 1
      shot("32-node-tab-groups")
      ui.nodeTab = 0
      ui.wantConnect = Some((main.nodeAt("MobTimer").get, "timeout"))
      app.steps(2)
      ui.dialogs.connectAdvanced = true
      ui.dialogs.connectDeferred = true
      shot("33-connect-advanced")
      app.tap(Keys.Escape)
      showPanel("Inspector")

      // The context menu on an instance: Make Local, Editable Children.
      main.selectOnly(main.nodeAt("Player").get)
      app.steps(2)
      val playerRow2 = ui.sceneRows(main.nodeAt("Player").get)
      app.click(playerRow2.x + 60f, playerRow2.centerY, MouseButtons.Right)
      shot("34-scene-context-menu-instance")
      app.tap(Keys.Escape)

      // Change Type of a node.
      ui.openChangeType(main.nodeAt("StartPosition").get)
      app.steps(2)
      shot("35-change-type")
      app.tap(Keys.Escape)

      // A Camera2D selected: its frame; the Player framed by its shapes.
      main.selectOnly(main.nodeAt("Camera2D").get)
      ViewportPanel.frameSelection(ui, main)
      shot("36-camera-selected")
      main.selectOnly(main.nodeAt("Player").get)
      ViewportPanel.frameSelection(ui, main)
      shot("37-player-framed-by-shapes")
      main.clearSelection()
      ViewportPanel.frameSelection(ui, main)

      // The Output filtered.
      ui.outputFilter = "Opened"
      shot("38-output-filter")
      ui.outputFilter = ""

      // A node of an instance renamed: refused in a dialog.
      ui.report(SceneEdits.rename(main, main.nodeAt("Player/AnimatedSprite2D").get, "Body"))
      shot("39-alert-foreign-node")
      app.tap(Keys.Enter)

      // The scene changed on disk while it has unsaved changes.
      assert(main.isDirty)
      val onDisk = new String(Files.readAllBytes(project.resolve("scenes/main.scene.json")), "UTF-8")
      Files.write(project.resolve("scenes/main.scene.json"), (onDisk + "\n").getBytes("UTF-8"))
      ui.filePollTime = -10.0
      app.steps(3)
      shot("40-file-conflict")
      app.tap(Keys.Escape)

      // Save As onto a scene that exists.
      ui.wantSaveAs = Some(main)
      app.steps(2)
      app.chord(Keys.LeftControl)(Keys.A)
      app.typeText("scenes/player.scene.json")
      app.tap(Keys.Enter)
      shot("41-overwrite")
      app.tap(Keys.Escape)

      // The resource picker of a sound.
      main.selectOnly(main.nodeAt("DeathSound").get)
      app.steps(2)
      ui.propertyBoxes.get("stream").foreach { b =>
        app.click(b.centerX, b.centerY)
        shot("42-resource-menu")
        app.tap(Keys.Escape)
      }

      // A narrow inspector: vectors on two rows, labels whole.
      main.selectOnly(main.nodeAt("ColorRect").get)
      gui.setDockLayout(ui.DockLabel, sgl.editor.gui.DockNode.Row(0.2f,
        sgl.editor.gui.DockNode.Column(0.52f, sgl.editor.gui.DockNode.Slot(Vector("Scene")), sgl.editor.gui.DockNode.Slot(Vector("FileSystem"))),
        sgl.editor.gui.DockNode.Row(0.8f,
          sgl.editor.gui.DockNode.Column(0.76f, sgl.editor.gui.DockNode.Slot(Vector("Main"), tabs = false), sgl.editor.gui.DockNode.Slot(Vector("Output"))),
          sgl.editor.gui.DockNode.Slot(Vector("Inspector", "Node")))))
      shot("43-inspector-narrow-control")
      gui.setDockLayout(ui.DockLabel, ui.defaultLayout)
      main.clearSelection()

      // Play: the Remote tree, a live node, pause.
      app.tap(Keys.F5)
      assert(model.play.isRunning, model.log.lines.mkString("\n"))
      app.steps(20)
      ui.remote = true
      app.steps(2)
      val live = model.play.session.get.tree.currentScene.get
      ui.remoteSelection = Some(live.getNode[Node]("Player"))
      shot("27-remote-tree")
      app.tap(Keys.F7)
      assert(model.play.session.exists(_.paused))
      shot("28-paused")
      app.tap(Keys.F8)
      app.steps(2)
      shot("29-stopped")

      // Zoomed far in and far out.
      val camera = ui.camera(main)
      camera.zoom = ViewCamera.MaxZoom
      shot("30-zoom-max")
      camera.zoom = ViewCamera.MinZoom
      shot("31-zoom-min")
      camera.zoom = 1f
      ViewportPanel.frameSelection(ui, main)

      // The game's code: not on the class path, loaded from its jar.
      assert(app.editorCode.current.classLoader.isDefined)
      assert(app.editorCode.canBuild)
      intercept[ClassNotFoundException](Class.forName("sgl.examples.scenetree.dodge.core.DodgeProject"))

      // The Script screen at a slot: the connection of the Node dock, as a
      // double click on it opens it.
      val gameOver = ui.slotSource(main.root.get, "gameOver").getOrElse(fail("no source for the slot gameOver"))
      assert(gameOver.file === "engines/scenetree/examples/dodge/App.scala")
      ui.openScript(gameOver)
      app.steps(2)
      assert(ui.workspace === Workspace.Script)
      assert(ui.script.lines(ui.script.line - 1).contains("@slot def gameOver()"))
      shot("44-script-at-slot")

      // A failed build: its errors in the Output, red, and the two with a
      // place in the source in blue-ish links.
      model.log.clear()
      app.builds.lines = Vector(
        "INFO: Invocation ID: 3f1c0f9e-8d0e-4d55-9a57-7a3b7f6c1d2e",
        "INFO: Analyzed target //engines/scenetree/examples/dodge:editor_code (0 packages loaded, 0 targets configured).",
        "ERROR: engines/scenetree/examples/dodge/BUILD:39:17: scala @@//engines/scenetree/examples/dodge:core failed: (Exit 1): scalac failed",
        "-- [E007] Type Mismatch Error: engines/scenetree/examples/dodge/App.scala:52:32 ------",
        "52 |  @exported var speed: Float = \"fast\"",
        "   |                               ^^^^^^",
        "   |                               Found:    (\"fast\" : String)",
        "   |                               Required: Float",
        "-- [E006] Not Found Error: engines/scenetree/examples/dodge/App.scala:210:4 ----------",
        "210 |    jump()",
        "    |    ^^^^",
        "    |    Not found: jump",
        "2 errors found",
        "ERROR: Build did NOT complete successfully"
      )
      app.builds.exit = 1
      app.chord(Keys.LeftAlt)(Keys.B)
      app.builds.done = true
      app.steps(3)
      assert(model.log.lines.exists(_.text.contains("Build failed")))
      ui.workspace = Workspace.Editor2D
      showPanel("Output")
      // A taller Output, to see the whole build.
      val tallOutput = sgl.editor.gui.DockNode.Row(0.2f,
        sgl.editor.gui.DockNode.Column(0.52f, sgl.editor.gui.DockNode.Slot(Vector("Scene")), sgl.editor.gui.DockNode.Slot(Vector("FileSystem"))),
        sgl.editor.gui.DockNode.Row(0.72f,
          sgl.editor.gui.DockNode.Column(0.4f, sgl.editor.gui.DockNode.Slot(Vector("Main"), tabs = false), sgl.editor.gui.DockNode.Slot(Vector("Output"))),
          sgl.editor.gui.DockNode.Slot(Vector("Inspector", "Node"))))
      gui.setDockLayout(ui.DockLabel, tallOutput)
      shot("45-build-failed-output")
      gui.setDockLayout(ui.DockLabel, ui.defaultLayout)
      // A double click on an error shows its line.
      val linked = model.log.lines.find(_.location.isDefined).get
      ui.openScript(linked.location.get)
      app.steps(2)
      shot("46-script-at-error")

      // A build from a terminal: the jars are loaded again, the open scenes
      // made again with their unsaved changes, and the Output says so.
      ui.workspace = Workspace.Editor2D
      // An unsaved change, which the reload keeps.
      main.execute(SetProperty(main, main.nodeAt("StartPosition").get, "rotation", 0.5f))
      main.selectOnly(main.nodeAt("StartPosition").get)
      model.log.clear()
      val dirty = model.documents.count(_.isDirty)
      assert(dirty >= 1)
      app.editorCode.requestReload("the game's jars changed on disk (a build outside the editor)")
      app.steps(3)
      assert(app.editorCode.current.generation === 2, model.log.lines.mkString("\n"))
      assert(model.documents.count(_.isDirty) === dirty)
      assert(model.current.exists(d => d.selection.map(d.pathOf) == Vector("StartPosition")))
      gui.setDockLayout(ui.DockLabel, tallOutput)
      shot("47-output-after-reload")
      gui.setDockLayout(ui.DockLabel, ui.defaultLayout)

      info(model.log.lines.map(l => s"${l.level}: ${l.text}").mkString("\n"))
      assert(problems.isEmpty, s"toolkit diagnostics: ${problems.distinct.mkString("; ")}")
    } finally app.stop()
  }
}
