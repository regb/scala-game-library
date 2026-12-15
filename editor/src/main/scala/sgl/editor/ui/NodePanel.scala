package sgl.editor.ui

import sgl.editor.gui._
import sgl.editor.model._
import sgl.engine.scenetree._

/** Godot's Node dock: the Signals tab, the signals of the selected node by
  * class (the most derived first) with their connections under them, and the
  * Groups tab.
  */
object NodePanel {

  /** A row of the Signals tree. */
  enum Row {
    case ClassHeader(name: String)
    case SignalRow(name: String)
    case ConnectionRow(signal: String, connection: SlotConnection)
  }

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val m = gui.theme.metrics
    // The two tabs of the dock, as Godot's toggle buttons.
    gui.horizontal() {
      gui.space(m.padding)
      if(gui.toolButton(Icon.Signal, "Signals", ui.nodeTab == 0, true)) ui.nodeTab = 0
      if(gui.toolButton(Icon.Node, "Groups", ui.nodeTab == 1, true)) ui.nodeTab = 1
    }
    ui.current.filter(_ => !ui.remote) match {
      case Some(doc) if doc.selection.size == 1 =>
        val node = doc.selection.head
        if(ui.nodeTab == 0) signals(ui, doc, node) else groups(ui, doc, node)
      case _ =>
        gui.padded(m.padding)(gui.paragraph("Select a single node to edit its signals and groups.", gui.theme.colors.textDim))
    }
  }

  /** The rows of the Signals tab: the classes of the node, most derived
    * first, each with its own signals and their saved connections.
    */
  def rows(doc: SceneDocument, node: Node): Vector[(Row, Int)] = {
    val connections = Connections.of(doc, node)
    doc.typeOf(node).toVector.flatMap(_.ancestry).flatMap { cls =>
      val own = cls.ownSignals
      if(own.isEmpty) Vector.empty
      else (Row.ClassHeader(cls.name), 0) +: own.flatMap { info =>
        (Row.SignalRow(info.name), 1) +: connections.filter(_._1.name == info.name).flatMap((i, c) => Connections.describe(i, c))
          .map(sc => (Row.ConnectionRow(info.name, sc), 2))
      }
    }
  }

  private def signals(ui: EditorUi, doc: SceneDocument, node: Node): Unit = {
    val gui = ui.gui
    val c = gui.theme.colors
    val infos = doc.typeOf(node).map(_.signals.map(i => i.name -> i).toMap).getOrElse(Map.empty)
    val all = rows(doc, node)
    val footer = gui.theme.metrics.rowHeight + gui.theme.metrics.spacing * 3
    val tree = gui.tree[Row]("signals", height = (gui.remaining.height - footer).max(60f), multiSelect = false,
        renameOnDoubleClick = false, draggable = false) { t =>
      // Rows under a closed one are not declared.
      var closedBelow = Int.MaxValue
      all.foreach { (row, depth) =>
        if(depth <= closedBelow) {
          closedBelow = Int.MaxValue
          val hasChildren = all.indexWhere(_._1 == row) match {
            case i if i + 1 < all.size => all(i + 1)._2 > depth
            case _ => false
          }
          val open = row match {
            case Row.ClassHeader(name) =>
              t.row(row, SceneEdits.shortName(name), depth, hasChildren, defaultOpen = true, color = c.textDim, icon = Icon.forClass(SceneEdits.shortName(name)))
            case Row.SignalRow(name) =>
              val info = infos.get(name)
              val label = info.map(i => if(i.argType == "Unit") s"$name()" else s"$name(${i.argType})").getOrElse(name)
              t.row(row, label, depth, hasChildren, defaultOpen = true, icon = Icon.Signal)
            case Row.ConnectionRow(_, sc) =>
              val foreign = doc.isForeignConnection(sc)
              val flags = Seq(Option.when(sc.deferred)("deferred"), Option.when(sc.oneShot)("one-shot")).flatten
              val label = s"${sc.to.name} :: ${sc.slot}()${if(flags.isEmpty) "" else flags.mkString(" (", ", ", ")")}"
              val open = t.row(row, label, depth, color = if(foreign) c.textDim else c.success, icon = Icon.Link)
              if(foreign) { val _ = t.button("", s"Made by ${doc.outermostInstance(sc.from).map(_.sceneFilePath).getOrElse("another scene")}: it cannot be disconnected here", icon = Icon.Lock) }
              open
          }
          if(!open) closedBelow = depth
        }
      }
    }
    val selected = tree.selection.headOption
    // Double click on a signal: Connect, as in Godot. On a connection: the
    // source of its slot, as Godot opens the method in the script.
    tree.activated.foreach {
      case Row.SignalRow(name) => ui.wantConnect = Some((node, name))
      case Row.ConnectionRow(_, sc) =>
        ui.slotSource(sc.to, sc.slot) match {
          case Some(location) => ui.openScript(location)
          case None => ui.warn(s"The slot ${sc.slot} of ${sc.to.name} has no recorded source")
        }
      case _ => ()
    }
    gui.horizontal() {
      gui.space(gui.theme.metrics.padding)
      selected match {
        case Some(Row.ConnectionRow(_, sc)) =>
          val foreign = doc.isForeignConnection(sc)
          if(gui.button("Disconnect", enabled = !foreign)) ui.report(SceneEdits.disconnect(doc, sc))
          if(foreign) gui.tooltip("Made by an instanced scene: open it to disconnect")
        case Some(Row.SignalRow(name)) =>
          if(gui.button("Connect...")) ui.wantConnect = Some((node, name))
        case _ =>
          val _ = gui.button("Connect...", enabled = false)
          gui.tooltip("Select a signal to connect it")
      }
    }
  }

  private def groups(ui: EditorUi, doc: SceneDocument, node: Node): Unit = {
    val gui = ui.gui
    gui.padded(gui.theme.metrics.spacing) {
      gui.row(Size.Flex(), Size.Px(60)) {
        ui.groupName = gui.textField("group", ui.groupName, hint = "Group name")
        val submitted = gui.lastItem.committed
        if((gui.button("Add") || submitted) && ui.groupName.trim.nonEmpty) {
          ui.report(SceneEdits.addToGroup(doc, node, ui.groupName))
          ui.groupName = ""
        }
      }
      val removed = scala.collection.mutable.ArrayBuffer.empty[String]
      val _ = gui.tree[String]("groups", multiSelect = false, renameOnDoubleClick = false, draggable = false) { t =>
        node.groups.foreach { g =>
          val saved = node.persistentGroups.contains(g)
          val _ = t.row(g, if(saved) g else s"$g (not saved)", 0, icon = Icon.Node)
          if(t.button("", s"Remove from $g", icon = Icon.Remove)) removed += g
        }
      }
      removed.foreach(g => ui.report(SceneEdits.removeFromGroup(doc, node, g)))
    }
  }
}
