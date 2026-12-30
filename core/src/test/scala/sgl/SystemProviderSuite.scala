package sgl

import org.scalatest.funsuite.AnyFunSuite

class SystemProviderSuite extends AnyFunSuite {

  object InstrumentedSystemProvider extends TestSystemProvider {
    var instrumentedUri: java.net.URI = null
    class InstrumentedTestSystem extends TestSystem {
      override def openWebpage(uri: java.net.URI): Unit = {
        instrumentedUri = uri
      }
    }
    override val System: System = new InstrumentedTestSystem
  }

  test("TestSystemProvider exposes deterministic clocks and registered assets") {
    val provider = new TestSystemProvider {}
    val text = assets.AssetFactory.text("dialog.txt")
    val binary = assets.AssetFactory.binary("data.bin")
    provider.testSystem.wallClockMillis = 123L
    provider.testSystem.monotonicNanos = 456L
    provider.testSystem.utcOffset = 3600000L
    provider.testSystem.textAssets(text) = Array("hello")
    provider.testSystem.binaryAssets(binary) = Array[Byte](1, 2)

    assert(provider.System.currentTimeMillis == 123L)
    assert(provider.System.nanoTime == 456L)
    assert(provider.System.utcOffsetMillis(123L) == 3600000L)
    assert(provider.System.loadText(text).value.get.get.sameElements(Array("hello")))
    assert(provider.System.loadBinary(binary).value.get.get.sameElements(Array[Byte](1, 2)))
  }

  test("openGooglePlayApp defaults to the correct URL without parameters") {
    InstrumentedSystemProvider.System.openGooglePlayApp("com.regblanc.sgl")
    val want = new java.net.URI("https://play.google.com/store/apps/details?id=com.regblanc.sgl")
    assert(InstrumentedSystemProvider.instrumentedUri == want)
  }

  test("openGooglePlayApp defaults to the correct URL with parameters") {
    InstrumentedSystemProvider.System.openGooglePlayApp("com.regblanc.sgl", Map("a" -> "b"))
    val want = new java.net.URI("https://play.google.com/store/apps/details?id=com.regblanc.sgl&a=b")
    assert(InstrumentedSystemProvider.instrumentedUri == want)
    InstrumentedSystemProvider.System.openGooglePlayApp("com.regblanc.sgl", Map("a" -> "b", "c" -> "d"))
    val want2 = new java.net.URI("https://play.google.com/store/apps/details?id=com.regblanc.sgl&a=b&c=d")
    assert(InstrumentedSystemProvider.instrumentedUri == want2)
  }


  object PartsResourcePathSystemProvider extends TestSystemNoResourcePathProvider with PartsResourcePathProvider {
    override val ResourcesRoot: ResourcePath = PartsResourcePath(Vector("root"))
    override val MultiDPIResourcesRoot: ResourcePath = PartsResourcePath(Vector("root"))
  }

  test("PartsResourcePath creates the correct path") {
    val r = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "b" / "c.txt"
    assert(r.path === "root/a/b/c.txt")
    val r2 = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "b/c.txt"
    assert(r2.path === "root/a/b/c.txt")
  }

  test("PartsResourcePath creates the correct pathes with multiple filenames") {
    val rs = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "b" / Seq("c.txt", "d.txt")
    assert(rs.size === 2)
    assert(rs(0).path === "root/a/b/c.txt")
    assert(rs(1).path === "root/a/b/d.txt")
  }

  test("PartsResourcePath returns proper extension") {
    val r = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "b" / "c.txt"
    assert(r.extension === Some("txt"))
    val r2 = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "b" / "c"
    assert(r2.extension === None)
    assert(PartsResourcePathSystemProvider.ResourcesRoot.extension === None)
    assert((PartsResourcePathSystemProvider.ResourcesRoot / "file.").extension === None)
  }

  test("PartsResourcePath ignores repeated separators") {
    val r = PartsResourcePathSystemProvider.ResourcesRoot / "/a//b/"
    assert(r.path === "root/a/b")
  }

  test("PartsResourcePath creates the correct path with .") {
    val r = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "." / "b" / "c.txt"
    assert(r.path === "root/a/b/c.txt")
    val r2 = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "./b/c.txt"
    assert(r2.path === "root/a/b/c.txt")
  }

  test("PartsResourcePath creates the correct path with ..") {
    val r = PartsResourcePathSystemProvider.ResourcesRoot / "a" / ".." / "b" / "c.txt"
    assert(r.path === "root/b/c.txt")
    val r2 = PartsResourcePathSystemProvider.ResourcesRoot / ".." / "a" / "b" / "c.txt"
    assert(r2.path === "a/b/c.txt")
    val r3 = PartsResourcePathSystemProvider.ResourcesRoot / "a" / "../b/c.txt"
    assert(r3.path === "root/b/c.txt")
    val r4 = PartsResourcePathSystemProvider.ResourcesRoot / "../a/b/c.txt"
    assert(r4.path === "a/b/c.txt")
  }
}
