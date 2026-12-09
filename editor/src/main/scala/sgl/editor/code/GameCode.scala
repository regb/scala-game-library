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
  /** Seconds that a build of the game's code with other flags than the
    * editor's must be there, its jars not seen, before the Output says so:
    * a build with the editor's flags may follow.
    */
  var mismatchDelay: Double = 5.0

  // The sources of the workspace, and the state of those that the code in
  // use was built from (None: unknown, Play builds first).
  private val sourceWatch: Option[SourceWatch] = sources.workspace.map(new SourceWatch(_))
  private var builtFrom: Option[SourceSnapshot] = None
  // The sources at the start of the build that runs, and once it ended, with
  // the jars it wrote, for the load that follows.
  private var buildStart: Option[(SourceSnapshot, Long)] = None
  private var builtNext: Option[(SourceSnapshot, Long, Map[Path, (Long, Long)])] = None
  private var buildCommand: Vector[String] = Vector.empty
  // Builds that the editor does not see: said once, until code is loaded.
  private var mismatchTold = false
  private var mismatchSince: Option[Double] = None

  recordBuiltFrom(initial, None)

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
    recordBuiltFrom(fresh, builtNext.filter(_._3 == fresh.stamps).map(b => (b._1, b._2)))
    builtNext = None
    mismatchTold = false
    mismatchSince = None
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

  /** What the build says of the code: its flags and sources. */
  def buildFlags: BuildFlags = source.manifest.map(_.flags).getOrElse(BuildFlags.Unknown)

  /** The command the Build button runs: the build command of the settings,
    * `{flags}` the flags the editor's jars were built with (so that the
    * build writes where the editor reads), `{labels}` the game's targets.
    */
  def buildCommandLine: Vector[String] =
    GameCode.expandBuildCommand(model.settings.buildCommand, buildFlags.args, source.buildLabels)

  /** Why the game's code must be built before Play, None when the code in
    * use was built from the sources as they are now: Play then starts at
    * once. Any doubt is a reason: no record of the sources, jars that
    * changed on disk, a file that changed, was added or removed.
    */
  def whyBuildBeforePlay: Option[String] =
    if(stampsNow() != currentValue.stamps) Some("the game's jars changed on disk")
    else (sourceWatch, source.manifest.flatMap(_.sources), builtFrom) match {
      case (None, _, _) => Some("the workspace is unknown")
      case (_, None, _) => Some("the manifest of the game's code lists no sources")
      case (_, _, None) => Some("what the code in use was built from is unknown")
      case (Some(w), Some(list), Some(from)) => w.changes(list, from, limit = 1).headOption.map(c => s"${c.path} changed")
    }

  /** Starts a build of the game's code, Godot's Build button: its output
    * goes to the Output panel, and if it succeeds and changed the jars, the
    * code is loaded again.
    *
    * @param why what made it needed, for the Output.
    */
  def build(now: Double, why: Option[String] = None): Either[String, Unit] =
    if(running.isDefined) Left("A build is running")
    else if(whyNoBuild.isDefined) Left(s"Cannot build: ${whyNoBuild.get}")
    else {
      val command = buildCommandLine
      // What is built: the sources as they are when it starts.
      val started = java.lang.System.currentTimeMillis()
      val snapshot = for(w <- sourceWatch; list <- source.manifest.flatMap(_.sources)) yield (w.take(list, reuse = None), started)
      builds.start(command, sources.workspace.get) match {
        case Left(e) =>
          model.log.error(e)
          state = BuildState.Failed(-1, 1)
          Left(e)
        case Right(b) =>
          running = Some(b)
          buildStart = snapshot
          buildCommand = command
          buildErrors = 0
          bazelErrors = 0
          cancels = 0
          state = BuildState.Running(now, command.mkString(" "))
          model.log.info(s"Building the game's code${why.fold("")(w => s" ($w)")}: ${command.mkString(" ")}", "build")
          Right(())
      }
    }

  // The sources that `code` was built from. With a build of the editor
  // that wrote its jars, those at its start, with the files that its new
  // manifest added; otherwise those of now, and those changed less than a
  // minute before the newest jar was written are suspects: the build may
  // have read them before.
  private def recordBuiltFrom(code: LoadedCode, fromBuild: Option[(SourceSnapshot, Long)]): Unit =
    builtFrom = for(w <- sourceWatch; list <- source.manifest.flatMap(_.sources) if code.stamps.nonEmpty) yield fromBuild match {
      case Some((snapshot, started)) => w.take(list, Some(started), Some(snapshot))
      case None => w.take(list, Some(code.stamps.values.map(_._2).max - SourceWatch.SuspectMargin))
    }

  // A build that succeeded without changing the jars: the code in use is
  // what the sources at its start make, unless the build wrote its jars
  // elsewhere, which a change of the game's own sources tells.
  private def unchangedBuild(): Unit = (source.manifest, buildStart) match {
    case (Some(jars), Some((start, _))) =>
      val gameChanged = builtFrom.toVector.flatMap { from =>
        jars.sources.toVector.flatMap(_.gameFiles).filter(f => start.files.get(f).exists(s => from.files.get(f).forall(_.digest != s.digest)))
      }.sorted
      if(gameChanged.isEmpty) builtFrom = Some(start)
      else tellMismatch(jars, gameChanged, Some(buildCommand), otherBuilds(jars, 0L))
    case _ => ()
  }

  /** The jars of the game written by builds with other flags than the
    * editor's, after `after` (milliseconds) and after those the editor
    * loads: the folders of their configuration under `bazel-out`, newest
    * first. Not those of a transition (`-ST-` and a hash, `-exec`): a
    * build of the game for the web or Scala Native writes the same jar
    * there, and its flags are those of the editor.
    */
  def otherBuilds(jars: CodeJars, after: Long): Vector[String] = (jars.execroot, jars.flags.binDir, jars.flags.configDir) match {
    case (Some(execroot), Some(bin), Some(ours)) =>
      val own = jars.jarPaths.filter(_.startsWith(bin + "/")).map(_.stripPrefix(bin + "/"))
      val configs =
        try {
          val s = java.nio.file.Files.list(execroot.resolve("bazel-out"))
          try s.iterator.asScala.map(_.getFileName.toString)
            .filter(n => n != ours && !n.startsWith("_") && !n.contains("-ST-") && !n.endsWith("-exec")).toVector
          finally s.close()
        } catch { case NonFatal(_) => Vector.empty }
      configs.flatMap { config =>
        val times = own.flatMap { rel =>
          val theirs = JarCodeSource.stamp(execroot.resolve("bazel-out").resolve(config).resolve("bin").resolve(rel))._2
          val mine = JarCodeSource.stamp(execroot.resolve(bin).resolve(rel))._2
          if(theirs > after && theirs > mine) Some(theirs) else None
        }
        times.maxOption.map(config -> _)
      }.sortBy(-_._2).map(_._1)
    case _ => Vector.empty
  }

  // Says once that a build is not seen, and how to build so that it is.
  private def tellMismatch(jars: CodeJars, changed: Vector[String], ran: Option[Vector[String]], elsewhere: Vector[String]): Unit =
    if(!mismatchTold) {
      mismatchTold = true
      val flags = jars.flags
      val reads = flags.binDir.getOrElse("its runfiles")
      val mode = flags.compilationMode.fold("")(m => s", compilation mode $m")
      val files = changed.take(3).mkString(", ") + (if(changed.size > 3) ", ..." else "")
      val where = elsewhere.headOption.fold("elsewhere")(c => s"in bazel-out/$c/bin")
      val seen = (Vector("bazel", "build") ++ flags.args ++ jars.labels).mkString(" ")
      val advice = ran match {
        case Some(command) if flags.args.exists(a => !command.contains(a)) =>
          "The build command of Editor Settings does not pass the editor's flags: put {flags} in it, or build from a " +
            s"terminal with $seen"
        case Some(_) =>
          "The editor was started with flags that this build does not pass (--config, --platforms, --cpu...): build " +
            "from a terminal, or with the build command of Editor Settings, with the flags that `bazel run` was given"
        case None => s"A build that it sees: $seen, or the Build button"
      }
      val what = ran match {
        case Some(_) => s"The build succeeded, but did not change the jars that the editor loads ($reads$mode), although " +
          s"$files changed: it wrote them $where, with other flags than the editor's"
        case None => s"$files changed, and a build wrote the game's jars $where since, with other flags than the editor's " +
          s"($reads$mode): the editor does not see that build"
      }
      model.log.warning(s"$what. $advice", "build")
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
          val jars = stampsNow()
          val changed = jars != currentValue.stamps
          state = BuildState.Succeeded(seconds, changed)
          model.log.info(f"Build succeeded in $seconds%.1f s${if(changed) "" else ": the game's code did not change"}", "build")
          if(changed) {
            builtNext = buildStart.map((s, t) => (s, t, jars))
            requestReload("the build changed the game's code")
          } else unchangedBuild()
          observed = jars
          quietSince = now
        } else {
          // The compiler's errors; Bazel's when there are none (a BUILD file).
          val errors = if(buildErrors > 0) buildErrors else bazelErrors
          state = BuildState.Failed(code, errors)
          model.log.error(s"Build failed (exit code $code, $errors error(s)): the editor keeps the code it has. " +
            "Double click an error to see its line", "build")
        }
        buildProgress = ""
        buildStart = None
      }
    }
    if(running.isEmpty && now - lastWatch >= watchInterval) {
      lastWatch = now
      watch(now)
      if(!mismatchTold) watchOtherBuilds(now)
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

  // A build from a terminal with other flags (`-c opt`) writes the game's
  // jars in another folder of bazel-out: the game's sources changed since
  // the code in use was built, and jars newer than that change are there,
  // not where the editor reads, for a few seconds.
  private def watchOtherBuilds(now: Double): Unit = {
    val elsewhere = for {
      w <- sourceWatch
      jars <- source.manifest
      list <- jars.sources
      from <- builtFrom
      changed = w.changes(list, from, gameOnly = true)
      if changed.nonEmpty
      others = otherBuilds(jars, changed.map(_.modified).max)
      if others.nonEmpty
    } yield (jars, changed.map(_.path).sorted, others)
    elsewhere match {
      case None => mismatchSince = None
      case Some((jars, changed, others)) =>
        val since = mismatchSince.getOrElse(now)
        mismatchSince = Some(since)
        if(now - since >= mismatchDelay && wanted.isEmpty) tellMismatch(jars, changed, None, others)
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

  /** A build command template made a command: split on spaces outside
    * quotes, `{flags}` and `{labels}` alone are as many arguments as they
    * have (none when empty), in an argument they are joined by spaces.
    */
  def expandBuildCommand(template: String, flags: Vector[String], labels: Vector[String]): Vector[String] =
    ExternalEditor.split(template).flatMap {
      case "{labels}" => labels
      case "{flags}" => flags
      case a => Vector(a.replace("{labels}", labels.mkString(" ")).replace("{flags}", flags.mkString(" ")))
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
