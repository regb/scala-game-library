package sgl.examples.scenetree.dodge

import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider}
import sgl.Input.{Keys, MouseButtons}
import sgl.assets.AssetReloadHub
import sgl.engine.scenetree._
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

/** The game made of scene files, run without a window: scripted input, and
  * what it draws checked pixel by pixel.
  */
class DodgeHeadlessSuite extends AnyFunSuite {

  private class App(size: (Int, Int)) extends HeadlessOpenGLApp
      with core.AbstractApp
      with core.GeneratedAssetsProvider
      with DesktopSystemProvider
      with NoLoggingProvider {
    override val frameDimension: (Int, Int) = size
  }

  // With asset reloads, as a development build has them.
  private final class ReloadingApp extends App((480, 720)) {
    override lazy val AssetReloads: AssetReloadHub = new AssetReloadHub()
  }

  private val Step = 1.0 / 60.0

  private def startedApp(size: (Int, Int) = (480, 720)): App = started(new App(size))

  private def started[A <: App](app: A): A = {
    app.start()
    val deadline = java.lang.System.nanoTime() + 30_000_000_000L
    while(!app.isSceneStarted && app.startFailure.isEmpty && java.lang.System.nanoTime() < deadline) {
      app.step(Step)
      Thread.sleep(5)
    }
    assert(app.startFailure.isEmpty, app.startFailure.getOrElse(""))
    assert(app.isSceneStarted, "the main scene did not start")
    app
  }

  private def main(app: App): core.Main = app.sceneView.tree.currentScene.get.asInstanceOf[core.Main]

  test("the title screen, a click on Start, moving, creeps, a hit and a restart") {
    val app = startedApp()
    try {
      val game = main(app)
      val hud = game.getNode[core.Hud]("HUD")
      val player = game.getNode[core.Player]("Player")
      assert(game.getNode[Label]("HUD/Message").text === "Dodge the Creeps!")
      assert(hud.isStartButtonShown)
      assert(!player.visible)

      var frame = capture(app)
      save(frame, "title")
      // The background, the color of the ColorRect.
      assertColor(pixel(frame, 5, 300), (54, 84, 102))
      // The start button, at the bottom middle: 200 by 80, 80 from the bottom.
      assertColor(pixel(frame, 150, 590), (51, 51, 61))
      // Its text is lighter.
      assert(lightPixels(frame, 150, 570, 330, 630) > 20, "the text of the button")

      // The mouse over the button lights it up, a click starts the game.
      app.Controller.mouseMoved(150, 590)
      frame = capture(app)
      assertColor(pixel(frame, 150, 590), (66, 66, 82))
      app.Controller.mouseDown(150, 590, MouseButtons.Left)
      app.step(Step)
      app.Controller.mouseUp(150, 590, MouseButtons.Left)
      app.step(Step)
      assert(!hud.isStartButtonShown)
      assert(player.visible)
      assert(player.position === sgl.geometry.Vec2(240, 450))
      assert(game.getNode[Label]("HUD/Message").text === "Get Ready")
      // The click went to the button, not to the player's pointer moves.
      app.step(Step)
      assert(player.position === sgl.geometry.Vec2(240, 450))

      frame = capture(app)
      save(frame, "ready")
      // The player, cyan, where it starts.
      val (r, g, b) = pixel(frame, 240, 450)
      assert(b > 200 && g > 150 && r < 120, s"expected the player at (240, 450), got ($r, $g, $b)")

      // Right for half a second: 400 pixels a second, up to the edge.
      app.Controller.keyDown(Keys.Right)
      (0 until 30).foreach(_ => app.step(Step))
      app.Controller.keyUp(Keys.Right)
      app.step(Step)
      assert(player.position.x > 400f && player.position.x <= 480f, s"${player.position}")
      assert(player.getNode[AnimatedSprite2D]("AnimatedSprite2D").animation === "walk")

      // After the 2 seconds of the start timer, a creep every half second.
      (0 until 180).foreach(_ => app.step(Step))
      assert(game.spawned >= 2, s"spawned ${game.spawned}")
      assert(game.score >= 1)
      val mobs = app.sceneView.tree.getNodesInGroup("mobs")
      assert(mobs.nonEmpty)
      frame = capture(app)
      save(frame, "creeps")

      // A creep on the player: hit, game over.
      val mob = mobs.head.asInstanceOf[core.Mob]
      mob.velocity = sgl.geometry.Vec2(0, 0)
      mob.position = player.position
      app.step(Step)
      app.step(Step)
      assert(!player.visible)
      assert(game.getNode[Label]("HUD/Message").text === "Game Over")
      assert(game.getNode[Timer]("MobTimer").isStopped)
      val scoreAtEnd = game.score
      frame = capture(app)
      save(frame, "game-over")
      // The camera shakes: the background still covers every edge.
      assert(game.getNode[Camera2D]("Camera2D").offset != sgl.geometry.Vec2(0, 0))
      Seq((0, 300), (479, 300), (240, 0), (240, 719)).foreach((x, y) => assertColor(pixel(frame, x, y), (54, 84, 102)))

      // The message timer, then a second, and Start is back; Enter starts again.
      (0 until 200).foreach(_ => app.step(Step))
      assert(game.score === scoreAtEnd)
      assert(hud.isStartButtonShown)
      app.Controller.keyDown(Keys.Enter)
      app.step(Step)
      app.Controller.keyUp(Keys.Enter)
      app.step(Step)
      assert(player.visible)
      assert(game.score === 0)
      // The creeps of the last game were freed.
      assert(app.sceneView.tree.getNodesInGroup("mobs").isEmpty)
    } finally app.stop()
  }

  test("the base size is kept on a wider window, with bars on the sides") {
    val app = startedApp((960, 720))
    try {
      assert(app.sceneView.viewportSize === sgl.geometry.Vec2(480, 720))
      val frame = capture(app)
      save(frame, "wide")
      assertColor(pixel(frame, 20, 360), (0, 0, 0))
      assertColor(pixel(frame, 940, 360), (0, 0, 0))
      assertColor(pixel(frame, 245, 300), (54, 84, 102))
      // The start button is in the middle of the window: 480 + 150 - 240.
      assertColor(pixel(frame, 390, 590), (51, 51, 61))
      // A click is mapped to the viewport.
      app.Controller.mouseDown(390, 590, MouseButtons.Left)
      app.step(Step)
      app.Controller.mouseUp(390, 590, MouseButtons.Left)
      app.step(Step)
      assert(main(app).getNode[core.Player]("Player").visible)
    } finally app.stop()
  }

  test("a changed scene file reloads the running scene") {
    val app = started(new ReloadingApp)
    try {
      val before = main(app)
      before.score = 42
      app.AssetReloads.reloadPaths(Seq("text/scenes/hud.scene.json"))
      val deadline = java.lang.System.nanoTime() + 20_000_000_000L
      while((app.sceneView.tree.currentScene.forall(_ eq before)) && java.lang.System.nanoTime() < deadline) app.step(Step)
      val after = main(app)
      assert(after ne before)
      assert(after.score === 0)
      assert(before.isFreed)
      assert(after.getNode[Label]("HUD/Message").text === "Dodge the Creeps!")
    } finally app.stop()
  }

  private def capture(app: App): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(Step)
    pending.value.flatMap(_.toOption).getOrElse(throw new IllegalStateException("No frame captured"))
  }

  private def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  private def assertColor(actual: (Int, Int, Int), expected: (Int, Int, Int)): Unit = {
    val close = math.abs(actual._1 - expected._1) <= 3 && math.abs(actual._2 - expected._2) <= 3 && math.abs(actual._3 - expected._3) <= 3
    assert(close, s"expected $expected, got $actual")
  }

  private def lightPixels(frame: CapturedFrame, x0: Int, y0: Int, x1: Int, y1: Int): Int =
    (for(y <- y0 until y1; x <- x0 until x1) yield pixel(frame, x, y)).count((r, g, b) => r > 150 && g > 150 && b > 150)

  private def save(frame: CapturedFrame, name: String): Unit =
    Option(java.lang.System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).foreach { directory =>
      val image = new BufferedImage(frame.width, frame.height, BufferedImage.TYPE_INT_RGB)
      for(y <- 0 until frame.height; x <- 0 until frame.width) {
        val (r, g, b) = pixel(frame, x, y)
        image.setRGB(x, y, (r << 16) | (g << 8) | b)
      }
      val _ = ImageIO.write(image, "png", new File(directory, s"dodge-$name.png"))
    }
}
