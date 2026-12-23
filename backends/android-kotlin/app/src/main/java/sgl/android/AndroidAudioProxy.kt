package sgl.android

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.SoundPool
import android.os.SystemClock
import scala.Option
import sgl.proxy.AudioProxy
import sgl.proxy.MusicProxy
import sgl.proxy.ProxyResourceNotFoundException
import sgl.proxy.SoundProxy
import sgl.util.DefaultLoader
import sgl.util.Loader
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class AndroidAudioProxy(private val context: Context) : AudioProxy {
    
    companion object {
        internal const val MAX_SIMULTANEOUS_SOUNDS = 10
        private val SUPPORTED_AUDIO_FORMATS = setOf("mp3", "wav", "ogg", "m4a", "aac")
    }
    
    internal var soundPool: SoundPool? = null
    private var soundPoolOnLoadCompleteListener: SoundPoolOnLoadCompleteListener? = null
    
    // Track active music instances for lifecycle management
    private val activeMusicInstances = mutableListOf<AndroidMusicProxy>()
    private val musicLock = Object()
    private var activityPaused = false
    
    private fun initSoundPool() {
        if (soundPool == null) {

            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            soundPool = SoundPool.Builder()
                .setAudioAttributes(attrs)
                .setMaxStreams(MAX_SIMULTANEOUS_SOUNDS)
                .build()

            soundPoolOnLoadCompleteListener = SoundPoolOnLoadCompleteListener()
            soundPool?.setOnLoadCompleteListener(soundPoolOnLoadCompleteListener)
        }
    }
    
    // Add methods for app lifecycle management
    fun pauseAllMusic() {
        val musics = synchronized(musicLock) {
            activityPaused = true
            activeMusicInstances.toList()
        }
        for (music in musics) {
            music.pauseForAppLifecycle()
        }
    }
    
    fun resumeAllMusic() {
        val musics = synchronized(musicLock) {
            activityPaused = false
            activeMusicInstances.toList()
        }
        for (music in musics) {
            if (music.isReleased()) {
                unregisterMusicInstance(music)
            } else {
                music.resumeForAppLifecycle()
            }
        }
    }
    
    fun disposeAllMusic() {
        val musics = synchronized(musicLock) {
            val copy = activeMusicInstances.toList()
            activeMusicInstances.clear()
            copy
        }
        for (music in musics) {
            music.onDestroy()
        }
    }

    fun dispose() {
        disposeAllMusic()
        soundPoolOnLoadCompleteListener?.dispose()
        soundPool?.release()
        soundPool = null
        soundPoolOnLoadCompleteListener = null
    }
    
    internal fun registerMusicInstance(music: AndroidMusicProxy) {
        synchronized(musicLock) {
            activeMusicInstances.add(music)
        }
    }
    
    internal fun unregisterMusicInstance(music: AndroidMusicProxy) {
        synchronized(musicLock) {
            activeMusicInstances.remove(music)
        }
    }
    
    override fun loadSound(resourceName: String?, extras: MutableList<String>?): Loader<SoundProxy> {
        val path = resourceName ?: return Loader.failed<SoundProxy>(IllegalArgumentException("Resource name cannot be null for loadSound"))
        
        initSoundPool()
        
        val assetPath = chooseSupportedAudioResource(path, extras)
        
        return try {
            val am = context.assets
            val afd = am.openFd(assetPath)
            val soundId = soundPool?.load(afd, 1)
            if (soundId == null) {
                return Loader.failed<SoundProxy>(RuntimeException("SoundPool not initialized"))
            }
            val durationMs = soundDurationMs(afd)
            afd.close()
            
            val loader = DefaultLoader<SoundProxy>()
            soundPoolOnLoadCompleteListener?.addCallbackOnStreamLoaded(soundId) { status ->
                if (status == 0) {
                    loader.success(AndroidSoundProxy(AndroidSoundResource(this, soundId, durationMs), 0, 1f))
                } else {
                    soundPool?.unload(soundId)
                    loader.failure(RuntimeException("Sound $assetPath failed to load with status: $status"))
                }
            }
            loader.loader()
        } catch (e: IOException) {
            Loader.failed<SoundProxy>(ProxyResourceNotFoundException(assetPath))
        }
    }

    // 0 when it is not known.
    private fun soundDurationMs(afd: android.content.res.AssetFileDescriptor): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (e: Exception) {
            0L
        } finally {
            try { retriever.release() } catch (e: Exception) {}
        }
    }

    override fun loadMusic(resourceName: String?, extras: MutableList<String>?): Loader<MusicProxy> {
        val path = resourceName ?: return Loader.failed<MusicProxy>(IllegalArgumentException("Resource name cannot be null for loadMusic"))
        val chosenResource = chooseSupportedAudioResource(path, extras)
        
        return try {
            val music = AndroidMusicProxy(context, chosenResource, this)
            synchronized(musicLock) {
                if (activityPaused) {
                    music.pauseForAppLifecycle()
                }
            }
            Loader.successful<MusicProxy>(music)
        } catch (e: IOException) {
            Loader.failed<MusicProxy>(ProxyResourceNotFoundException(chosenResource))
        }
    }

    private fun chooseSupportedAudioResource(
        path: String,
        extras: MutableList<String>?,
    ): String {
        val candidates = listOf(path) + (extras ?: emptyList())
        return candidates.firstOrNull { candidate ->
            val extension = candidate.substringAfterLast('.', "")
            SUPPORTED_AUDIO_FORMATS.contains(extension)
        } ?: candidates.first()
    }
    
    private inner class SoundPoolOnLoadCompleteListener : SoundPool.OnLoadCompleteListener {
        private val callbacks = ConcurrentHashMap<Int, (Int) -> Unit>()
        private val loadCompleted = ConcurrentHashMap<Int, Int>()
        
        override fun onLoadComplete(soundPool: SoundPool, sampleId: Int, status: Int) {
            synchronized(this) {
                val callback = callbacks.remove(sampleId)
                if (callback != null) {
                    callback(status)
                } else {
                    loadCompleted[sampleId] = status
                }
            }
        }
        
        fun addCallbackOnStreamLoaded(sampleId: Int, callback: (Int) -> Unit) {
            synchronized(this) {
                val status = loadCompleted.remove(sampleId)
                if (status != null) {
                    callback(status)
                } else {
                    callbacks[sampleId] = callback
                }
            }
        }

        fun dispose() {
            val pending = synchronized(this) {
                val copy = callbacks.values.toList()
                callbacks.clear()
                loadCompleted.clear()
                copy
            }
            pending.forEach { it(-1) }
        }
    }
}

/** Works out whether a stream of a SoundPool still has something to play, which
  * the pool does not tell: from the length of the sound, its loops and rate, and
  * the time it was not paused. Times are in milliseconds. A sound of unknown
  * length (0) is taken as over, unless it loops forever.
  */
internal class StreamClock(durationMs: Long, loop: Int, rate: Float, now: Long) {
    private val iterationMs: Double = if (durationMs <= 0L || rate <= 0f) 0.0 else durationMs / rate.toDouble()
    private var totalMs: Double = if (loop < 0) Double.POSITIVE_INFINITY else iterationMs * (loop + 1)
    private var playedMs = 0.0
    private var runningSince: Long? = now

    private fun played(now: Long): Double = playedMs + (runningSince?.let { (now - it).toDouble() } ?: 0.0)

    fun pause(now: Long) {
        playedMs = played(now)
        runningSince = null
    }

    fun resume(now: Long) {
        if (runningSince == null) runningSince = now
    }

    /** The iteration that plays is the last one. */
    fun endLoop(now: Long) {
        val end = if (iterationMs <= 0.0) 0.0 else (Math.floor(played(now) / iterationMs) + 1.0) * iterationMs
        if (end < totalMs) totalMs = end
    }

    fun isPlaying(now: Long): Boolean = played(now) < totalMs
}

private class AndroidSoundResource(
    private val audioProxy: AndroidAudioProxy,
    val soundId: Int,
    val durationMs: Long,
) {
    private var references = 1
    private var unloaded = false

    val soundPool: SoundPool?
        get() = audioProxy.soundPool

    @Synchronized
    fun retain() {
        check(!unloaded) { "Trying to configure a disposed sound resource" }
        references += 1
    }

    @Synchronized
    fun release() {
        if (references <= 0) return
        references -= 1
        if (references == 0 && !unloaded) {
            unloaded = true
            soundPool?.unload(soundId)
        }
    }
}

private class AndroidSoundProxy(
    private val resource: AndroidSoundResource,
    private val loop: Int,
    private val rate: Float,
) : SoundProxy {

    @Volatile
    private var isDisposed = false
    private val activeStreams = LinkedHashMap<Int, StreamClock>()

    override fun play(volume: Float): Option<Any> {
        if (isDisposed) return Option.empty()
        val pool = resource.soundPool ?: return Option.empty()
        val streamId = pool.play(resource.soundId, volume, volume, 1, loop, rate)
        return if (streamId == 0) {
            Option.empty()
        } else {
            synchronized(activeStreams) {
                activeStreams[streamId] = StreamClock(resource.durationMs, loop, rate, SystemClock.elapsedRealtime())
                while (activeStreams.size > AndroidAudioProxy.MAX_SIMULTANEOUS_SOUNDS) {
                    val oldest = activeStreams.keys.iterator().next()
                    activeStreams.remove(oldest)
                }
            }
            Option.apply(streamId)
        }
    }

    override fun withConfig(loop: Int, rate: Float): SoundProxy {
        check(!isDisposed) { "Trying to configure a disposed sound" }
        resource.retain()
        return AndroidSoundProxy(resource, loop, rate)
    }

    override fun dispose() {
        if (isDisposed) return
        isDisposed = true
        val streams = synchronized(activeStreams) {
            val copy = activeStreams.keys.toList()
            activeStreams.clear()
            copy
        }
        streams.forEach { resource.soundPool?.stop(it) }
        resource.release()
    }

    override fun pause(id: Any?) {
        if (id is Int && synchronized(activeStreams) { activeStreams[id]?.pause(SystemClock.elapsedRealtime()) != null }) {
            resource.soundPool?.pause(id)
        }
    }

    override fun resume(id: Any?) {
        if (id is Int && synchronized(activeStreams) { activeStreams[id]?.resume(SystemClock.elapsedRealtime()) != null }) {
            resource.soundPool?.resume(id)
        }
    }

    override fun stop(id: Any?) {
        if (id is Int && synchronized(activeStreams) { activeStreams.remove(id) != null }) {
            resource.soundPool?.stop(id)
        }
    }

    override fun endLoop(id: Any?) {
        if (id is Int && synchronized(activeStreams) { activeStreams[id]?.endLoop(SystemClock.elapsedRealtime()) != null }) {
            resource.soundPool?.setLoop(id, 0)
        }
    }

    override fun isPlaying(id: Any?): Boolean =
        id is Int && synchronized(activeStreams) { activeStreams[id]?.isPlaying(SystemClock.elapsedRealtime()) ?: false }
}

class AndroidMusicProxy(
    private val context: Context,
    private val path: String,
    private val audioProxy: AndroidAudioProxy
) : MusicProxy, MediaPlayer.OnPreparedListener, MediaPlayer.OnCompletionListener, MediaPlayer.OnErrorListener {

    private sealed class State {
        object Idle : State()
        object Playing : State()
        object WaitPlaying : State()
        object PlayingComplete : State()
        object Paused : State()
        object Stopped : State()
        object Released : State()
    }

    companion object {
        /** Releases players off the main thread: MediaPlayer.release() is a Binder call into the
         * audio server that can stall for seconds on some devices, and looping music releases a
         * player at every loop (an ANR seen in the wild, Android 12 on a Vivo 1907). */
        private val releaser: ExecutorService = Executors.newSingleThreadExecutor { r ->
            Thread(r, "sgl-music-release").apply { isDaemon = true }
        }

        /** Stops (when [stop]) and releases [mp] in the background. The caller drops its reference
         * first; callbacks from the old player are ignored as it is no longer main or backup. */
        internal fun releaseInBackground(mp: MediaPlayer?, stop: Boolean = false) {
            if (mp == null) return
            releaser.execute {
                try {
                    if (stop) mp.stop()
                } catch (_: IllegalStateException) {
                }
                try {
                    mp.release()
                } catch (_: RuntimeException) {
                }
            }
        }
    }

    private val musicLock = Object()
    private var state: State = State.Idle
    private var shouldLoop = false
    private var mainPlayerPrepared = false
    private var backupPlayerPrepared = false
    private var androidVolume: Float = 1f

    private var mainPlayer: MediaPlayer? = null
    private var backupPlayer: MediaPlayer? = null

    init {
        synchronized(musicLock) {
            mainPlayer = initPlayer(path)
            mainPlayer?.prepareAsync()
        }
        audioProxy.registerMusicInstance(this)
    }

    internal fun pauseForAppLifecycle() = freezeOnPause()
    internal fun resumeForAppLifecycle() = unfreezeOnResume()

    override fun play() {
        synchronized(musicLock) {
            if (state is State.Released) {
                throw RuntimeException("Trying to play a released resource")
            }

            if (mainPlayerPrepared) {
                mainPlayer?.start()
                state = State.Playing
            } else {
                state = State.WaitPlaying
            }
        }
    }

    override fun pause() {
        synchronized(musicLock) {
            if (state is State.Released) {
                throw RuntimeException("Trying to pause a released resource")
            }

            if (mainPlayer != null && state is State.Playing) {
                mainPlayer?.pause()
            }
            state = State.Paused
        }
    }

    override fun stop() {
        synchronized(musicLock) {
            if (state is State.Released) {
                throw RuntimeException("Trying to stop a released resource")
            }

            mainPlayer?.let { player ->
                if (state is State.Playing || state is State.PlayingComplete || state is State.Paused) {
                    player.stop()
                    mainPlayerPrepared = false
                    player.prepareAsync()
                }
            }
            state = State.Stopped
        }
    }

    override fun setVolume(volume: Float) {
        synchronized(musicLock) {
            androidVolume = volume
            mainPlayer?.setVolume(androidVolume, androidVolume)
            backupPlayer?.setVolume(androidVolume, androidVolume)
        }
    }

    override fun setLooping(isLooping: Boolean) {
        synchronized(musicLock) {
            if (shouldLoop == isLooping) return

            shouldLoop = isLooping
            if (mainPlayer != null) {
                if (shouldLoop) {
                    backupPlayer = initPlayer(path)
                    backupPlayerPrepared = false
                    backupPlayer?.prepareAsync()
                } else {
                    releaseInBackground(backupPlayer)
                    backupPlayer = null
                    backupPlayerPrepared = false
                }
            }
        }
    }

    override fun dispose() {
        synchronized(musicLock) {
            if (mainPlayerPrepared && mainPlayer != null) {
                releaseInBackground(mainPlayer)
                mainPlayer = null
            }
            if (backupPlayerPrepared && backupPlayer != null) {
                releaseInBackground(backupPlayer)
                backupPlayer = null
            }
            state = State.Released
        }
        audioProxy.unregisterMusicInstance(this)
    }

    internal fun isReleased(): Boolean = synchronized(musicLock) { state is State.Released }

    override fun onPrepared(mp: MediaPlayer) {
        synchronized(musicLock) {
            if (mp == mainPlayer) {
                if (state is State.Released) {
                    releaseInBackground(mp)
                    mainPlayer = null
                    return
                }

                mainPlayerPrepared = true
                if (state is State.WaitPlaying) {
                    mainPlayer?.start()
                    state = State.Playing
                }
                return
            }

            if (mp == backupPlayer) {
                if (state is State.Released) {
                    releaseInBackground(mp)
                    backupPlayer = null
                    return
                }
                if (!shouldLoop) {
                    return
                }

                backupPlayerPrepared = true
                when (state) {
                    is State.Idle, is State.WaitPlaying, is State.Playing, is State.Paused, is State.Stopped -> {
                        mainPlayer?.setNextMediaPlayer(backupPlayer)
                    }
                    is State.PlayingComplete -> {
                        swapAndPrepare()
                        mainPlayer?.start()
                        state = State.Playing
                    }
                    is State.Released -> Unit
                }
            }
        }
    }

    override fun onCompletion(mp: MediaPlayer) {
        synchronized(musicLock) {
            if (state !is State.Playing || mp != mainPlayer) {
                return
            }

            if (shouldLoop) {
                if (backupPlayerPrepared) {
                    swapAndPrepare()
                } else {
                    state = State.PlayingComplete
                }
            } else {
                state = State.PlayingComplete
            }
        }
    }

    override fun onError(mp: MediaPlayer, what: Int, extra: Int): Boolean {
        synchronized(musicLock) {
            if (mp != mainPlayer && mp != backupPlayer) {
                return false
            }

            freezeOnPauseLocked()
            return false
        }
    }

    private fun initPlayer(path: String): MediaPlayer {
        val mp = MediaPlayer()
        val assetPath = path
        val afd = context.assets.openFd(assetPath)
        mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
        afd.close()

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
        mp.setAudioAttributes(attrs)

        mp.setVolume(androidVolume, androidVolume)
        mp.setOnPreparedListener(this)
        mp.setOnCompletionListener(this)
        mp.setOnErrorListener(this)
        return mp
    }

    private fun swapAndPrepare() {
        releaseInBackground(mainPlayer, stop = true)
        mainPlayer = backupPlayer
        mainPlayerPrepared = backupPlayerPrepared

        backupPlayer = initPlayer(path)
        backupPlayerPrepared = false
        backupPlayer?.prepareAsync()
    }

    private fun initPlayersAfterFreeze() {
        mainPlayer = initPlayer(path)
        mainPlayerPrepared = false
        mainPlayer?.prepareAsync()

        if (shouldLoop) {
            backupPlayer = initPlayer(path)
            backupPlayerPrepared = false
            backupPlayer?.prepareAsync()
        }
    }

    private fun freezeOnPause() {
        synchronized(musicLock) {
            freezeOnPauseLocked()
        }
    }

    private fun freezeOnPauseLocked() {
        mainPlayer?.let { player ->
            releaseInBackground(player, stop = state is State.Playing)
            mainPlayer = null
        }
        releaseInBackground(backupPlayer)
        backupPlayer = null
    }

    private fun unfreezeOnResume() {
        synchronized(musicLock) {
            when (state) {
                is State.Idle -> initPlayersAfterFreeze()
                is State.Playing -> {
                    initPlayersAfterFreeze()
                    state = State.WaitPlaying
                }
                is State.WaitPlaying -> initPlayersAfterFreeze()
                is State.PlayingComplete -> initPlayersAfterFreeze()
                is State.Paused -> initPlayersAfterFreeze()
                is State.Stopped -> initPlayersAfterFreeze()
                is State.Released -> Unit
            }
        }
    }

    fun onDestroy() {
        synchronized(musicLock) {
            releaseInBackground(mainPlayer)
            mainPlayer = null
            releaseInBackground(backupPlayer)
            backupPlayer = null
        }
    }
}
