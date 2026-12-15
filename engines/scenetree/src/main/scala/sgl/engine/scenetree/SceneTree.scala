package sgl.engine.scenetree

import scala.collection.mutable
import scala.reflect.ClassTag
import scala.util.control.NonFatal

import sgl.geometry.Vec2

/** What a [[SceneTree]] gets from the program that runs it.
  *
  * Nodes never touch platform singletons (`sgl.Input`, the window of the
  * app): everything comes through the tree from its host, which makes a tree
  * embeddable. A game app hosts one tree in the whole window; the editor hosts
  * one per viewport panel; a test hosts one with nothing behind it
  * ([[TreeHost.headless]]).
  *
  * Input is not a member: the host pushes events with
  * [[SceneTree.dispatchInput]], and the clock with [[SceneTree.frame]].
  *
  * Drawing is not a member either: the host draws the tree where it wants,
  * with [[CanvasDrawer]] ([[SceneView]] does both).
  */
trait TreeHost {
  /** The size of the area the tree is shown in, in the units the game sees:
    * pixels, unless the host stretches a base size over its target.
    */
  def viewportSize: Vec2

  /** Where scenes, textures and sounds are loaded from by asset path.
    * [[SceneTree.changeSceneToFile]] loads through it.
    */
  def resources: ResourceLoader

  /** What plays sounds. Silent by default. */
  def audio: TreeAudio = TreeAudio.silent

  /** The node types of the game, for what needs them by class at runtime,
    * as [[Node.duplicate]]: those of the scene loader by default.
    */
  def nodeTypes: NodeRegistry = resources match {
    case loader: SceneLoader => loader.registry
    case _ => NodeTypes.builtin
  }
}

object TreeHost {
  /** A host with no screen, for tests and tools. */
  def headless(viewportSize: Vec2 = Vec2(1280, 720), resources: ResourceLoader = ResourceLoader.none): TreeHost = {
    val size = viewportSize
    val loader = resources
    new TreeHost {
      def viewportSize: Vec2 = size
      def resources: ResourceLoader = loader
    }
  }
}

/** Whether a tree runs a game or holds a scene being edited. */
enum TreeMode {
  /** Every callback runs. */
  case Run
  /** Only the callbacks of [[Tool]] nodes run, and built-in nodes do not
    * act (timers do not count down). Signals are still emitted. This is how
    * the editor holds the scene it edits, real nodes with their real
    * properties, without running the game.
    */
  case Edit
}

/** A one-shot timer of the tree, Godot's `SceneTreeTimer`, from
  * [[SceneTree.createTimer]]. It needs no node.
  */
final class SceneTreeTimer private[scenetree] (
  private[scenetree] var timeLeftValue: Double,
  val processAlways: Boolean,
  val processInPhysics: Boolean
) {
  val timeout: Signal0 = Signal0()
  def timeLeft: Float = timeLeftValue.toFloat
}

/** A tree of nodes and the loop that runs it, Godot's `SceneTree`.
  *
  * The host drives it: `frame(delta)` once per frame, `dispatchInput(event)`
  * for each event. A frame runs, in order:
  *
  *  1. as many fixed physics steps as the time allows (`physicsProcess` on
  *     every node, in tree order), at most `maxPhysicsStepsPerFrame`, each
  *     followed by the deferred calls and the nodes queued for freeing, as
  *     in Godot;
  *  1. one process step (`process` on every node, in tree order);
  *  1. the end of the frame: deferred calls, then nodes queued for freeing,
  *     then a scene change.
  *
  * Everything works headless: a test builds a tree, adds nodes, calls `frame`
  * and checks the result.
  */
final class SceneTree(val host: TreeHost = TreeHost.headless(), val mode: TreeMode = TreeMode.Run) {

  // The members of a group, put in tree order when asked for after a change.
  private final class Group {
    val members = mutable.ArrayBuffer.empty[Node]
    var sortedAt = -1L
  }
  private val groupMembers = mutable.HashMap.empty[String, Group]
  // Counts the changes of structure, for the groups to know they must sort.
  private var structureVersion = 0L

  /** Emitted for every node that enters the tree, after its `enterTree`. */
  val nodeAdded: Signal[Node] = Signal[Node]()
  /** Emitted for every node that leaves the tree, after its `exitTree`. */
  val nodeRemoved: Signal[Node] = Signal[Node]()
  /** Emitted at the start of each process step, before the nodes run. */
  val processFrame: Signal0 = Signal0()
  /** Emitted at the start of each physics step, before the nodes run. */
  val physicsFrame: Signal0 = Signal0()

  /** The input actions and the state of the input. */
  val input: InputMap = new InputMap(this)

  /** The root of the tree, a plain [[Node]] named `root`, so that absolute
    * paths read `/root/Level/Player` as in Godot.
    */
  val root: Node = new Node

  /** Physics steps per second, Godot's `physics_ticks_per_second`. */
  var physicsTicksPerSecond: Int = 60

  /** At most this many physics steps run in one frame; a slower frame drops
    * the rest, so that a slow game slows down instead of freezing.
    */
  var maxPhysicsStepsPerFrame: Int = 8

  private var pausedValue = false
  private var currentSceneValue: Node | Null = null
  private var pendingScene: Option[Option[Node]] = None
  private var accumulator = 0.0
  private var processFrameCount = 0L
  private var physicsFrameCount = 0L
  private var physicsStepRunning = false
  private var frameRunning = false
  private var inputHandled = false
  private var dispatchDepth = 0
  private var eventCount = 0L
  private var currentEventValue = 0L
  // Two buffers that take turns, so that flushing allocates nothing.
  private var deferred = mutable.ArrayBuffer.empty[() => Unit]
  private var deferredSpare = mutable.ArrayBuffer.empty[() => Unit]
  private val deleteQueue = mutable.ArrayBuffer.empty[Node]
  private var callbackFailure: Throwable | Null = null
  private var quitting = false
  private var exitCodeValue = 0
  private var timers = Vector.empty[SceneTreeTimer]

  // Every node in tree order, and the same ordered by process priority. Built
  // when needed after a change of structure.
  private var treeOrderCache: Array[Node] | Null = null
  private var processOrderCache: Array[Node] | Null = null

  private var camera2DValue: Camera2D | Null = null

  /** The controls' share of input and their layout. */
  val gui: Gui = new Gui(this)

  /** The areas of the tree and their overlaps. */
  private[scenetree] val world2D: World2D = new World2D(this)

  /** Draws the collision shapes while the game runs, Godot's "Visible
    * Collision Shapes" debug option. They are always drawn in edit mode.
    */
  var debugCollisionsHint: Boolean = false

  root.enterAsRoot(this)

  def isEditMode: Boolean = mode == TreeMode.Edit

  /** The size of the viewport, from the host. */
  def viewportSize: Vec2 = host.viewportSize

  def paused: Boolean = pausedValue
  def paused_=(value: Boolean): Unit = pausedValue = value

  /** Process steps started since the tree was created, Godot's
    * `Engine.get_process_frames`.
    */
  def processFrames: Long = processFrameCount

  /** Physics steps started since the tree was created. */
  def physicsFrames: Long = physicsFrameCount

  /** Whether a physics step is running, Godot's
    * `Engine.is_in_physics_frame`.
    */
  def inPhysicsStep: Boolean = physicsStepRunning

  /** Whether `frame` is running. */
  def inFrame: Boolean = frameRunning

  // A number for the event being dispatched, 0 outside of a dispatch.
  private[scenetree] def currentEvent: Long = currentEventValue

  /** The duration of a physics step, in seconds. */
  def physicsStep: Float = 1f / physicsTicksPerSecond

  def nodeCount: Int = treeOrder.length

  private[scenetree] def runsCallbacks(node: Node): Boolean = mode == TreeMode.Run || node.isInstanceOf[Tool]

  // ---------------------------------------------------------------------------
  // The loop.

  /** Runs one frame of `delta` seconds. */
  def frame(delta: Float): Unit = {
    if(frameRunning) throw new IllegalStateException("SceneTree.frame cannot be called from inside a frame")
    frameRunning = true
    try {
      gui.layout()
      val step = 1.0 / physicsTicksPerSecond
      accumulator += delta
      var steps = 0
      // A little slack, so that frames of exactly one step do not skip one
      // now and then from rounding.
      while(accumulator + 1e-9 >= step && steps < maxPhysicsStepsPerFrame) {
        runPhysicsStep(step.toFloat)
        accumulator -= step
        steps += 1
        // A node freed in physicsProcess is gone before the next step.
        val failure = flushDeferredAndDeletes()
        if(failure != null) throw failure.notNull
      }
      // What is left after a capped frame is dropped, not carried over.
      if(steps == maxPhysicsStepsPerFrame && accumulator >= step) accumulator = 0
      if(accumulator < 0) accumulator = 0
      runProcessStep(delta)
    } finally {
      frameRunning = false
    }
    flushEndOfFrame()
  }

  private def runPhysicsStep(step: Float): Unit = {
    physicsFrameCount += 1
    physicsStepRunning = true
    try {
      physicsFrame.emit()
      val nodes = processOrder
      var i = 0
      while(i < nodes.length) {
        val node = nodes(i)
        if((node.getTree eq this) && node.canProcess) node.runPhysicsProcess(step, !isEditMode, runsCallbacks(node))
        i += 1
      }
      if(!isEditMode) world2D.step()
      tickTimers(step, physics = true)
    } finally {
      physicsStepRunning = false
    }
  }

  private def runProcessStep(delta: Float): Unit = {
    processFrameCount += 1
    processFrame.emit()
    val nodes = processOrder
    var i = 0
    while(i < nodes.length) {
      val node = nodes(i)
      if((node.getTree eq this) && node.canProcess) node.runProcess(delta, !isEditMode, runsCallbacks(node))
      i += 1
    }
    tickTimers(delta, physics = false)
  }

  // Runs the deferred calls, then frees the nodes queued for it. A call or a
  // free that throws does not stop the others; the first exception is
  // returned, for the caller to throw once done.
  private def flushDeferredAndDeletes(): Throwable | Null = {
    var failure: Throwable | Null = null
    // A deferred call can defer more; those run too, up to a bound that
    // catches a call that defers itself forever.
    var rounds = 0
    while(deferred.nonEmpty) {
      rounds += 1
      if(rounds > 1000) throw new IllegalStateException("Deferred calls keep deferring more calls")
      val calls = deferred
      deferred = deferredSpare
      var i = 0
      while(i < calls.length) {
        try calls(i)()
        catch { case NonFatal(e) => if(failure == null) failure = e }
        i += 1
      }
      calls.clear()
      deferredSpare = calls
    }
    if(deleteQueue.nonEmpty) {
      val nodes = deleteQueue.toVector
      deleteQueue.clear()
      nodes.foreach { n =>
        try if(!n.isFreed) n.free()
        catch { case NonFatal(e) => if(failure == null) failure = e }
      }
    }
    failure
  }

  private def flushEndOfFrame(): Unit = {
    val failure = flushDeferredAndDeletes()
    pendingScene.foreach { next =>
      pendingScene = None
      next.foreach { scene =>
        if(!scene.isFreed) {
          root.addChild(scene)
          currentSceneValue = scene
        }
      }
    }
    if(failure != null) throw failure.notNull
  }

  /** Runs `action` at the end of the frame, Godot's `call_deferred`. Called
    * outside a frame, it runs at the end of the next one.
    */
  def callDeferred(action: => Unit): Unit = deferred += (() => action)

  private[scenetree] def queueDelete(node: Node): Unit = deleteQueue += node

  // ---------------------------------------------------------------------------
  // Callbacks that must not stop a propagation half way.

  /** Runs `body`, which goes through [[guard]] for the callbacks it calls,
    * then throws the first exception one of them threw.
    */
  private[scenetree] inline def guardCallbacks(inline body: Unit): Unit = {
    val outer = callbackFailure
    callbackFailure = null
    var failure: Throwable | Null = null
    try body
    finally {
      failure = callbackFailure
      callbackFailure = outer
    }
    if(failure != null) throw failure.notNull
  }

  /** Runs a callback; if it throws, keeps the exception for
    * [[guardCallbacks]] and goes on.
    */
  private[scenetree] inline def guard(inline callback: Unit): Unit =
    try callback
    catch { case NonFatal(e) => if(callbackFailure == null) callbackFailure = e }

  // ---------------------------------------------------------------------------
  // Quitting.

  /** Asks the program that runs the tree to stop, Godot's `quit`. The tree
    * goes on running: the host decides, as [[SceneTreeApp]] which exits the
    * app at the end of the frame. Only the first call counts.
    */
  def quit(exitCode: Int = 0): Unit = if(!quitting) {
    quitting = true
    exitCodeValue = exitCode
    quitRequested.emit(exitCode)
  }

  /** Whether `quit` was called. */
  def isQuitRequested: Boolean = quitting

  /** The exit code given to `quit`. */
  def exitCode: Int = exitCodeValue

  /** Emitted with the exit code when `quit` is called. */
  val quitRequested: Signal[Int] = Signal[Int]()

  // ---------------------------------------------------------------------------
  // Input.

  /** Hands an event to the nodes, Godot's `Viewport.push_input`.
    *
    * The input state is updated first, then `input` runs on every node in
    * reverse tree order (the last child first), then the controls get it
    * (`guiInput` of the control under the pointer, see [[Gui]]), then
    * `unhandledInput`, until a node calls `setInputAsHandled`. Controls get
    * nothing in edit mode.
    */
  def dispatchInput(event: InputEvent): Unit = {
    // An event dispatched from a callback (a virtual button turning a touch
    // into an action) is dispatched on its own: whether it is handled does
    // not decide for the event being dispatched.
    val outerHandled = inputHandled
    val outerEvent = currentEventValue
    eventCount += 1
    currentEventValue = eventCount
    dispatchDepth += 1
    try {
      input.update(event)
      inputHandled = false
      val nodes = treeOrder
      var i = nodes.length - 1
      while(i >= 0 && !inputHandled) {
        val node = nodes(i)
        if((node.getTree eq this) && node.canProcess && runsCallbacks(node)) node.runInput(event)
        i -= 1
      }
      if(!inputHandled && !isEditMode) gui.dispatch(event)
      i = nodes.length - 1
      while(i >= 0 && !inputHandled) {
        val node = nodes(i)
        if((node.getTree eq this) && node.canProcess && runsCallbacks(node)) node.runUnhandledInput(event)
        i -= 1
      }
    } finally {
      dispatchDepth -= 1
      currentEventValue = outerEvent
      if(dispatchDepth > 0) inputHandled = outerHandled
    }
  }

  /** Stops the event being dispatched, Godot's
    * `Viewport.set_input_as_handled`.
    */
  def setInputAsHandled(): Unit = inputHandled = true

  def isInputHandled: Boolean = inputHandled

  // ---------------------------------------------------------------------------
  // Order.

  private[scenetree] def structureChanged(): Unit = {
    treeOrderCache = null
    processOrderCache = null
    structureVersion += 1
  }

  private def treeOrder: Array[Node] = {
    if(treeOrderCache == null) treeOrderCache = root.selfAndDescendants.toArray
    treeOrderCache.notNull
  }

  private def processOrder: Array[Node] = {
    if(processOrderCache == null) {
      val nodes = treeOrder
      processOrderCache =
        if(nodes.forall(_.processPriority == 0)) nodes
        else nodes.sortBy(_.processPriority) // stable, tree order among equals
    }
    processOrderCache.notNull
  }

  // ---------------------------------------------------------------------------
  // The viewport.

  /** The camera the main canvas is seen through, Godot's
    * `Viewport.get_camera_2d`: the one made current, or else the first
    * enabled [[Camera2D]] in tree order.
    */
  def camera2D: Option[Camera2D] = {
    val current = camera2DValue
    if(current != null && (current.notNull.getTree eq this) && current.notNull.enabled) Some(current.notNull)
    else {
      camera2DValue = null
      treeOrder.iterator.collectFirst { case c: Camera2D if c.enabled => c } match {
        case Some(c) =>
          camera2DValue = c
          c.resetSmoothing()
          Some(c)
        case None => None
      }
    }
  }

  private[scenetree] def makeCurrent(camera: Camera2D): Unit = camera2DValue = camera

  private[scenetree] def isCurrent(camera: Camera2D): Boolean = camera2D.exists(_ eq camera)

  /** Replaces the camera for the main canvas: a host that shows the world
    * its own way, as the editor's viewport with its pan and zoom. None to see
    * it through the current camera.
    */
  var canvasTransformOverride: Option[Transform2D] = None

  /** From the main canvas to the viewport, Godot's
    * `Viewport.canvas_transform`: the camera's, or the identity without one.
    */
  def canvasTransform: Transform2D = canvasTransformOverride match {
    case Some(t) => t
    case None => camera2D.map(_.canvasTransform).getOrElse(Transform2D.Identity)
  }

  /** Every node of the tree, parents before children. */
  private[scenetree] def nodesInTreeOrder: Array[Node] = treeOrder

  // ---------------------------------------------------------------------------
  // Groups.

  private[scenetree] def addToGroup(group: String, node: Node): Unit = {
    val g = groupMembers.getOrElseUpdate(group, new Group)
    g.members += node
    g.sortedAt = -1L
  }

  private[scenetree] def removeFromGroup(group: String, node: Node): Unit =
    groupMembers.get(group).foreach { g =>
      val i = g.members.indexWhere(_ eq node)
      if(i >= 0) g.members.remove(i)
      if(g.members.isEmpty) groupMembers.remove(group)
    }

  def hasGroup(group: String): Boolean = groupMembers.contains(group)

  // The members of a group in tree order, sorted only after a change: the
  // cost is that of the group, not of the tree.
  private def sortedMembers(group: String): mutable.ArrayBuffer[Node] | Null = groupMembers.get(group) match {
    case None => null
    case Some(g) =>
      if(g.sortedAt != structureVersion) {
        if(g.members.size > 1) g.members.sortInPlaceWith(Node.comesBefore)
        g.sortedAt = structureVersion
      }
      g.members
  }

  /** The nodes of a group inside the tree, in tree order. */
  def getNodesInGroup(group: String): Vector[Node] = sortedMembers(group) match {
    case null => Vector.empty
    case members: mutable.ArrayBuffer[Node] => members.toVector
  }

  /** How many nodes of the tree are in a group. */
  def getNodeCountInGroup(group: String): Int = groupMembers.get(group).fold(0)(_.members.size)

  def getFirstNodeInGroup(group: String): Option[Node] = sortedMembers(group) match {
    case null => None
    case members: mutable.ArrayBuffer[Node] => members.headOption
  }

  /** Runs `action` on every node of a group that is an `A`, in tree order,
    * the typed form of Godot's `call_group`.
    */
  def callGroup[A <: Node](group: String)(action: A => Unit)(using tag: ClassTag[A]): Unit =
    getNodesInGroup(group).foreach { node =>
      if(tag.runtimeClass.isInstance(node) && !node.isFreed) action(node.asInstanceOf[A])
    }

  // ---------------------------------------------------------------------------
  // Timers.

  /** A timer that emits `timeout` once after `seconds`, Godot's
    * `create_timer`.
    *
    * @param processAlways count down while the tree is paused too.
    * @param processInPhysics count down in physics steps instead of frames.
    */
  def createTimer(seconds: Float, processAlways: Boolean = true, processInPhysics: Boolean = false): SceneTreeTimer = {
    val timer = new SceneTreeTimer(seconds.toDouble, processAlways, processInPhysics)
    timers = timers :+ timer
    timer
  }

  private def tickTimers(delta: Float, physics: Boolean): Unit = {
    if(timers.nonEmpty) {
      val due = Vector.newBuilder[SceneTreeTimer]
      timers.foreach { timer =>
        if(timer.processInPhysics == physics && (timer.processAlways || !pausedValue)) {
          timer.timeLeftValue -= delta
          if(timer.timeLeftValue <= 0) due += timer
        }
      }
      val fired = due.result()
      if(fired.nonEmpty) {
        timers = timers.filterNot(t => fired.exists(_ eq t))
        fired.foreach(_.timeout.emit())
      }
    }
  }

  // ---------------------------------------------------------------------------
  // Scenes.

  /** The scene being played: a child of the root, or None. */
  def currentScene: Option[Node] = Option(currentSceneValue)

  /** Declares which child of the root is the current scene. */
  def currentScene_=(scene: Option[Node]): Unit = scene match {
    case Some(s) if s.getParent ne root =>
      throw new IllegalArgumentException(s"The current scene must be a child of the root, $s is not")
    case _ => currentSceneValue = scene.orNull
  }

  /** Replaces the current scene by `scene`, Godot's `change_scene_to_node`.
    *
    * As in Godot, the current scene leaves the tree now and `currentScene`
    * is None until the end of the frame, when the old scene is freed and the
    * new one is added.
    */
  def changeSceneToNode(scene: Node): Unit = {
    if(scene.getParent != null) throw new IllegalArgumentException(s"$scene already has a parent")
    currentSceneValue match {
      case null => ()
      case old: Node =>
        root.removeChild(old)
        deleteQueue += old
    }
    currentSceneValue = null
    pendingScene.foreach(_.foreach(old => if(old ne scene) old.free()))
    pendingScene = Some(Some(scene))
  }

  /** Instantiates `scene` now and makes it the current scene at the end of
    * the frame, Godot's `change_scene_to_packed`.
    *
    * @throws SceneError if the scene cannot be instantiated.
    */
  def changeSceneToPacked(scene: PackedScene): Unit = changeSceneToNode(scene.instantiate())

  /** Loads the scene at `path` through the host's resources, Godot's
    * `change_scene_to_file`.
    *
    * @throws SceneError if it cannot be loaded or instantiated.
    */
  def changeSceneToFile(path: String): Unit = host.resources.load(ResourceKinds.Scene, path) match {
    case Right(scene: PackedScene) => changeSceneToPacked(scene)
    case Right(other) => throw new SceneError(path, None, None, s"expected a scene, the loader gave $other")
    case Left(message) => throw new SceneError(path, None, None, message.stripPrefix(s"$path: "))
  }

  /** Loads the current scene again from its file, Godot's
    * `reload_current_scene`.
    */
  def reloadCurrentScene(): Unit = currentScene match {
    case Some(scene) if scene.sceneFilePath.nonEmpty => changeSceneToFile(scene.sceneFilePath)
    case Some(scene) => throw new IllegalStateException(s"The current scene $scene was not loaded from a file")
    case None => throw new IllegalStateException("There is no current scene")
  }

  /** Removes the current scene and frees it at the end of the frame, Godot's
    * `unload_current_scene`.
    */
  def unloadCurrentScene(): Unit = {
    currentSceneValue match {
      case null => ()
      case old: Node =>
        root.removeChild(old)
        deleteQueue += old
    }
    currentSceneValue = null
    pendingScene.foreach(_.foreach(_.free()))
    pendingScene = None
  }
}
