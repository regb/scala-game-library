package sgl.android

import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES20.*
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.util.concurrent.FutureTask

/** All EGL and game calls are serialized on one thread. A tiny offscreen
 * surface keeps the context current for uploads and disposal between windows.
 */
internal class OpenGLLoop(private val app: BaseMainActivity) {
    private val thread = HandlerThread("SGL GLES").apply { start() }
    private val handler = Handler(thread.looper)
    private val pending = ArrayList<Runnable>()
    private var display = EGL_NO_DISPLAY
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private var offscreen = EGL_NO_SURFACE
    private lateinit var config: EGLConfig
    private var resumed = false
    private var paused = false
    private var lost = false
    private var width = 0
    private var height = 0
    private var lastTime = 0L
    private val frame = Runnable { draw() }

    fun dispatch(task: Runnable) {
        if (Thread.currentThread() === thread) task.run()
        else handler.post {
            if (!lost) {
                if (app.applicationStarted) task.run() else pending.add(task)
            }
        }
    }

    // SurfaceHolder requires all access to cease before surfaceDestroyed returns.
    fun <T> sync(body: () -> T): T {
        val task = FutureTask { body() }
        check(handler.post(task))
        return task.get()
    }

    private fun initialize() {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display, null, 0, null, 0))
        val attrs = intArrayOf(
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT or EGL_PBUFFER_BIT,
            EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT_KHR
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8,
            EGL_DEPTH_SIZE, 16, EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        check(eglChooseConfig(display, attrs, 0, configs, 0, 1, IntArray(1), 0))
        config = checkNotNull(configs[0]) { "OpenGL ES 3.0 with a depth buffer is required" }
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
        check(context != EGL_NO_CONTEXT)
        offscreen = eglCreatePbufferSurface(display, config, intArrayOf(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE), 0)
        check(offscreen != EGL_NO_SURFACE)
    }

    fun changed(surface: Surface, w: Int, h: Int) = sync {
        if (lost || w <= 0 || h <= 0) return@sync
        if (display == EGL_NO_DISPLAY) initialize()
        if (window == EGL_NO_SURFACE) {
            window = eglCreateWindowSurface(display, config, surface, intArrayOf(EGL_NONE), 0)
            if (window == EGL_NO_SURFACE || !eglMakeCurrent(display, window, window, context)) {
                eglFailure()
                return@sync
            }
        }
        width = w
        height = h
        app.gameView!!.renderWidth = w
        app.gameView!!.renderHeight = h
        glViewport(0, 0, w, h)
        if (app.applicationStarted) app.gameApp!!.resize(w, h)
        startFrames()
    }

    private fun startFrames() {
        if (!resumed || window == EGL_NO_SURFACE || lost) return
        if (!app.applicationStarted) {
            val game = app.makeGameApp(app, app.platformProxy!!)
            app.gameApp = game
            game.startup()
            app.applicationStarted = true
            game.resize(width, height)
            pending.forEach { it.run() }
            pending.clear()
        } else if (paused) {
            app.gameApp!!.resume()
            paused = false
        }
        lastTime = System.nanoTime()
        handler.removeCallbacks(frame)
        handler.post(frame)
    }

    fun resume() = sync {
        resumed = true
        startFrames()
    }

    fun pause() = sync {
        resumed = false
        handler.removeCallbacks(frame)
        if (app.applicationStarted && !paused && !lost) {
            app.gameApp!!.pause()
            paused = true
        }
    }

    fun detach() = sync {
        handler.removeCallbacks(frame)
        if (window != EGL_NO_SURFACE) {
            if (!lost && !eglMakeCurrent(display, offscreen, offscreen, context)) eglFailure()
            eglDestroySurface(display, window)
            window = EGL_NO_SURFACE
        }
    }

    private fun eglFailure() {
        // A lost context invalidates every handle, including game-owned ones.
        // Restart the activity with fresh providers and a fresh game instance.
        android.util.Log.w("SGL", "Recreating GLES activity after EGL error 0x${eglGetError().toString(16)}")
        lost = true
        handler.removeCallbacks(frame)
        app.runOnUiThread { if (!app.isFinishing && !app.isDestroyed) app.recreate() }
    }

    fun shutdown() {
        detach()
        sync {
            try {
                if (app.applicationStarted) app.gameApp!!.shutdown()
            } finally {
                app.applicationStarted = false
                if (display != EGL_NO_DISPLAY) {
                    eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
                    eglDestroySurface(display, offscreen)
                    eglDestroyContext(display, context)
                    eglTerminate(display)
                    eglReleaseThread()
                }
                thread.quit()
            }
        }
    }

    private fun draw() {
        val game = app.gameApp!!
        val now = System.nanoTime()
        val capture = game.beginFrameCaptureForPlatform()
        try {
            game.beforeFrame()
            game.frame((now - lastTime) / 1e9)
            lastTime = now
            if (capture) {
                val bytes = ByteBuffer.allocateDirect(width * height * 4)
                glReadPixels(0, 0, width, height, GL_RGBA, GL_UNSIGNED_BYTE, bytes)
                game.completeFrameCaptureForPlatform(width, height, topDownPixels(bytes, width, height))
            }
        } catch (error: Throwable) {
            if (capture) game.failFrameCaptureForPlatform(error)
            throw error
        }
        if (!eglSwapBuffers(display, window)) {
            eglFailure()
            return
        }
        val elapsed = (System.nanoTime() - now) / 1_000_000
        handler.postDelayed(frame, (game.targetFramePeriodMillis() - elapsed).coerceAtLeast(0L))
    }
}

internal fun topDownPixels(bytes: ByteBuffer, width: Int, height: Int): ByteArray {
    val stride = width * 4
    val result = ByteArray(stride * height)
    for (row in height - 1 downTo 0) bytes.get(result, row * stride, stride)
    return result
}
