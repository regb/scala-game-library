package sgl.engine.gameobject

import sgl.engine.gameobject.metal.MetalEngine
import sgl.metal.MetalAppBase

/** Draws a game with Metal, in an application of the Metal backend. */
trait MetalGameObjectApp extends GameObjectApp {
  this: MetalAppBase =>

  override protected def createEngine(): Engine = new MetalEngine(this)
}
