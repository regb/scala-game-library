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

  /** Sets a property of each node to its own value, as one step. */
  def setEach(property: Property[Node, Any], valueFor: Node => Either[String, Any], mergeable: Boolean): Either[String, Unit]

  /** Sets one component of a vector on every node, keeping the other
    * component of each, Godot's multi-node edit.
    */
  def setComponent(property: Property[Node, Any], component: Int, value: Double, mergeable: Boolean): Either[String, Unit] =
    setEach(property, n => Inspection.withComponent(n, property, component, value, resources), mergeable)

  /** Changes the nodes with code that sets the properties `names`, as one
    * step.
    */
  def mutate(names: Seq[String], label: String)(change: Node => Unit): Either[String, Unit]
}

final class DocumentTarget(doc: SceneDocument, val nodes: Seq[Node]) extends InspectorTarget {
  def registry: NodeRegistry = doc.registry
  def resources: ResourceLoader = doc.loader
  def set(property: Property[Node, Any], value: Any, mergeable: Boolean): Unit = Inspection.set(doc, nodes, property, value, mergeable)
  def setEach(property: Property[Node, Any], valueFor: Node => Either[String, Any], mergeable: Boolean): Either[String, Unit] =
    Inspection.setEach(doc, nodes, property, valueFor, mergeable)
  def mutate(names: Seq[String], label: String)(change: Node => Unit): Either[String, Unit] =
    Right(Inspection.mutate(doc, nodes, names, label)(change))
  def seal(): Unit = doc.sealHistory()
  def revert(property: Property[Node, Any]): Unit = Inspection.revert(doc, nodes, property)
  def rename(name: String): Either[String, Unit] = nodes.headOption.toRight("Nothing selected").flatMap(SceneEdits.rename(doc, _, name))
}

final class LiveTarget(node: Node, val registry: NodeRegistry, val resources: ResourceLoader) extends InspectorTarget {
  def nodes: Seq[Node] = Seq(node)
  def set(property: Property[Node, Any], value: Any, mergeable: Boolean): Unit = property.set(node, value)
  def setEach(property: Property[Node, Any], valueFor: Node => Either[String, Any], mergeable: Boolean): Either[String, Unit] =
    valueFor(node).map(property.set(node, _))
  def mutate(names: Seq[String], label: String)(change: Node => Unit): Either[String, Unit] = Right(change(node))
  def seal(): Unit = ()
  def revert(property: Property[Node, Any]): Unit =
    Inspection.defaultValue(registry, node, property).foreach(property.set(node, _))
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
        // The fields are those of these nodes: a value typed for one node is
        // not given to the next one shown.
        gui.withId(t.nodes.map(System.identityHashCode).hashCode)(inspect(ui, t))
    }
  }

  private def inspect(ui: EditorUi, t: InspectorTarget): Unit = {
        val gui = ui.gui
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
          if(ui.remote) gui.paragraph("Remote: edits change the running game only", gui.theme.colors.warning)
        }
        gui.scrollArea("inspector") {
          gui.padded(gui.theme.metrics.spacing)(sections(ui, t))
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
    val all = Inspection.sections(t.registry, t.nodes)
    // Every grid sizes its labels to the widest of all: the columns line up.
    val labels = all.flatMap(_.groups.flatMap(_._2)).map(p => Inspection.label(p.name)).distinct
    all.foreach { section =>
      gui.withId(section.className) {
        if(gui.header(SceneEdits.shortName(section.className))) {
          section.groups.foreach { (category, properties) =>
            category.foreach(name => gui.category(name))
            gui.propertyGrid(s"grid ${category.getOrElse("")}", labels = labels) { g =>
              properties.foreach { p =>
                if(p.name == "anchorLeft") anchorsPreset(ui, t, g)
                val changed = !t.nodes.forall(n => Inspection.isDefault(t.registry, n, p))
                g.property(Inspection.label(p.name), s"${p.name}: ${describe(p.kind)}", if(changed) gui.theme.colors.text else null) {
                  gui.row(Size.Flex(), Size.Px(24)) {
                    editor(ui, t, p, p.kind)
                    val _ = ui.propertyBoxes.getOrElseUpdate(p.name, gui.lastItem.box)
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

  /** The presets of Godot's "Anchors Preset", "Custom" first. */
  val AnchorPresets: Vector[String] = "Custom" +: LayoutPreset.values.toVector.map(p => Inspection.label(p.toString))

  // The anchors of each preset, as a control set to it has them.
  private lazy val presetAnchors: Vector[(Float, Float, Float, Float)] = LayoutPreset.values.toVector.map { p =>
    val c = new Control
    c.setAnchorsPreset(p, keepOffsets = true)
    (c.anchorLeft, c.anchorTop, c.anchorRight, c.anchorBottom)
  }

  // Godot's "Anchors Preset" of a control: anchors and offsets set together
  // (set_anchors_and_offsets_preset), one step for every control selected.
  private def anchorsPreset(ui: EditorUi, t: InspectorTarget, g: PropertyGrid): Unit = {
    val gui = ui.gui
    val controls = t.nodes.collect { case c: Control => c }
    if(controls.size == t.nodes.size && controls.nonEmpty) {
      val first = controls.head
      val anchors = (first.anchorLeft, first.anchorTop, first.anchorRight, first.anchorBottom)
      val current = presetAnchors.indexWhere(_ == anchors) + 1
      g.property("Anchors Preset", "Where the control is anchored in its parent") {
        val now = gui.dropdown("anchors preset", current, AnchorPresets)
        ui.propertyBoxes("anchorsPreset") = gui.lastItem.box
        if(now != current && now > 0) {
          val preset = LayoutPreset.fromOrdinal(now - 1)
          ui.report(t.mutate(Nil, s"Anchors Preset ${AnchorPresets(now)}") {
            case c: Control => c.setAnchorsAndOffsetsPreset(preset)
            case _ => ()
          })
        }
      }
    }
  }

  /** Whether a property holds Godot's size flags of a control, edited as
    * flags.
    */
  def isSizeFlags(p: Property[Node, Any]): Boolean = p.name == "sizeFlagsHorizontal" || p.name == "sizeFlagsVertical"

  /** The flags of [[isSizeFlags]], with their bits, as Godot lists them. */
  val SizeFlags: Vector[(String, Int)] =
    Vector("Fill" -> Control.SizeFill, "Expand" -> Control.SizeExpand, "Shrink Center" -> Control.SizeShrinkCenter,
      "Shrink End" -> Control.SizeShrinkEnd)

  /** Whether a property is an angle, shown in degrees: rotation and skew. */
  def isAngle(p: Property[Node, Any]): Boolean =
    p.kind match {
      case PropertyKind.Number(_, _, _) => p.name == "rotation" || p.name == "skew" || p.name.endsWith("Rotation")
      case _ => false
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

      case PropertyKind.Integer(_, _, _) if isSizeFlags(p) =>
        // Flags, one box each, as Godot's.
        val value = number(json).toInt
        SizeFlags.foreach { (label, bit) =>
          val on = (value & bit) != 0
          if(gui.checkbox(s"$label##$bit", on) != on) ui.report(t.setJson(p, Json.Num(if(on) value & ~bit else value | bit)))
        }

      case PropertyKind.Integer(min, max, step) =>
        val value = number(json)
        val lo = min.map(_.toDouble.max(Int.MinValue.toDouble).toInt).getOrElse(Int.MinValue)
        val hi = max.map(_.toDouble.min(Int.MaxValue.toDouble).toInt).getOrElse(Int.MaxValue)
        val now = gui.intField("value", value.toInt, step.map(_.toInt).getOrElse(1), lo, hi)
        if(now.toDouble != value) ui.report(t.setJson(p, Json.Num(now), mergeable = true))
        sealIfDone(ui, t)

      case PropertyKind.Number(_, _, _) if isAngle(p) =>
        // An angle in degrees, as Godot shows rotation and skew; kept in
        // radians.
        val radians = number(json)
        val degrees = math.toDegrees(radians).toFloat
        val now = gui.floatField("value", degrees, 0.1f, suffix = "°")
        if(now != degrees) ui.report(t.setJson(p, Json.Num(math.toRadians(now.toDouble)), mergeable = true))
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
        // On two rows when the column is narrow, so that values are not cut.
        val stacked = gui.remaining.width < 100f * gui.theme.scale
        val now = gui.vec2Field("value", value, step = 0.01f, stacked = stacked)
        if(now != value) {
          if(t.nodes.size == 1) ui.report(t.setJson(p, Json.arr(Json.Num(now.x.toDouble), Json.Num(now.y.toDouble)), mergeable = true))
          else {
            // Several nodes: the component edited, each keeping its other one.
            if(now.x != value.x) ui.report(t.setComponent(p, 0, now.x.toDouble, mergeable = true))
            if(now.y != value.y) ui.report(t.setComponent(p, 1, now.y.toDouble, mergeable = true))
          }
        }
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
          ui.pickNodeBox = gui.lastItem.box
          // Godot's "Select a Node": the tree of the scene.
          gui.popup("pick node", minWidth = 260f) {
            ui.current.filter(_ => !ui.remote).flatMap(d => d.root.map(d -> _)).foreach { (doc, root) =>
              val top = gui.remaining
              val rowHeight = gui.theme.metrics.treeRowHeight
              ui.pickRows.clear()
              val tree = gui.tree[Node]("nodes", height = 220f, multiSelect = false, renameOnDoubleClick = false, draggable = false) { tv =>
                def walk(n: Node, depth: Int): Unit = {
                  val kids = n.children.filter(c => doc.isOwned(c) || doc.isInsideInstance(c))
                  ui.pickRows(n) = Box(top.x, top.y + ui.pickRows.size * rowHeight, top.width, rowHeight)
                  if(tv.row(n, n.name, depth, hasChildren = kids.nonEmpty, defaultOpen = depth < 2, icon = SceneDock.iconFor(doc.registry, n)))
                    kids.foreach(walk(_, depth + 1))
                }
                walk(root, 0)
              }
              (if(tree.selectionChanged) tree.selection.headOption else None).foreach { n =>
                ui.report(t.setJson(p, Json.Str(node.getPathTo(n))))
                gui.closePopup()
              }
            }
          }
        }

      case PropertyKind.Resource(_) | PropertyKind.Optional(PropertyKind.Resource(_)) =>
        // Godot's resource picker: the name of the file, a menu of the files
        // of its kind (Quick Load) and Clear, and files dropped on it.
        val path = Inspection.resourcePath(node, p)
        val (kind, optional) = Inspection.resourceKind(p.kind).getOrElse(("", false))
        val shown = if(path.isEmpty) "<empty>" else sgl.editor.project.ProjectFiles.nameOf(path)
        if(gui.button(s"$shown##value")) gui.openPopup("resource menu")
        val field = gui.lastItem.box
        gui.tooltip(if(path.isEmpty) s"$kind: drop a file here, or pick one" else s"$kind: $path")
        gui.acceptDrop(field).foreach { payload =>
          FileSystemDock.droppedPaths(payload).headOption.foreach(f => ui.report(resource(t, p, f)))
        }
        if(gui.dragHovers(field)) gui.drawFrame(field, gui.theme.colors.accent)
        gui.popupMenu("resource menu") { menu =>
          val files = ui.fileList.filter(f => sgl.editor.project.ProjectFiles.resourceKind(f).contains(kind))
          menu.submenu("Quick Load", enabled = files.nonEmpty) { q =>
            files.foreach(f => if(q.item(f, checked = Some(f == path))) ui.report(resource(t, p, f)))
          }
          if(menu.item("Clear", enabled = path.nonEmpty && optional)) ui.report(resource(t, p, ""))
          if(menu.item("Show in FileSystem", enabled = path.nonEmpty)) ui.revealFile = Some(path)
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

      case PropertyKind.Optional(of) =>
        // A value that can be null: its editor, and a button back to null.
        gui.row(Size.Flex(), Size.Px(22)) {
          editor(ui, t, p, of)
          ui.propertyBoxes(p.name) = gui.lastItem.box
          if(gui.toolButton(Icon.Close, "##null")) ui.report(t.setJson(p, Json.Null))
          gui.tooltip("Clear: back to <null>")
          ui.propertyBoxes(p.name + ":null") = gui.lastItem.box
        }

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
