package sgl.engine.scenetree

import scala.annotation.unused
import scala.collection.mutable
import scala.util.{Failure, Success}
import scala.util.control.NonFatal

import sgl.{Application, AudioProvider, OpenGLProvider, SystemProvider, WindowProvider}
import sgl.assets.{AssetChange, AssetChangeListener, AssetFactory, AssetRuntime, DrawableAsset}
import sgl.geometry.Vec2
import sgl.render.{Color, Frame, RenderTarget, Renderer}
import sgl.render.opengl.OpenGLRenderer
import sgl.util.{Loader, LoggingProvider}

/** The application of a game made of scene files, on OpenGL.
  *
  * A game mixes it into its app trait and says what it is made of, with a
  * [[SceneTreeProject]]:
  *
  * {{{
  * object MyProject extends SceneTreeProject {
  *   override def nodeTypes = NodeTypes.builtin ++ NodeTypes.of[(Player, Coin)]
  *   override def mainScene = "scenes/main.scene.json"
  * }
  * trait AbstractApp extends SceneTreeApp {
  *   override def project = Some(MyProject)
  * }
  * }}}
  *
  * or by overriding the methods below directly (`nodeTypes`, `mainScene`,
  * ...), which default to those of the project. The project is what the
  * editor needs: it loads it from the game's classes by name, without the
  * app trait.
  *
  * It loads the main scene with everything it refers to, then runs it in a
  * [[SceneView]] that is the whole window: input goes to its tree, the tree
  * runs every frame and is drawn. The app holds configuration only; the
  * game's state lives in the nodes.
  *
  * Nothing of the lifecycle is final: an editor mixed in after the game's
  * trait takes over what is hosted, and builds its own views with
  * [[createSceneView]], sharing [[sceneRenderer]] and [[sceneAssets]].
  *
  * Assets: scenes are text assets (`sgl_text_assets`), textures drawables
  * (`sgl_drawable_assets`) or raw images (`sgl_raw_image_assets`), sounds
  * audio assets, all named in scenes by their path relative to the asset
  * root (the `strip_prefix` of their rule). See [[SceneAssets]].
  */
trait SceneTreeApp extends Application
    with OpenGLProvider
    with SystemProvider
    with WindowProvider
    with AudioProvider
    with LoggingProvider
    with AssetRuntime {

  private given loggingTag: Logger.Tag = Logger.Tag("scenetree")

  // ---------------------------------------------------------------------------
  // What the game says.

  /** What the game is made of, for the methods below; None if the app
    * overrides them itself.
    */
  def project: Option[SceneTreeProject] = None

  /** The node types the scenes of the game use. */
  def nodeTypes: NodeRegistry = project.map(_.nodeTypes).getOrElse(NodeTypes.builtin)

  /** The asset path of the scene the game starts with. */
  def mainScene: String = project.map(_.mainScene).getOrElse(
    throw new IllegalStateException("The app has no main scene: override project or mainScene"))

  /** Scenes to load before starting that no loaded scene refers to: those
    * that code loads by path. Scenes that a scene refers to (instances,
    * `PackedScene` properties) are found and loaded with it.
    */
  def preloadScenes: Seq[String] = project.map(_.preloadScenes).getOrElse(Nil)

  /** Declares the input actions of a tree, for every tree made. */
  def configureInput(input: InputMap): Unit = project.foreach(_.configureInput(input))

  /** The size the game is made for, scaled to the window, or None to see the
    * window at one unit per pixel.
    */
  def stretch: Option[Stretch] = project.flatMap(_.stretch)

  /** What is behind the scene. */
  def clearColor: Color = project.map(_.clearColor).getOrElse(SceneTreeProject.DefaultClearColor)

  /** The longest frame the game sees, in seconds: a longer pause, such as a
    * return from the background, counts as this much.
    */
  def maxFrameTime: Double = 0.25

  def drawableAssetFromUri(uri: String): DrawableAsset = throw new NoSuchElementException(s"No drawable asset registered for URI $uri")

  // ---------------------------------------------------------------------------
  // What it makes.

  private var rendererValue: OpenGLRenderer | Null = null
  private var assetsValue: SceneAssets | Null = null
  private var viewValue: SceneView | Null = null
  private var started = false
  private var failure: Option[String] = None
  private var quitHandled = false

  /** The renderer, from `create` on. */
  def sceneRenderer: Renderer = rendererValue.notNull

  /** The resources of the game, from `create` on. */
  def sceneAssets: SceneAssets = assetsValue.notNull

  /** The view of the game in the window, from `create` on. */
  def sceneView: SceneView = viewValue.notNull

  /** Whether the main scene is running: everything it needs has loaded. */
  def isSceneStarted: Boolean = started

  /** What went wrong loading or starting the main scene, shown on screen. */
  def startFailure: Option[String] = failure

  /** A view of a new tree drawn into `target`, with the game's node types,
    * resources, input actions and stretch. An editor makes its viewports with
    * it.
    */
  def createSceneView(target: RenderTarget, size: Vec2, mode: TreeMode = TreeMode.Run): SceneView = {
    val view = new SceneView(sceneRenderer, sceneAssets.sceneLoader, target, size, mode, sceneAssets.audio)
    view.stretch = stretch
    view.clearColor = clearColor
    configureInput(view.tree.input)
    view
  }

  override def create(): Unit = {
    val assets = createResources(nodeTypes)
    val view = createSceneView(RenderTarget.Screen, Vec2(Window.width.toFloat, Window.height.toFloat))
    viewValue = view
    sgl.Input.setInputProcessor(view.inputProcessor)
    assets.onScenesChanged(paths => reloadScenes(paths))
    assets.preload(mainScene +: preloadScenes)
  }

  /** Makes the renderer and the resources, [[sceneRenderer]] and
    * [[sceneAssets]], without a view: the first half of `create`, and what an
    * editor needs. The resources load the game's own scenes with `registry`.
    */
  protected def createResources(registry: NodeRegistry): SceneAssets = {
    val renderer = new OpenGLRenderer(this, AssetReloads)
    rendererValue = renderer
    renderer.resize(Window.width, Window.height)
    val assets = new SceneAssets(renderer, registry)
    assetsValue = assets
    assets
  }

  override def frame(dt: Double): Unit = {
    AssetReloads.drain()
    sceneAssets.update()
    if(!started && failure.isEmpty) startWhenLoaded()
    val delta = dt.max(0.0).min(maxFrameTime).toFloat
    sceneView.frame(delta)
    if(started) sceneView.draw()
    else drawStatus()
    // A node called tree.quit(): the frame is done, the game stops.
    if(sceneView.tree.isQuitRequested && !quitHandled) {
      quitHandled = true
      quitRequested(sceneView.tree.exitCode)
    }
  }

  /** What `tree.quit()` in the game's tree does, once the frame is drawn:
    * exits the app, Godot's `SceneTree.quit`. An editor that runs the game in
    * a view of its own overrides it, or watches its view's tree.
    */
  protected def quitRequested(@unused exitCode: Int): Unit = System.exit()

  override def resize(width: Int, height: Int): Unit = {
    if(rendererValue != null) rendererValue.notNull.resize(width, height)
    if(viewValue != null) viewValue.notNull.resize(width.toFloat, height.toFloat)
  }

  override def pause(): Unit = if(viewValue != null) viewValue.notNull.tree.input.releaseAll()

  override def dispose(): Unit = {
    sgl.Input.clearInputProcessor()
    if(assetsValue != null) assetsValue.notNull.dispose()
    if(rendererValue != null) rendererValue.notNull.dispose()
  }

  private def startWhenLoaded(): Unit = {
    val assets = sceneAssets
    if(assets.errors.nonEmpty) {
      failure = Some(assets.errors.mkString("\n"))
      failure.foreach(f => logger.error(s"Cannot start $mainScene: $f"))
    } else if(assets.isReady) {
      try {
        sceneView.changeSceneToFile(mainScene)
        started = true
      } catch {
        case NonFatal(e) =>
          failure = Some(e.getMessage)
          logger.error(s"Cannot start $mainScene: ${e.getMessage}")
      }
    }
  }

  /** What a changed scene file does to the running game: the current scene
    * is loaded again, from the new files.
    */
  protected def reloadScenes(paths: Set[String]): Unit =
    if(started) {
      val tree = sceneView.tree
      tree.currentScene match {
        case Some(scene) if scene.sceneFilePath.nonEmpty &&
            SceneTreeApp.dependsOn(scene.sceneFilePath, paths, sceneAssets.sceneText) =>
          try {
            tree.reloadCurrentScene()
            logger.info(s"Reloaded ${scene.sceneFilePath} after a change of ${paths.mkString(", ")}")
          } catch {
            case NonFatal(e) => logger.error(s"Cannot reload ${scene.sceneFilePath}: ${e.getMessage}")
          }
        case _ => ()
      }
    }

  // The window while loading, or what failed.
  private def drawStatus(): Unit = {
    val message = failure.getOrElse("Loading")
    val color = if(failure.isDefined) Color(1f, 0.5f, 0.5f) else Color(0.8f, 0.8f, 0.8f)
    sceneRenderer.draw(Frame(RenderTarget.Screen, Some(clearColor))) {
      sceneRenderer.render2D.screen() { painter =>
        message.split("\n").iterator.zipWithIndex.foreach { (line, i) =>
          painter.text(line, Vec2(16f, 16f + i * 22f), 16f, color)
        }
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Resources.

  /** The resources of a game by asset path, shared by every view of the app:
    * scenes, textures and sounds, each loaded once.
    *
    * Scene files must be read before a scene is instantiated, and assets load
    * asynchronously (HTML5 cannot read a file synchronously), so scenes are
    * preloaded: [[preload]] reads a scene file, then every scene, texture and
    * sound its `resources` list, and so on. [[isReady]] says when all scenes
    * and textures are in. A scene not preloaded cannot be loaded.
    *
    * An asset path names a file relative to the asset root:
    *
    *  - a scene `scenes/main.scene.json` is the text asset `text/scenes/main.scene.json`;
    *  - a texture `sprites/player.png` is the drawable `asset://drawable/sprites_player`
    *    if there is one, else the raw image `raw-image/sprites/player.png`;
    *  - a sound `sounds/coin.wav` is the audio asset `audio/sounds/coin.wav`.
    *
    * With asset reloads enabled, a changed scene file is read again and the
    * listeners of [[onScenesChanged]] are told. Changed images are reloaded
    * by the renderer.
    */
  final class SceneAssets(renderer: Renderer, registry: NodeRegistry) {
    private val texts = mutable.HashMap.empty[String, String]
    private val reading = mutable.LinkedHashMap.empty[String, Loader[Array[String]]]
    private val textures = mutable.HashMap.empty[String, Texture2D]
    private val texturesLoading = mutable.LinkedHashMap.empty[String, Loader[?]]
    private val failures = mutable.ArrayBuffer.empty[String]
    private val changeListeners = mutable.ArrayBuffer.empty[Set[String] => Unit]
    private val changed = mutable.LinkedHashSet.empty[String]

    private val other: ResourceLoader = ResourceLoader.byKind(
      ResourceKinds.Texture -> ((path: String) => Right(texture(path))),
      ResourceKinds.Audio -> ((path: String) => { sounds.load(path); Right(new AudioStream(path)) })
    )

    /** Loads scenes from the preloaded files, and the rest by kind. */
    val sceneLoader: SceneLoader = new SceneLoader(registry, path => texts.get(path), other)
    sceneLoader.onWarning = e => logger.warning(e.getMessage)

    /** Plays the sounds of the game. */
    val audio: TreeAudio = sounds

    private object reloads extends AssetChangeListener {
      override def assetsChanged(change: AssetChange): Unit = texts.keys.toVector.foreach { path =>
        if(change.affects(SceneAssets.sceneAsset(path)) && !reading.contains(path)) {
          val loader = read(path)
          change.track(path, loader)
          changed += path
        }
      }
    }
    private val unsubscribe: () => Unit = AssetReloads.subscribe(reloads)

    private def read(path: String): Loader[Array[String]] = {
      val loader =
        try System.loadText(SceneAssets.sceneAsset(path))
        catch { case NonFatal(e) => Loader.failed[Array[String]](e) }
      reading(path) = loader
      loader
    }

    /** Starts reading scene files and what they refer to. */
    def preload(paths: Seq[String]): Unit =
      paths.foreach(path => if(!texts.contains(path) && !reading.contains(path)) read(path))

    /** Calls `listener` with the paths of scene files read again after a
      * change.
      */
    def onScenesChanged(listener: Set[String] => Unit): Unit = changeListeners += listener

    /** Takes in what has loaded; called by the app every frame. */
    def update(): Unit = {
      sounds.update()
      var progress = true
      while(progress) {
        progress = false
        reading.toVector.foreach { (path, loader) =>
          loader.value.foreach { result =>
            reading.remove(path)
            progress = true
            result match {
              case Success(lines) =>
                val text = lines.mkString("\n")
                texts(path) = text
                sceneLoader.clear()
                try SceneData.parse(text, path).resources.foreach(require)
                catch { case e: SceneError => failures += e.getMessage }
              case Failure(e) =>
                failures += s"$path: cannot read the scene file (${e.getMessage})"
            }
          }
        }
      }
      texturesLoading.toVector.foreach { (path, loader) =>
        loader.value.foreach { result =>
          texturesLoading.remove(path)
          result.failed.foreach { e =>
            logger.warning(s"Cannot load the texture $path: ${e.getMessage}; it is drawn as a checker")
            textures.get(path).foreach(_.markMissing())
          }
        }
      }
      if(changed.nonEmpty && reading.isEmpty) {
        val paths = changed.toSet
        changed.clear()
        changeListeners.foreach(_(paths))
      }
    }

    private def require(resource: SceneResource): Unit = resource.kind match {
      case ResourceKinds.Scene => preload(Seq(resource.path))
      case ResourceKinds.Texture => texture(resource.path)
      case ResourceKinds.Audio => sounds.load(resource.path)
      case _ => ()
    }

    /** Whether every scene read so far is in, with the textures they show. */
    def isReady: Boolean = reading.isEmpty && texturesLoading.isEmpty

    /** What could not be loaded. */
    def errors: Vector[String] = failures.toVector

    /** The text of a preloaded scene file. */
    def sceneText(path: String): Option[String] = texts.get(path)

    /** The scene paths read so far. */
    def scenePaths: Vector[String] = texts.keys.toVector.sorted

    /** The texture at an asset path, loading it the first time. */
    def texture(path: String): Texture2D = textures.getOrElseUpdate(path, {
      val handle = renderer.loadTexture2D(SceneAssets.imageAsset(SceneTreeApp.this, path))
      texturesLoading(path) = renderer.whenReady(handle)
      Texture2D(path, handle, renderer)
    })

    def dispose(): Unit = {
      unsubscribe()
      sounds.dispose()
    }

    private object sounds extends TreeAudio {
      private val loaded = mutable.HashMap.empty[(String, Boolean), Loader[Audio.Sound]]
      private val waiting = mutable.ArrayBuffer.empty[Playback]

      def load(path: String, loop: Boolean = false): Loader[Audio.Sound] = loaded.getOrElseUpdate((path, loop), {
        val base =
          if(loop) load(path).map(_.withConfig(-1, 1f))
          else
            try Audio.loadSound(AssetFactory.audio(SceneAssets.audioPrefix + path))
            catch { case NonFatal(e) => Loader.failed[Audio.Sound](e) }
        base
      })

      final class Playback(val loader: Loader[Audio.Sound], volume: Float) extends AudioPlayback {
        private var stopped = false
        private var stopSound: Option[() => Unit] = None
        def tryStart(): Boolean = loader.value match {
          case Some(Success(sound)) =>
            if(!stopped) stopSound = sound.play(volume).map(id => () => sound.stop(id))
            true
          case Some(Failure(_)) => true
          case None => false
        }
        def stop(): Unit = {
          stopped = true
          stopSound.foreach(_())
          stopSound = None
        }
      }

      def play(stream: AudioStream, volume: Float, loop: Boolean): AudioPlayback = {
        val playback = new Playback(load(stream.resourcePath, loop), volume)
        if(!playback.tryStart()) waiting += playback
        playback
      }

      def update(): Unit = if(waiting.nonEmpty) waiting.filterInPlace(p => !p.tryStart())

      def dispose(): Unit = loaded.values.foreach(_.value.foreach(_.foreach(s => try s.dispose() catch { case NonFatal(_) => () })))
    }
  }

  private object SceneAssets {
    val audioPrefix = "audio/"

    def sceneAsset(path: String): sgl.assets.TextAsset = AssetFactory.text("text/" + path)

    /** A drawable, named as `sgl_drawable_assets` names it, or a raw image. */
    def imageAsset(app: SceneTreeApp, path: String): DrawableAsset = {
      val withoutExtension = {
        val slash = path.lastIndexOf('/')
        val dot = path.lastIndexOf('.')
        if(dot > slash) path.substring(0, dot) else path
      }
      val name = withoutExtension.replace('/', '_').replace('-', '_').replace('.', '_')
      try app.drawableAssetFromUri("asset://drawable/" + name)
      catch {
        case _: NoSuchElementException =>
          // A raw image is drawn the same way; the renderer reads its file.
          AssetFactory.drawable("raw-image/" + path)
      }
    }
  }
}

object SceneTreeApp {
  /** Whether the scene at `path` is one of `changed`, or refers to one of
    * them, directly or through the scenes it refers to (instances, inherited
    * scenes, `PackedScene` properties): what a change of those files reloads.
    *
    * @param text the text of a scene file, if read.
    */
  def dependsOn(path: String, changed: Set[String], text: String => Option[String]): Boolean = {
    val seen = mutable.HashSet.empty[String]
    def visit(p: String): Boolean =
      if(changed.contains(p)) true
      else if(!seen.add(p)) false
      else text(p) match {
        case None => false
        case Some(t) =>
          val refs =
            try SceneData.parse(t, p).resources.filter(_.kind == ResourceKinds.Scene).map(_.path)
            catch { case NonFatal(_) => Vector.empty }
          refs.exists(visit)
      }
    visit(path)
  }
}
