package sgl.editor.gui.gallery

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite

import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.Input.{Keys, MouseButtons}
import sgl.desktop.DesktopFrameIO
import sgl.editor.gui.Box
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.render.Color
import sgl.util.NoLoggingProvider

/** The gallery on OpenGL in software, driven by scripted input: checks a few
  * pixels of what it draws, and leaves screenshots in the outputs of the test
  * for a human to look at.
  */
class GalleryHeadlessSuite extends AnyFunSuite {

  private final class App extends HeadlessOpenGLApp with GalleryApp with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 800)

    def steps(n: Int): Unit = (0 until n).foreach(_ => step(1.0 / 60.0))

    def capture(): CapturedFrame = {
      val pending = captureNextFrame()
      step(1.0 / 60.0)
      pending.value.flatMap(_.toOption).get
    }

    def click(x: Float, y: Float): Unit = {
      Controller.mouseMoved(x.toInt, y.toInt)
      step(1.0 / 60.0)
      Controller.mouseDown(x.toInt, y.toInt, MouseButtons.Left)
      Controller.mouseUp(x.toInt, y.toInt, MouseButtons.Left)
      steps(3)
    }

    def tap(key: Keys.Key): Unit = {
      Controller.keyDown(key)
      Controller.keyUp(key)
      step(1.0 / 60.0)
    }
  }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  private def rgb(c: Color): (Int, Int, Int) =
    ((c.red * 255f).round, (c.green * 255f).round, (c.blue * 255f).round)

  private def near(a: (Int, Int, Int), b: (Int, Int, Int), tolerance: Int = 3): Boolean =
    (a._1 - b._1).abs <= tolerance && (a._2 - b._2).abs <= tolerance && (a._3 - b._3).abs <= tolerance

  /** Whether some pixel of the box is light, as text is on the dark theme. */
  private def hasLightPixel(frame: CapturedFrame, box: Box): Boolean = {
    var found = false
    var y = box.y.toInt
    while(!found && y < box.bottom.toInt) {
      var x = box.x.toInt
      while(!found && x < box.right.toInt) {
        val (r, g, b) = pixel(frame, x, y)
        found = r > 150 && g > 150 && b > 150
        x += 1
      }
      y += 1
    }
    found
  }

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(java.lang.System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { dir =>
      val _ = DesktopFrameIO.writePng(frame, Paths.get(dir, s"gallery-$name.png"))
    }

  test("the gallery draws its docks, opens a menu, and edits a tree, a text field and a number field") {
    val app = new App
    app.start()
    try {
      app.steps(4)
      val colors = app.gui.theme.colors
      val first = app.capture()
      save(first, "initial")

      // The menu bar, with its titles in light text.
      assert(near(pixel(first, 1000, 6), rgb(colors.background)))
      assert(hasLightPixel(first, Box(0f, 0f, 60f, 28f)), "No text in the menu bar")

      // The docks of Godot's layout, each where the layout puts it.
      val boxes = app.state.panelBoxes
      Seq("Scene", "FileSystem", "Main", "Output", "Inspector").foreach(name => assert(boxes.contains(name), name))
      val scene = boxes("Scene")
      val inspector = boxes("Inspector")
      val main = boxes("Main")
      assert(scene.x < main.x && main.right < inspector.x && scene.bottom <= boxes("FileSystem").y)
      // Below its properties, the inspector shows its panel.
      assert(near(pixel(first, inspector.centerX.toInt, (inspector.bottom - 8f).toInt), rgb(colors.panel)))
      assert(hasLightPixel(first, Box(inspector.x, inspector.y, inspector.width, 120f)), "No text in the inspector")
      assert(hasLightPixel(first, Box(scene.x, scene.y, scene.width, 120f)), "No rows in the scene dock")

      // The viewport shows the texture the game draws into: sky in its corner.
      val view = app.state.viewportBox
      assert(view.width > 100f && view.height > 100f)
      assert(near(pixel(first, (view.x + 3f).toInt, (view.y + 3f).toInt), (41, 61, 92), tolerance = 6))

      // The Scene menu opens under its title, over the toolbar.
      val probe = (10, 45)
      assert(!near(pixel(first, probe._1, probe._2), rgb(colors.popup), tolerance = 2))
      app.click(20f, 14f)
      val menu = app.capture()
      save(menu, "menu")
      assert(near(pixel(menu, probe._1, probe._2), rgb(colors.popup)), s"No menu at $probe: ${pixel(menu, probe._1, probe._2)}")
      app.tap(Keys.Escape)
      app.steps(2)
      assert(!near(pixel(app.capture(), probe._1, probe._2), rgb(colors.popup), tolerance = 2))

      // A click on the third row of the scene tree selects it.
      val sceneTree = app.state.panelBoxes("Scene")
      val rowHeight = app.gui.theme.metrics.treeRowHeight
      val toolbar = app.gui.theme.metrics.rowHeight + app.gui.theme.metrics.spacing
      app.click(sceneTree.x + 90f, sceneTree.y + toolbar + 2.5f * rowHeight)
      assert(app.state.sceneSelection.length == 1)
      val selected = app.state.byId(app.state.sceneSelection.head)
      assert(selected.name == "HUD", selected.name)

      // Typing a new name in the inspector: Ctrl+A, text, Enter.
      val name = app.state.nameFieldBox
      assert(!name.isEmpty)
      app.click(name.centerX, name.centerY)
      Chords(app).ctrlA()
      app.Controller.textInput("Hero")
      app.step(1.0 / 60.0)
      app.tap(Keys.Enter)
      app.steps(2)
      assert(app.state.nodeName == "Hero")

      // Dragging the rotation sideways changes it.
      val rotation = app.state.rotationFieldBox
      assert(!rotation.isEmpty)
      val (rx, ry) = (rotation.centerX.toInt, rotation.centerY.toInt)
      app.Controller.mouseMoved(rx, ry)
      app.step(1.0 / 60.0)
      app.Controller.mouseDown(rx, ry, MouseButtons.Left)
      app.step(1.0 / 60.0)
      app.Controller.mouseMoved(rx + 20, ry)
      app.step(1.0 / 60.0)
      app.Controller.mouseMoved(rx + 120, ry)
      app.step(1.0 / 60.0)
      app.Controller.mouseUp(rx + 120, ry, MouseButtons.Left)
      app.steps(2)
      assert(app.state.rotation > 5f, s"Rotation ${app.state.rotation}")
      assert(app.state.output.exists(_.startsWith("Rotation set to")))

      // A click in the viewport is forwarded to it, in its own pixels.
      val events = app.state.viewportEvents
      app.click(view.x + view.width / 4f, view.y + view.height / 2f)
      assert(app.state.viewportEvents > events)
      assert((app.state.marker.x - 120f).abs < 4f && (app.state.marker.y - 135f).abs < 4f, app.state.marker.toString)

      // The panel of every icon, next to the output.
      app.state.showIcons = true
      app.steps(3)
      val icons = app.capture()
      save(icons, "icons")
      assert(app.state.panelBoxes.contains("Icons"))
      assert(hasLightPixel(icons, app.state.panelBoxes("Icons")), "No icons drawn")

      // The About dialog, from the History dock, dims the screen.
      app.state.wantMessage = true
      app.steps(3)
      val dialog = app.capture()
      save(dialog, "dialog")
      val dimmed = pixel(dialog, 1000, 6)
      assert(dimmed._1 < rgb(colors.background)._1, s"Not dimmed: $dimmed")
      // Escape clicks its last button, Cancel, and closes it.
      app.tap(Keys.Escape)
      app.steps(2)
      val last = app.capture()
      save(last, "final")
      assert(app.state.output.contains("About: Cancel"))
      assert(near(pixel(last, 1000, 6), rgb(colors.background)))
    } finally app.stop()
  }

  /** Chords on the controller of the headless application. */
  private final case class Chords(app: App) {
    def ctrlA(): Unit = {
      app.Controller.keyDown(Keys.LeftControl)
      app.Controller.keyDown(Keys.A)
      app.Controller.keyUp(Keys.A)
      app.Controller.keyUp(Keys.LeftControl)
      app.step(1.0 / 60.0)
    }
  }
}
