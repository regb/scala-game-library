package sgl.android


import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.window.OnBackInvokedCallback
import sgl.`Input$`
import sgl.InputConfigurationListener
import sgl.proxy.ProxiedGameApp

/** Activity providing all providers implementation for Android.
 *
 * This abstract Activity implements basic lifecycle methods of Android
 * Activities and also mix-in all the cake providers from SGL.
 * The role of this is to initialize a SurfaceView as the root view of
 * the activity and start a game loop invoking the update/render functions,
 * rendering to the SurfaceView.
 */
enum class AndroidSystemBarsMode {
    SafeArea,
    EdgeToEdge,
    Immersive,
}

enum class AndroidSystemBarsBehavior {
    Default,
    TransientBySwipe,
}

open class BaseMainActivity(val makeGameApp: (ctx: Context, platform: AndroidPlatformProxy) -> ProxiedGameApp): Activity() {


    /** Controls how the game surface interacts with Android system bars. */
    var SystemBarsMode: AndroidSystemBarsMode = AndroidSystemBarsMode.Immersive

    /** Controls how hidden system bars are revealed in immersive mode. */
    var SystemBarsBehavior: AndroidSystemBarsBehavior = AndroidSystemBarsBehavior.TransientBySwipe

    /** Controls Android's navigation-bar contrast scrim in edge-to-edge modes. */
    var NavigationBarContrastEnforced: Boolean = false

    /** Control if the screen should always stay on.
     *
     * Control the flag FLAG_KEEP_SCREEN_ON, if set to true, as long as we are
     * within the game activity, the app will not go to sleep (probably what the
     * player expect). Active by default, override to change.
     */
    var KeepScreenOn: Boolean = true

    /** Lock phones to portrait while larger screens follow the manifest orientation.
     *
     * A phone is a screen whose smallest width is under PhoneMaxSmallestWidthDp (600dp, the
     * usual phone/tablet boundary). Set from the sgl_android_app screen_orientation
     * "portrait-on-phones", whose manifest orientation lets the activity rotate.
     */
    var PortraitOnPhones: Boolean = false
    var PhoneMaxSmallestWidthDp: Int = 600

    /** Indicates if the activity is in running state
     *
     * This checks that the activity is between calls
     * onResume and onPause. We use this in the SurfaceHolder.Callback
     * to check if we should fire up a resume event for the app.
     */
    @Volatile
    var appResumed: Boolean = false

    /** Indicates if the surface is ready to be drawn on
     *
     * This is set after the SurfaceCreated callback and
     * means that we can start drawing on the surface. It
     * should be used in conjunction with the appResumed
     * flag to control when to run the game loop.
     */
    @Volatile
    var surfaceReady: Boolean = false

    private lateinit var touches: AndroidInputListener
    private val heldKeys = mutableSetOf<sgl.proxy.ProxyKey>()
    var useOpenGL = false
    internal var glLoop: OpenGLLoop? = null

    var gameLoop: GameLoop? = null
    var gameLoopThread: Thread? = null

    /** Canvas mode: the game loop updates the game holding frameLock, and runs frameTasks (the
     *  input that came on the UI thread) first, so input and update never overlap. */
    internal val frameLock = Any()
    private val frameTasks = java.util.concurrent.ConcurrentLinkedQueue<Runnable>()

    /** Runs the queued input; the caller holds frameLock, the game is started. */
    internal fun runFrameTasks() {
        while (true) (frameTasks.poll() ?: return).run()
    }

    var gameView: GameView? = null

    var gameApp: ProxiedGameApp? = null
    @Volatile
    var applicationStarted: Boolean = false

    var platformProxy: AndroidPlatformProxy? = null

    private var backInvokedCallback: OnBackInvokedCallback? = null
    private val inputConfigurationListener = object : InputConfigurationListener {
        override fun onInputConfigurationChanged() {
            runOnUiThread { syncModernBackHandler() }
        }
    }

    //private implicit val LogTag: Logger.Tag = Logger.Tag("sgl-main-activity")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (PortraitOnPhones && resources.configuration.smallestScreenWidthDp < PhoneMaxSmallestWidthDp) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        //logger.trace("onCreated called")

        appResumed = false
        surfaceReady = false

        if (useOpenGL) glLoop = OpenGLLoop(this)
        gameView = GameView(this, null)
        val gl = glLoop
        val dispatch: (Runnable) -> Unit = if (gl != null) gl::dispatch else { task -> frameTasks.add(task) }
        touches = AndroidInputListener(this, dispatch)
        gameView?.setOnTouchListener(touches)
        setGameContentView(gameView!!)

        // Create the platform proxy first
        platformProxy = AndroidPlatformProxy(this, gameView!!)
        if (!useOpenGL) gameApp = makeGameApp(this, platformProxy!!)

        /* make sure that if the activity is launched again and the previous
         * one is still around, it will finish the new one and use the existing one
         */
        val intent = getIntent()
        if(!isTaskRoot() && intent.hasCategory(Intent.CATEGORY_LAUNCHER) &&
            Intent.ACTION_MAIN.equals(intent.getAction())) {
            //logger.warning("Main Activity is not the root.  Finishing Main Activity instead of launching.")
            finish()
            // With this call to finish, it seem that onDestroy will be called before any other lifecycle methods (onResume, onPause).
            // In particular, we need to be careful with the Scheduler shutdown.
            // finish() does not stop the invokation of onCreate, but it will call onDestroy right after. So we do not return
            // in order to maintain the symmetry between onCreate and onDestroy.
        }

        if(KeepScreenOn)
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        `Input$`.`MODULE$`.addInputConfigurationListener(inputConfigurationListener)
        syncModernBackHandler()
        applySystemBarsConfiguration()

        // Startup is deferred until the drawing surface is ready.
    }

    private fun setGameContentView(view: GameView) {
        val container = FrameLayout(this)
        container.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        container.setOnApplyWindowInsetsListener { _, windowInsets ->
            val safeInsets = AndroidSystemBars.calculateSafeAreaInsets(windowInsets)
            val surfaceInsets = if (SystemBarsMode == AndroidSystemBarsMode.SafeArea) {
                safeInsets
            } else {
                sgl.Insets(0, 0, 0, 0)
            }
            val contentInsets = if (SystemBarsMode == AndroidSystemBarsMode.SafeArea) {
                sgl.Insets(0, 0, 0, 0)
            } else {
                safeInsets
            }

            view.setSafeAreaInsets(contentInsets)

            val params = view.layoutParams as FrameLayout.LayoutParams
            if (
                params.leftMargin != surfaceInsets.left() ||
                params.topMargin != surfaceInsets.top() ||
                params.rightMargin != surfaceInsets.right() ||
                params.bottomMargin != surfaceInsets.bottom()
            ) {
                params.setMargins(
                    surfaceInsets.left(),
                    surfaceInsets.top(),
                    surfaceInsets.right(),
                    surfaceInsets.bottom(),
                )
                view.layoutParams = params
            }
            windowInsets
        }
        setContentView(container)
        container.requestApplyInsets()
    }

    private fun applySystemBarsConfiguration() {
        AndroidSystemBars.apply(
            window,
            SystemBarsMode,
            SystemBarsBehavior,
            NavigationBarContrastEnforced,
            applicationInfo.targetSdkVersion,
        )
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            applySystemBarsConfiguration()
            syncModernBackHandler()
        }
    }

    /*
     * Runtime permissions, for the optional modules (such as local notifications, which need
     * POST_NOTIFICATIONS on Android 13 and later): a module asks through the activity and gets the
     * answer back here.
     */
    private val permissionCallbacks = HashMap<Int, (Boolean) -> Unit>()
    private var nextPermissionRequestCode = 0x5310

    /** Asks for a runtime permission with the system prompt, then calls back (on the UI thread)
     *  with whether it is granted. Granted already: calls back true without a prompt. The system
     *  answers false without a prompt once the player has refused it for good. */
    fun requestRuntimePermission(permission: String, onResult: (Boolean) -> Unit) {
        runOnUiThread {
            if (checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                onResult(true)
            } else {
                val code = nextPermissionRequestCode++
                permissionCallbacks[code] = onResult
                requestPermissions(arrayOf(permission), code)
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        permissionCallbacks.remove(requestCode)?.invoke(
            grantResults.isNotEmpty() && grantResults[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    override fun onDestroy() {
        stopGameLoop()
        `Input$`.`MODULE$`.removeInputConfigurationListener(inputConfigurationListener)
        try {
            glLoop?.shutdown()
            glLoop = null
            // Let the game release sounds and music before shutting down platform audio.
            if (applicationStarted) {
                gameApp?.shutdown()
                applicationStarted = false
            }
        } finally {
            try {
                platformProxy?.let { platform ->
                    (platform.audioProxy() as? AndroidAudioProxy)?.dispose()
                }
            } finally {
                unregisterModernBackHandler()
                (platformProxy?.schedulerProxy() as? AndroidSchedulerProxy)?.shutdown()
                super.onDestroy()
            }
        }
    }

    private fun stopGameLoop() {
        gameLoop?.running = false
        val thread = gameLoopThread
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(2000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        gameLoop = null
        gameLoopThread = null
    }

    // Although we use flags for the various state, we should
    // still start the game loop in the onResume (and check other flags as part
    // of the game loop to know if we can actually render a frame or not). We
    // should use onResume and onPause to start/pause things such as game loops, worker
    // threads, and music. It is safe as we know that these callbacks will always be
    // invoked when the user loses focus for a significant amount of time.
    override fun onResume() {
        super.onResume()
        applySystemBarsConfiguration()
        syncModernBackHandler()

        appResumed = true

        if (useOpenGL) {
            glLoop!!.resume()
        } else {
            gameLoop = GameLoop(this, gameApp!!)
            gameLoopThread = Thread(gameLoop).apply { start() }
        }
        (platformProxy?.schedulerProxy() as? AndroidSchedulerProxy)?.resume()

        platformProxy?.let { platform ->
            val audioProxy = platform.audioProxy()
            if (audioProxy is AndroidAudioProxy) {
                audioProxy.resumeAllMusic()
            }
        }

        // TODO: maybe the lifecycle resume event should be more precise and take into account
        //       things like surfaceReady and focus flags.
        if (!useOpenGL && applicationStarted) synchronized(frameLock) { gameApp?.resume() }
    }

    override fun onPause() {
        super.onPause()

        appResumed = false
        glLoop?.sync {
            touches.releaseTouches()
            heldKeys.forEach { it.up() }
            heldKeys.clear()
        }

        platformProxy?.let { platform ->
            val audioProxy = platform.audioProxy()
            if (audioProxy is AndroidAudioProxy) {
                audioProxy.pauseAllMusic()
            }
        }

        stopGameLoop()
        if (!useOpenGL) synchronized(frameLock) {
            // The input that came after the last frame, then up for the fingers still down.
            if (applicationStarted) runFrameTasks() else frameTasks.clear()
            touches.releaseTouches()
        }
        (platformProxy?.schedulerProxy() as? AndroidSchedulerProxy)?.pause()

        if (useOpenGL) glLoop!!.pause() else if (applicationStarted) synchronized(frameLock) { gameApp?.pause() }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val loop = glLoop ?: return super.dispatchKeyEvent(event)
        val key = gameKey(event.keyCode) ?: return super.dispatchKeyEvent(event)
        val action = event.action
        if (action != KeyEvent.ACTION_DOWN && action != KeyEvent.ACTION_UP) return super.dispatchKeyEvent(event)
        loop.dispatch {
            if (action == KeyEvent.ACTION_UP) {
                heldKeys.remove(key)
                key.up()
            } else if (heldKeys.add(key)) key.down()
            else key.repeat()
        }
        return true
    }

    private fun gameHandlesBack(): Boolean =
        `Input$`.`MODULE$`.handlesSystemAction(AndroidSystemActions.Back)

    private fun dispatchBackToGame(): Boolean =
        glLoop?.sync { `Input$`.`MODULE$`.inputProcessor().systemAction(AndroidSystemActions.Back) }
            ?: synchronized(frameLock) { `Input$`.`MODULE$`.inputProcessor().systemAction(AndroidSystemActions.Back) }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (!gameHandlesBack() || !dispatchBackToGame()) {
            super.onBackPressed()
        }
    }

    private fun syncModernBackHandler() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return

        if (gameHandlesBack() && backInvokedCallback == null) {
            val callback = OnBackInvokedCallback {
                if (!dispatchBackToGame()) {
                    finish()
                }
            }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                callback
            )
            backInvokedCallback = callback
        } else if (!gameHandlesBack()) {
            unregisterModernBackHandler()
        }
    }

    private fun unregisterModernBackHandler() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backInvokedCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
            backInvokedCallback = null
        }
    }

    // TODO: Provide a config control for Portrait/Landscape/Locked, which is
    //  optional (if not used, do nothing, which means that the user can just
    //  configure its AndroidManifest). We should provide a way to give constraints
    //  (min width, max width) under which to force which mode. For example, maybe
    //  we force portrait for a phone (up to 500dp) but then we let portrait/landscape
    //  if screen is larger, but we still lock it in place (no rotation). These combination
    //  of constraints are impossible to specify in the AndroidManifest only, but we
    //  can ensure them programatically.

    // TODO: handle config changes in a way transparent to the framework.
    //       * The window size change should be already handled from the GameView surface
    //       * Orientation change should be notified somehow (isn't it just a height/width change?)
    //       * Locale for text translations
    //    The other thing to consider is that the Manifest should contain a configChanges attribute
    //    that must list all the config change that should be notified with this callback. Any config
    //    change that is not listed there will not be notified and instead trigger an Activity restart.
    //    As we certainly don't want an activity restart, it would be nice to automatically generate this
    //    configChanges attribute so that games don't need to worry about.
    // override def onConfigurationChange(newConfig: Configuration): Unit = {}

}

