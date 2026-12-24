package sgl.examples.gameobject.glb
package core

import stainless.annotation._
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
      .install(GlbAnimationModule)
      .setGlobal(ClearColor(0.035f, 0.045f, 0.065f, 1f))
      .setInitialScene(Boxes)

  private object Boxes extends AsyncScene[(GlbModel.Loaded, GlbModel.Loaded)] {
    override def preload(context: GameContext)(using Scope): Loader[(GlbModel.Loaded, GlbModel.Loaded)] =
      context.track(GlbModel.load(context, System, Assets.binary.boxes))
        .zip(context.track(GlbModel.load(context, System, Assets.binary.pendulum)))

    override def load(context: GameContext, models: (GlbModel.Loaded, GlbModel.Loaded))(using Scope): Unit = {
      val (model, pendulum) = models
      val scene = context.spawn3D("Scene")
      model.instantiate(scene, name = "Boxes")

      // The pendulum swings over the boxes, by the clip of its file.
      val swinging = pendulum.instantiate(scene, name = "Pendulum", transform = Transform3D(position = Vec3(0f, 0.25f, 0f)))
      @extern // that the clip is one of the model of the instance is checked when it runs
      def swing(): Unit = swinging.root.attach(new GlbAnimation(_, swinging)).get[GlbAnimation].play(pendulum.clip("Swing").get)
      swing()

      context.spawn3D("Camera", Transform3D.lookAt(Vec3(1.5f, 1.25f, 4.8f), Vec3.Zero, Vec3.UnitY))
        .attach(new Camera3D(_, 40f.toRadians, near = 0.1f, far = 50f))
    }
  }
}
