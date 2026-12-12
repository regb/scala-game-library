package sgl.examples.beacon

import java.nio.file.Paths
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
      def check(name: String, tile: Int, lamp: Int): Unit = {
        val frame = sys.env.get("TEST_UNDECLARED_OUTPUTS_DIR") match {
          case Some(dir) => driver.savePng(Paths.get(dir, name + ".png"))
          case None => driver.capture()
        }
        def rgb(x: Int, y: Int): Int = {
          val offset = (y * frame.width + x) * 4
          (0 until 3).foldLeft(0)((n, i) => (n << 8) | (frame.rgba(offset + i) & 255))
        }
        assert(rgb(16 + tile * 32, 44) == 0x58f6cf)
        assert(rgb(136, 25) == lamp)
        assert(rgb(64, 25) == (if(tile == 2) 0xfff3ce else 0x272454))
        for(i <- 1 to 2) assert((rgb(16 + i * 32, 49) == 0xfff3ce) == (i > tile))
      }
      check("start", 0, 0x272454)
      driver.press(Input.Keys.Right)
      check("one", 1, 0x272454)
      driver.press(Input.Keys.Right)
      check("two", 2, 0xfff3ce)
    } finally app.stop()
  }
}
