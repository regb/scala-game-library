package sgl.engine.scenetree.gl

import org.scalatest.funsuite.AnyFunSuite

import sgl.{Application, CapturedFrame, DesktopSystemProvider}
import sgl.Input.MouseButtons
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.render.{Color, Frame, RenderTarget, TextureTarget}
import sgl.render.opengl.OpenGLRenderer
import sgl.util.NoLoggingProvider

/** The editor's situation: two trees in one program, each drawn into its own
  * texture target with its own input, both shown in one frame of the screen.
  */
class TwoViewsSuite extends AnyFunSuite {

  // A scene: a background over the whole viewport, a square in the world
  // seen through a camera, and a button in a canvas layer.
  private def scene(background: String): String =
    s"""{
       |  "format": 1,
       |  "nodes": [
       |    {"name": "Level", "type": "Node"},
       |    {"name": "Background", "type": "ColorRect", "parent": ".", "props": {"anchorRight": 1, "anchorBottom": 1, "color": $background}},
       |    {"name": "Camera", "type": "Camera2D", "parent": ".", "props": {"position": [0, 0]}},
       |    {"name": "Square", "type": "Polygon2D", "parent": ".", "props": {"color": [1, 1, 1, 1], "polygon": [[-4, -4], [4, -4], [4, 4], [-4, 4]]}},
       |    {"name": "Hud", "type": "CanvasLayer", "parent": "."},
       |    {"name": "Button", "type": "Button", "parent": "Hud", "props": {"offsetLeft": 0, "offsetTop": 0, "offsetRight": 20, "offsetBottom": 10, "text": "", "normalColor": [0, 1, 0, 1], "hoverColor": [0, 1, 0, 1], "pressedColor": [0, 1, 0, 1]}}
       |  ]
       |}""".stripMargin

  private final class App extends HeadlessOpenGLApp with Application with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (128, 48)
    var renderer: OpenGLRenderer = null
    var left: SceneView = null
    var right: SceneView = null

    override def create(): Unit = {
      renderer = new OpenGLRenderer(this)
      val loader = SceneLoader.inMemory(NodeTypes.builtin, Map(
        "red.scene.json" -> scene("[1, 0, 0, 1]"),
        "blue.scene.json" -> scene("[0, 0, 1, 1]")
      ))
      def view(path: String): SceneView = {
        val target = renderer.createRenderTarget(64, 48)
        val v = new SceneView(renderer, loader, target, Vec2(64, 48))
        v.changeSceneToFile(path)
        v
      }
      left = view("red.scene.json")
      right = view("blue.scene.json")
    }

    override def frame(dt: Double): Unit = {
      left.frame(dt.toFloat)
      right.frame(dt.toFloat)
      left.draw()
      right.draw()
      renderer.draw(Frame(RenderTarget.Screen, Some(Color.Black))) {
        renderer.render2D.screen() { painter =>
          painter.sprite(left.target.asInstanceOf[TextureTarget].texture, 32f, 24f, 64f, 48f)
          painter.sprite(right.target.asInstanceOf[TextureTarget].texture, 96f, 24f, 64f, 48f)
        }
      }
    }

    override def dispose(): Unit = renderer.dispose()

    def capture(): CapturedFrame = {
      val pending = captureNextFrame()
      step(1.0 / 60.0)
      pending.value.flatMap(_.toOption).get
    }
  }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  test("two trees draw into their targets, shown side by side, each with its own input") {
    val app = new App
    app.start()
    try {
      app.step(1.0 / 60.0)
      var frame = app.capture()
      // Backgrounds.
      assert(pixel(frame, 40, 40) === ((255, 0, 0)))
      assert(pixel(frame, 104, 40) === ((0, 0, 255)))
      // The square at the origin of the world, in the middle through the camera.
      assert(pixel(frame, 32, 24) === ((255, 255, 255)))
      assert(pixel(frame, 96, 24) === ((255, 255, 255)))
      // The buttons at the top left of each target, in their canvas layers.
      assert(pixel(frame, 5, 5) === ((0, 255, 0)))
      assert(pixel(frame, 69, 5) === ((0, 255, 0)))

      // A click on the right one, in the coordinates of its target.
      val leftButton = app.left.tree.currentScene.get.getNode[Button]("Hud/Button")
      val rightButton = app.right.tree.currentScene.get.getNode[Button]("Hud/Button")
      var leftPresses = 0
      var rightPresses = 0
      leftButton.pressed.connect(() => leftPresses += 1)
      rightButton.pressed.connect(() => rightPresses += 1)
      assert(app.right.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(5, 5))))
      assert(app.right.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(5, 5))))
      assert(rightPresses === 1)
      assert(leftPresses === 0)

      // Moving the camera of one tree moves only its world.
      app.left.tree.currentScene.get.getNode[Camera2D]("Camera").position = Vec2(10, 0)
      frame = app.capture()
      assert(pixel(frame, 32, 24) === ((255, 0, 0)))
      assert(pixel(frame, 22, 24) === ((255, 255, 255)))
      assert(pixel(frame, 96, 24) === ((255, 255, 255)))

      // Pausing one tree, as an editor's pause: its timers stop, not the other's.
      val leftTimer = new Timer
      val rightTimer = new Timer
      app.left.tree.root.addChild(leftTimer)
      app.right.tree.root.addChild(rightTimer)
      leftTimer.start(10f)
      rightTimer.start(10f)
      app.left.suspended = true
      (0 until 30).foreach(_ => app.step(1.0 / 60.0))
      assert(leftTimer.timeLeft === 10f)
      assert(rightTimer.timeLeft < 9.6f)
    } finally app.stop()
  }
}
