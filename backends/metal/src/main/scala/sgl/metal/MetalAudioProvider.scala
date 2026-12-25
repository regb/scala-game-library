package sgl.metal

import sgl.AudioProvider
import sgl.assets.AudioAsset
import sgl.util.{Loader, LoggingProvider}

import java.nio.file.Files

import scala.collection.mutable
import scalanative.unsafe._

/** Plays audio with AVFoundation, which reads every format of the system. */
trait MetalAudioProvider extends AudioProvider {
  this: MetalSystemProvider with LoggingProvider =>

  private implicit val AudioTag: Logger.Tag = Logger.Tag("metal.audio")

  object MetalAudio extends Audio {
    private val sounds = mutable.Set.empty[Sound]
    private val musics = mutable.Set.empty[Music]

    /** One time a sound is played. */
    final class Playback private[MetalAudio] (private[MetalAudio] val player: Ptr[Byte]) {
      private[MetalAudio] var paused = false
      private[MetalAudio] var suspended = false
    }

    final class Sound private[MetalAudio] (data: Ptr[Byte], loop: Int) extends AbstractSound {
      override type PlayedSound = Playback

      private val playbacks = mutable.Set.empty[Playback]
      private var disposed = false
      sounds += this

      override def play(volume: Float): Option[Playback] = {
        val player = if(disposed) null else MetalBridge.sgl_audio_sound_player(data)
        if(player == null) None
        else {
          MetalBridge.sgl_audio_set_volume(player, clampVolume(volume))
          MetalBridge.sgl_audio_set_loops(player, loop)
          if(MetalBridge.sgl_audio_play(player) == 0) {
            logger.warning("A sound could not be played")
            MetalBridge.sgl_audio_delete_player(player)
            None
          } else {
            val playback = new Playback(player)
            playbacks += playback
            Some(playback)
          }
        }
      }

      override def withConfig(loop: Int, rate: Float): Sound = {
        if(disposed) throw new IllegalStateException("Trying to configure a disposed sound")
        if(loop < -1) throw new IllegalArgumentException("Loop count must be -1, zero, or positive")
        if(rate < 0.5f || rate > 2f) throw new IllegalArgumentException("Playback rate must be between 0.5 and 2.0")
        new Sound(MetalBridge.sgl_audio_sound_at_rate(data, rate), loop)
      }

      override def pause(id: Playback): Unit = if(isPlaying(id) && !id.paused) {
        MetalBridge.sgl_audio_pause(id.player)
        id.paused = true
      }

      override def resume(id: Playback): Unit = if(playbacks.contains(id) && id.paused) {
        id.paused = false
        if(MetalAudio.this.suspended) id.suspended = true
        else start(id)
      }

      private def start(id: Playback): Unit = if(MetalBridge.sgl_audio_play(id.player) == 0) stop(id)

      override def stop(id: Playback): Unit = if(playbacks.remove(id)) MetalBridge.sgl_audio_delete_player(id.player)

      override def endLoop(id: Playback): Unit = if(playbacks.contains(id)) MetalBridge.sgl_audio_set_loops(id.player, 0)

      override def isPlaying(id: Playback): Boolean =
        playbacks.contains(id) && (id.paused || id.suspended || MetalBridge.sgl_audio_is_playing(id.player) != 0)

      private[MetalAudio] def forgetFinished(): Unit =
        if(playbacks.nonEmpty) playbacks.toVector.filterNot(isPlaying).foreach(stop)

      private[MetalAudio] def suspend(): Unit = playbacks.foreach { id =>
        if(!id.paused) {
          id.suspended = true
          MetalBridge.sgl_audio_pause(id.player)
        }
      }

      private[MetalAudio] def restore(): Unit = playbacks.toVector.foreach { id =>
        if(id.suspended) {
          id.suspended = false
          if(!id.paused) start(id)
        }
      }

      override def dispose(): Unit = if(!disposed) {
        disposed = true
        playbacks.toVector.foreach(stop)
        sounds -= this
        MetalBridge.sgl_audio_delete_sound(data)
      }
    }

    final class Music private[MetalAudio] (player: Ptr[Byte]) extends AbstractMusic {
      private var disposed = false
      // As of the last frame: what interrupts it has stopped it before telling.
      private var playing = false
      private var suspended = false
      musics += this

      // A player that has finished starts again from the beginning.
      override def play(): Unit = {
        if(disposed) throw new IllegalStateException("Trying to play disposed music")
        if(MetalAudio.this.suspended) suspended = true
        else if(MetalBridge.sgl_audio_play(player) == 0) logger.warning("A music could not be played")
        else playing = true
      }
      override def pause(): Unit = if(!disposed) {
        forgetPlaying()
        MetalBridge.sgl_audio_pause(player)
      }
      override def stop(): Unit = if(!disposed) {
        forgetPlaying()
        MetalBridge.sgl_audio_stop(player)
      }
      private def forgetPlaying(): Unit = {
        playing = false
        suspended = false
      }

      private[MetalAudio] def update(): Unit = playing = MetalBridge.sgl_audio_is_playing(player) != 0

      private[MetalAudio] def suspend(): Unit = if(playing) {
        playing = false
        suspended = true
        MetalBridge.sgl_audio_pause(player)
      }

      private[MetalAudio] def restore(): Unit = if(suspended) {
        suspended = false
        play()
      }

      override def setVolume(volume: Float): Unit = if(!disposed) MetalBridge.sgl_audio_set_volume(player, clampVolume(volume))
      override def setLooping(isLooping: Boolean): Unit =
        if(!disposed) MetalBridge.sgl_audio_set_loops(player, if(isLooping) -1 else 0)
      override def dispose(): Unit = if(!disposed) {
        disposed = true
        musics -= this
        MetalBridge.sgl_audio_delete_player(player)
      }
    }

    override def loadSound(asset: AudioAsset, extras: AudioAsset*): Loader[Sound] =
      load(asset +: extras, MetalBridge.sgl_audio_load_sound(_)).map(new Sound(_, 0))

    override def loadMusic(asset: AudioAsset, extras: AudioAsset*): Loader[Music] =
      load(asset +: extras, MetalBridge.sgl_audio_file_player(_)).map(new Music(_))

    /** The first of the files that can be read. */
    private def load(assets: Seq[AudioAsset], open: CString => Ptr[Byte]): Loader[Ptr[Byte]] = {
      val opened = assets.iterator
        .map(asset => assetFile(asset.resourceName))
        .filter(Files.exists(_))
        .map(file => MetalText.withCString(file.toString)(open))
        .find(_ != null)
      opened match {
        case Some(audio) => Loader.successful(audio)
        case None =>
          val path = assetPath(assets.head.resourceName)
          if(Files.exists(assetFile(assets.head.resourceName))) Loader.failed(ResourceFormatUnsupportedException(path))
          else Loader.failed(ResourceNotFoundException(path))
      }
    }

    private def clampVolume(volume: Float): Float = scala.math.max(0f, scala.math.min(1f, volume))

    /** Frees the sounds that are over. To call each frame. */
    private[metal] def update(): Unit = if(!suspended) {
      sounds.foreach(_.forgetFinished())
      musics.foreach(_.update())
    }

    private var suspended = false

    /** Pauses all that plays, until `restore`. */
    private[metal] def suspend(): Unit = if(!suspended) {
      suspended = true
      sounds.foreach(_.suspend())
      musics.foreach(_.suspend())
    }

    private[metal] def restore(): Unit = if(suspended) {
      suspended = false
      sounds.toVector.foreach(_.restore())
      musics.foreach(_.restore())
    }

    private[metal] def dispose(): Unit = {
      musics.toVector.foreach(_.dispose())
      sounds.toVector.foreach(_.dispose())
    }
  }
  override val Audio: MetalAudio.type = MetalAudio
}
