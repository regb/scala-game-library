package sgl.editor.model

import scala.util.control.NonFatal

import sgl.editor.project.ProjectFiles
import sgl.engine.scenetree.Json

/** The settings of the editor for a project, Godot's Editor Settings, kept
  * in `.sgl-editor/settings.json` in the asset folder (with the session, out
  * of version control).
  *
  * @param externalEditor the command that opens a file at a line, with
  *   `{file}`, `{line}` and `{col}` replaced; None for the default: the
  *   environment variable `SGL_EDITOR_OPEN`, else the first of VS Code,
  *   IntelliJ IDEA and `xdg-open` that is installed.
  * @param buildBeforePlay whether Run Project and Run Current Scene build the
  *   game's code first and load it if it changed, as Godot does for C#. A
  *   build that has nothing to do takes about a second.
  * @param buildCommand the command that builds the game's code, with
  *   `{labels}` replaced by its Bazel targets.
  */
final case class EditorSettings(
  externalEditor: Option[String] = None,
  buildBeforePlay: Boolean = true,
  buildCommand: String = EditorSettings.DefaultBuildCommand
) {
  def toJson: Json = Json.Obj(Vector(
    "externalEditor" -> externalEditor.map(Json.Str(_)).getOrElse(Json.Null),
    "buildBeforePlay" -> Json.Bool(buildBeforePlay),
    "buildCommand" -> Json.Str(buildCommand)
  ))
}

object EditorSettings {
  val Path = ".sgl-editor/settings.json"

  /** Plain lines, without colors or a progress bar redrawn in place, which
    * the Output panel would show as noise.
    */
  val DefaultBuildCommand = "bazel build --color=no --curses=no {labels}"

  def fromJson(json: Json): EditorSettings = {
    val default = EditorSettings()
    EditorSettings(
      externalEditor = json.field("externalEditor").collect { case Json.Str(s) if s.trim.nonEmpty => s },
      buildBeforePlay = json.field("buildBeforePlay").collect { case Json.Bool(b) => b }.getOrElse(default.buildBeforePlay),
      buildCommand = json.field("buildCommand").collect { case Json.Str(s) if s.trim.nonEmpty => s }.getOrElse(default.buildCommand)
    )
  }

  /** The settings of the project, the defaults if none can be read. */
  def load(files: ProjectFiles): EditorSettings =
    files.readText(Path).map { text =>
      try fromJson(Json.parse(text))
      catch { case NonFatal(_) => EditorSettings() }
    }.getOrElse(EditorSettings())

  def save(files: ProjectFiles, settings: EditorSettings): Unit = files.writeText(Path, settings.toJson.write + "\n")
}
