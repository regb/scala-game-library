package sgl.metal

import sgl.{PartsResourcePathProvider, SystemProvider}
import sgl.assets.{BinaryAsset, TextAsset}
import sgl.util.Loader

import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path, Paths}

import scalanative.posix.time.{localtime_r, time_t, tm}
import scalanative.posix.timeOps.tmOps
import scalanative.unsafe._

trait MetalSystemProvider extends SystemProvider with PartsResourcePathProvider {

  object MetalSystem extends System {
    override def exit(): Unit = sys.exit()

    override def currentTimeMillis: Long = java.lang.System.currentTimeMillis
    override def nanoTime: Long = java.lang.System.nanoTime

    // As on Scala Native: tm_gmtoff is in seconds, daylight saving included.
    override def utcOffsetMillis(atMillis: Long): Long = {
      val time = stackalloc[time_t]()
      !time = Math.floorDiv(atMillis, 1000L).toSize
      val local = stackalloc[tm]()
      if(localtime_r(time, local) == null) 0L else local.tm_gmtoff * 1000L
    }

    override def loadText(asset: TextAsset): Loader[Array[String]] =
      loadFile(asset.resourceName).map(bytes => new String(bytes, StandardCharsets.UTF_8).split("\\r?\\n"))

    override def loadBinary(asset: BinaryAsset): Loader[Array[Byte]] = loadFile(asset.resourceName)

    override def openWebpage(uri: URI): Unit =
      if(MetalText.withCString(uri.toString)(MetalBridge.sgl_open_url) == 0)
        throw new RuntimeException("Could not open webpage: " + uri)
  }
  override val System: MetalSystem.type = MetalSystem

  /** The folder of the assets of the game. */
  protected val MetalAssetsRoot: String = "assets"

  private[metal] def assetFile(resourceName: String): Path = Paths.get(MetalAssetsRoot, resourceName.stripPrefix("/"))

  private[metal] def assetPath(resourceName: String): ResourcePath = parts(assetFile(resourceName).toString)

  /** The bytes of an asset, or a loader that fails if it is not there. */
  private[metal] def loadFile(resourceName: String): Loader[Array[Byte]] = {
    val file = assetFile(resourceName)
    if(Files.exists(file)) Loader.successful(Files.readAllBytes(file))
    else Loader.failed(ResourceNotFoundException(assetPath(resourceName)))
  }

  private def parts(path: String): ResourcePath = PartsResourcePath(path.split('/').filter(_.nonEmpty).toVector)

  override def ResourcesRoot: ResourcePath = parts(MetalAssetsRoot)
  override def MultiDPIResourcesRoot: ResourcePath = parts(MetalAssetsRoot + "/drawable-mdpi")
}
