package sgl.html5.testing.model

import sgl.html5.testing.{BrowserSuite, Page}

/** What `verification/models/Html5.scala` trusts of the browser, and what verifying the backend has found. */
class ModelTest extends BrowserSuite {
  private def withGame(query: String = "", pixelRatio: Double = 1.0)(body: Page => Unit): Unit =
    withSite("backends/html5/browser-testing/model/game_site") { (page, url) =>
      page.resize(400, 300, pixelRatio)
      page.open(url + query)
      page.waitUntil("the images")(page.console.contains("drawn"))
      body(page)
    }

  private def holds(page: Page, js: String): Unit = assert(page.evaluate(js).boolean, js)
  private def throws(page: Page, js: String): Unit =
    assert(page.evaluate(s"(() => { try { $js; return false } catch(e) { return true } })()").boolean, js)

  test("the window, the elements and the clock are as in the model") {
    for(ratio <- Vector(1.0, 3.0)) withGame(pixelRatio = ratio) { page =>
      holds(page, s"window.devicePixelRatio === $ratio && window.innerWidth === 400 && window.innerHeight === 300")
      holds(page, "[document.body.clientWidth, document.body.clientHeight].every(n => Number.isInteger(n) && 0 <= n && n <= 32768)")
      holds(page, "0 <= Date.now() && Date.now() <= 8.64e15")
      assert(page.errors.isEmpty)
    }
  }

  test("a canvas has the size it is given, and reads its pixels as in the model") {
    withGame() { page =>
      val _ = page.evaluate("window.c = document.createElement('canvas'); window.x = c.getContext('2d'); 1")
      for(n <- Vector(0, 1, 16384, 1048576)) holds(page, s"c.height = 1, c.width = $n, c.width === $n && (c.width = 1, c.height = $n, c.height === $n)")
      holds(page, "c.width = -1, c.width === 300 && (c.height = -1, c.height === 150)")
      for((w, h) <- Vector((1, 1), (7, 3), (16384, 1), (1, 16384)))
        holds(page, s"c.width = $w, c.height = $h, (d => d.width === $w && d.height === $h && d.data.length === $w * $h * 4)(x.getImageData(0, 0, $w, $h))")
      throws(page, "x.getImageData(0, 0, 0, 1)")
      throws(page, "x.getImageData(0, 0, 1, 0)")
      // Why a bitmap has at least one pixel
      throws(page, "c.width = 0; x.drawImage(c, 0, 0); document.createElement('canvas').getContext('2d').drawImage(c, 0, 0)")
    }
  }

  test("typed arrays have the length they are given, and nothing outside of it") {
    withGame() { page =>
      holds(page, "new Uint8Array(0).length === 0 && new Uint8Array(12).length === 12")
      throws(page, "new Uint8Array(-1)")
      holds(page, "(a => { a[2] = 7; return a[2] === undefined && a[-1] === undefined && a.length === 2 })(new Uint8Array(2))")
    }
  }

  test("sounds only accept the volumes and the rates of the model") {
    withGame() { page =>
      val _ = page.evaluate("window.a = document.createElement('audio'); 1")
      for(js <- Vector("a.volume = 0", "a.volume = 1", "a.playbackRate = 0.0625", "a.playbackRate = 16")) holds(page, s"($js, true)")
      for(js <- Vector("a.volume = -0.01", "a.volume = 1.01", "a.playbackRate = 0.06", "a.playbackRate = 16.1")) throws(page, js)
    }
  }

  test("images of every density load, at one pixel or more") {
    withGame() { page =>
      for(line <- Vector("xxhdpi 10x10", "xxxhdpi 7x7", "ldpi 40x40", "xhdpi 1x1")) assert(page.console.contains(line), line)
      assert(page.errors.isEmpty)
    }
  }

  test("the time of a game never goes back, even when the clock of the computer does") {
    withGame("?old") { page =>
      assert(!page.console.contains("the time went back"))
      assert(page.errors.isEmpty)
    }
  }
}
