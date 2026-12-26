package sgl.engine.gameobject.metal

import sgl.{FontProvider, WindowProvider}
import sgl.assets.{AssetReloads, AssetRuntime}
import sgl.engine.gameobject.Engine
import sgl.metal.MetalSystemProvider

final class MetalEngine(app: MetalSystemProvider with FontProvider with WindowProvider with AssetRuntime) extends Engine {
  override val assetReloads: AssetReloads = app.AssetReloads
  override val renderer: MetalRenderer = new MetalRenderer(app, assetReloads)
}
