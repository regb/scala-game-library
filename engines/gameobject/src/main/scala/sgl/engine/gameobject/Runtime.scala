package sgl.engine.gameobject

import scala.collection.mutable
import scala.reflect.ClassTag
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.{Application, FontProvider, OpenGLProvider, SystemProvider, WindowProvider}
import sgl.assets.{AssetChange, AssetReloads, AssetRuntime, DrawableAsset}
import sgl.engine.gameobject.render2d.Render2D
import sgl.engine.gameobject.opengl.OpenGLEngine
import sgl.engine.gameobject.render3d.{Render3D, Renderer}
import sgl.engine.gameobject.spatial2d.{GameObject2D, Transform2D}
import sgl.engine.gameobject.spatial3d.{GameObject3D, Transform3D}
import sgl.util.{Loader, LoggingProvider}

/** Color the renderer clears the frame with. */
final case class ClearColor(red: Float, green: Float, blue: Float, alpha: Float)

object ClearColor {
  def apply(color: Color): ClearColor = ClearColor(color.red, color.green, color.blue, color.alpha)
}

final case class DeltaTime(seconds: Double)

/** Size of what the game is drawn on, in pixels, as the renderer has it at the
  * start of the frame. It is what `Painter2D.screenSize` is while drawing, for
  * the systems that run before: `context.global[ScreenSize].size`.
  */
final case class ScreenSize(width: Float, height: Float) {
  def size: sgl.geometry.Vec2 = sgl.geometry.Vec2(width, height)
}

/** Length of a fixed step. A frame runs as many fixed steps as its duration
  * holds, up to `maxStepsPerFrame`: the time beyond that is dropped, so a long
  * frame or a return from the background slows the simulation down for a
  * moment instead of replaying every missed step at once.
  */
final case class FixedDeltaTime(seconds: Double, maxStepsPerFrame: Int = 8)

final case class ElapsedTime(seconds: Double)

/** How far the frame is between the last fixed step and the next one, from 0
  * to 1. What moves in fixed steps is drawn smoothly by interpolating between
  * where it was before the last step and where it is now by this much.
  */
final case class FixedStepProgress(value: Float)

/** Longest time a single frame is allowed to stand for. A frame that took
  * longer, because of a hitch or a return from the background, is seen by the
  * game as this long: `DeltaTime` is capped and `ElapsedTime` advances by the
  * capped value, so one frame never moves the game by seconds at once.
  */
final case class MaxDeltaTime(seconds: Double)

/** A feature made of systems and globals. It is installed in the whole game by
  * a [[GameBuilder]], or in one scene with [[GameContext.install]].
  */
trait GameModule {
  def install(setup: GameSetup): Unit
}

/** Where a module installs its parts: the game, or a scope of it. */
trait GameSetup {
  /** Installs a module this one relies on. One that is already installed here,
    * or in the whole game, is left as it is.
    */
  def install(module: GameModule): this.type

  def setGlobal[A: ClassTag](value: A): this.type

  /** Adds a system to a stage.
    *
    * The systems of a stage run in the order they are added, except that this
    * one runs after the systems in `after` and before those in `before`,
    * wherever they are added. A system that is not installed is ignored, so a
    * system can be ordered against an optional module. Naming a system that is
    * only in other stages is an error, and so is a cycle. Systems are matched
    * by their id.
    *
    * The system is skipped whenever `when` is false, which is asked just before
    * each run. This is how to pause a part of the game.
    */
  def addSystem(
      stage: Stage,
      system: GameSystem,
      after: Set[GameSystem] = Set.empty,
      before: Set[GameSystem] = Set.empty,
      when: GameContext => Boolean = GameSystem.always
  ): this.type
}

/** A loadable top-level composition for a World.
  *
  * Scenes are Scala code that populate the runtime's World. The world and
  * its globals outlive a scene; what the scene creates is in a scope of its
  * own, destroyed when another scene is loaded. Smaller reusable object graphs
  * can stay as ordinary game-level factory functions.
  */
trait Scene {
  def load(context: GameContext)(using Scope): Unit
  def unload(context: GameContext)(using Scope): Unit = {}

  /** Called on the current scene when the application leaves the foreground,
    * before the systems of `Stage.Pause`.
    */
  def pause(context: GameContext)(using Scope): Unit = {}

  /** Called on the current scene when the application comes back, before the
    * systems of `Stage.Resume`.
    */
  def resume(context: GameContext)(using Scope): Unit = {}
}

/** A scene that needs things loaded before it can be populated.
  *
  * Loading such a scene happens in two steps. `preload` starts the loading
  * and describes its result as one `Loader`; the game keeps running what it
  * was running. Once the loader has completed, the previous scene is left and
  * `load` populates the world with the loaded `A` at hand, so nothing appears
  * half loaded:
  *
  * {{{
  * final case class LevelAssets(map: Array[String], tiles: Texture2D)
  *
  * object Level extends AsyncScene[LevelAssets] {
  *   override def preload(context: GameContext)(using Scope): Loader[LevelAssets] = {
  *     val renderer = context.engine.renderer
  *     for {
  *       map <- System.loadText(Assets.text.level)
  *       tiles <- renderer.whenReady(renderer.loadTexture2D(Assets.rawImage.tiles))
  *     } yield LevelAssets(map, tiles)
  *   }
  *
  *   override def load(context: GameContext, assets: LevelAssets)(using Scope): Unit = ...
  * }
  * }}}
  *
  * Both steps are given the scope of the scene. What `preload` creates in it,
  * such as textures and meshes, is released with the scene, or right away if
  * the loading fails or another scene is requested in the meantime. `preload`
  * cannot create objects: the previous scene is still the one running.
  */
trait AsyncScene[A] {
  def preload(context: GameContext)(using Scope): Loader[A]
  def load(context: GameContext, assets: A)(using Scope): Unit
  def unload(context: GameContext)(using Scope): Unit = {}

  /** Gives back what `preload` produced, for the part that is not owned by its
    * scope, such as a music. Called once for every loading that succeeds:
    * after the scene is left or, if the scene was abandoned while it was
    * loading, once the loading has completed.
    */
  def release(assets: A): Unit = {}

  def pause(context: GameContext)(using Scope): Unit = {}
  def resume(context: GameContext)(using Scope): Unit = {}
}

/** Present among the globals while a scene is preloading: `startedAt` is the
  * `ElapsedTime` at which the loading started. A loading screen reads it to
  * show what is going on.
  */
final class SceneLoading private[gameobject] (val scene: String, val startedAt: Double, scope: Scope) {
  /** How many loadings `preload` has passed to [[GameContext.track]] so far. */
  def total: Int = scope.trackedCounts._1

  /** How many of them have completed, whether or not they succeeded. */
  def completed: Int = scope.trackedCounts._2

  /** The completed part, from 0 to 1. It is 0 as long as nothing is tracked. */
  def progress: Float = {
    val (tracked, done) = scope.trackedCounts
    if(tracked == 0) 0f else done.toFloat / tracked.toFloat
  }

  override def toString: String = s"SceneLoading($scene, $completed/$total)"
}

// An AsyncScene with what it loaded is an ordinary scene.
private final class LoadedScene[A](scene: AsyncScene[A], assets: A) extends Scene {
  override def load(context: GameContext)(using Scope): Unit = scene.load(context, assets)
  override def unload(context: GameContext)(using Scope): Unit = scene.unload(context)
  override def pause(context: GameContext)(using Scope): Unit = scene.pause(context)
  override def resume(context: GameContext)(using Scope): Unit = scene.resume(context)
}

private sealed trait SceneRequest
private final case class LoadNow(scene: Scene) extends SceneRequest
private final case class Preload[A](scene: AsyncScene[A], whileLoading: Option[Scene], onFailure: Throwable => Unit) extends SceneRequest

/** Services shared by scenes, systems, and component callbacks.
  *
  * What is created through it goes into the given [[Scope]], the one handed
  * to the scene, system or callback along with the context.
  */
final class GameContext private[gameobject] (
    val world: World,
    val engine: Engine,
    val runtime: GameRuntime
) {
  def createObject(name: String)(using Scope): GameObject =
    world.createObject(name)

  /** Adds a system for as long as the given scope lives: added from a scene,
    * it only runs in that scene. It runs with that scope, so what it creates
    * goes away with it too.
    *
    * It is ordered among the systems already there as with
    * [[GameSetup.addSystem]], and after those added before it otherwise.
    * Added from a system, it runs from the next time its stage does.
    */
  def addSystem(
      stage: Stage,
      system: GameSystem,
      after: Set[GameSystem] = Set.empty,
      before: Set[GameSystem] = Set.empty,
      when: GameContext => Boolean = GameSystem.always
  )(using Scope): Unit = runtime.addSystem(stage, system, after, before, when)

  /** Installs a module for as long as the given scope lives: installed by a
    * scene, its systems and globals go away with it.
    *
    * A module that is already installed in the whole game or in this scope is
    * left as it is. One installed in another scope is an error, since it would
    * not live as long as this one expects. A module with a `Startup` system can
    * only be installed in the game.
    */
  def install(module: GameModule)(using Scope): Unit = runtime.install(module)

  /** Counts a loading in the progress of the scene being preloaded, which a
    * loading screen reads from [[SceneLoading]], and returns it.
    *
    * Track every loading before combining them: one that only starts once
    * another is done makes the progress step back when it is added. Outside of
    * `preload` this does nothing.
    */
  def track[A](loader: Loader[A])(using scope: Scope): Loader[A] = {
    scope.track(loader)
    loader
  }

  /** The world's global of type `A`, such as `context.global[DeltaTime]`. */
  def global[A: ClassTag]: A = world.globals.get[A]

  /** Seconds since the previous frame, or the fixed step during `FixedUpdate`. */
  def dt: Float = world.globals.get[DeltaTime].seconds.toFloat

  /** Sets a global for as long as the given scope lives: set from a scene, it
    * goes away with the scene. See [[sgl.engine.gameobject.Globals.setScoped]].
    */
  def setGlobal[A: ClassTag](value: A)(using Scope): Unit = world.globals.setScoped(value)

  /** Runs `body` with what the loader produced, once it has.
    *
    * This is the way to act on something loaded in the background. The body
    * runs on the game thread at the start of a frame, never from the thread
    * that did the loading, and only if the given scope is still alive: what a
    * scene asked for is dropped when the scene is left. A failed loading is
    * handed to `onFailure`, which by default throws it out of the frame.
    *
    * Something that has to be given back, such as a music, is passed a
    * `release`: the scope then owns it, and it is released exactly once. That
    * is when the scope is destroyed or, if the scope was already gone when the
    * loading completed, right then.
    */
  def whenLoaded[A](
      loader: Loader[A],
      onFailure: Throwable => Unit = GameRuntime.rethrow,
      release: A => Unit = GameRuntime.nothingToRelease
  )(body: A => Unit)(using Scope): Unit =
    runtime.whenLoaded(loader, onFailure, release)(body)

  /** Runs `body` whenever assets change during a hot reload, for as long as
    * the given scope lives.
    *
    * The body runs at the start of a frame, like [[whenLoaded]]. Textures need
    * no subscription: the renderer swaps their images itself. Use this for
    * what the game built from data, for example to reload the scene when its
    * level file changed. Release builds never call it.
    */
  def onAssetChange(body: AssetChange => Unit)(using scope: Scope): Unit = {
    val reloads = engine.assetReloads
    if(reloads.isEnabled && scope.isActive) {
      val unsubscribe = reloads.onChange { change =>
        if(scope.isActive) runtime.whenLoaded(Loader.successful(change), GameRuntime.rethrow, GameRuntime.nothingToRelease)(body)(using scope)
      }
      scope.onDestroy(unsubscribe)
    }
  }
}

object GameContext {
  // Being in this companion, spawn2D and spawn3D are found on a context without
  // an import. They are extensions and not members so that one of a game, in
  // scope, comes first. Only one overload of a name may declare default
  // arguments, hence the explicit pairs.
  extension (context: GameContext) {
    def spawn2D(name: String)(using Scope): GameObject2D =
      World.spawn2D(context.world)(name)

    def spawn2D(name: String, transform: Transform2D)(using Scope): GameObject2D =
      World.spawn2D(context.world)(name, transform)

    def spawn3D(name: String)(using Scope): GameObject3D =
      World.spawn3D(context.world)(name)

    def spawn3D(name: String, transform: Transform3D)(using Scope): GameObject3D =
      World.spawn3D(context.world)(name, transform)
  }
}

/** Engine services exposed to systems. */
trait Engine {
  def renderer: Renderer

  /** Notifications of hot-reloaded assets. Disabled unless the app installed
    * a development hub.
    */
  def assetReloads: AssetReloads = AssetReloads.Disabled

  def dispose(): Unit = renderer.dispose()
}

final class GameBuilder extends GameSetup {
  private val installed = mutable.HashSet.empty[GameModule]
  private val globalInitializers = mutable.ArrayBuffer.empty[World => Unit]
  private val systemsByStage = mutable.HashMap.empty[Stage, mutable.ArrayBuffer[SystemEntry]]
  private var initialSceneValue: Option[SceneRequest] = None

  override def install(module: GameModule): this.type = {
    if(installed.add(module)) module.install(this)
    this
  }

  override def setGlobal[A: ClassTag](value: A): this.type = {
    globalInitializers += (_.globals.set(value))
    this
  }

  def setInitialScene(scene: Scene): this.type = {
    initialSceneValue = Some(LoadNow(scene))
    this
  }

  /** Starts the game on a scene that preloads. `whileLoading` is shown in the
    * meantime; without it nothing is until the scene is ready.
    */
  def setInitialScene[A](scene: AsyncScene[A], whileLoading: Option[Scene] = None): this.type = {
    initialSceneValue = Some(Preload(scene, whileLoading, GameRuntime.rethrow))
    this
  }

  override def addSystem(
      stage: Stage,
      system: GameSystem,
      after: Set[GameSystem],
      before: Set[GameSystem],
      when: GameContext => Boolean
  ): this.type = {
    systemsByStage.getOrElseUpdate(stage, mutable.ArrayBuffer.empty) +=
      SystemEntry(system, after.map(_.id), before.map(_.id), when)
    this
  }

  def build(engine: Engine): GameRuntime = {
    val entries = Stage.values.map { stage =>
      stage -> systemsByStage.get(stage).map(_.toVector).getOrElse(Vector.empty)
    }.toMap
    new GameRuntime(engine, new Schedules(entries), installed.toSet, globalInitializers.toVector, initialSceneValue)
  }
}

// Installs for as long as a scope lives.
private final class ScopedSetup(runtime: GameRuntime)(using scope: Scope) extends GameSetup {
  override def install(module: GameModule): this.type = {
    runtime.install(module)
    this
  }

  override def setGlobal[A: ClassTag](value: A): this.type = {
    scope.world.globals.setScoped(value)
    this
  }

  override def addSystem(
      stage: Stage,
      system: GameSystem,
      after: Set[GameSystem],
      before: Set[GameSystem],
      when: GameContext => Boolean
  ): this.type = {
    runtime.addSystem(stage, system, after, before, when)
    this
  }
}

final class GameRuntime private[gameobject] (
    val engine: Engine,
    schedules: Schedules,
    gameModules: Set[GameModule],
    globalInitializers: Vector[World => Unit],
    initialScene: Option[SceneRequest]
) {
  private val worldValue: World = createWorld()
  private val context = new GameContext(worldValue, engine, this)
  private val scopedModules = mutable.HashMap.empty[GameModule, Scope]
  private var currentScene: Option[Scene] = None
  private var currentSceneScope: Option[Scope] = None
  private var elapsedSeconds: Double = 0.0
  private var fixedAccumulator: Double = 0.0
  private var pendingScene: Option[SceneRequest] = None
  private var loading: Option[Loading[?]] = None
  private val continuations = mutable.ArrayBuffer.empty[Continuation[?]]
  private var processingFrame = false
  private var changingScene = false
  private var started = false
  private var disposed = false
  private val defaultFixedStep = 1.0 / 60.0

  def world: World = worldValue

  def startup(): Unit = {
    if(disposed) throw new IllegalStateException("Cannot start a disposed game runtime")
    if(started) throw new IllegalStateException("Game runtime has already been started")
    started = true
    resetFrameGlobals()
    run(Stage.Startup, worldValue.globalScope)
    initialScene.foreach(start)
    applyPendingScene()
  }

  /** Requests a scene change.
    *
    * Requests made while a frame is running take effect after rendering. This
    * keeps the active scene and creation scope unchanged for that frame.
    */
  def loadScene(scene: Scene): Unit = request(LoadNow(scene))

  /** Requests a scene that preloads.
    *
    * The current scene keeps running until the new one is ready, unless
    * `whileLoading` names a scene to show in the meantime, typically a loading
    * screen. The `SceneLoading` global is present for as long as it takes.
    *
    * Requesting another scene before this one is ready abandons it and
    * releases what it had loaded. If the loading fails, the same happens, the
    * scene on screen stays, and `onFailure` is called; by default it throws
    * the failure out of the frame.
    */
  def loadScene[A](
      scene: AsyncScene[A],
      whileLoading: Option[Scene] = None,
      onFailure: Throwable => Unit = GameRuntime.rethrow
  ): Unit = request(Preload(scene, whileLoading, onFailure))

  private def request(sceneRequest: SceneRequest): Unit = {
    ensureRunning()
    if(processingFrame || changingScene) pendingScene = Some(sceneRequest)
    else {
      start(sceneRequest)
      applyPendingScene()
    }
  }

  private[gameobject] def addSystem(
      stage: Stage,
      system: GameSystem,
      after: Set[GameSystem],
      before: Set[GameSystem],
      when: GameContext => Boolean
  )(using scope: Scope): Unit = {
    val action = s"add system ${system.id.value} to stage $stage"
    checkCanExtend(action)
    if(stage == Stage.Startup) {
      throw new CompositionError(s"Cannot $action in scope ${scope.name}: the stage runs once, when the game starts")
    }
    val entry = SystemEntry(system, after.map(_.id), before.map(_.id), when, Some(scope))
    schedules.add(stage, entry)
    scope.onDestroy(() => schedules.remove(stage, entry))
  }

  private[gameobject] def install(module: GameModule)(using scope: Scope): Unit =
    if(!gameModules.contains(module)) {
      val action = s"install module ${module.getClass.getName.stripSuffix("$")}"
      checkCanExtend(action)
      scopedModules.get(module) match {
        case Some(other) if other eq scope =>
        case Some(other) =>
          throw new CompositionError(s"Cannot $action in scope ${scope.name}: it is already installed in scope ${other.name}")
        case None =>
          scopedModules(module) = scope
          scope.onDestroy(() => scopedModules.remove(module))
          module.install(new ScopedSetup(this))
      }
    }

  private def checkCanExtend(action: String)(using scope: Scope): Unit = {
    def reject(reason: String) = throw new CompositionError(s"Cannot $action in scope ${scope.name}: $reason")
    if(scope.world ne worldValue) reject("the scope belongs to a different world")
    if(!scope.isActive) reject("the scope is no longer active")
    if(scope.preloading) reject("its scene is preloading, and this is done in load")
  }

  private[gameobject] def whenLoaded[A](loader: Loader[A], onFailure: Throwable => Unit, release: A => Unit)(body: A => Unit)(using scope: Scope): Unit = {
    if(disposed) throw new IllegalStateException("Game runtime has been disposed")
    continuations += new Continuation(scope, loader, body, onFailure, release)
  }

  def frame(frameSeconds: Double): Unit = {
    ensureRunning()
    if(!frameSeconds.isFinite || frameSeconds < 0.0) throw new IllegalArgumentException("Frame delta time must be a finite, non-negative number of seconds")
    // What finished loading since the last frame takes effect here, between
    // two frames and on the game thread.
    engine.assetReloads.drain()
    pollLoading()
    runContinuations()
    val dt = math.min(frameSeconds, math.max(worldValue.globals.get[MaxDeltaTime].seconds, 0.0))
    processingFrame = true
    try {
      elapsedSeconds += dt
      worldValue.globals.set(DeltaTime(dt))
      worldValue.globals.set(ElapsedTime(elapsedSeconds))
      setScreenSize(worldValue)

      val frameScope = currentSceneScope.getOrElse(worldValue.globalScope)

      run(Stage.PreUpdate, frameScope)

      val fixed = worldValue.globals.get[FixedDeltaTime]
      val fixedStep = fixed.seconds
      fixedAccumulator += dt
      if(fixedStep > 0.0) {
        fixedAccumulator = math.min(fixedAccumulator, fixedStep * math.max(fixed.maxStepsPerFrame, 1))
        while(fixedAccumulator >= fixedStep) {
          worldValue.globals.set(DeltaTime(fixedStep))
          run(Stage.FixedUpdate, frameScope)
          fixedAccumulator -= fixedStep
        }
      }
      worldValue.globals.set(DeltaTime(dt))
      worldValue.globals.set(FixedStepProgress(if(fixedStep > 0.0) (fixedAccumulator / fixedStep).toFloat else 1f))

      run(Stage.Update, frameScope)
      run(Stage.PostUpdate, frameScope)
      run(Stage.PreRender, frameScope)
      // Drawing is a stage like the others: the renderer opens the frame, the
      // systems of the Render stage draw into it, and the renderer closes it.
      engine.renderer.beginFrame(worldValue)
      try run(Stage.Render, frameScope)
      finally engine.renderer.endFrame(worldValue)
    } finally {
      processingFrame = false
    }
    applyPendingScene()
  }

  def resize(width: Int, height: Int): Unit = {
    ensureRunning()
    engine.renderer.resize(width, height)
  }

  /** Runs the systems of `Stage.Pause`: the application is leaving the
    * foreground. Like `resume`, it does nothing on a runtime that is not
    * running, since a backend may pause while starting or shutting down.
    */
  def pause(): Unit = {
    if(!started || disposed) return
    val scope = currentSceneScope.getOrElse(worldValue.globalScope)
    currentScene.foreach(_.pause(context)(using scope))
    run(Stage.Pause, scope)
  }

  /** Runs the systems of `Stage.Resume`. Fixed steps start over from here:
    * the time spent in the background is not simulated.
    */
  def resume(): Unit = {
    if(!started || disposed) return
    fixedAccumulator = 0.0
    val scope = currentSceneScope.getOrElse(worldValue.globalScope)
    currentScene.foreach(_.resume(context)(using scope))
    run(Stage.Resume, scope)
  }

  def dispose(): Unit = {
    if(disposed) return
    disposed = true
    try {
      currentScene.foreach { scene =>
        val scope = currentSceneScope.getOrElse(worldValue.globalScope)
        scene.unload(context)(using scope)
      }
    } finally {
      currentSceneScope.foreach(worldValue.destroyScope)
      currentSceneScope = None
      currentScene = None
      pendingScene = None
      loading.foreach(abandon(_))
      loading = None
      try worldValue.dispose()
      finally {
        // Every scope is gone: what did load is released, and what is still
        // loading goes with the application.
        try runContinuations()
        finally {
          continuations.clear()
          engine.dispose()
        }
      }
    }
  }

  private def start(sceneRequest: SceneRequest): Unit = sceneRequest match {
    case LoadNow(scene) =>
      cancelLoading()
      changeScene(scene)
    case preload: Preload[a] =>
      startLoading(preload)
  }

  // Scene code may request another scene while it runs: the request is kept
  // for when the transition is over.
  private def transition(body: => Unit): Unit = {
    val nested = changingScene
    changingScene = true
    try body
    finally changingScene = nested
  }

  private def changeScene(scene: Scene): Unit = transition {
    leaveScene()
    enterScene(scene, worldValue.createScope(sceneName(scene)))
  }

  private def leaveScene(): Unit = {
    try {
      currentScene.foreach { oldScene =>
        val oldScope = currentSceneScope.getOrElse(worldValue.globalScope)
        oldScene.unload(context)(using oldScope)
      }
    } finally {
      val oldScope = currentSceneScope
      currentScene = None
      currentSceneScope = None
      oldScope.foreach(worldValue.destroyScope)
    }
  }

  private def enterScene(scene: Scene, sceneScope: Scope): Unit = {
    currentScene = Some(scene)
    currentSceneScope = Some(sceneScope)
    fixedAccumulator = 0.0
    resetFrameGlobals()
    try scene.load(context)(using sceneScope)
    catch {
      case error: Throwable =>
        currentScene = None
        currentSceneScope = None
        worldValue.destroyScope(sceneScope)
        throw error
    }
  }

  private def startLoading[A](preload: Preload[A]): Unit = transition {
    cancelLoading()
    preload.whileLoading.foreach(changeScene)
    val name = sceneName(preload.scene)
    val scope = worldValue.createScope(name)
    scope.preloading = true
    val loader =
      try preload.scene.preload(context)(using scope)
      catch { case NonFatal(error) => Loader.failed[A](error) }
    loading = Some(new Loading(name, scope, preload.scene, loader, preload.onFailure))
    worldValue.globals.set(new SceneLoading(name, elapsedSeconds, scope))
    // A loader that is already complete does not cost a frame.
    pollLoading()
  }

  private def cancelLoading(): Unit = loading.foreach { abandoned =>
    loading = None
    worldValue.globals.remove[SceneLoading]
    abandon(abandoned)
    worldValue.destroyScope(abandoned.scope)
  }

  // The scope is on its way out, so all that is left to do with the assets
  // when they arrive is to release them.
  private def abandon[A](abandoned: Loading[A]): Unit =
    continuations += new Continuation[A](abandoned.scope, abandoned.loader, _ => (), _ => (), abandoned.scene.release)

  private def pollLoading(): Unit = loading.foreach(poll(_))

  private def poll[A](pending: Loading[A]): Unit = pending.loader.value match {
    case None =>
    case Some(Failure(cause)) =>
      cancelLoading()
      pending.onFailure(cause)
    case Some(Success(assets)) =>
      loading = None
      worldValue.globals.remove[SceneLoading]
      pending.scope.onDestroy(() => pending.scene.release(assets))
      transition {
        try leaveScene()
        catch {
          case error: Throwable =>
            worldValue.destroyScope(pending.scope)
            throw error
        }
        pending.scope.preloading = false
        enterScene(new LoadedScene(pending.scene, assets), pending.scope)
      }
  }

  private def runContinuations(): Unit = {
    if(continuations.exists(_.isDue)) {
      continuations.filter(_.isDue).toVector.foreach { continuation =>
        continuations -= continuation
        continuation.run()
      }
    }
  }

  private def sceneName(scene: AnyRef): String = scene.getClass.getName.stripSuffix("$")

  private def applyPendingScene(): Unit = {
    val nextScene = pendingScene
    pendingScene = None
    nextScene.foreach(start)
  }

  private def run(stage: Stage, scope: Scope): Unit =
    schedules(stage).run(context, scope)

  private def createWorld(): World = {
    val world = new World
    world.globals.set[Render2D](engine.renderer.render2D)
    world.globals.set[Render3D](engine.renderer.render3D)
    setScreenSize(world)
    globalInitializers.foreach(_(world))
    if(world.globals.getOption[ClearColor].isEmpty) {
      world.globals.set(ClearColor(0f, 0f, 0f, 1f))
    }
    if(world.globals.getOption[MaxDeltaTime].isEmpty) {
      world.globals.set(MaxDeltaTime(0.25))
    }
    if(world.globals.getOption[FixedDeltaTime].isEmpty) {
      world.globals.set(FixedDeltaTime(defaultFixedStep))
    }
    world
  }

  private def setScreenSize(world: World): Unit = {
    val size = engine.renderer.screenSize
    world.globals.set(ScreenSize(size.x, size.y))
  }

  private def resetFrameGlobals(): Unit = {
    worldValue.globals.set(DeltaTime(0.0))
    worldValue.globals.set(ElapsedTime(elapsedSeconds))
    worldValue.globals.set(FixedStepProgress(0f))
  }

  private def ensureRunning(): Unit = {
    if(disposed) throw new IllegalStateException("Game runtime has been disposed")
    if(!started) throw new IllegalStateException("Game runtime has not been started")
  }
}

object GameRuntime {
  /** The default answer to a failed loading: throw it. */
  val rethrow: Throwable => Unit = cause => throw cause

  // Told apart by identity: without a release, a dropped loading is forgotten.
  private[gameobject] val nothingToRelease: Any => Unit = _ => ()
}

private final class Loading[A](
    val name: String,
    val scope: Scope,
    val scene: AsyncScene[A],
    val loader: Loader[A],
    val onFailure: Throwable => Unit
)

private final class Continuation[A](
    scope: Scope,
    loader: Loader[A],
    body: A => Unit,
    onFailure: Throwable => Unit,
    release: A => Unit
) {
  private val owned = release ne GameRuntime.nothingToRelease

  def isDue: Boolean = loader.value.nonEmpty || (!scope.isActive && !owned)

  def run(): Unit = loader.value.foreach {
    case Success(value) if scope.isActive =>
      if(owned) scope.onDestroy(() => release(value))
      body(value)
    case Success(value) => release(value)
    case Failure(cause) => if(scope.isActive) onFailure(cause)
  }
}

trait GameObjectEngineApp extends Application {
  private var runtime: GameRuntime = _

  def configure(builder: GameBuilder): Unit
  protected def createEngine(): Engine

  final override def create(): Unit = {
    val builder = new GameBuilder
    configure(builder)
    runtime = builder.build(createEngine())
    runtime.startup()
  }

  final override def frame(dt: Double): Unit =
    runtime.frame(dt)

  override def resize(width: Int, height: Int): Unit =
    if(runtime != null) runtime.resize(width, height)

  override def pause(): Unit =
    if(runtime != null) runtime.pause()

  override def resume(): Unit =
    if(runtime != null) runtime.resume()

  override def dispose(): Unit =
    if(runtime != null) runtime.dispose()
}

/** A game of this engine, whatever draws it. The application that is run mixes
  * in what does, such as [[OpenGLGameObjectApp]].
  */
trait GameObjectApp extends GameObjectEngineApp
    with FontProvider
    with SystemProvider
    with WindowProvider
    with LoggingProvider
    with AssetRuntime {

  def drawableAssetFromUri(uri: String): DrawableAsset = throw new NoSuchElementException(s"No drawable asset registered for URI $uri")
}

/** Draws a game with OpenGL. A game that uses OpenGL itself can extend it. */
trait OpenGLGameObjectApp extends GameObjectApp with OpenGLProvider {
  override protected def createEngine(): Engine = new OpenGLEngine(this)
}
