package sgl.editor.testgame

import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The second version of the game of ../v1: Hero has a new property and a
  * new slot and lost `armor`, Gem is gone, Coin is new.
  */
class Hero extends Node2D {
  @exported var speed: Float = 100f
  /** New in this version. */
  @exported var jump: Float = 5f

  val hit: Signal0 = Signal0()

  var frames = 0

  def version: Int = 2

  override def process(delta: Float): Unit = frames += 2

  @slot def onHit(): Unit = speed = 0f

  /** New in this version. */
  @slot def onLanded(): Unit = jump = 0f
}

object Hero {
  given NodeType[Hero] = NodeType.derived
}

/** New in this version. */
class Coin extends Node2D {
  @exported var worth: Int = 5
}

object Coin {
  given NodeType[Coin] = NodeType.derived
}

/** The cases of the first version, one renamed. */
enum Mood {
  case Calm, Furious
}

/** `size` was a Float in the first version. */
class Shape extends Node2D {
  @exported var size: Vec2 = Vec2(1, 1)
  @exported var mood: Mood = Mood.Calm
}

object Shape {
  given NodeType[Shape] = NodeType.derived
}

/** Game code that throws when a node is made. */
class Fragile extends Node2D {
  @exported var weight: Int = 1
  throw new IllegalStateException("a Fragile cannot be made in this version")
}

object Fragile {
  given NodeType[Fragile] = NodeType.derived
}

object Counter {
  var made = 0
}

object Types {
  val registry: NodeRegistry = NodeTypes.builtin ++ NodeTypes.of[(Hero, Coin, Shape, Fragile)]
}

object ReloadProject extends SceneTreeProject {
  Counter.made += 1
  override def nodeTypes: NodeRegistry = Types.registry
  def mainScene: String = "scenes/main.scene.json"
  override def stretch: Option[Stretch] = Some(Stretch(Vec2(320, 240)))
}
