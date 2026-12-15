package sgl.editor.model

import scala.util.control.NonFatal

import sgl.engine.scenetree._

/** A game running inside the editor: a second tree in [[TreeMode.Run]],
  * made from the scenes as they are in the editor, unsaved changes included.
  *
  * The editor owns its clock: [[frame]] runs it unless paused, [[step]] runs
  * one frame while paused. Whatever the game throws is caught here, at the
  * frame boundary: the game pauses, and the error goes to the Output panel
  * with the node it came from when it can be found.
  */
final class PlaySession(val tree: SceneTree, val scenePath: String, log: OutputLog) {
  /** Paused by the user or by an error. */
  var paused: Boolean = false

  /** The error that stopped the game, if any. */
  var error: Option[String] = None

  /** Frames run so far. */
  def frames: Long = tree.processFrames

  /** Runs one frame, unless paused. */
  def frame(delta: Float): Unit = if(!paused) guarded("frame")(tree.frame(delta))

  /** Runs one frame even while paused, Godot's "Next Frame". */
  def step(delta: Float): Unit = guarded("frame")(tree.frame(delta))

  /** How events reach the tree: directly by default, through its
    * [[SceneView]] in the editor, which maps pixels to the stretched viewport.
    */
  var deliver: InputEvent => Unit = event => tree.dispatchInput(event)

  /** Hands an event to the game, unless paused. */
  def dispatch(event: InputEvent): Unit = if(!paused) guarded("input")(deliver(event))

  /** Runs game code (drawing, a callback) with the same protection. */
  def guarded(what: String)(body: => Unit): Unit =
    try body
    catch {
      case NonFatal(e) =>
        paused = true
        val message = PlaySession.describe(e, tree)
        error = Some(message)
        log.error(s"The game stopped in $what: $message", "game")
    }
}

object PlaySession {
  /** The exception, with the path of the node whose class threw it, found
    * from the stack: the tree does not say which node was running.
    */
  def describe(e: Throwable, tree: SceneTree): String = {
    val nodes = tree.root.selfAndDescendants.toVector
    val byClass = nodes.groupBy(_.getClass.getName)
    val culprit = e.getStackTrace.iterator.map(_.getClassName.takeWhile(_ != '$')).collectFirst {
      case cls if byClass.contains(cls) => byClass(cls)
    }
    val where = culprit match {
      case Some(Vector(single)) if single.isInsideTree => s" (node ${single.path})"
      case Some(several) if several.nonEmpty =>
        s" (in a ${several.head.getClass.getSimpleName}: ${several.take(3).filter(_.isInsideTree).map(_.path).mkString(", ")}${if(several.size > 3) ", ..." else ""})"
      case _ => ""
    }
    val top = e.getStackTrace.headOption.map(f => s" at ${f.getClassName}.${f.getMethodName}(${f.getFileName}:${f.getLineNumber})").getOrElse("")
    s"${e.getClass.getSimpleName}: ${e.getMessage}$where$top"
  }
}

/** Play, Pause, Step and Stop, Godot's run bar.
  *
  * Starting reads every scene through a fresh loader that prefers the open
  * documents to the files: what runs is what the editor shows, saved or not.
  * (Godot saves the scenes before running; the editor does not need to, the
  * game being in its process.) Stopping drops the tree; the documents were
  * never touched.
  */
final class PlayController(model: EditorModel) {
  private var current: Option[PlaySession] = None

  def session: Option[PlaySession] = current

  def isRunning: Boolean = current.isDefined

  /** Runs a scene in a new tree, made by `makeTree` with the loader to use:
    * the editor hosts it in a [[SceneView]], a test in a headless host.
    */
  def start(scenePath: String, makeTree: SceneLoader => SceneTree): Either[String, PlaySession] = {
    stop()
    val loader = model.runLoader()
    try {
      val tree = makeTree(loader)
      tree.changeSceneToFile(scenePath)
      val session = new PlaySession(tree, scenePath, model.log)
      current = Some(session)
      model.log.info(s"Running $scenePath")
      Right(session)
    } catch {
      case NonFatal(e) =>
        val message = s"Cannot run $scenePath: ${e.getMessage}"
        model.log.error(message)
        Left(message)
    }
  }

  /** Runs a frame of the game, unless paused. A game that calls
    * `tree.quit()` stops, as the editor's Stop: it does not exit the editor.
    */
  def frame(delta: Float): Unit = current.foreach { s =>
    s.frame(delta)
    if(s.tree.isQuitRequested) {
      model.log.info(s"The game quit, exit code ${s.tree.exitCode}")
      stop()
    }
  }

  def togglePause(): Unit = current.foreach(s => s.paused = !s.paused)

  def stop(): Unit = current.foreach { s =>
    current = None
    // Nodes may throw on leaving the tree; the tree is dropped either way.
    s.tree.currentScene.foreach(scene => s.guarded("stop")(s.tree.root.removeChild(scene)))
    model.log.info("Stopped")
  }
}
