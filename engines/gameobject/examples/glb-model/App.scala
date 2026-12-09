package sgl.examples.gameobject.glb
package core

import sgl.engine.gameobject._
import sgl.engine.gameobject.render3d._
import sgl.glb.gameobject._
import sgl.engine.gameobject.spatial3d._
import sgl.geometry.Vec3
import sgl.util.Loader

trait AbstractApp extends OpenGLGameObjectApp with AssetsProvider {
  override def configure(builder: GameBuilder): Unit =
    builder
      .install(Render3DModule)
      .setGlobal(ClearColor(0.035f, 0.045f, 0.065f, 1f))
      .setInitialScene(Boxes)

  private object Boxes extends AsyncScene[GlbModel.Loaded] {
    override def preload(context: GameContext)(using Scope): Loader[GlbModel.Loaded] =
      context.track(GlbModel.load(context, System, Assets.binary.boxes))

    override def load(context: GameContext, model: GlbModel.Loaded)(using Scope): Unit = {
      model.instantiate(context.spawn3D("Scene"), name = "Boxes")

      context.spawn3D("Camera", Transform3D.lookAt(Vec3(1.5f, 1.25f, 4.8f), Vec3.Zero, Vec3.UnitY))
        .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 50f))
    }
  }
}
