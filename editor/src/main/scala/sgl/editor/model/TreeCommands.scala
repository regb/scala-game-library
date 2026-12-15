package sgl.editor.model

import sgl.engine.scenetree._

/** The saved connections of every signal of some nodes, to be put back
  * exactly: in their order (which the scene file keeps), with their flags
  * and the scene that made them. Commands that replace nodes re-target
  * connections freely, and undo with this.
  */
private[model] final class ConnectionSnapshot(doc: SceneDocument, nodes: Iterable[Node]) {
  private final case class Made(target: Node, slot: String, origin: Option[Node], oneShot: Boolean, deferred: Boolean)

  private val saved: Vector[(Node, String, Vector[Made])] = nodes.iterator.flatMap { n =>
    doc.typeOf(n).toVector.flatMap(_.signals).map { info =>
      (n, info.name, Connections.ofSignal(doc, n, info.name).flatMap(c => c.persist.map(p => Made(p.target, p.slot, p.origin, c.oneShot, c.deferred))))
    }
  }.toVector

  def restore(): Unit = saved.foreach { (node, signal, made) =>
    Connections.ofSignal(doc, node, signal).foreach(_.disconnect())
    made.foreach(m => doc.registry.connect(node, signal, m.target, m.slot, m.oneShot, m.origin, m.deferred))
  }
}

object ConnectionSnapshot {
  /** Of every node of the scene, those inside instances too. */
  private[model] def ofScene(doc: SceneDocument, more: Iterable[Node] = Nil): ConnectionSnapshot =
    new ConnectionSnapshot(doc, doc.root.toVector.flatMap(_.selfAndDescendants) ++ more)

  /** Re-targets the saved connections of the scene from `old` to `made`:
    * those `old` emits (if `made` has the signal) and those it receives (if
    * it has the slot). Returns those that could not follow.
    */
  private[model] def retarget(doc: SceneDocument, old: Node, made: Node): Vector[String] = {
    val lost = Vector.newBuilder[String]
    val madeType = doc.typeOf(made)
    // Emitted by the old node.
    doc.typeOf(old).toVector.flatMap(_.signals).foreach { info =>
      Connections.ofSignal(doc, old, info.name).foreach { c =>
        c.persist.foreach { p =>
          if(madeType.exists(_.signal(info.name).isDefined)) {
            val _ = doc.registry.connect(made, info.name, if(p.target eq old) made else p.target, p.slot, c.oneShot, p.origin, c.deferred)
          } else lost += s"${info.name} -> ${p.slot}"
        }
      }
    }
    // Received by the old node, from the nodes of the scene.
    doc.root.toVector.flatMap(_.selfAndDescendants).filterNot(_ eq old).foreach { emitter =>
      doc.typeOf(emitter).toVector.flatMap(_.signals).foreach { info =>
        Connections.ofSignal(doc, emitter, info.name).foreach { c =>
          c.persist.filter(_.target eq old).foreach { p =>
            c.disconnect()
            if(madeType.exists(_.slot(p.slot).isDefined)) {
              val _ = doc.registry.connect(emitter, info.name, made, p.slot, c.oneShot, p.origin, c.deferred)
            } else lost += s"${emitter.name}.${info.name} -> ${p.slot}"
          }
        }
      }
    }
    lost.result()
  }

  /** Disconnects what a node made by a command emits, before undo. */
  private[model] def dropAll(doc: SceneDocument, node: Node): Unit =
    doc.typeOf(node).toVector.flatMap(_.signals).foreach(info => Connections.ofSignal(doc, node, info.name).foreach(_.disconnect()))
}

/** Puts `made` in the place of `old`: its index, its name, its owner, the
  * saved connections. With `moveChildren`, the children of `old` move under
  * `made` (Change Type); else the subtree of `old` goes (Save Branch as
  * Scene, whose instance takes its place).
  */
final class ReplaceNode(doc: SceneDocument, val old: Node, val made: Node, label: String, moveChildren: Boolean) extends EditCommand {
  private var parent: Node | Null = null
  private var index = 0
  private var wasRoot = false
  private var owners: OwnerSnapshot | Null = null
  private var connections: ConnectionSnapshot | Null = null
  private var kids: Vector[Node] = Vector.empty
  private var oldName = ""
  /** What could not follow, from the last run. */
  var lost: Vector[String] = Vector.empty

  def name: String = label

  def run(): Unit = {
    owners = new OwnerSnapshot(old)
    connections = ConnectionSnapshot.ofScene(doc)
    oldName = old.name
    wasRoot = doc.root.exists(_ eq old)
    val sceneRoot = doc.root.get
    kids = if(moveChildren) old.children.toVector else Vector.empty
    kids.foreach { k => old.removeChild(k); made.addChild(k) }
    if(wasRoot) {
      doc.setRoot(Some(made))
      made.owner = None
      made.sceneFilePath = old.sceneFilePath
    } else {
      val p = old.getParent.nn
      parent = p
      index = old.index
      p.removeChild(old)
      p.addChild(made)
      p.moveChild(made, index.min(p.childCount - 1))
      made.owner = Some(sceneRoot)
    }
    made.name = oldName
    // What the old node owned (as the root), the new one does.
    val newRoot = doc.root.get
    kids.foreach(_.selfAndDescendants.foreach { n =>
      if(n.owner.isEmpty || n.owner.exists(_ eq old)) n.owner = Some(newRoot)
    })
    owners.nn.restore()
    kids.foreach(_.selfAndDescendants.foreach(n => if(n.owner.exists(_ eq old)) n.owner = Some(newRoot)))
    lost = ConnectionSnapshot.retarget(doc, old, made)
  }

  def undo(): Unit = {
    ConnectionSnapshot.dropAll(doc, made)
    kids.foreach { k => made.removeChild(k); old.addChild(k) }
    if(wasRoot) doc.setRoot(Some(old))
    else {
      val p = parent.nn
      p.removeChild(made)
      p.addChild(old)
      p.moveChild(old, index.min(p.childCount - 1))
    }
    old.name = oldName
    owners.nn.restore()
    connections.nn.restore()
  }
}

/** Makes a node the root of its scene, Godot's "Make Scene Root": the old
  * root becomes its last child, and what the old root owned, it owns.
  */
final class MakeRoot(doc: SceneDocument, val node: Node) extends EditCommand {
  private var parent: Node | Null = null
  private var index = 0
  private var oldRoot: Node | Null = null
  private var owners: OwnerSnapshot | Null = null
  private var oldRootName = ""
  private var scenePath = ""

  def name: String = s"Make ${node.name} the scene root"

  def run(): Unit = {
    val r = doc.root.get
    oldRoot = r
    oldRootName = r.name
    owners = new OwnerSnapshot(r)
    val ownedByRoot = r.selfAndDescendants.filter(n => (n ne node) && n.owner.exists(_ eq r)).toVector
    val p = node.getParent.nn
    parent = p
    index = node.index
    scenePath = r.sceneFilePath
    p.removeChild(node)
    doc.setRoot(Some(node))
    node.addChild(r)
    node.owner = None
    r.owner = Some(node)
    ownedByRoot.foreach(_.owner = Some(node))
    node.sceneFilePath = scenePath
    r.sceneFilePath = ""
  }

  def undo(): Unit = {
    val r = oldRoot.nn
    node.removeChild(r)
    doc.setRoot(Some(r))
    val p = parent.nn
    p.addChild(node)
    p.moveChild(node, index.min(p.childCount - 1))
    r.name = oldRootName
    r.owner = None
    owners.nn.restore()
    r.sceneFilePath = scenePath
    node.sceneFilePath = ""
  }
}

/** Makes an instance the scene's own nodes, Godot's "Make Local": it is no
  * longer an instance of its scene, and the nodes and connections that scene
  * made are saved here, in full.
  */
final class MakeLocal(doc: SceneDocument, val node: Node) extends EditCommand {
  private var scenePath = ""
  private var owners: OwnerSnapshot | Null = null
  private var connections: ConnectionSnapshot | Null = null

  def name: String = s"Make ${node.name} local"

  def run(): Unit = {
    val r = doc.root.get
    scenePath = node.sceneFilePath
    owners = new OwnerSnapshot(node)
    connections = ConnectionSnapshot.ofScene(doc)
    node.sceneFilePath = ""
    node.selfAndDescendants.foreach(n => if(n.owner.exists(_ eq node)) n.owner = Some(r))
    // The connections it made are now this scene's.
    node.selfAndDescendants.foreach { n =>
      doc.typeOf(n).toVector.flatMap(_.signals).foreach { info =>
        Connections.ofSignal(doc, n, info.name).foreach { c =>
          c.persist.filter(_.origin.exists(_ eq node)).foreach { p =>
            c.disconnect()
            val _ = doc.registry.connect(n, info.name, p.target, p.slot, c.oneShot, Some(r), c.deferred)
          }
        }
      }
    }
  }

  def undo(): Unit = {
    node.sceneFilePath = scenePath
    owners.nn.restore()
    connections.nn.restore()
  }
}
