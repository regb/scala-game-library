package sgl.desktop

import java.io.ByteArrayInputStream
import java.nio.charset.{Charset, StandardCharsets}
import java.util.concurrent.{CountDownLatch, TimeUnit}

import org.scalatest.funsuite.AnyFunSuite
import sgl.DesktopSystemProvider
import sgl.assets.AssetFactory

class TextAssetEncodingSuite extends AnyFunSuite {
  private val Lines = Array("Œuvre — « déjà » …", "日本語, Ελληνικά")

  private object backend extends DesktopSystemProvider {
    override protected[sgl] def openDesktopResource(resourceName: String): java.io.InputStream =
      new ByteArrayInputStream(Lines.mkString("\n").getBytes(StandardCharsets.UTF_8))
  }

  test("a text asset is read as UTF-8 whatever the default encoding") {
    assume(Charset.defaultCharset != StandardCharsets.UTF_8, "the default encoding has to be another one")
    val loaded = backend.System.loadText(AssetFactory.text("text/lines.txt"))
    val done = new CountDownLatch(1)
    loaded.onLoad(_ => done.countDown())
    assert(done.await(10, TimeUnit.SECONDS), "the text did not load")
    assert(loaded.value.get.get.toVector == Lines.toVector)
  }
}
