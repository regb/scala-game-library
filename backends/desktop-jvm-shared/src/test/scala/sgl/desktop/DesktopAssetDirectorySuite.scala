package sgl.desktop

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.nio.file.attribute.FileTime

import org.scalatest.funsuite.AnyFunSuite
import sgl.DesktopSystemProvider
import sgl.assets.{AssetFactory, AssetRuntime, DrawableAsset}

class DesktopAssetDirectorySuite extends AnyFunSuite {

  private val level = AssetFactory.text("text/level.txt")

  // A game with its own `frame`, which never drains nor polls by itself.
  private final class Game(directory: Path) extends DesktopSystemProvider with AssetRuntime with DesktopAssetDirectory {
    override def drawableAssetFromUri(uri: String): DrawableAsset = throw new NoSuchElementException(uri)
    override protected def desktopAssetDirectory: Option[Path] = Some(directory)
    override protected def desktopAssetPollMillis: Long = 0L
    override def frame(dt: Double): Unit = ()
  }

  // Every write gets a later modification time than the previous one, so a
  // poll in the same millisecond still sees it.
  private var clock = java.lang.System.currentTimeMillis() - 60_000L
  private def write(directory: Path, path: String, text: String): Unit = {
    val file = directory.resolve(path)
    Files.createDirectories(file.getParent)
    Files.write(file, text.getBytes(UTF_8))
    clock += 1000L
    val _ = Files.setLastModifiedTime(file, FileTime.fromMillis(clock))
  }

  // Steps the game as its platform runner does, until `done`.
  private def frames(game: Game, what: String)(done: => Boolean): Unit = {
    val deadline = java.lang.System.nanoTime() + 20_000_000_000L
    while(!done) {
      if(java.lang.System.nanoTime() > deadline) fail(s"timed out waiting for $what")
      game.beforeFrame()
      game.frame(0.016)
      Thread.sleep(5)
    }
  }

  test("a changed file is found and reloaded before a frame, without the game asking") {
    val directory = Files.createTempDirectory("sgl-asset-directory")
    try {
      write(directory, "text/level.txt", "one")
      val game = new Game(directory)
      val live = game.liveText(level)(_.mkString)
      frames(game, "the level")(live.get.nonEmpty)
      assert(live() == "one")

      write(directory, "text/level.txt", "two")
      frames(game, "the reload")(live.version == 1)
      assert(live() == "two")
    } finally {
      val files = Files.walk(directory)
      try files.sorted(java.util.Comparator.reverseOrder[Path]()).forEach(file => { val _ = Files.deleteIfExists(file) })
      finally files.close()
    }
  }
}
