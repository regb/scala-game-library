package sgl.desktop

import java.util.TimeZone

import org.scalatest.funsuite.AnyFunSuite
import sgl.DesktopSystemProvider

class UtcOffsetSuite extends AnyFunSuite {
  private object backend extends DesktopSystemProvider

  private def withZone[A](id: String)(body: => A): A = {
    val saved = TimeZone.getDefault
    TimeZone.setDefault(TimeZone.getTimeZone(id))
    try body finally TimeZone.setDefault(saved)
  }

  private val Hour = 3600L * 1000L
  // 2026-01-15 and 2026-07-15, 12:00 UTC.
  private val Winter = 1768478400000L
  private val Summer = 1784116800000L

  test("utcOffsetMillis follows the default time zone, daylight saving included") {
    withZone("Europe/Zurich") {
      assert(backend.System.utcOffsetMillis(Winter) == 1 * Hour)
      assert(backend.System.utcOffsetMillis(Summer) == 2 * Hour)
    }
    withZone("America/Los_Angeles") {
      assert(backend.System.utcOffsetMillis(Winter) == -8 * Hour)
      assert(backend.System.utcOffsetMillis(Summer) == -7 * Hour)
    }
    withZone("Asia/Manila") {
      assert(backend.System.utcOffsetMillis(Summer) == 8 * Hour)
    }
  }
}
