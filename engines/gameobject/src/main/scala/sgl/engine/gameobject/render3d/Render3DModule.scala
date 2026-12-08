package sgl.engine.gameobject.render3d

import sgl.engine.gameobject.{GameSetup, GameContext, GameModule, Globals, RequiresGlobals, Scope, Stage, GameSystem, SystemId, World}

/** Mixed into the components that only do something with [[Render3DModule]]
  * installed: attaching one without it is an error instead of an object that
  * silently never appears.
  */
trait Rendered3D extends RequiresGlobals {
  override def requiredGlobals: Vector[Class[?]] =
    super.requiredGlobals :+ Globals.keyOf[Render3DModule.type]
}

object MeshRenderSystem extends GameSystem {
  override val id: SystemId = SystemId("sgl.engine.gameobject.render3d.meshes")

  override def run(context: GameContext)(using Scope): Unit =
    submit(context.world, context.global[Render3D])

  def submit(world: World, draw: Render3D): Unit =
    world.index[MeshRenderer].foreach { renderer =>
      draw.mesh(renderer.mesh, renderer.material, renderer.spatial.globalMatrix)
    }
}

private object BillboardRenderSystem extends GameSystem {
  override val id: SystemId = SystemId("sgl.engine.gameobject.render3d.billboards")

  override def run(context: GameContext)(using Scope): Unit = {
    val draw = context.global[Render3D]
    context.world.index[Billboard].foreach { billboard =>
      if(billboard.visible) draw.billboard(billboard.anchor, billboard.texture, billboard.size, billboard.color, billboard.frame)
    }
  }
}

/** Draws meshes and billboards from the active [[Camera3D]], in the Render stage. */
object Render3DModule extends GameModule {
  override def install(setup: GameSetup): Unit = {
    setup
      .setGlobal[Render3DModule.type](this)
      .addSystem(Stage.Render, MeshRenderSystem)
      .addSystem(Stage.Render, BillboardRenderSystem)
  }
}
