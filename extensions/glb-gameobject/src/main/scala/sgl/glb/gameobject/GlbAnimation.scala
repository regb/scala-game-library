package sgl.glb.gameobject

import sgl.engine.gameobject.{ComponentOf, GameContext, GameModule, GameSetup, GameSystem, Globals, RequiresGlobals, Scope, Stage, SystemId}
import sgl.engine.gameobject.spatial3d.GameObject3D

/** Plays the clips of a model on one of its instances: it puts the nodes of
  * the instance where the clip has them, every frame. Attach it to the root of
  * the instance, or to any object that lives as long. Needs
  * [[GlbAnimationModule]].
  *
  * Nothing plays until `play`. A game that keeps its own time can do without
  * the component, and call `instance.pose(clip, seconds)` itself.
  */
final class GlbAnimation(obj: GameObject3D, val instance: GlbModel.Instance) extends ComponentOf(obj) with RequiresGlobals {
  private var current: Option[GlbModel.Clip] = None
  private var looping = true
  private var time = 0f
  private var currentSpeed = 1f

  /** While true, the clip stays where it is. */
  var paused: Boolean = false

  /** The clip that plays, or that has ended. */
  def clip: Option[GlbModel.Clip] = current

  /** How far into the clip it is, in seconds of the clip. */
  def seconds: Float = time

  /** Whether a clip that does not loop has reached its end. */
  def isDone: Boolean = current.exists(clip => !looping && time >= clip.duration)

  /** How many times faster than its keys say the clip plays: 0 holds it still. */
  def speed: Float = currentSpeed
  def speed_=(value: Float): Unit = {
    require(value >= 0f && value.isFinite, s"A clip cannot play at a speed of $value")
    currentSpeed = value
  }

  /** Plays a clip of the instance's model from its start, again and again, or
    * once with `loop` off: it then stays at its end, and `isDone` says so.
    */
  def play(clip: GlbModel.Clip, loop: Boolean = true): Unit = {
    require(clip.rest.size == instance.nodes.size, s"${clip.name} is not a clip of this model")
    current = Some(clip)
    looping = loop
    seek(0f)
  }

  /** Goes to a time of the clip, as playing to it would. */
  def seek(seconds: Float): Unit = current.foreach { clip =>
    require(seconds >= 0f && seconds.isFinite, s"A clip has no time $seconds")
    time =
      if(!looping) scala.math.min(seconds, clip.duration)
      else if(clip.duration > 0f) seconds % clip.duration
      else 0f
    instance.pose(clip, time)
  }

  /** Stops playing, and puts the nodes back at rest. */
  def stop(): Unit = current.foreach { clip =>
    current = None
    time = 0f
    instance.pose(clip.rest)
  }

  private[gameobject] def advance(dt: Float): Unit =
    if(!paused && !isDone && currentSpeed > 0f) seek(time + dt * currentSpeed)

  override def requiredGlobals: Vector[Class[?]] =
    super.requiredGlobals :+ Globals.keyOf[GlbAnimationModule.type]
}

object GlbAnimationSystem extends GameSystem {
  override val id: SystemId = SystemId("sgl.glb.gameobject.animation")

  override def run(context: GameContext)(using Scope): Unit = {
    val dt = context.dt
    context.world.index[GlbAnimation].foreach(_.advance(dt))
  }
}

/** Plays [[GlbAnimation]]s, after the game's own updates. */
object GlbAnimationModule extends GameModule {
  override def install(setup: GameSetup): Unit = install(setup, GameSystem.always)

  /** The same, for a game that pauses: clips only play while `condition`
    * holds. Install one or the other.
    */
  def when(condition: GameContext => Boolean): GameModule = new GameModule {
    override def install(setup: GameSetup): Unit = GlbAnimationModule.install(setup, condition)
  }

  private def install(setup: GameSetup, condition: GameContext => Boolean): Unit = {
    setup
      .setGlobal[GlbAnimationModule.type](this)
      .addSystem(Stage.PostUpdate, GlbAnimationSystem, when = condition)
  }
}
