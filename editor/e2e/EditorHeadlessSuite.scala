package sgl.editor.e2e

import java.nio.file.{Files, Path, Paths, StandardCopyOption}

import scala.jdk.CollectionConverters._

import org.scalatest.funsuite.AnyFunSuite

import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.Input.{Keys, MouseButtons}
import sgl.desktop.DesktopFrameIO
import sgl.editor.{EditorApp, EditorLoggingProvider}
import sgl.editor.gui.Box
import sgl.editor.model._
import sgl.editor.project.{JvmProjectFiles, ProjectFiles}
import sgl.editor.ui.Workspace
import sgl.engine.scenetree._
import sgl.examples.scenetree.dodge.core
import sgl.geometry.Vec2
import sgl.headless.opengl.HeadlessOpenGLApp

/** The editor of the dodge example, on a copy of its project, on OpenGL in
  * software without a display, driven by scripted input as a user would:
  * open the main scene, select a node in the Scene dock, change a property in
  * the Inspector, move the node with the gizmo, undo, redo, save, play, stop.
  * Each stage leaves a screenshot in the outputs of the test.
  */
class EditorHeadlessSuite extends AnyFunSuite {

  private val Step = 1.0 / 60.0

  // The project, copied from the runfiles to a folder the editor can write.
  private def copyProject(): Path = {
    val source = Paths.get("engines/scenetree/examples/dodge/assets")
    val target = Files.createTempDirectory("sgl-editor-dodge")
    val stream = Files.walk(source)
    try stream.iterator().asScala.filter(Files.isRegularFile(_)).foreach { file =>
      val to = target.resolve(source.relativize(file).toString)
      Files.createDirectories(to.getParent)
      Files.copy(file, to, StandardCopyOption.REPLACE_EXISTING)
    } finally stream.close()
    target
  }

  private final class App(project: Path) extends HeadlessOpenGLApp
      with core.AbstractApp
      with core.GeneratedAssetsProvider
      with DesktopSystemProvider
      with EditorApp
      with EditorLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 800)
    override def editorAssetDirectory: String = project.toString
    override def editorProjectFiles: ProjectFiles = new JvmProjectFiles(project)
    // Never the user's own settings file.
    override def editorUserSettings: SettingsStore = new SettingsStore.Memory()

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

    def click(x: Float, y: Float): Unit = {
      move(x, y)
      Controller.mouseDown(x.toInt, y.toInt, MouseButtons.Left)
      Controller.mouseUp(x.toInt, y.toInt, MouseButtons.Left)
      steps(3)
    }

    def drag(from: Vec2, to: Vec2): Unit = {
      move(from.x, from.y)
      Controller.mouseDown(from.x.toInt, from.y.toInt, MouseButtons.Left)
      step(Step)
      (1 to 6).foreach { i =>
        val p = from + (to - from) * (i / 6f)
        move(p.x, p.y)
      }
      Controller.mouseUp(to.x.toInt, to.y.toInt, MouseButtons.Left)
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

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  private def near(a: (Int, Int, Int), b: (Int, Int, Int), tolerance: Int = 4): Boolean =
    (a._1 - b._1).abs <= tolerance && (a._2 - b._2).abs <= tolerance && (a._3 - b._3).abs <= tolerance

  /** How many pixels of the box, every 4, are near a color. */
  private def count(frame: CapturedFrame, box: Box, color: (Int, Int, Int)): Int = {
    var n = 0
    var y = box.y.toInt
    while(y < box.bottom.toInt) {
      var x = box.x.toInt
      while(x < box.right.toInt) {
        if(near(pixel(frame, x, y), color)) n += 1
        x += 4
      }
      y += 4
    }
    n
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(java.lang.System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { dir =>
      val _ = DesktopFrameIO.writePng(frame, Paths.get(dir, s"editor-$name.png"))
    }

  test("open, select, edit, move with the gizmo, undo, redo, save, play and stop") {
    val project = copyProject()
    val app = new App(project)
    app.start()
    try {
      val problems = scala.collection.mutable.ArrayBuffer.empty[String]
      app.editorGui.diagnostics = problems += _
      app.steps(5)
      val ui = app.editorUi
      val model = app.editorModel

      // 1. The main scene is open, in a tab, drawn in the viewport.
      val doc = model.current.getOrElse(fail(s"no scene open: ${model.log.lines.mkString("\n")}"))
      assert(doc.path === "scenes/main.scene.json")
      app.steps(10) // textures load
      var frame = app.capture()
      save(frame, "1-open")
      Seq("Scene", "FileSystem", "Main", "Output", "Inspector").foreach(p => assert(ui.panelBoxes.contains(p), p))
      assert(ui.editBox.width > 200f && ui.editBox.height > 200f)
      // The ColorRect of the scene shows in the viewport.
      assert(count(frame, ui.editBox, (54, 84, 102)) > 50, "the scene is not drawn in the viewport")

      // 2. A node selected in the Scene dock.
      val start = doc.nodeAt("StartPosition").get.asInstanceOf[Node2D]
      val row = ui.sceneRows.getOrElse(start, fail("no row for StartPosition"))
      app.click(row.x + 60f, row.centerY)
      assert(doc.selection === Vector(start))
      frame = app.capture()
      save(frame, "2-selected")

      // 3. A property changed in the Inspector: rotation, typed in degrees
      // as Godot shows it, kept in radians.
      val rotation = ui.propertyBoxes.getOrElse("rotation", fail(s"no rotation field: ${ui.propertyBoxes.keys}"))
      app.click(rotation.centerX, rotation.centerY)
      app.chord(Keys.LeftControl)(Keys.A)
      app.typeText("30")
      app.tap(Keys.Enter)
      assert(start.rotation === math.toRadians(30).toFloat)
      assert(doc.isDirty)
      assert(doc.history.steps._2 === 1)
      frame = app.capture()
      save(frame, "3-inspector")

      // 4. Moved with the gizmo of the Move tool (W), along x.
      app.click(ui.editBox.x + 6f, ui.editBox.y + 6f) // the viewport takes the keyboard
      app.tap(Keys.W)
      assert(ui.tool === Tool2D.Move)
      app.click(row.x + 60f, row.centerY)
      assert(doc.selection === Vector(start))
      val camera = ui.camera(doc)
      val pivot = camera.toScreen(start.globalPosition)
      val onArrow = Vec2(ui.editBox.x + pivot.x + 30f, ui.editBox.y + pivot.y)
      val before = start.position
      app.drag(onArrow, onArrow + Vec2(80f, 25f))
      val moved = start.position
      assert(moved.x > before.x + 40f / camera.zoom, s"$before -> $moved")
      assert(moved.y === before.y, "the X arrow moves along x only")
      assert(doc.history.steps._2 === 2, "a whole drag is one step")
      frame = app.capture()
      save(frame, "4-moved")

      // 5. Undo and redo, with their chords.
      app.chord(Keys.LeftControl)(Keys.Z)
      assert(start.position === before)
      app.chord(Keys.LeftControl, Keys.LeftShift)(Keys.Z)
      assert(start.position === moved)

      // 6. Saved: the file is what the engine writes.
      app.chord(Keys.LeftControl)(Keys.S)
      assert(!doc.isDirty)
      val onDisk = new String(Files.readAllBytes(project.resolve("scenes/main.scene.json")), "UTF-8")
      assert(onDisk === doc.text)
      assert(onDisk.contains("\"rotation\": 0.5235988"))
      assert(onDisk.contains("\"name\": \"StartPosition\", \"type\": \"Node2D\", \"parent\": \".\""))
      frame = app.capture()
      save(frame, "5-saved")

      // 7. Play: the game runs in the Game screen, and advances.
      app.tap(Keys.F5)
      assert(model.play.isRunning, model.log.lines.mkString("\n"))
      assert(ui.workspace === Workspace.Game)
      app.steps(20)
      val session = model.play.session.get
      val frames = session.frames
      frame = app.capture()
      save(frame, "6-playing")
      assert(ui.gameBox.width > 100f)
      assert(count(frame, ui.gameBox, (54, 84, 102)) > 50, "no game pixels in the Game screen")
      app.steps(10)
      assert(session.frames > frames, "the game does not advance")
      assert(session.error.isEmpty, session.error.getOrElse(""))
      // Input reaches the game: Enter starts it, as the start button would.
      app.click(ui.gameBox.centerX, ui.gameBox.centerY)
      app.tap(Keys.Enter)
      app.steps(5)
      val running = session.tree.currentScene.get
      assert(running.getNode[Node2D]("Player").visible, "the game did not start")
      assert(running ne doc.root.get)
      frame = app.capture()
      save(frame, "7-game-started")

      // 8. Stop: back to the scene, untouched.
      app.tap(Keys.F8)
      assert(!model.play.isRunning)
      assert(ui.workspace === Workspace.Editor2D)
      assert(!doc.isDirty)
      assert(doc.text === onDisk)
      app.steps(2)
      frame = app.capture()
      save(frame, "8-stopped")

      // 9. An image dragged from the FileSystem dock to the viewport: a
      // Sprite2D where it is dropped, a child of the selected node as in
      // Godot, undone with Ctrl+Z.
      val image = ui.fileRows.getOrElse("sprites/mobs.png", fail(s"no row for the image: ${ui.fileRows.keys}"))
      assert(doc.selection === Vector(start))
      val children = start.childCount
      val dropAt = Vec2(ui.editBox.x + ui.editBox.width * 0.6f, ui.editBox.y + ui.editBox.height * 0.4f)
      app.drag(Vec2(image.x + 50f, image.centerY), dropAt)
      assert(start.childCount === children + 1, model.log.lines.mkString("\n"))
      val sprite = start.children.last.asInstanceOf[Sprite2D]
      assert(sprite.texture.map(_.resourcePath).contains("sprites/mobs.png"))
      val expected = ui.camera(doc).toWorld(Vec2(dropAt.x - ui.editBox.x, dropAt.y - ui.editBox.y))
      assert((sprite.globalPosition - expected).norm < 2f / ui.camera(doc).zoom + 1f, s"${sprite.globalPosition} vs $expected")
      app.steps(3)
      frame = app.capture()
      save(frame, "9-dropped")
      app.chord(Keys.LeftControl)(Keys.Z)
      assert(start.childCount === children)
      assert(!doc.isDirty)

      assert(problems.isEmpty, problems.mkString("\n"))

      // The session is saved for the next start.
      app.saveSession()
      assert(Files.exists(project.resolve(".sgl-editor/session.json")))
    } finally app.stop()
  }
}
