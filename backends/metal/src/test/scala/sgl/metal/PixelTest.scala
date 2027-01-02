package sgl
package metal

import scala.util.{Failure, Success, Try}

/** Tests that look at the pixels of frames. Their `main` ends with `finish`. */
trait PixelTest {
  protected val Assets = "backends/metal/src/test/assets/"

  protected val Black = (0, 0, 0)
  protected val Red = (255, 0, 0)
  protected val Green = (0, 255, 0)
  protected val Blue = (0, 0, 255)

  private var failures = 0

  protected def test(name: String)(body: => Unit): Unit = Try(body) match {
    case Success(_) => println("ok: " + name)
    case Failure(error) =>
      failures += 1
      println("FAILED: " + name)
      error.printStackTrace()
  }

  protected def finish(): Unit = if(failures > 0) {
    println(s"$failures failed")
    sys.exit(1)
  }

  protected def check(condition: Boolean, message: => String): Unit = if(!condition) throw new AssertionError(message)

  protected def pixel(frame: CapturedFrame, x: Int, y: Int): (Int, Int, Int) = {
    val at = y * frame.rowStride + x * 4
    (frame.rgba(at) & 0xff, frame.rgba(at + 1) & 0xff, frame.rgba(at + 2) & 0xff)
  }

  // Devices round what they blend differently.
  protected def near(a: (Int, Int, Int), b: (Int, Int, Int), by: Int = 1): Boolean =
    scala.math.abs(a._1 - b._1) <= by && scala.math.abs(a._2 - b._2) <= by && scala.math.abs(a._3 - b._3) <= by

  protected def checkPixel(frame: CapturedFrame, x: Int, y: Int, expected: (Int, Int, Int)): Unit = {
    val actual = pixel(frame, x, y)
    check(near(actual, expected), s"The pixel at $x, $y is $actual instead of $expected")
  }

  protected def checkFails[E](result: Try[?])(implicit expected: scala.reflect.ClassTag[E]): Unit = result match {
    case Failure(expected(_)) => ()
    case other => check(false, s"$other instead of ${expected.runtimeClass.getName}")
  }
}
