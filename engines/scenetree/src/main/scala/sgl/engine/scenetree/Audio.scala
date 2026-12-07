package sgl.engine.scenetree

/** What a tree plays sounds with, from its host. A game app plays them with
  * the platform's audio; a headless tree plays nothing.
  */
trait TreeAudio {
  /** Starts a sound, at a volume from 0 to 1. A sound that is not loaded yet
    * starts when it is, unless stopped before.
    */
  def play(stream: AudioStream, volume: Float, loop: Boolean): AudioPlayback
}

/** A sound being played. */
trait AudioPlayback {
  def stop(): Unit
}

object TreeAudio {
  /** Plays nothing. */
  val silent: TreeAudio = new TreeAudio {
    def play(stream: AudioStream, volume: Float, loop: Boolean): AudioPlayback = AudioPlayback.none
  }
}

object AudioPlayback {
  val none: AudioPlayback = new AudioPlayback {
    def stop(): Unit = ()
  }
}

/** Plays a sound, Godot's `AudioStreamPlayer`.
  *
  * Differences with Godot: `loop` is a property of the player rather than
  * of the stream, and `finished` is never emitted, since the platforms do not
  * say when a sound ends; `playing` stays true until `stop`. There are no
  * buses, pitch or seeking.
  */
class AudioStreamPlayer extends Node {
  var stream: Option[AudioStream] = None
  /** In decibels: 0 is the sound as it is, -6 about half as loud. */
  var volumeDb: Float = 0f
  /** Starts playing when the node enters the tree. */
  var autoplay: Boolean = false
  var loop: Boolean = false

  /** Never emitted: see the class. */
  val finished: Signal0 = Signal0()

  private var playback: Option[AudioPlayback] = None

  /** The volume from 0 to 1, Godot's `db_to_linear` of `volumeDb`. */
  def volumeLinear: Float = math.pow(10.0, volumeDb / 20.0).toFloat.max(0f).min(1f)

  def playing: Boolean = playback.isDefined

  /** Plays the stream from its start. In edit mode, nothing plays. */
  def play(): Unit = {
    stop()
    if(isInsideTree && !tree.isEditMode) stream.foreach { s =>
      playback = Some(tree.host.audio.play(s, volumeLinear, loop))
    }
  }

  def stop(): Unit = {
    playback.foreach(_.stop())
    playback = None
  }

  override private[scenetree] def internalReady(): Unit = if(autoplay) play()

  override private[scenetree] def internalExitTree(): Unit = stop()
}

object AudioStreamPlayer {
  given nodeType: NodeType[AudioStreamPlayer] = NodeType.builtin[AudioStreamPlayer](
    "AudioStreamPlayer", Some(Node.nodeType), () => new AudioStreamPlayer)(
    properties = Vector(
      Property[AudioStreamPlayer, Option[AudioStream]]("stream", _.stream, _.stream = _),
      Property[AudioStreamPlayer, Float]("volumeDb", _.volumeDb, _.volumeDb = _, PropertyHints(range = Some((-80, 24, 0.1)))),
      Property[AudioStreamPlayer, Boolean]("autoplay", _.autoplay, _.autoplay = _),
      Property[AudioStreamPlayer, Boolean]("loop", _.loop, _.loop = _)
    ),
    signals = Vector(SignalInfo[AudioStreamPlayer]("finished", "Unit", _.finished)),
    slots = Vector(
      SlotInfo[AudioStreamPlayer]("play", 0, "", (p, _) => p.play()),
      SlotInfo[AudioStreamPlayer]("stop", 0, "", (p, _) => p.stop())
    )
  )
}
