package sgl.editor.ui

import sgl.editor.gui._
import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.Color

/** What the inspector edits: nodes of a document, through commands, or a
  * node of the running game, live (Godot's remote inspector: not undone, not
  * saved).
  */
trait InspectorTarget {
  def nodes: Seq[Node]
  def registry: NodeRegistry
  def resources: ResourceLoader
  /** Sets a value; `mergeable` while a drag goes on. */
  def set(property: Property[Node, Any], value: Any, mergeable: Boolean): Unit
  /** Ends a drag: the next change is a new step. */
  def seal(): Unit
  def revert(property: Property[Node, Any]): Unit
  def rename(name: String): Either[String, Unit]

  def setJson(property: Property[Node, Any], json: Json, mergeable: Boolean = false): Either[String, Unit] =
    Inspection.decode(property, json, resources).map(set(property, _, mergeable))
}

final class DocumentTarget(doc: SceneDocument, val nodes: Seq[Node]) extends InspectorTarget {
  def registry: NodeRegistry = doc.registry
  def resources: ResourceLoader = doc.loader
  def set(property: Property[Node, Any], value: Any, mergeable: Boolean): Unit = Inspection.set(doc, nodes, property, value, mergeable)
  def seal(): Unit = doc.sealHistory()
  def revert(property: Property[Node, Any]): Unit = Inspection.revert(doc, nodes, property)
  def rename(name: String): Either[String, Unit] = nodes.headOption.toRight("Nothing selected").flatMap(SceneEdits.rename(doc, _, name))
}

final class LiveTarget(node: Node, val registry: NodeRegistry, val resources: ResourceLoader) extends InspectorTarget {
  def nodes: Seq[Node] = Seq(node)
  def set(property: Property[Node, Any], value: Any, mergeable: Boolean): Unit = property.set(node, value)
  def seal(): Unit = ()
  def revert(property: Property[Node, Any]): Unit =
    registry.nodeTypeOf(node).filterNot(_.isAbstract).foreach(t => property.set(node, t.defaultValue(property)))
  def rename(name: String): Either[String, Unit] = { node.name = name; Right(()) }
}

/** Godot's Inspector: the name of the selection, then its properties by
  * class, the most derived first, one editor per kind of property, with the
  * revert arrow next to a value that is not the default.
  */
object InspectorPanel {

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    ui.propertyBoxes.clear()
    target(ui) match {
      case None =>
        gui.padded(gui.theme.metrics.padding) {
          gui.statusText(if(ui.remote) "Select a node of the running game." else "Select a node to edit its properties.")
        }
      case Some(t) =>
        val first = t.nodes.head
        val typeName = t.registry.nodeTypeOf(first).map(_.name).getOrElse(first.getClass.getSimpleName)
        gui.padded(gui.theme.metrics.spacing) {
          gui.row(Size.Px(24), Size.Flex()) {
            gui.icon(SceneDock.iconFor(t.registry, first))
            gui.tooltip(typeName)
            if(t.nodes.size == 1) {
              val name = gui.textField("node name", first.name, live = false)
              ui.propertyBoxes("name") = gui.lastItem.box
              if(gui.lastItem.committed && name != first.name) ui.report(t.rename(name))
            } else gui.label(s"${t.nodes.size} nodes ($typeName)", bold = true)
          }
          if(ui.remote) gui.statusText("Remote: edits change the running game only", gui.theme.colors.warning)
        }
        gui.scrollArea("inspector") {
          gui.padded(gui.theme.metrics.spacing)(sections(ui, t))
        }
    }
  }

  /** What the inspector shows: the live node in Remote, else the selection. */
  def target(ui: EditorUi): Option[InspectorTarget] =
    if(ui.remote) {
      for(session <- ui.model.play.session; node <- ui.remoteSelection)
        yield new LiveTarget(node, ui.model.registry, session.tree.host.resources)
    } else ui.current.filter(_.selection.nonEmpty).map(d => new DocumentTarget(d, d.selection))

  private def sections(ui: EditorUi, t: InspectorTarget): Unit = {
    val gui = ui.gui
    Inspection.sections(t.registry, t.nodes).foreach { section =>
      gui.withId(section.className) {
        if(gui.header(SceneEdits.shortName(section.className))) {
          section.groups.foreach { (category, properties) =>
            category.foreach(name => gui.category(name))
            gui.propertyGrid(s"grid ${category.getOrElse("")}") { g =>
              properties.foreach { p =>
                val changed = !t.nodes.forall(n => Inspection.isDefault(t.registry, n, p))
                g.property(Inspection.label(p.name), s"${p.name}: ${describe(p.kind)}", if(changed) gui.theme.colors.text else null) {
                  gui.row(Size.Flex(), Size.Px(24)) {
                    editor(ui, t, p, p.kind)
                    ui.propertyBoxes(p.name) = gui.lastItem.box
                    if(changed) {
                      if(gui.toolButton(Icon.Undo, "##revert")) t.revert(p)
                      gui.tooltip("Revert to the default value")
                    } else gui.space(1f)
                  }
                }
              }
            }
          }
        }
      }
    }
  }

  def describe(kind: PropertyKind): String = kind match {
    case PropertyKind.Integer(_, _, _) => "int"
    case PropertyKind.Number(_, _, _) => "float"
    case PropertyKind.Text(_) => "String"
    case PropertyKind.Resource(k) => k
    case PropertyKind.Optional(of) => s"${describe(of)} or null"
    case PropertyKind.List(of) => s"Array[${describe(of)}]"
    case PropertyKind.Enum(cases) => cases.mkString(", ")
    case PropertyKind.Custom(name) => name
    case other => other.toString
  }

  private def number(json: Json): Double = json match {
    case Json.Num(n) => n
    case _ => 0.0
  }

  // Ends a drag of a widget: the next change is another step.
  private def sealIfDone(ui: EditorUi, t: InspectorTarget): Unit =
    if(ui.gui.lastItem.committed || ui.gui.lastItem.deactivated) t.seal()

  /** The editor of a property of a kind, Godot's `EditorProperty`. */
  private def editor(ui: EditorUi, t: InspectorTarget, p: Property[Node, Any], kind: PropertyKind): Unit = {
    val gui = ui.gui
    val node = t.nodes.head
    val json = Inspection.json(node, p)
    kind match {
      case PropertyKind.Bool =>
        val value = json == Json.Bool(true)
        val now = gui.checkbox("On##value", value)
        if(now != value) ui.report(t.setJson(p, Json.Bool(now)))

      case PropertyKind.Integer(min, max, step) =>
        val value = number(json)
        val lo = min.map(_.toDouble.max(Int.MinValue.toDouble).toInt).getOrElse(Int.MinValue)
        val hi = max.map(_.toDouble.min(Int.MaxValue.toDouble).toInt).getOrElse(Int.MaxValue)
        val now = gui.intField("value", value.toInt, step.map(_.toInt).getOrElse(1), lo, hi)
        if(now.toDouble != value) ui.report(t.setJson(p, Json.Num(now), mergeable = true))
        sealIfDone(ui, t)

      case PropertyKind.Number(min, max, step) =>
        val value = number(json).toFloat
        val now = gui.floatField("value", value, step.map(_.toFloat).getOrElse(0.001f),
          min.map(_.toFloat).getOrElse(Float.NegativeInfinity), max.map(_.toFloat).getOrElse(Float.PositiveInfinity))
        if(now != value) ui.report(t.setJson(p, Json.Num(now.toDouble), mergeable = true))
        sealIfDone(ui, t)

      case PropertyKind.Text(multiline) =>
        val value = json match { case Json.Str(s) => s; case other => other.write }
        val now = if(multiline) gui.textArea("value", value, live = false) else gui.textField("value", value, live = false)
        if(gui.lastItem.committed && now != value) ui.report(t.setJson(p, Json.Str(now)))

      case PropertyKind.Vec2 =>
        val value = json match {
          case Json.Arr(Vector(Json.Num(x), Json.Num(y))) => Vec2(x.toFloat, y.toFloat)
          case _ => Vec2(0, 0)
        }
        val now = gui.vec2Field("value", value, step = 0.01f)
        if(now != value) ui.report(t.setJson(p, Json.arr(Json.Num(now.x.toDouble), Json.Num(now.y.toDouble)), mergeable = true))
        sealIfDone(ui, t)

      case PropertyKind.Color =>
        val value = json match {
          case Json.Arr(Vector(Json.Num(r), Json.Num(g), Json.Num(b), Json.Num(a))) => Color(r.toFloat, g.toFloat, b.toFloat, a.toFloat)
          case _ => Color.White
        }
        val now = gui.colorField("value", value)
        if(now != value) {
          ui.report(t.setJson(p, Json.arr(Json.Num(now.red), Json.Num(now.green), Json.Num(now.blue), Json.Num(now.alpha)), mergeable = true))
        }
        if(gui.lastItem.committed) t.seal()

      case PropertyKind.Enum(cases) =>
        val value = json match { case Json.Str(s) => cases.indexOf(s); case _ => -1 }
        val now = gui.dropdown("value", value, cases)
        if(now != value && now >= 0) ui.report(t.setJson(p, Json.Str(cases(now))))

      case PropertyKind.NodePath =>
        val value = json match { case Json.Str(s) => s; case _ => "" }
        gui.row(Size.Flex(), Size.Px(44)) {
          val now = gui.textField("value", value, hint = "NodePath", live = false)
          if(gui.lastItem.committed && now != value) ui.report(t.setJson(p, Json.Str(now)))
          if(gui.button("Pick")) gui.openPopup("pick node")
          gui.popup("pick node", minWidth = 220f) {
            ui.current.flatMap(_.root).foreach { root =>
              root.selfAndDescendants.take(200).foreach { n =>
                val depth = Iterator.iterate(n)(_.getParent.nn).takeWhile(_ ne root).size
                if(gui.withId(System.identityHashCode(n))(gui.button(("  " * depth) + n.name))) {
                  ui.report(t.setJson(p, Json.Str(node.getPathTo(n))))
                  gui.closePopup()
                }
              }
            }
          }
        }

      case PropertyKind.Resource(_) | PropertyKind.Optional(PropertyKind.Resource(_)) =>
        val path = Inspection.resourcePath(node, p)
        gui.row(Size.Flex(), Size.Px(24)) {
          val now = gui.textField("value", path, hint = "<empty>: drop a file here", live = false)
          val field = gui.lastItem.box
          if(gui.lastItem.committed && now != path) ui.report(resource(t, p, now))
          gui.acceptDrop(field).foreach { payload =>
            FileSystemDock.droppedPaths(payload).headOption.foreach(f => ui.report(resource(t, p, f)))
          }
          if(gui.dragHovers(field)) gui.drawFrame(field, gui.theme.colors.accent)
          if(gui.toolButton(Icon.Close, "##clear", false, path.nonEmpty)) ui.report(resource(t, p, ""))
          gui.tooltip("Clear")
        }

      case PropertyKind.Optional(of) if json == Json.Null =>
        if(gui.button("<null>: Set##set")) {
          val start = of match {
            case PropertyKind.Bool => Json.Bool(false)
            case PropertyKind.Integer(_, _, _) | PropertyKind.Number(_, _, _) => Json.Num(0)
            case PropertyKind.Text(_) => Json.Str("")
            case PropertyKind.Vec2 => Json.arr(Json.Num(0), Json.Num(0))
            case PropertyKind.Color => Json.arr(Json.Num(1), Json.Num(1), Json.Num(1), Json.Num(1))
            case PropertyKind.Enum(cases) => cases.headOption.map(Json.Str(_)).getOrElse(Json.Null)
            case _ => Json.Arr(Vector.empty)
          }
          ui.report(t.setJson(p, start))
        }

      case PropertyKind.Optional(of) => editor(ui, t, p, of)

      case _ =>
        // Lists and the kinds the editor does not know: their JSON, as text.
        val text = json.write
        val now = gui.textField("value", text, live = false)
        if(gui.lastItem.committed && now != text) {
          ui.report((try Right(Json.parse(now)) catch { case e: Exception => Left(s"Not JSON: ${e.getMessage}") }).flatMap(t.setJson(p, _)))
        }
        gui.tooltip("Edited as JSON")
    }
  }

  private def resource(t: InspectorTarget, p: Property[Node, Any], path: String): Either[String, Unit] =
    Inspection.resourceKind(p.kind) match {
      case None => Left(s"${p.name} does not hold a resource")
      case Some((kind, optional)) =>
        if(path.isEmpty) { if(optional) t.setJson(p, Json.Null) else Left(s"${p.name} cannot be empty") }
        else t.setJson(p, Json.obj("type" -> Json.Str(kind), "path" -> Json.Str(path)))
    }
}
