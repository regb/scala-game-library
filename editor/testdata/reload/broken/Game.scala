package sgl.editor.testgame

import sgl.engine.scenetree._

/** A version of the game of ../v1 whose node types cannot be made: the
  * editor must keep the code it has.
  */
class Hero extends Node2D {
  @exported var speed: Float = 100f
}

object Hero {
  given NodeType[Hero] = NodeType.derived
}

object ReloadProject extends SceneTreeProject {
  override def nodeTypes: NodeRegistry = throw new IllegalStateException("the registry is broken")
  def mainScene: String = "scenes/main.scene.json"
}
