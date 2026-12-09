package sgl.examples.gameobject.helloui

import java.nio.file.Paths

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, Input}
import sgl.headless.opengl.{HeadlessDriver, HeadlessOpenGLApp}
import sgl.ui.Bounds
import sgl.util.NoLoggingProvider

/** The interface of the example, used as a player would and read from the screen. */
class HelloUiHeadlessSuite extends AnyFunSuite {
  private final class App extends HeadlessOpenGLApp with core.AbstractApp with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (800, 600)
  }

  private def playing(test: (App, HeadlessDriver) => Unit): Unit = {
    val app = new App
    val driver = new HeadlessDriver(app)
    app.start()
    try {
      driver.step(2)
      test(app, driver)
    } finally app.stop()
  }

  private def click(driver: HeadlessDriver, at: Bounds): Unit = driver.click(at.centerX.toInt, at.centerY.toInt)
  private def of(app: App, key: String): Bounds = app.ui.boundsOfKey(key).getOrElse(fail(s"Nothing of key $key is shown"))

  private def rgb(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }
  private def save(driver: HeadlessDriver, name: String): CapturedFrame =
    Option(System.getenv("TEST_UNDECLARED_OUTPUTS_DIR")).fold(driver.capture())(directory => driver.savePng(Paths.get(directory, name)))

  test("buttons are drawn where the interface says, and pressed with the mouse") {
    playing { (app, driver) =>
      val counter = app.ui.boundsOfText("Clicks: 0").getOrElse(fail("no counter"))
      val before = save(driver, "hud.png")
      // The middle of the screen is the background, and the button is not.
      val background = rgb(before, 400, 300)
      assert(rgb(before, counter.x.toInt - 6, counter.y.toInt - 12) == background, "above the button")
      assert(rgb(before, counter.x.toInt - 6, counter.centerY.toInt) != background, "the skin of the button, left of its text")
      driver.click(counter.centerX.toInt, counter.centerY.toInt)
      driver.click(counter.centerX.toInt, counter.centerY.toInt)
      assert(app.settings.clicks == 2 && app.ui.boundsOfText("Clicks: 2").nonEmpty)
    }
  }

  test("a screen is opened, used with the mouse and the keyboard, and closed") {
    playing { (app, driver) =>
      val before = driver.capture()
      click(driver, of(app, "open"))
      assert(app.settings.open && app.ui.blocked)
      val opened = save(driver, "settings.png")
      // What is behind a modal screen is made darker.
      assert(rgb(opened, 780, 580)._3 < rgb(before, 780, 580)._3)

      // The counter is behind the screen, out of reach.
      val clicks = app.settings.clicks
      driver.click(60, 30)
      assert(app.settings.clicks == clicks)

      click(driver, of(app, "name"))
      assert(app.ui.isEditing)
      driver.text(" L.")
      driver.press(Input.Keys.Backspace)
      assert(app.settings.name == "Ada L")

      val volume = of(app, "volume")
      driver.drag(volume.x.toInt + 8, volume.centerY.toInt, (volume.x + volume.width).toInt + 40, volume.centerY.toInt)
      assert(app.settings.volume == 10f)

      click(driver, of(app, "sound"))
      assert(!app.settings.sound)
      click(driver, of(app, "mark"))
      assert(app.settings.mark == 1)

      // The list scrolls under the wheel: what was at its top no longer is.
      val list = of(app, "players")
      val first = app.ui.boundsOfText("Player 1").get.y
      driver.move(list.centerX.toInt, list.centerY.toInt)
      driver.wheel(2f)
      assert(app.ui.boundsOfText("Player 1").get.y < first)

      driver.press(Input.Keys.Escape)
      assert(!app.settings.open && !app.ui.blocked)
      assert(app.ui.layerNames == Vector("hud", "toast"))
      val _ = save(driver, "saved.png")
      driver.step(180)
      assert(app.ui.layerNames == Vector("hud"), "the notice goes away by itself")
    }
  }
}
