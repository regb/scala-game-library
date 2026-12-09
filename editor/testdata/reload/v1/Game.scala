package sgl.editor.testgame

import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The first version of a small game, loaded by the editor's reload tests.
  * The second version (../v2) has the same classes with other members.
  */
class Hero extends Node2D {
  @exported var speed: Float = 100f
  /** Removed in the second version. */
  @exported var armor: Int = 1

  val hit: Signal0 = Signal0()

  var frames = 0

  /** What the code is, read by the tests through reflection. */
  def version: Int = 1

  override def process(delta: Float): Unit = frames += 1

  @slot def onHit(): Unit = speed = 0f
}

object Hero {
  given NodeType[Hero] = NodeType.derived
}

/** Removed in the second version. */
class Gem extends Node2D {
  @exported var value: Int = 1
}

object Gem {
  given NodeType[Gem] = NodeType.derived
}

/** An object with state: a new version starts from its initial state. */
object Counter {
  var made = 0
}

object Types {
  val registry: NodeRegistry = NodeTypes.builtin ++ NodeTypes.of[(Hero, Gem)]
}

object ReloadProject extends SceneTreeProject {
  Counter.made += 1
  override def nodeTypes: NodeRegistry = Types.registry
  def mainScene: String = "scenes/main.scene.json"
  override def stretch: Option[Stretch] = Some(Stretch(Vec2(320, 240)))
}
