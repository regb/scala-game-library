package sgl.examples.gameobject.saveslots

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import java.time.Instant

import org.scalatest.funsuite.AnyFunSuite
import sgl.{CapturedFrame, DesktopSystemProvider, SaveSlots}
import sgl.Input.Keys
import sgl.SaveSlots.{Checkpoint, Slot}
import sgl.desktop.{DesktopFrameIO, FileSave, FileSaveComponent}
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.util.NoLoggingProvider

class SaveSlotsHeadlessSuite extends AnyFunSuite {
  private val later = Instant.parse("2026-11-29T18:03:12Z").toEpochMilli
  private val earlier = later - 60000L

  test("three slots, options and Continue survive a restart; pending XP does not") {
    withSaveFile { file =>
      val first = Checkpoint(Progress(1, 50), later, 1L)
      val second = Checkpoint(Progress(1, 50), earlier, 2L)
      val expected = Vector("1" -> Slot.Saved(first), "2" -> Slot.Saved(second), "3" -> Slot.Empty)
      var time = later
      withApp(file, () => time) { app =>
        press(app, Keys.C)
        assert(Files.notExists(file))
        finishRun(app, Keys.Num1)
        assert(Files.notExists(file), "New Game and the victory screen are not commit points")
        press(app, Keys.Enter)
        assert(store(file).read("1") == Slot.Saved(first))

        // Wall time can go backwards. Continue follows commit order, not the clock.
        time = earlier
        finishRun(app, Keys.Num2)
        press(app, Keys.Enter)
        assert(store(file).entries == expected)
        assert(store(file).latest.contains("2" -> second))
        assert(!contrast(file))

        val beforeOptions = Files.readAllBytes(file)
        press(app, Keys.O)
        press(app, Keys.Space)
        press(app, Keys.Escape)
        assert(Files.readAllBytes(file).sameElements(beforeOptions), "Cancel must not write")
        press(app, Keys.O)
        press(app, Keys.Space)
        press(app, Keys.Enter)
        assert(contrast(file))
        assert(store(file).entries == expected, "Applying options must not change any slot")
      }

      val committed = Files.readAllBytes(file)
      withApp(file, () => later) { app =>
        val title = capture(app, "title.png")
        assert(rgbAt(title, 80, 276) == (255, 255, 255))
        assert(rgbAt(title, 470, 276) == (255, 224, 89), "slot 2 shows the latest marker in the persisted palette")
        assert(rgbAt(title, 860, 276) == (255, 255, 255))

        finishRun(app, Keys.C)
        val victory = capture(app, "victory.png")
        assert(rgbAt(victory, 66, 310) == (255, 224, 89), "victory shows a pending checkpoint")
        // Stop before pressing Enter, losing the draft in this session.
      }

      // A process killed during staging could leave a partial temp file. It is not a save.
      val _ = Files.write(file.resolveSibling(".sgl-save-interrupted.tmp"), "#sgl-save-2\nslot.2:SGL-slot|".getBytes(UTF_8))
      assert(Files.readAllBytes(file).sameElements(committed))
      assert(store(file).entries == expected)
      assert(contrast(file))
      withApp(file, () => later) { app =>
        finishRun(app, Keys.C)
        press(app, Keys.Enter)
      }
      assert(store(file).entries == expected.updated(1, "2" -> Slot.Saved(Checkpoint(Progress(2, 0), later, 3L))))
      assert(contrast(file), "committing progress must not change applied options")
    }
  }

  test("a slot from an unknown schema is not empty and is not overwritten") {
    withSaveFile { file =>
      val raw = new FileSave(file.toString)
      val future = "SGL-slot|2|7|0|future payload"
      raw.putString("slot.3", future)
      val checkpoints = store(file)
      assert(checkpoints.read("3") == Slot.Unreadable)
      assert(checkpoints.latest.isEmpty)
      intercept[IllegalArgumentException](checkpoints.commit("3", Progress(), later))
      assert(raw.getString("slot.3").contains(future))
    }
  }

  private class App(file: Path, clock: () => Long) extends HeadlessOpenGLApp
      with AbstractApp
      with FileSaveComponent
      with DesktopSystemProvider
      with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (1280, 720)
    override protected def saveFile: String = file.toString
    override protected def checkpointTimeMillis: Long = clock()
  }

  private def store(file: Path): SaveSlots[Progress] = Checkpoints.open(new FileSave(file.toString))

  private def contrast(file: Path): Boolean = new FileSave(file.toString).getBooleanOrElse(Checkpoints.ContrastKey, false)

  private def withApp(file: Path, clock: () => Long)(body: App => Unit): Unit = {
    val app = new App(file, clock)
    app.start()
    try body(app)
    finally app.stop()
  }

  private def withSaveFile(body: Path => Unit): Unit = {
    val directory = Files.createTempDirectory("sgl-save-slots")
    try body(directory.resolve("test.save"))
    finally {
      val files = Files.list(directory)
      try files.forEach(path => Files.delete(path))
      finally files.close()
      Files.delete(directory)
    }
  }

  private def press(app: App, key: Keys.Key): Unit = {
    app.Controller.keyDown(key)
    app.step(1.0 / 60.0)
    app.Controller.keyUp(key)
    app.step(1.0 / 60.0)
  }

  private def finishRun(app: App, startKey: Keys.Key): Unit = {
    press(app, startKey)
    for(_ <- 1 to 3) press(app, Keys.Space)
  }

  private def capture(app: App, filename: String): CapturedFrame = {
    val pending = app.captureNextFrame()
    app.step(1.0 / 60.0)
    val frame = pending.value.get.get
    assert(frame.width == 1280 && frame.height == 720)
    sys.env.get("TEST_UNDECLARED_OUTPUTS_DIR").foreach { directory =>
      DesktopFrameIO.writePng(frame, Paths.get(directory, filename))
    }
    frame
  }

  private def rgbAt(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val i = (y * frame.width + x) * CapturedFrame.BytesPerPixel
    (frame.rgba(i) & 255, frame.rgba(i + 1) & 255, frame.rgba(i + 2) & 255)
  }
}
