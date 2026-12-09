package sgl.editor.model

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths, StandardCopyOption}

import scala.util.control.NonFatal

import sgl.editor.project.ProjectFiles
import sgl.engine.scenetree.Json

/** The settings of the editor, Godot's Editor Settings, as the editor uses
  * them. They are kept in two places:
  *
  *  - what runs a program (the external editor, the build command) in the
  *    user's own file, outside of any project ([[UserSettings]]): a project
  *    that ships `.sgl-editor/settings.json` must not make the editor run a
  *    program of its choice when its user presses Build or opens a script;
  *  - the rest in `.sgl-editor/settings.json` in the asset folder (with the
  *    session, out of version control).
  *
  * @param externalEditor the command that opens a file at a line, with
  *   `{file}`, `{line}` and `{col}` replaced; None for the default: the
  *   environment variable `SGL_EDITOR_OPEN`, else the first of VS Code,
  *   IntelliJ IDEA and `xdg-open` that is installed. The user's, for every
  *   project.
  * @param buildBeforePlay whether Run Project and Run Current Scene build the
  *   game's code first and load it if it changed, as Godot does for C#, when
  *   its sources changed since the code in use was built. The project's.
  * @param buildCommand the command that builds the game's code, with
  *   `{flags}` replaced by the flags the editor was built with and `{labels}`
  *   by its Bazel targets. The user's, for this project or for all.
  */
final case class EditorSettings(
  externalEditor: Option[String] = None,
  buildBeforePlay: Boolean = true,
  buildCommand: String = EditorSettings.DefaultBuildCommand
)

object EditorSettings {
  /** The project's file, in its asset folder. */
  val Path = ".sgl-editor/settings.json"

  /** Plain lines, without colors or a progress bar redrawn in place, which
    * the Output panel would show as noise; the flags the editor's jars were
    * built with, so that the build writes where the editor reads.
    */
  val DefaultBuildCommand = "bazel build --color=no --curses=no {flags} {labels}"

  /** The settings that name a program or its arguments: never read from a
    * project.
    */
  val Executable: Vector[String] = Vector("externalEditor", "buildCommand")

  // What earlier editors wrote in every project's file, set or not: not a
  // setting, and not worth a warning.
  private val WrittenDefaults: Set[Json] = Set(Json.Null, Json.Str("bazel build --color=no --curses=no {labels}"),
    Json.Str(DefaultBuildCommand))

  /** The settings of a project: its file and the user's. A setting that
    * runs a program, found in the project's file, is ignored, and the
    * Output says so once; nothing is copied to the user's file.
    */
  def load(files: ProjectFiles, user: UserSettings, log: OutputLog): EditorSettings = {
    val project = files.readText(Path).flatMap(text => try Some(Json.parse(text)) catch { case NonFatal(_) => None })
    val ignored = Executable.filter(key => project.flatMap(_.field(key)).exists(v => !WrittenDefaults.contains(v)))
    if(ignored.nonEmpty) {
      log.warning(s"${ignored.mkString(" and ")} in the project's $Path ignored: a project cannot make the editor run a " +
        s"program. Set ${if(ignored.size > 1) "them" else "it"} in Editor > Editor Settings, kept for you alone in " +
        s"${user.describe}. Nothing was copied there")
    }
    val (editor, build) = user.read()
    EditorSettings(
      externalEditor = editor,
      buildBeforePlay = project.flatMap(_.field("buildBeforePlay")).collect { case Json.Bool(b) => b }.getOrElse(true),
      buildCommand = build.getOrElse(DefaultBuildCommand)
    )
  }

  /** Keeps the settings: those that run a program in the user's file (when
    * they changed), the rest in the project's, whose other fields stay as
    * they are.
    */
  def save(files: ProjectFiles, user: UserSettings, before: EditorSettings, after: EditorSettings): Unit = {
    val existing = files.readText(Path).flatMap(text => try Some(Json.parse(text)) catch { case NonFatal(_) => None }) match {
      case Some(Json.Obj(fields)) => fields
      case _ => Vector.empty
    }
    val fields = UserSettings.put(existing, "buildBeforePlay", Some(Json.Bool(after.buildBeforePlay)))
    files.writeText(Path, Json.Obj(fields).write + "\n")
    if(after.externalEditor != before.externalEditor || after.buildCommand != before.buildCommand)
      user.write(after.externalEditor, after.buildCommand)
  }
}

/** Where the user's settings are kept: a file, or memory for tests. */
trait SettingsStore {
  def describe: String
  def read(): Option[String]
  def write(text: String): Unit
}

object SettingsStore {
  /** A file, written whole (through a file next to it, then moved). */
  def file(path: java.nio.file.Path): SettingsStore = new SettingsStore {
    def describe: String = path.toString
    def read(): Option[String] =
      try if(Files.isRegularFile(path)) Some(new String(Files.readAllBytes(path), StandardCharsets.UTF_8)) else None
      catch { case NonFatal(_) => None }
    def write(text: String): Unit = {
      Files.createDirectories(path.getParent)
      val tmp = path.resolveSibling(path.getFileName.toString + ".tmp")
      Files.write(tmp, text.getBytes(StandardCharsets.UTF_8))
      Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
  }

  /** Memory: what an editor without a user file, and tests, have. */
  final class Memory(var text: Option[String] = None) extends SettingsStore {
    def describe: String = "<memory>"
    def read(): Option[String] = text
    def write(t: String): Unit = text = Some(t)
  }

  /** The user's file: `$XDG_CONFIG_HOME/sgl-editor/settings.json`, else
    * `~/.config/sgl-editor/settings.json`; None if there is no home.
    */
  def userFile(env: String => Option[String] = sys.env.get, home: Option[String] = sys.props.get("user.home")): Option[java.nio.file.Path] =
    env("XDG_CONFIG_HOME").filter(_.nonEmpty).map(Paths.get(_)).filter(_.isAbsolute)
      .orElse(home.filter(_.nonEmpty).map(Paths.get(_, ".config")))
      .map(_.resolve("sgl-editor").resolve("settings.json"))
}

/** The user's settings, for one project:
  *
  * {{{
  * {
  *   "externalEditor": "code -g {file}:{line}",
  *   "buildCommand": "bazel build --color=no --curses=no {flags} {labels}",
  *   "projects": {
  *     "/home/me/game/assets": {"buildCommand": "bazelisk build {flags} {labels}"}
  *   }
  * }
  * }}}
  *
  * The external editor is the user's, for every project. The build command
  * is the project's (keyed by the path of its asset folder), else the
  * user's for all, else the default. Fields it does not know are kept.
  *
  * @param project the key of the project: the path of its asset folder.
  */
final class UserSettings(val store: SettingsStore, val project: String) {
  def describe: String = store.describe

  private def json(): Vector[(String, Json)] =
    store.read().flatMap(text => try Some(Json.parse(text)) catch { case NonFatal(_) => None }) match {
      case Some(Json.Obj(fields)) => fields
      case _ => Vector.empty
    }

  private def str(of: Option[Json]): Option[String] = of.collect { case Json.Str(s) if s.trim.nonEmpty => s }

  /** The external editor, and the build command of this project. */
  def read(): (Option[String], Option[String]) = {
    val all = Json.Obj(json())
    val mine = all.field("projects").flatMap(_.field(project))
    (str(all.field("externalEditor")), str(mine.flatMap(_.field("buildCommand"))).orElse(str(all.field("buildCommand"))))
  }

  /** Keeps the external editor for every project, and the build command for
    * this one, unless it is what it would be without (then none is kept).
    */
  def write(externalEditor: Option[String], buildCommand: String): Unit = {
    val fields = json()
    val all = Json.Obj(fields)
    val inherited = str(all.field("buildCommand")).getOrElse(EditorSettings.DefaultBuildCommand)
    val projects = all.field("projects") match {
      case Some(Json.Obj(ps)) => ps
      case _ => Vector.empty
    }
    val mine = projects.collectFirst { case (k, Json.Obj(fs)) if k == project => fs }.getOrElse(Vector.empty)
    val newMine = UserSettings.put(mine, "buildCommand", if(buildCommand == inherited) None else Some(Json.Str(buildCommand)))
    val newProjects = UserSettings.put(projects, project, if(newMine.isEmpty) None else Some(Json.Obj(newMine)))
    val out = UserSettings.put(UserSettings.put(fields, "externalEditor", externalEditor.map(Json.Str(_))), "projects",
      if(newProjects.isEmpty) None else Some(Json.Obj(newProjects)))
    store.write(Json.Obj(out).write + "\n")
  }
}

object UserSettings {
  /** Settings kept in memory alone: what a model has unless told otherwise,
    * so that nothing (tests above all) reads or writes the user's file.
    */
  def inMemory(project: String = "<memory>"): UserSettings = new UserSettings(new SettingsStore.Memory(), project)

  /** The fields with `key` set to `value` (in place if there, else last), or
    * removed for None.
    */
  def put(fields: Vector[(String, Json)], key: String, value: Option[Json]): Vector[(String, Json)] = value match {
    case None => fields.filterNot(_._1 == key)
    case Some(v) =>
      if(fields.exists(_._1 == key)) fields.map((k, old) => if(k == key) (k, v) else (k, old)) else fields :+ (key -> v)
  }
}
