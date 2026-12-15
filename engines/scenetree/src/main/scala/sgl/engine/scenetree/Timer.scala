package sgl.engine.scenetree

/** Whether a [[Timer]] counts down in frames or in physics steps. */
enum TimerProcessCallback {
  case Idle, Physics
}

/** Emits `timeout` after `waitTime` seconds, Godot's `Timer`.
  *
  * It counts down while it can process: a pause stops it unless its process
  * mode says otherwise, and it does not run in edit mode.
  */
class Timer extends Node {
  /** Seconds from `start` to `timeout`. */
  var waitTime: Float = 1f
  /** Stop after the first timeout instead of starting again. */
  var oneShot: Boolean = false
  /** Start when the node is ready. */
  var autostart: Boolean = false
  var processCallback: TimerProcessCallback = TimerProcessCallback.Idle
  /** Stops counting down without stopping the timer. */
  var paused: Boolean = false

  val timeout: Signal0 = Signal0()

  private var timeLeftValue = 0.0
  private var running = false

  def timeLeft: Float = if(running) timeLeftValue.toFloat else 0f

  def isStopped: Boolean = !running

  /** Starts, or starts again, with `time` seconds, or `waitTime` if not given. */
  def start(time: Float = -1f): Unit = {
    val duration = if(time > 0) time else waitTime
    if(duration <= 0) throw new IllegalArgumentException(s"A timer needs a positive time, not $duration")
    if(time > 0) waitTime = time
    timeLeftValue = duration.toDouble
    running = true
  }

  def stop(): Unit = {
    running = false
    timeLeftValue = 0
  }

  override private[scenetree] def internalReady(): Unit = if(autostart) start()

  override private[scenetree] def internalProcess(delta: Float): Unit =
    if(processCallback == TimerProcessCallback.Idle) tick(delta)

  override private[scenetree] def internalPhysicsProcess(delta: Float): Unit =
    if(processCallback == TimerProcessCallback.Physics) tick(delta)

  private def tick(delta: Float): Unit = {
    if(running && !paused) {
      timeLeftValue -= delta
      if(timeLeftValue <= 0) {
        if(oneShot) stop()
        else {
          timeLeftValue += waitTime
          if(timeLeftValue <= 0) timeLeftValue = waitTime.toDouble
        }
        timeout.emit()
      }
    }
  }
}

object Timer {
  given nodeType: NodeType[Timer] = NodeType.builtin[Timer]("Timer", Some(Node.nodeType), () => new Timer)(
    properties = Vector(
      Property[Timer, TimerProcessCallback]("processCallback", _.processCallback, _.processCallback = _),
      Property[Timer, Float]("waitTime", _.waitTime, _.waitTime = _, PropertyHints(range = Some((0.001, 4096, 0.001)))),
      Property[Timer, Boolean]("oneShot", _.oneShot, _.oneShot = _),
      Property[Timer, Boolean]("autostart", _.autostart, _.autostart = _),
      Property[Timer, Boolean]("paused", _.paused, _.paused = _)
    ),
    signals = Vector(SignalInfo[Timer]("timeout", "Unit", _.timeout)),
    slots = Vector(
      SlotInfo[Timer]("start", 0, "", (timer, _) => timer.start()),
      SlotInfo[Timer]("stop", 0, "", (timer, _) => timer.stop())
    )
  )
}
