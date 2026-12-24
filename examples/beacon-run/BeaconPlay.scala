package sgl.examples.beacon

import stainless.annotation._
import java.nio.file.{Files, Path}
import net.liftweb.json._
import net.liftweb.json.JsonDSL._
import scala.util.control.NonFatal
import sgl.{DesktopSystemProvider, Input}
import sgl.engine.gameobject.GameBuilder
import sgl.headless.opengl.{HeadlessDriver, HeadlessOpenGLApp}
import sgl.util.NoLoggingProvider

/** Experimental local exploration. BeaconSuite owns the game's acceptance checks. */
@extern // a development tool, which checks its input when it runs
object BeaconPlay {
  private case class Snapshot(tile: Int, collected: Int, lit: Boolean)
  private class App extends HeadlessOpenGLApp with BeaconRun with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension = (160, 80)
    var latest: Option[Snapshot] = None
    override def configure(game: GameBuilder): Unit = {
      super.configure(game)
      game.setGlobal[CoastProbe](new CoastProbe {
        def record(tile: Int, collected: Int, lit: Boolean): Unit =
          latest = Some(Snapshot(tile, collected, lit))
      })
    }
  }

  private enum Action {
    case Right, Tap
    case Step(frames: Int)
    case Shot(name: String, count: Int, lit: Boolean)
  }
  import Action._

  private def parseScript(args: List[String]): List[Action] = {
    require(args.size <= 64, "at most 64 actions")
    val actions = args.map { arg =>
      arg.trim.split("\\s+").toList match {
        case List("right") => Right
        case List("tap") => Tap
        case List("step", n) if n.toIntOption.exists(i => i > 0 && i <= 600) => Step(n.toInt)
        case List("shot", name, n, lamp)
            if name.matches("[a-zA-Z][a-zA-Z0-9_-]{0,47}") && n.matches("[012]") && Set("dark", "lit")(lamp) =>
          Shot(name, n.toInt, lamp == "lit")
        case _ => throw new IllegalArgumentException(s"invalid '$arg', use right, tap, step 1..600 or shot NAME 0..2 dark|lit")
      }
    }
    val names = actions.collect { case Shot(name, _, _) => name }
    require(names.nonEmpty && names.distinct == names, "provide at least one shot and unique names")
    actions
  }

  private[beacon] def run(args: List[String], dir: Path, readyLimit: Int = 120): (Int, JValue) = {
    var shots = List.empty[JValue]
    def result(code: Int, message: String): (Int, JValue) =
      code -> (("exit" -> code) ~ ("message" -> message) ~ ("directory" -> dir.toString) ~
        ("actions" -> args) ~ ("shots" -> JArray(shots.reverse)))

    val actions = try parseScript(args) catch {
      case e: IllegalArgumentException => return result(2, e.getMessage)
    }
    try {
      val app = new App
      app.start()
      try {
        val driver = new HeadlessDriver(app)
        driver.stepUntil("coast rendered", readyLimit)(app.latest.isDefined)
        val pending = actions.iterator
        while(pending.hasNext) pending.next() match {
          case Right => driver.press(Input.Keys.Right)
          case Tap => driver.tap(80, 40)
          case Step(frames) => driver.step(frames)
          case Shot(name, count, lit) =>
            val file = dir.resolve(name + ".png")
            val frame = driver.savePng(file)
            val state = app.latest.get
            val offset = (25 * frame.width + 136) * 4
            val rgb = (0 until 3).foldLeft(0)((n, i) => (n << 8) | (frame.rgba(offset + i) & 255))
            val matches = state.collected == count && state.lit == lit &&
              rgb == (if(lit) 0xfff3ce else 0x272454)
            shots ::= ("name" -> name) ~ ("png" -> file.toString) ~ ("tile" -> state.tile) ~
              ("collected" -> state.collected) ~ ("lit" -> state.lit) ~ ("lampRGB" -> f"#$rgb%06x") ~
              ("expectedCollected" -> count) ~ ("expectedLit" -> lit) ~ ("matches" -> matches)
            if(!matches) return result(1, s"$name mismatch")
        }
        result(0, "complete")
      } finally app.stop()
    } catch {
      case e: LinkageError => result(3, e.toString)
      case NonFatal(e) => result(3, e.toString)
    }
  }

  def main(args: Array[String]): Unit = {
    val (code, json) = run(args.toList, Files.createTempDirectory("beacon-play-"))
    println(compactRender(json))
    sys.exit(code)
  }
}
