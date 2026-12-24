package sgl

import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks

import util._

trait GameStateComponent {
  this: CanvasProvider with SystemProvider with LoggingProvider =>

  abstract class GameScreen {

    /** A default implicit log tag to use in any game screen.
      *
      * Override this log tag to use a more precise tag of
      * your own.
      */
    implicit val logTag: GameStateComponent.this.Logger.Tag = Logger.Tag("game-screen")

    /** A title that summarizes the screen
      *
      * Used for analytics and debugging purposes.
      * It could vary from screen instance to screen instance,
      * for example by including a level.
      */
    def name: String
  
    //TODO: is it the right choice to use Long to represent
    //      delta? That seems like the best representation
    //      since millisecond are integers (unless we want to represent
    //      sub-millis?) but then most operations seem to need
    //      a conversion to double anyway. Besides, since it's always
    //      a delta time, Long is too much precision, so maybe using
    //      double + representing fraction of millis for increased
    //      simulation precision could be nice?

    /** update the game logic and physics
      *
      * The delta time dt is in millisecond. It represents the
      * elapsed time since the last call to update.
      * You should think of this function as the entry point to
      * update your game world to catch up with dt milliseconds
      * of simulation.
      */
    def update(dt: Long): Unit = {
      StaticChecks.require(dt >= 0L)
      AbstractMethodBody[Unit]()
    }
  
    /** Render current game state on the Canvas.
      *
      * You should not clean the canvas as it could contain elements
      * from other GameScreen on the game state, and in general will
      * be automatically cleaned up by the framework.
      */
    def render(canvas: Graphics.Canvas): Unit

    /** Render the screen state while still loading.
      *
      * While the screen is loading (if some Loaders are set at creation time).
      * Then this loadingRender method is called instead of the main render method.
      * This gives the chance to the screen to still render something while waiting
      * on must-have assets to start the main update/render loop.
      */
    def loadingRender(canvas: Graphics.Canvas): Unit = {}

    private[sgl] var preloaders: List[Loader[_]] = List()
    // TODO: such API is not great as it shouldn't be called once the screen
    //       has started rendering, we should move it to the constructor.
    def addPreloading[A](ls: Loader[_]*) = {
      preloaders = preloaders ++ ls
    }

    private[sgl] var _isLoading = true

    def isLoading: Boolean = _isLoading

    /** Hook called once the screen is loaded and ready to render.
      *
      * This is ensured to be called after the constructor of the screen
      * but before the first call to update/render. Usually you should use
      * the screen regular constructor for initizializing screen globals,
      * but this hook will be called after the loaders added in the
      * addPreloading call are finished loading, so it might be a better
      * place for executing initialization code in case you need to preload
      * something.
      */
    def onLoaded(): Unit = {}

    /** Prepare the screen for update/render if all preloaders are completed.
      *
      * This is normally called by the game loop for the current screen. It is
      * also useful for transition screens that need to render the next screen
      * before making it current.
      *
      * @return true if the screen is ready to update/render, false if it is
      *         still waiting for preloaders.
      */
    def prepareForRenderIfLoaded(): Boolean = {
      if(_isLoading && preloaders.exists((l: Loader[_]) => !l.isLoaded)) {
        false
      } else {
        if(_isLoading) {
          onLoaded()
          _isLoading = false
        }
        true
      }
    }
  
    /** Determine whether next screen on the stack should be rendered 
      *
      * It is mostly an optimization, as the current screen would override
      * underlying screens anyway, but it's better to avoid spending time
      * rendering them.
      */
    val isOpaque: Boolean = false
  
    /** Notify the screen that the environement just changed.
      *
      * Typically, happens when the screen dimensions are updated.
      * The screen needs to update its internal state to adapt to
      * a new environment
      *
      * We think it's better to have those kind of events explicitly
      * notified to the game screen. Alternatively, a screen could check
      * on each call to update/render, but that would be annoying to write,
      * with this, you can compute some positionning data at init time, then
      * only recompute them if refresh is being called.
      */
    def refresh(): Unit = {}

    /** Called when the player enters the screen.
      *
      * This is called the first time the screen is created, after
      * initializing but before the other calls to render/update/loadingRender.
      * This is also called if the player comes back to the screen, after
      * pushing and then popping screens on the stack.
      */
    def resume(): Unit = {}

    /** Called when the player leaves the screen.
      *
      * This is invoked when we replace this screen by a new screen,
      * or when we push a screen on top of this one. It's not a
      * destroy function, because the play might come back to the
      * screen if the screen above are popped from the stack, so
      * you should not destroy any state.
      */
    def pause(): Unit = {}
  }

  /** A GameScreen that only updates on a fixed timestep.
    *
    * This is typically used for game with physics simulation and forces, like
    * platformers with gravity. The typical way to simulate physics is to add
    * the gravity to the velocity on each update, essentially approximating the
    * mathematical equations for movement. However, this approximation depends
    * on how often we update (it gives a different results depending on the
    * size of the delta), so for consistency we want to do a fixed update,
    * independent of the frame rate.
    *
    * Another use case for the fixed update, is to make it small enough that we
    * avoid tunneling issues with collision detection (like if the delta is so
    * large that we end up passing right through a solid object). This also can
    * avoid having to do explicit collision response, as the delta could be
    * small enough that the dx/dy movement would take us within 1 pixel of the
    * next obstacle, and it would be enough to resolve a collision by setting
    * the object back to its previous coordinates instead of moving it to the
    * closest possible point outside the collision.
    */
  abstract class FixedTimestepGameScreen(val fixedDelta: Long, val maxStepsPerFrame: Int = 8) extends GameScreen {
    require(fixedDelta > 0)
    require(maxStepsPerFrame > 0)

    private var accumulatedDelta = 0L

    /** Runs as many fixed steps as `dt` holds, up to `maxStepsPerFrame`.
      *
      * The time beyond that is dropped, so a long frame or a return from the
      * background slows the game down for a moment instead of replaying every
      * missed step at once (and possibly falling further behind each frame).
      */
    final override def update(dt: Long): Unit = {
      accumulatedDelta = (accumulatedDelta + dt).min(fixedDelta * maxStepsPerFrame)

      val screensStack = gameState.screensStack

      while(accumulatedDelta >= fixedDelta && screensStack == gameState.screensStack) {
        accumulatedDelta -= fixedDelta
        fixedUpdate()
      }
    }

    //no dt parameter, as it is always the fixedDelta value
    def fixedUpdate(): Unit

  }

  /** A LoadingScreen is a screen dedicated to loading assets.
    *
    * This screen keeps checking all the loading assets on each update call,
    * and maintain the current progression. At the end of loading, it will
    * invoke the onLoadingCompleted callback. If any asset failed to load, it
    * will instead invoke the onLoadingFailed callback, unless if all failed assets
    * are non-critical, in which case it invokes the onLoadingCompleted as well.
    * The default behavior of onLoadingCompleted is to open the nextScreen, but
    * this can be overriden. Once the callback is invoked, it is guaranteed that
    * all Loader in the loaders list have completed, either with a success or
    * a failure, but there's nothing more to wait for.
    *
    * Typically the game would show a progress bar and/or a splash screen with
    * the game logo. This is intended as a way to load a large amount of
    * resources in memory, which could take several seconds.
    *
    * By contrast, the built-in preload feature from each GameScreen is meant
    * as a very short "last minute" loading for the screen, and should be used
    * to load very few assets and that are truly unique to that level. One
    * particular example would be level data (map, tilemap) for a
    * platformer/puzzle game, where we need to load the current level for the
    * current screen. Such loading should be extermely light and only take a
    * few frames, so that we don't need to display anything. Another, spot on,
    * example is to use the preload feature on the LoadingScreen to preload the
    * asset necessary for rendering the splash screen.
    */
  abstract class LoadingScreen[A](val loaders: scala.collection.Seq[Loader[A]]) extends GameScreen {
    // TODO: How about using a Map[String, Loader] instead of the list? This
    // probably would match better with the clients use case of loading a bunch
    // of resources and then using them, because a Seq is difficult to extract
    // from the calling side.
 
    import scala.collection.mutable.HashSet

    /** The minimal duration that we should display the loading screen.
      *
      * This lets the game use this loading screen as a way to show
      * a splash screen for enough time, for branding purposes.
      * Of course, it's nice if loading is fast enough that we do
      * not need a splash screen, so in some sense setting a minimum
      * duration is something negative as we want the fastest possible
      * load time. On the other hand, a splash screen can serve as a
      * quick and nice title screen for a game, and this parameter
      * let us combine both loading and displaying a screen for
      * some minimum amount of time.
      */
    protected val minDuration: Long = 0

    private val loadingErrors: HashSet[Loader[A]] = new HashSet()

    /** Indicate whether a loading error happened
      *
      * You can display an error message in the render method
      * based on that property.
      */
    protected def loadingError: Boolean = loadingErrors.nonEmpty

    /** The list of loaders that failed to load.
      *
      * The value returned can be different for each call, as
      * more and more loaders are being processed and
      * completed/failed.
      */
    protected def failed: scala.collection.Seq[Loader[A]] = loadingErrors.toList

    private val _remaining: HashSet[Loader[A]] = new HashSet()
    _remaining ++= loaders

    protected def remaining: scala.collection.Seq[Loader[A]] = _remaining.toList
    protected def loadedSuccessfully: scala.collection.Seq[Loader[A]] = loaders.diff(_remaining.toList).diff(failed)

    /** Compute the percentage of loaded loaders.
      *
      * This does not distinguish between errors and successes, simply
      * indicates how many loaders have been loaded. It also
      * does not do anything smart for loader that are fetching
      * larger data, it's a simple ratio of numbers completed/total.
      */
    protected def percentageLoaded: Double = 1 - (_remaining.size.toDouble/loaders.size.toDouble)

    /** Compute the percentage of progress towards loading.
      *
      * Essentially this is similar to percentageLoaded but
      * it also takes into account the minDuration. It returns
      * the lower of the two percentage, which can be used
      * to display a progress bar. The idea is that even if the
      * entire resources are loaded, we probably don't want to
      * show a full progress bar while we know that the duration
      * is only half-way through the minDuration. 
      */
    protected def percentageProgress: Double = {
      val percentageDuration: Double = {
        if(minDuration == 0) 1d else (totalDuration / minDuration.toDouble).min(1d)
      }
      percentageDuration min percentageLoaded
    }

    override def name: String = "Loading Screen"

    /** The critical resources that must be loaded.
      *
      * This should be a subset of the main list of resources to load, loaders.
      * This is used once loading is completed to decided whether to continue
      * or failed if some resources failed to load. If any resource failed to load
      * and it was critical (returned by this method), then the screen will enter
      * the failure mode (and by default exit). Otherwise, it will succeed, potentially
      * with the non-critical subset of resources that failed to load.
      *
      * By default it returns all the resources in loaders (all resources are
      * critical by default).  You can override it to change the behavior. A
      * typical use case could be to make sound resources non-critical and just
      * play the game without sound.
      *
      * Note that the Screen will wait for all non-critical resources to
      * complete loading (with or without an error), so on the next callback
      * you are guaranteed that all the loaders have completed loading either
      * with success or failure.
      */
    def criticalResources: Set[Loader[A]] = loaders.toSet

    private var totalDuration = 0L
    private var loadingCompleted = false

    override def update(dt: Long): Unit = {
      if(!loadingCompleted) {
        totalDuration += dt
        for(loader <- _remaining.toSet[Loader[A]]) {
          if(loader.isLoaded) {
            _remaining.remove(loader)
            if(loader.value.get.isFailure) {
              loadingErrors += loader
            }
          }
        }
        if(totalDuration >= minDuration && _remaining.isEmpty) {
          loadingCompleted = true

          loadingErrors.foreach(loader => loader.value.get match {
            case scala.util.Failure(e) => logger.error("Failed to load resource: " + e + "\n" + e.getStackTrace.mkString("\n"))
            case _ => () // Not supposed to happen, just add the case to make the compiler happy.
          })

          if(criticalResources.exists(ld => loadingErrors.contains(ld))) {
            logger.error("Failed to load some critical resources.")
            onLoadingFailed()
          } else {
            if(loadingErrors.nonEmpty) {
              logger.warning("Some non-critical resources failed to load, continuing without them.")
            }
            onLoadingCompleted()
          }
        }
      }
    }

    /** Control whether to exit on loading error.
      *
      * If true, the screen automatically exit the application at the
      * end of loading, if there is any failed loaders among the critical
      * resources (by default all, unless you override the criticalResources
      * method).
      */
    protected val exitOnError = true

    /** Triggers if critical assets failed to load.
      *
      * The default behavoir is to log the error and quit the
      * application if exitOnError is true.
      **/
    def onLoadingFailed(): Unit = {
      // TODO: would be nice to identify the resource beyond just the loader. Maybe that
      // would be better if we take a Map[String, Loader] in the constructor?
      if(exitOnError)
        System.exit()
    }

    /** The screen to instantiate and set in the game state.
      *
      * The function acts as a factory, that will be invoked only
      * once and only when all the Loaders are fully loaded.
      * This means that if the function creates an instance of the
      * GameScreen, the constructor can rely on the fact that
      * loading is completed.
      *
      * The Screen will automatically invoke GameState.newScreen
      * with the nextScreen when all resources are loaded. This
      * is also the opportunity to do some work before the
      * insertion of the new screen, such as releasing resources
      * from the LoadingScreen.
      */
    def nextScreen: GameScreen

    /** Triggers when the loading is completed and assets ready to use.
      *
      * The default implementation just start the nextScreen on
      * the gameState using newScreen().
      */
    def onLoadingCompleted(): Unit = {
      gameState.newScreen(nextScreen)
    }

  }

  //this is a trait that can be mixed in when creating a
  //game screen, and it ads some extra useful information. Entirely optional
  trait GameScreenWithTime extends GameScreen {
    var totalTime: Long = 0

    //cool to feature abstract override !
    //but I think it will not work as a with in the game screen definition
    //as the override def update in the actual game screen implementation is
    //likely going to be illegal
    abstract override def update(dt: Long): Unit = {
      totalTime += dt
      super.update(dt)
    }

  }

  /** Override to define the game starting screen */
  def startingScreen: GameScreen

  val gameState: GameState = new GameState
    //TODO: should figure out naming convention for constants that are overriden, or
    //      top levelish constants that are specified when mixing the cake together


  class GameState {
    private var screens: List[GameScreen] = List()

    def screensStack: List[GameScreen] = screens

    def pushScreen(screen: GameScreen): Unit = {
      if(screens.nonEmpty) {
        screens.head.pause()
      }
      screens ::= screen
      screen.resume()
    }
    /** Remove the topmost screen of the game.
      *
      * This is useful if you want to implement a back feature
      * with a stack of screens. Note that if you remove the last
      * screen of the stack, this call with call System.exit() to
      * protect against a runtime crash due to not having
      * a screen to render anymore.
      */
    def popScreen(): Unit = {
      screens.head.pause()
      screens = screens.tail
      if(screens.isEmpty) {
        System.exit()
      } else {
        screens.head.resume()
      }
    }
    def newScreen(screen: GameScreen): Unit = {
      if(screens.nonEmpty) {
        screens.head.pause()
      }
      screens = List(screen)
      screen.resume()
    }
  }

}
