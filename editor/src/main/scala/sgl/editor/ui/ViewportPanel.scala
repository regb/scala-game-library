package sgl.editor.ui

import sgl.Input.{Keys, MouseButtons}
import sgl.editor.gui._
import sgl.editor.model._
import sgl.editor.project.ProjectFiles
import sgl.engine.scenetree._
import sgl.geometry.Vec2
import sgl.render.{Color, Painter2D}

/** What the 2D viewport is doing with the mouse, from a press to its
  * release.
  */
final class ViewportState {
  var drag: Option[TransformDrag] = None
  var rubberStart: Option[Vec2] = None
  var rubberEnd: Vec2 = Vec2(0, 0)
  var panning = false
  var spaceHeld = false
  var mouse: Vec2 = Vec2(-1, -1)
  var hovered = false
  /** A click on a node selects it on release if the mouse did not move. */
  var pressAt: Vec2 = Vec2(0, 0)
}

/** Godot's 2D editor: the toolbar of tools, and the viewport where the
  * scene is drawn, selected, moved, rotated and scaled.
  *
  * The host draws the scene into a texture with [[paint]], before the
  * interface is painted: grid, scene, outline of the game's viewport,
  * selection and gizmo.
  */
object ViewportPanel {

  /** The length of the arms of the gizmo, in pixels. */
  val GizmoLength = 60f
  private val GizmoGrab = 7f

  object Colors {
    val Background = Color(0.302f, 0.302f, 0.302f)
    val GridMinor = Color(1f, 1f, 1f, 0.05f)
    val GridMajor = Color(1f, 1f, 1f, 0.12f)
    val AxisX = Color(0.96f, 0.33f, 0.37f, 0.8f)
    val AxisY = Color(0.53f, 0.84f, 0.01f, 0.8f)
    val ViewportOutline = Color(0.55f, 0.5f, 1f, 0.9f)
    val Selection = Color(1f, 0.6f, 0.25f, 1f)
    val Rubber = Color(0.44f, 0.73f, 0.98f, 0.25f)
    val RubberEdge = Color(0.44f, 0.73f, 0.98f, 0.9f)
    val Gizmo = Color(0.95f, 0.95f, 0.95f, 0.9f)
    val CameraFrame = Color(0.78f, 0.62f, 1f, 0.75f)
  }

  def draw(ui: EditorUi, doc: SceneDocument): Unit = {
    val gui = ui.gui
    toolbar(ui, doc)
    val area = gui.viewport("edit", ui.host.editTexture, background = Colors.Background)
    ui.editBox = area.bounds
    ui.frameFirstTime(doc, Vec2(area.width, area.height))
    val st = ui.viewport
    st.hovered = area.hovered
    st.mouse = area.mouse
    area.events.foreach(handle(ui, doc, _))
    area.drop.foreach(payload => dropFiles(ui, doc, FileSystemDock.droppedPaths(payload), ui.camera(doc).toWorld(area.mouse)))
  }

  /** Files dropped at a point of the canvas: scenes instanced, images made
    * Sprite2D, as children of the selected node (the root if none), as
    * Godot does.
    */
  def dropFiles(ui: EditorUi, doc: SceneDocument, paths: Seq[String], at: Vec2): Unit = {
    val parent = doc.selection.headOption.filter(_ => doc.selection.size == 1)
    paths.foreach { path =>
      if(ProjectFiles.isScene(path)) ui.report(SceneEdits.instanceScene(doc, path, parent, Some(at)))
      else if(ProjectFiles.isImage(path)) ui.report(SceneEdits.addSprite(doc, path, at, parent))
      else ui.warn(s"$path cannot be dropped in the scene")
    }
  }

  private def toolbar(ui: EditorUi, doc: SceneDocument): Unit = {
    val gui = ui.gui
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      Tool2D.values.foreach { t =>
        val icon = t match {
          case Tool2D.Select => Icon.ToolSelect
          case Tool2D.Move => Icon.ToolMove
          case Tool2D.Rotate => Icon.ToolRotate
          case Tool2D.Scale => Icon.ToolScale
        }
        if(gui.toolButton(icon, s"##tool ${t.toString}", ui.tool == t, true)) ui.tool = t
        gui.tooltip(s"${t.toString} Mode (${t.key})")
      }
      gui.separator()
      ui.snap = gui.toggleButton(Icon.Snap, "##snap", ui.snap, true)
      gui.tooltip(s"Use Grid Snap, ${ui.gridStep.toInt} px")
      ui.showGrid = gui.toggleButton(Icon.Grid, "##grid", ui.showGrid, true)
      gui.tooltip("Show Grid")
      gui.separator()
      val camera = ui.camera(doc)
      if(gui.toolButton("-##zoom")) camera.zoomAt(center(ui), 1f / 1.25f)
      if(gui.toolButton(f"${camera.zoom * 100}%.0f%%")) camera.zoomAt(center(ui), 1f / camera.zoom)
      gui.tooltip("Zoom to 100%")
      if(gui.toolButton("+##zoom")) camera.zoomAt(center(ui), 1.25f)
      if(gui.toolButton("Frame")) frameSelection(ui, doc)
      gui.tooltip("Frame Selection (F)")
    }
  }

  private def center(ui: EditorUi): Vec2 = Vec2(ui.editBox.width / 2f, ui.editBox.height / 2f)

  def frameSelection(ui: EditorUi, doc: SceneDocument): Unit = {
    val size = Vec2(ui.editBox.width, ui.editBox.height)
    val camera = ui.camera(doc)
    Picking.bounds(doc.selection, ui.model.viewportSize) match {
      // A point: centered, at the zoom it has.
      case Some(r) if r.width < 1f && r.height < 1f =>
        camera.pan = Vec2(size.x / 2f - r.center.x * camera.zoom, size.y / 2f - r.center.y * camera.zoom)
      case Some(r) => camera.frame(r.grow(8f / camera.zoom.max(0.01f)), size)
      case None => camera.frame(Rect2(Vec2(0, 0), ui.model.viewportSize), size)
    }
  }

  /** The part of the gizmo under a point of the viewport, if any. */
  def handleAt(ui: EditorUi, doc: SceneDocument, local: Vec2): Option[Handle] = {
    val nodes = doc.selection
    Picking.pivot(nodes).flatMap { pivotWorld =>
      val p = ui.camera(doc).toScreen(pivotWorld)
      val d = local - p
      def nearSegment(axis: Vec2): Boolean = {
        val along = d.x * axis.x + d.y * axis.y
        val across = math.abs(d.x * axis.y - d.y * axis.x)
        along > GizmoGrab && along < GizmoLength + GizmoGrab && across < GizmoGrab
      }
      ui.tool match {
        case Tool2D.Move =>
          if(math.abs(d.x) <= GizmoGrab && math.abs(d.y) <= GizmoGrab) Some(Handle.FreeMove)
          else if(nearSegment(Vec2(1, 0))) Some(Handle.MoveX)
          else if(nearSegment(Vec2(0, 1))) Some(Handle.MoveY)
          else None
        case Tool2D.Scale =>
          val angle = nodes.collectFirst { case n: Node2D => n.globalRotation }.getOrElse(0f)
          val ax = Vec2(math.cos(angle.toDouble).toFloat, math.sin(angle.toDouble).toFloat)
          val ay = Vec2(-ax.y, ax.x)
          if(math.abs(d.x) <= GizmoGrab && math.abs(d.y) <= GizmoGrab) Some(Handle.ScaleBoth)
          else if(nearSegment(ax)) Some(Handle.ScaleX)
          else if(nearSegment(ay)) Some(Handle.ScaleY)
          else None
        case Tool2D.Rotate => Some(Handle.Rotate)
        case Tool2D.Select => None
      }
    }
  }

  private def startDrag(ui: EditorUi, doc: SceneDocument, handle: Handle, at: Vec2): Unit = {
    val nodes = doc.selection
    Picking.pivot(nodes).foreach { pivot =>
      val drag = new TransformDrag(doc, handle, nodes, pivot, ui.camera(doc).toWorld(at))
      if(!drag.isEmpty) ui.viewport.drag = Some(drag)
    }
  }

  private def handle(ui: EditorUi, doc: SceneDocument, event: GuiEvent): Unit = {
    val st = ui.viewport
    val camera = ui.camera(doc)
    val gui = ui.gui
    event match {
      case GuiEvent.MouseButton(MouseButtons.Middle, pressed, _) => st.panning = pressed
      case GuiEvent.MouseButton(MouseButtons.Left, true, _) if st.spaceHeld => st.panning = true
      case GuiEvent.MouseButton(MouseButtons.Left, true, p) =>
        st.pressAt = p
        val world = camera.toWorld(p)
        handleAt(ui, doc, p) match {
          case Some(h) if doc.selection.nonEmpty => startDrag(ui, doc, h, p)
          case _ =>
            val hits = Picking.nodesAt(doc, world, Picking.MarkerSize / 2f / camera.zoom)
            val sel = doc.selection
            if(gui.shiftHeld) {
              hits.headOption.foreach(h => doc.select(if(sel.exists(_ eq h)) sel.filterNot(_ eq h) else sel :+ h))
              if(hits.isEmpty) { st.rubberStart = Some(p); st.rubberEnd = p }
            } else if(gui.altHeld && hits.nonEmpty) {
              // Alt+click goes through the nodes under the mouse, one per click.
              val at = sel.headOption.map(s => hits.indexWhere(_ eq s)).getOrElse(-1)
              doc.selectOnly(hits((at + 1) % hits.size))
            } else hits.headOption match {
              case Some(h) =>
                if(!sel.exists(_ eq h)) doc.selectOnly(h)
                if(ui.tool == Tool2D.Select || ui.tool == Tool2D.Move) startDrag(ui, doc, Handle.FreeMove, p)
              case None =>
                doc.clearSelection()
                st.rubberStart = Some(p)
                st.rubberEnd = p
            }
        }
      case GuiEvent.MouseMotion(p, relative) =>
        if(st.panning) camera.pan = camera.pan + relative
        st.drag.foreach(_.update(camera.toWorld(p), if(ui.snap) ui.gridStep else 0f))
        if(st.rubberStart.isDefined) st.rubberEnd = p
      case GuiEvent.MouseButton(MouseButtons.Left, false, p) =>
        st.panning = false
        st.drag.foreach { d =>
          d.update(camera.toWorld(p), if(ui.snap) ui.gridStep else 0f)
          d.finish()
        }
        st.drag = None
        st.rubberStart.foreach { start =>
          val a = camera.toWorld(start)
          val b = camera.toWorld(p)
          val found = Picking.nodesIn(doc, Rect2(a, b - a))
          if((p - start).norm > 3f) doc.select(if(gui.shiftHeld) doc.selection ++ found else found)
        }
        st.rubberStart = None
      case GuiEvent.MouseButton(MouseButtons.Right, true, _) =>
        // A right click cancels a drag, as in Godot.
        st.drag.foreach(_.cancel())
        st.drag = None
      case GuiEvent.Scroll(delta, _, p) =>
        if(delta.y != 0f) camera.zoomAt(p, if(delta.y < 0f) 1.1f else 1f / 1.1f)
      case GuiEvent.Key(Keys.Space, pressed, _) => st.spaceHeld = pressed
      case GuiEvent.Key(Keys.C, true, false) if gui.modifiers == Modifiers.Ctrl => ui.copyNodes(doc)
      case GuiEvent.Key(Keys.X, true, false) if gui.modifiers == Modifiers.Ctrl => ui.cutNodes(doc)
      case GuiEvent.Key(Keys.V, true, false) if gui.modifiers == Modifiers.Ctrl => ui.pasteNodes(doc)
      case GuiEvent.Key(key, true, echo) if gui.modifiers == 0 || gui.modifiers == Modifiers.Shift =>
        val by = if(gui.shiftHeld) ui.gridStep else 1f
        key match {
          case Keys.Q if !echo => ui.tool = Tool2D.Select
          case Keys.W if !echo => ui.tool = Tool2D.Move
          case Keys.E if !echo => ui.tool = Tool2D.Rotate
          case Keys.S if !echo => ui.tool = Tool2D.Scale
          case Keys.F if !echo => frameSelection(ui, doc)
          case Keys.Escape =>
            st.drag.foreach(_.cancel())
            st.drag = None
          case Keys.Left => Nudge(doc, doc.selection, Vec2(-by, 0))
          case Keys.Right => Nudge(doc, doc.selection, Vec2(by, 0))
          case Keys.Up => Nudge(doc, doc.selection, Vec2(0, -by))
          case Keys.Down => Nudge(doc, doc.selection, Vec2(0, by))
          case _ => ()
        }
      case _ => ()
    }
  }

  // ---------------------------------------------------------------------------
  // Painting, into the texture of the viewport.

  /** Draws the viewport of `doc`, `size` pixels, with `painter` in pixels. */
  def paint(ui: EditorUi, doc: SceneDocument, painter: Painter2D, size: Vec2): Unit = {
    val camera = ui.camera(doc)
    if(ui.showGrid) grid(ui, camera, painter, size)
    // The scene: the canvas and the canvas layers alike through the camera,
    // as Godot's editor shows them.
    CanvasDrawer.draw(doc.tree, painter, camera.transform, Some(Transform2D.Identity))
    val origin = camera.toScreen(Vec2(0, 0))
    val end = camera.toScreen(ui.model.viewportSize)
    outline(painter, Vector(origin, Vec2(end.x, origin.y), end, Vec2(origin.x, end.y)), Colors.ViewportOutline, 1.5f)
    cameras(ui, doc, camera, painter)
    selection(ui, doc, camera, painter)
    val st = ui.viewport
    st.rubberStart.foreach { a =>
      val b = st.rubberEnd
      painter.rect(a.x.min(b.x), a.y.min(b.y), math.abs(b.x - a.x), math.abs(b.y - a.y), Colors.Rubber)
      outline(painter, Vector(a, Vec2(b.x, a.y), b, Vec2(a.x, b.y)), Colors.RubberEdge, 1f)
    }
  }

  private def outline(painter: Painter2D, points: Vector[Vec2], color: Color, width: Float): Unit =
    points.indices.foreach { i =>
      val a = points(i)
      val b = points((i + 1) % points.size)
      painter.line(a.x, a.y, b.x, b.y, width, color)
    }

  private def grid(ui: EditorUi, camera: ViewCamera, painter: Painter2D, size: Vec2): Unit = {
    val w0 = camera.toWorld(Vec2(0, 0))
    val w1 = camera.toWorld(size)
    def lines(step: Float, color: Color): Unit = {
      val px = step * camera.zoom
      if(px >= 6f) {
        var x = math.floor(w0.x / step).toFloat * step
        while(x <= w1.x) {
          val sx = camera.toScreen(Vec2(x, 0)).x
          painter.rect(sx, 0f, 1f, size.y, color)
          x += step
        }
        var y = math.floor(w0.y / step).toFloat * step
        while(y <= w1.y) {
          val sy = camera.toScreen(Vec2(0, y)).y
          painter.rect(0f, sy, size.x, 1f, color)
          y += step
        }
      }
    }
    // Zoomed out, the grid takes bigger steps (by 8, as its major lines) so
    // that some lines always show.
    var minor = ui.gridStep
    while(minor * camera.zoom < 6f) minor *= 8f
    lines(minor, Colors.GridMinor)
    lines(minor * 8f, Colors.GridMajor)
    val o = camera.toScreen(Vec2(0, 0))
    painter.rect(0f, o.y - 0.5f, size.x, 1.5f, Colors.AxisX)
    painter.rect(o.x - 0.5f, 0f, 1.5f, size.y, Colors.AxisY)
  }

  // The frame of every camera of the scene, as Godot draws them.
  private def cameras(ui: EditorUi, doc: SceneDocument, camera: ViewCamera, painter: Painter2D): Unit =
    doc.root.foreach { root =>
      root.selfAndDescendants.foreach {
        case cam: Camera2D if cam.isVisibleInTree =>
          val points = Picking.cornersOf(cam, Picking.cameraFrame(cam, ui.model.viewportSize)).map(camera.toScreen)
          outline(painter, points, Colors.CameraFrame, 1.5f)
        case _ => ()
      }
    }

  private def selection(ui: EditorUi, doc: SceneDocument, camera: ViewCamera, painter: Painter2D): Unit = {
    val nodes = doc.selection
    nodes.foreach {
      case cam: Camera2D =>
        val points = Picking.cornersOf(cam, Picking.cameraFrame(cam, ui.model.viewportSize)).map(camera.toScreen)
        outline(painter, points, Colors.Selection, 2f)
        marker(painter, camera.toScreen(Picking.itemToCanvas(cam).origin))
      case item: CanvasItem =>
        Picking.corners(item) match {
          case Some(points) => outline(painter, points.map(camera.toScreen), Colors.Selection, 2f)
          case None => marker(painter, camera.toScreen(Picking.itemToCanvas(item).origin))
        }
      case _ => ()
    }
    Picking.pivot(nodes).foreach { pivotWorld =>
      val p = camera.toScreen(pivotWorld)
      val l = GizmoLength
      def arrow(dir: Vec2, color: Color, head: Boolean): Unit = {
        val e = p + dir * l
        painter.line(p.x + dir.x * GizmoGrab, p.y + dir.y * GizmoGrab, e.x, e.y, 2f, color)
        if(head) {
          val n = Vec2(-dir.y, dir.x)
          painter.triangle(e + dir * 10f, e + n * 5f, e - n * 5f, color)
        } else painter.rect(e.x - 5f, e.y - 5f, 10f, 10f, color)
      }
      ui.tool match {
        case Tool2D.Move =>
          arrow(Vec2(1, 0), Colors.AxisX.withAlpha(1f), head = true)
          arrow(Vec2(0, 1), Colors.AxisY.withAlpha(1f), head = true)
          painter.rect(p.x - 5f, p.y - 5f, 10f, 10f, Colors.Gizmo.withAlpha(0.6f))
        case Tool2D.Scale =>
          val angle = nodes.collectFirst { case n: Node2D => n.globalRotation }.getOrElse(0f)
          val ax = Vec2(math.cos(angle.toDouble).toFloat, math.sin(angle.toDouble).toFloat)
          arrow(ax, Colors.AxisX.withAlpha(1f), head = false)
          arrow(Vec2(-ax.y, ax.x), Colors.AxisY.withAlpha(1f), head = false)
          painter.rect(p.x - 5f, p.y - 5f, 10f, 10f, Colors.Gizmo.withAlpha(0.6f))
        case Tool2D.Rotate =>
          // Godot has no circle: the pivot, and a drag anywhere rotates.
          painter.line(p.x - 8f, p.y, p.x + 8f, p.y, 2f, Colors.Gizmo)
          painter.line(p.x, p.y - 8f, p.x, p.y + 8f, 2f, Colors.Gizmo)
          painter.rect(p.x - 2f, p.y - 2f, 4f, 4f, Colors.Selection)
        case Tool2D.Select => ()
      }
    }
  }

  // An item without bounds, selected: a square of the size of an icon
  // around its origin, which is also where it is picked.
  private def marker(painter: Painter2D, o: Vec2): Unit = {
    val h = Picking.MarkerSize / 2f
    outline(painter, Vector(Vec2(o.x - h, o.y - h), Vec2(o.x + h, o.y - h), Vec2(o.x + h, o.y + h), Vec2(o.x - h, o.y + h)),
      Colors.Selection, 2f)
    painter.rect(o.x - 1.5f, o.y - 1.5f, 3f, 3f, Colors.Selection)
  }
}
