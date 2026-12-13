package sgl.examples.beacon

import java.nio.file.{Files, Paths}
import org.scalatest.funsuite.AnyFunSuite
import sgl.{DesktopSystemProvider, Input}
import sgl.headless.opengl.{HeadlessDriver, HeadlessOpenGLApp}
import sgl.util.NoLoggingProvider

class BeaconSuite extends AnyFunSuite {
  test("only the second star lights the beacon") {
    object app extends HeadlessOpenGLApp with BeaconRun with DesktopSystemProvider with NoLoggingProvider {
      override val frameDimension = (160, 80)
    }
    app.start()
    try {
      val driver = new HeadlessDriver(app)
      val root = Paths.get(sys.env.getOrElse("TEST_UNDECLARED_OUTPUTS_DIR", sys.props("java.io.tmpdir")))
      val dir = sys.env.get("BEACON_RUN_ID") match {
        case Some(id) =>
          require(id.matches("bazel-beacon[.][a-zA-Z0-9]+"))
          Files.createDirectory(root.resolve(id))
        case None => Files.createTempDirectory(root, "beacon-")
      }
      val dark = 0x272454
      val lit = 0xfff3ce
      def check(name: String, tile: Int, lamp: Int): Unit = {
        val action = Seq("before input", "Right once, first pickup", "Right twice, second pickup")(tile)
        val artifact = dir.getFileName.toString + "/" + name + ".png"
        val frame = driver.savePng(dir.resolve(name + ".png"))
        info(s"$name ($action) saved $artifact")
        def rgb(x: Int, y: Int): Int = {
          val offset = (y * frame.width + x) * 4
          (0 until 3).foldLeft(0)((n, i) => (n << 8) | (frame.rgba(offset + i) & 255))
        }
        def expect(subject: String, x: Int, y: Int, expected: String)(describe: Int => String): Unit = {
          val color = rgb(x, y)
          val observed = describe(color)
          if(observed != expected)
            fail(f"$name ($action) $subject at ($x,$y) expected $expected, observed $observed (#$color%06x), see $artifact")
        }
        expect("robot", 16 + tile * 32, 44, "teal")(c => if(c == 0x58f6cf) "teal" else "unexpected color")
        def light(c: Int): String = if(c == lit) "lit" else if(c == dark) "dark" else "unexpected color"
        expect("lamp", 136, 25, light(lamp))(light)
        expect("beam", 64, 25, if(tile == 2) "lit" else "dark")(light)
        for(i <- 1 to 2)
          expect(s"star $i", 16 + i * 32, 49, if(i > tile) "visible" else "gone")(c =>
            if(c == lit) "visible" else "gone")
      }
      check("start", 0, 0x272454)
      driver.press(Input.Keys.Right)
      check("one", 1, 0x272454)
      driver.press(Input.Keys.Right)
      check("two", 2, 0xfff3ce)
    } finally app.stop()
  }
}
