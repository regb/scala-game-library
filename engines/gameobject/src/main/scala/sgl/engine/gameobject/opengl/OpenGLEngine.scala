package sgl.engine.gameobject.opengl

import sgl.{FontProvider, OpenGLProvider, SystemProvider, WindowProvider}
import sgl.assets.{AssetReloads, AssetRuntime}
import sgl.engine.gameobject.Engine

final class OpenGLEngine(
    app: OpenGLProvider with FontProvider with SystemProvider with WindowProvider with AssetRuntime,
    reportWarning: (String, String) => Unit = (_, _) => ()
) extends Engine {
  override private[gameobject] def warn(tag: String, message: String): Unit = reportWarning(tag, message)
  override val assetReloads: AssetReloads = app.AssetReloads
  override val renderer: OpenGLRenderer = new OpenGLRenderer(app, assetReloads)
}
