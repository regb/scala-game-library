package sgl.editor.model

import scala.util.control.NonFatal

import sgl.editor.project.ProjectFiles
import sgl.engine.scenetree.Json
import sgl.geometry.Vec2

/** How a scene was seen in the viewport: the pan, in pixels, and the zoom. */
final case class ViewState(pan: Vec2, zoom: Float)

/** What the editor restores when it starts again: a change to Scala code
  * means a rebuild and a restart, and this makes it cheap. Kept in
  * `.sgl-editor/session.json` in the project.
  *
  * @param layout the dock layout, as the interface writes it.
  * @param recent the scenes opened last, most recent first: Open Recent.
  */
final case class Session(
  openScenes: Vector[String] = Vector.empty,
  active: Int = 0,
  layout: Option[Json] = None,
  views: Map[String, ViewState] = Map.empty,
  recent: Vector[String] = Vector.empty
) {
  def toJson: Json = Json.obj(
    "openScenes" -> Json.Arr(openScenes.map(Json.Str(_))),
    "active" -> Json.Num(active),
    "layout" -> layout.getOrElse(Json.Null),
    "views" -> Json.Obj(views.toVector.sortBy(_._1).map { (path, v) =>
      path -> Json.obj("pan" -> Json.arr(Json.Num(v.pan.x), Json.Num(v.pan.y)), "zoom" -> Json.Num(v.zoom))
    }),
    "recent" -> Json.Arr(recent.map(Json.Str(_)))
  )
}

object Session {
  val Path = ".sgl-editor/session.json"

  def fromJson(json: Json): Session = {
    val scenes = json.field("openScenes") match {
      case Some(Json.Arr(values)) => values.collect { case Json.Str(s) => s }
      case _ => Vector.empty
    }
    val active = json.field("active") match {
      case Some(Json.Num(n)) => n.toInt
      case _ => 0
    }
    val layout = json.field("layout").filter(_ != Json.Null)
    val views = json.field("views") match {
      case Some(Json.Obj(fields)) => fields.flatMap { (path, v) =>
        (v.field("pan"), v.field("zoom")) match {
          case (Some(Json.Arr(Vector(Json.Num(x), Json.Num(y)))), Some(Json.Num(z))) =>
            Some(path -> ViewState(Vec2(x.toFloat, y.toFloat), z.toFloat))
          case _ => None
        }
      }.toMap
      case _ => Map.empty
    }
    val recent = json.field("recent") match {
      case Some(Json.Arr(values)) => values.collect { case Json.Str(s) => s }
      case _ => Vector.empty
    }
    Session(scenes, active, layout, views, recent)
  }

  /** The session saved in the project, if any can be read. */
  def load(files: ProjectFiles): Option[Session] =
    files.readText(Path).flatMap { text =>
      try Some(fromJson(Json.parse(text)))
      catch { case NonFatal(_) => None }
    }

  def save(files: ProjectFiles, session: Session): Unit = files.writeText(Path, session.toJson.write + "\n")
}
