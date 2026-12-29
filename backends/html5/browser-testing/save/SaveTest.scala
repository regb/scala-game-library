package sgl.html5.testing.save

import sgl.html5.testing.{BrowserSuite, Page}

/** What was put in a save is there, whatever the browser does with it. */
class SaveTest extends BrowserSuite {

  /** What the game says of its save, in a page where the storage is `storage`. */
  private def run(page: Page, url: String, storage: String): Vector[String] = {
    page.clear()
    page.open(s"$url?storage=$storage")
    page.waitUntil(s"the game with a storage that is $storage")(page.console.contains("done"))
    assert(page.errors.isEmpty)
    page.console.filter(line => line.startsWith("runs") || line.startsWith("kept")).toVector
  }

  private def lines(runs: Int) = Vector(s"runs $runs, then Some($runs)", "kept true true true true, absent None")

  for(site <- Vector("local", "session")) {
    test(s"$site storage: a get returns what was put, and it is still there the next time only if it could be stored") {
      withSite(s"backends/html5/browser-testing/save/${site}_site") { (page, url) =>
        assert(run(page, url, "works") == lines(1))
        assert(run(page, url, "works") == lines(2))
        for(broken <- Vector("missing", "null", "blocked"); _ <- 1 to 2) assert(run(page, url, broken) == lines(1))
        // It can be read, but not written.
        for(_ <- 1 to 2) assert(run(page, url, "full") == lines(3))
        assert(run(page, url, "flaky") == lines(3))
        assert(run(page, url, "works") == lines(3))
      }
    }
  }
}
