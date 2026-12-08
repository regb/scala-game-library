package sgl.editor.ui

import sgl.editor.model._

/** Godot's Node dock: the signals of the selected node with their
  * connections, and its groups.
  */
object NodePanel {

  def draw(ui: EditorUi): Unit = {
    val gui = ui.gui
    val m = gui.theme.metrics
    ui.current.filter(_ => !ui.remote) match {
      case Some(doc) if doc.selection.size == 1 =>
        val node = doc.selection.head
        gui.scrollArea("node dock") {
          gui.padded(m.spacing) {
            if(gui.header("Signals")) {
              val connections = Connections.of(doc, node)
              doc.typeOf(node).foreach(_.signals.foreach { info =>
                gui.withId(info.name) {
                  gui.row(sgl.editor.gui.Size.Flex(), sgl.editor.gui.Size.Px(80)) {
                    gui.label(if(info.argType == "Unit") s"${info.name}()" else s"${info.name}(${info.argType})")
                    if(gui.button("Connect...")) ui.wantConnect = Some((node, info.name))
                  }
                  connections.filter(_._1.name == info.name).zipWithIndex.foreach { case ((i, c), index) =>
                    Connections.describe(i, c).foreach { sc =>
                      gui.withId(index) {
                        gui.row(sgl.editor.gui.Size.Flex(), sgl.editor.gui.Size.Px(80)) {
                          gui.statusText(s"   -> ${doc.pathOf(sc.to)} :: ${sc.slot}()", gui.theme.colors.success)
                          if(gui.button("Disconnect")) ui.report(SceneEdits.disconnect(doc, sc))
                        }
                      }
                    }
                  }
                }
              })
            }
            if(gui.header("Groups")) {
              gui.row(sgl.editor.gui.Size.Flex(), sgl.editor.gui.Size.Px(60)) {
                ui.groupName = gui.textField("group", ui.groupName, hint = "Group name")
                val submitted = gui.lastItem.committed
                if((gui.button("Add") || submitted) && ui.groupName.trim.nonEmpty) {
                  ui.report(SceneEdits.addToGroup(doc, node, ui.groupName))
                  ui.groupName = ""
                }
              }
              node.groups.foreach { g =>
                gui.withId(g) {
                  gui.row(sgl.editor.gui.Size.Flex(), sgl.editor.gui.Size.Px(60)) {
                    val saved = node.persistentGroups.contains(g)
                    gui.label(if(saved) g else s"$g (not saved)")
                    if(gui.button("Remove")) ui.report(SceneEdits.removeFromGroup(doc, node, g))
                  }
                }
              }
            }
          }
        }
      case _ =>
        gui.padded(m.padding)(gui.statusText("Select a single node to edit its signals and groups."))
    }
  }
}
