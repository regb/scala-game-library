package sgl.editor.code

import java.nio.file.Path

import scala.jdk.CollectionConverters._
import scala.util.control.NonFatal

import sgl.editor.model.{EditorModel, LogLevel, LogLine, SceneDocument}
import sgl.engine.scenetree.{NodeRegistry, NodeType, PropertyKind, SourceLocation}
import sgl.geometry.Vec2

/** What a load of new code changed, for the Output panel and the interface.
  *
  * @param replaced every open document, with the one made again from it.
  * @param threads threads started by the old code that still run.
  */
final case class ReloadReport(
  generation: Int,
  millis: Long,
  changes: Vector[String],
  replaced: Vector[(SceneDocument, SceneDocument)],
  threads: Vector[String]
)

/** The state of the last build started from the editor. */
enum BuildState {
  case Idle
  case Running(startedAt: Double, command: String)
  case Succeeded(seconds: Double, changed: Boolean)
  case Failed(exitCode: Int, errors: Int)
}

/** The game's code in the editor, Godot's .NET assembly reloading for C#:
  * what is loaded, the Build button, the watch on the jars, and opening the
  * source in an external editor.
  *
  * The code is never swapped in the middle of something: [[reloadWanted]]
  * says that new code is there, and the interface calls [[reload]] when no
  * drag or dialog is in progress.
  *
  * @param initial the code the model was made with.
  * @param model the editor's model, whose node types this replaces.
  * @param env the environment, for the external editor.
  */
final class GameCode(
  initial: LoadedCode,
  val model: EditorModel,
  val source: CodeSource,
  val sources: SourceFiles,
  builds: BuildRunner = BuildRunner.system,
  launcher: ProcessLauncher = ProcessLauncher.system,
  env: String => Option[String] = sys.env.get
) {
  private var currentValue: LoadedCode = initial
  private var wanted: Option[String] = None
  private var running: Option[RunningBuild] = None
  private var state: BuildState = BuildState.Idle
  private var buildErrors = 0
  private var bazelErrors = 0
  // The jars as last seen by the watch, and since when they are so.
  private var observed: Map[Path, (Long, Long)] = initial.stamps
  private var quietSince = 0.0
  private var lastWatch = Double.NegativeInfinity
  // Jars that failed to load: not tried again until they change.
  private var failedStamps: Option[Map[Path, (Long, Long)]] = None

  /** Seconds between two looks at the jars. */
  var watchInterval: Double = 1.0
  /** Seconds the jars must stay the same before they are loaded: a build
    * writes them one after the other.
    */
  var settleTime: Double = 0.5

  /** The code in use. */
  def current: LoadedCode = currentValue

  /** Why new code should be loaded, once nothing is in progress. */
  def reloadWanted: Option[String] = wanted

  /** Asks for new code to be loaded. */
  def requestReload(why: String): Unit = if(wanted.isEmpty) wanted = Some(why)

  /** Opens files in the user's editor. */
  val externalEditor: ExternalEditor = new ExternalEditor(launcher, () => model.settings.externalEditor, env)

  // ---------------------------------------------------------------------------
  // Loading the code again.

  /** Loads the code as it is now on disk and makes every open scene again
    * with it. If it cannot be loaded (a class is missing, the project throws
    * when made), the code in use stays and the error is in the Output panel.
    */
  def reload(why: String): Either[String, ReloadReport] = {
    wanted = None
    val started = java.lang.System.nanoTime()
    val old = currentValue
    model.log.info(s"Loading the game's code again: $why")
    source.load(old.generation + 1) match {
      case Left(error) =>
        failedStamps = Some(stampsNow())
        model.log.error(s"$error. The editor keeps the code it has (generation ${old.generation}): fix the error and build again")
        Left(error)
      case Right(fresh) =>
        failedStamps = None
        val changes = GameCode.compare(old.project.nodeTypes, fresh.project.nodeTypes)
        val project = fresh.project
        // The model is made again before anything is dropped, so an error
        // there leaves the old code in place.
        val replaced =
          try model.replaceCode(project.nodeTypes, GameCode.viewportOf(project), project.mainScene)
          catch { case NonFatal(e) => Left(s"The new code cannot make the open scenes: ${JarCodeSource.rootCause(e)}") }
        replaced match {
          case Left(message) =>
            fresh.close()
            failedStamps = Some(stampsNow())
            model.log.error(message)
            Left(message)
          case Right(replaced) => loaded(old, fresh, changes, replaced, started)
        }
    }
  }

  private def loaded(old: LoadedCode, fresh: LoadedCode, changes: Vector[String],
      replaced: Vector[(SceneDocument, SceneDocument)], started: Long): Either[String, ReloadReport] = {
    currentValue = fresh
    observed = fresh.stamps
    warnIfLinked(fresh)
    fresh.warnings.foreach(w => model.log.warning(w))
    old.close()
    val threads = GameCode.threadsOf(old)
    val millis = (java.lang.System.nanoTime() - started) / 1000000L
    val summary = if(changes.isEmpty) "no node type, property, signal or slot changed" else changes.mkString("; ")
    model.log.info(s"Reloaded the game's code (generation ${fresh.generation}) in $millis ms: $summary")
    threads.foreach(t => model.log.warning(s"The thread '$t', started by the old code, still runs: it keeps the old " +
      "classes in memory and runs the old code until it ends"))
    Right(ReloadReport(fresh.generation, millis, changes, replaced, threads))
  }

  private def warnIfLinked(code: LoadedCode): Unit = code.classLoader.foreach { l =>
    if(!(code.project.getClass.getClassLoader eq l)) {
      model.log.warning(s"${code.project.getClass.getName.stripSuffix("$")} is on the editor's own class path: the game's " +
        "code is linked into the editor, and loading it again changes nothing. Do not give the game's targets to the editor binary")
    }
  }

  // ---------------------------------------------------------------------------
  // Building.

  /** Whether the code can be built from the editor: it comes from a build,
    * and the workspace is known.
    */
  def canBuild: Boolean = whyNoBuild.isEmpty

  def buildState: BuildState = state

  /** Why the code cannot be built from the editor, if it cannot: for the
    * tooltip of the Build button.
    */
  def whyNoBuild: Option[String] =
    if(source.buildLabels.isEmpty) {
      if(source.watched().isEmpty) Some("The game's code is linked into the editor: it cannot be built from here")
      else Some("The game's code names no target to build")
    } else if(sources.workspace.isEmpty) {
      Some("The workspace is unknown (BUILD_WORKSPACE_DIRECTORY is not set: the editor was not started with bazel run): " +
        "build the game's code from a terminal, the editor loads it when its jars change")
    } else None

  def isBuilding: Boolean = running.isDefined

  /** Starts a build of the game's code, Godot's Build button: its output
    * goes to the Output panel, and if it succeeds and changed the jars, the
    * code is loaded again.
    */
  def build(now: Double): Either[String, Unit] =
    if(running.isDefined) Left("A build is running")
    else if(whyNoBuild.isDefined) Left(s"Cannot build: ${whyNoBuild.get}")
    else {
      val labels = source.buildLabels
      val template = ExternalEditor.split(model.settings.buildCommand)
      val command = template.flatMap(a => if(a == "{labels}") labels else Vector(a.replace("{labels}", labels.mkString(" "))))
      builds.start(command, sources.workspace.get) match {
        case Left(e) =>
          model.log.error(e)
          state = BuildState.Failed(-1, 1)
          Left(e)
        case Right(b) =>
          running = Some(b)
          buildErrors = 0
          bazelErrors = 0
          cancels = 0
          state = BuildState.Running(now, command.mkString(" "))
          model.log.info(s"Building the game's code: ${command.mkString(" ")}", "build")
          Right(())
      }
    }

  /** Stops the build that runs. */
  def cancelBuild(): Unit = running.foreach { b =>
    b.cancel()
    cancels += 1
    model.log.warning(if(cancels == 1) "Build cancelled" else "Build stopped by force", "build")
  }

  private var cancels = 0

  /** The last line of progress of the running build, for the status bar. */
  var buildProgress: String = ""

  /** Takes in the output of a build, and looks at the jars; called at every
    * frame with the time in seconds.
    */
  def poll(now: Double): Unit = {
    running.foreach { b =>
      b.drain().foreach(line => outputLine(line))
      b.exitCode.foreach { code =>
        running = None
        source.refresh()
        val seconds = state match {
          case BuildState.Running(at, _) => now - at
          case _ => 0.0
        }
        if(code == 0) {
          val changed = stampsNow() != currentValue.stamps
          state = BuildState.Succeeded(seconds, changed)
          model.log.info(f"Build succeeded in $seconds%.1f s${if(changed) "" else ": the game's code did not change"}", "build")
          if(changed) requestReload("the build changed the game's code")
          observed = stampsNow()
          quietSince = now
        } else {
          // The compiler's errors; Bazel's when there are none (a BUILD file).
          val errors = if(buildErrors > 0) buildErrors else bazelErrors
          state = BuildState.Failed(code, errors)
          model.log.error(s"Build failed (exit code $code, $errors error(s)): the editor keeps the code it has. " +
            "Double click an error to see its line", "build")
        }
        buildProgress = ""
      }
    }
    if(running.isEmpty && now - lastWatch >= watchInterval) {
      lastWatch = now
      watch(now)
    }
  }

  // A build from a terminal (or ibazel) writes new jars: they are loaded
  // once they stay the same for a while.
  private def watch(now: Double): Unit = if(source.watched().nonEmpty) {
    val seen = stampsNow()
    if(seen != observed) {
      observed = seen
      quietSince = now
    } else if(seen != currentValue.stamps && now - quietSince >= settleTime && wanted.isEmpty && !failedStamps.contains(seen)) {
      requestReload("the game's jars changed on disk (a build outside the editor)")
    }
  }

  private def stampsNow(): Map[Path, (Long, Long)] =
    source.watched().filter(p => p.getFileName.toString.endsWith(".jar")).map(p => p -> JarCodeSource.stamp(p)).toMap

  private def outputLine(line: String): Unit =
    if(BuildOutput.isProgress(line)) { if(line.trim.nonEmpty) buildProgress = line.trim }
    else {
      val level = BuildOutput.level(line)
      if(BuildOutput.isCompilerError(line)) buildErrors += 1
      else if(level == LogLevel.Error && !BuildOutput.isSummary(line)) bazelErrors += 1
      // Only a place of the workspace can be opened from the Output.
      model.log.add(LogLine(level, line, "build", BuildOutput.location(line).filter(l => sources.resolve(l.file).isRight)))
    }

  // ---------------------------------------------------------------------------
  // Sources.

  /** Where a node type is defined, if its source is in the workspace. */
  def sourceOf(nodeType: NodeType[?]): Either[String, (Path, Int)] =
    nodeType.source match {
      case None => Left(s"${nodeType.name} has no recorded source")
      case Some(SourceLocation(file, line)) => sources.resolve(file).map(_ -> line)
    }

  /** Opens a place of the source in the external editor; the Output says
    * what was run.
    */
  def openExternal(path: Path, line: Int, column: Int = 1): Either[String, String] = {
    val result = externalEditor.open(path, line, column)
    result match {
      case Right(command) => model.log.info(s"Opened ${sources.shown(path)}:$line in the external editor: $command")
      case Left(e) => model.log.warning(e)
    }
    result
  }

  /** Lets go of the code, when the editor ends. */
  def dispose(): Unit = {
    running.foreach(_.cancel())
    currentValue.close()
  }
}

object GameCode {
  /** The code of a model made without a source of code: what it has, linked
    * into the editor, never built or loaded again. The sources are found
    * from `BUILD_WORKSPACE_DIRECTORY`.
    */
  def linked(model: EditorModel): GameCode = {
    val project = new sgl.engine.scenetree.SceneTreeProject {
      override def nodeTypes: NodeRegistry = model.registry
      def mainScene: String = model.mainScene
    }
    val source = CodeSource.linked(project)
    new GameCode(source.load(1).toOption.get, model, source, SourceFiles.fromEnvironment())
  }

  /** The size the game is made for, or Godot's default. */
  def viewportOf(project: sgl.engine.scenetree.SceneTreeProject): Vec2 =
    project.stretch.map(_.baseSize).getOrElse(Vec2(1152, 648))

  /** What changed between two registries, by name: types added and
    * removed, and the properties, signals and slots of the types in both.
    */
  def compare(before: NodeRegistry, after: NodeRegistry): Vector[String] = {
    val oldNames = before.names.toSet
    val newNames = after.names.toSet
    val added = after.names.filterNot(oldNames)
    val removed = before.names.filterNot(newNames)
    def short(n: String): String = n.substring(n.lastIndexOf('.') + 1)
    val typeChanges =
      added.map(n => s"new type ${short(n)}") ++ removed.map(n => s"type ${short(n)} removed")
    val memberChanges = after.names.filter(oldNames).flatMap { name =>
      val a = before(name)
      val b = after(name)
      def diff(kind: String, xs: Vector[String], ys: Vector[String]): Vector[String] =
        ys.filterNot(xs.contains).map(m => s"${short(name)}: new $kind $m") ++
          xs.filterNot(ys.contains).map(m => s"${short(name)}: $kind $m removed")
      // A property of another type: its values in the scenes may not read.
      val retyped = b.ownProperties.flatMap { p =>
        a.ownProperties.find(_.name == p.name).filter(o => shape(o.kind) != shape(p.kind)).map { o =>
          (o.kind, p.kind) match {
            case (PropertyKind.Enum(_), PropertyKind.Enum(_)) => s"${short(name)}: property ${p.name} has other cases"
            case _ => s"${short(name)}: property ${p.name} changed type"
          }
        }
      }
      diff("property", a.ownProperties.map(_.name), b.ownProperties.map(_.name)) ++ retyped ++
        diff("signal", a.ownSignals.map(_.name), b.ownSignals.map(_.name)) ++
        diff("slot", a.ownSlots.map(_.name), b.ownSlots.map(_.name))
    }
    typeChanges ++ memberChanges
  }

  // What a value of the kind is, without its bounds and hints.
  private def shape(kind: PropertyKind): PropertyKind = kind match {
    case PropertyKind.Integer(_, _, _) => PropertyKind.Integer(None, None, None)
    case PropertyKind.Number(_, _, _) => PropertyKind.Number(None, None, None)
    case PropertyKind.Text(_) => PropertyKind.Text(false)
    case PropertyKind.List(of) => PropertyKind.List(shape(of))
    case PropertyKind.Optional(of) => PropertyKind.Optional(shape(of))
    case other => other
  }

  /** The names of the threads that run code of `code`: a class of its jars
    * is on their stack, or is their class. Those the game started and that
    * did not end.
    *
    * The editor does not make the game's loader the context loader of its
    * thread: threads that it starts (the pool of futures that loads assets)
    * would inherit it and keep it.
    */
  def threadsOf(code: LoadedCode): Vector[String] = code.classLoader match {
    case None => Vector.empty
    case Some(loader) =>
      Thread.getAllStackTraces.asScala.toVector.filter { (t, frames) =>
        (t ne Thread.currentThread()) && t.isAlive &&
          ((t.getClass.getClassLoader eq loader) || (t.getContextClassLoader eq loader) ||
            frames.exists(f => code.classNames.contains(f.getClassName)))
      }.map(_._1.getName).sorted
  }
}
