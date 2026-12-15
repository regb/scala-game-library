package sgl.editor.model

import sgl.engine.scenetree._

/** The owners of a subtree, kept to be put back: removing a node from its
  * parent clears the owners that are outside of what is removed, and adding
  * it back does not restore them. Commands work at this level rather than
  * with `Node.reparent`, so that ownership is right whatever the engine does.
  */
private[model] final class OwnerSnapshot(top: Node) {
  private val owners: Vector[(Node, Option[Node])] = top.selfAndDescendants.map(n => n -> n.owner).toVector

  def restore(): Unit = owners.foreach { (node, owner) =>
    owner match {
      case Some(o) if o.isAncestorOf(node) => node.owner = owner
      case Some(_) => ()
      case None => node.owner = None
    }
  }
}

/** Where a node is put among the children of its new parent. */
enum Insert {
  /** After the last child. */
  case End
  /** At this index, among the children as they are when it runs. */
  case At(index: Int)
  /** Right after this sibling. */
  case After(sibling: Node)
  /** Right before this sibling. */
  case Before(sibling: Node)
}

object Insert {
  /** Puts `node`, a child of `parent`, where `where` says. */
  private[model] def place(parent: Node, node: Node, where: Insert): Unit = {
    // moveChild counts the index among the other children.
    def indexAmongOthers(sibling: Node): Int = parent.children.filterNot(_ eq node).indexWhere(_ eq sibling)
    where match {
      case Insert.End => parent.moveChild(node, parent.childCount - 1)
      case Insert.At(i) => parent.moveChild(node, i.max(0).min(parent.childCount - 1))
      case Insert.After(sibling) =>
        val at = indexAmongOthers(sibling)
        if(at >= 0 && (sibling ne node)) parent.moveChild(node, (at + 1).min(parent.childCount - 1))
      case Insert.Before(sibling) =>
        val at = indexAmongOthers(sibling)
        if(at >= 0 && (sibling ne node)) parent.moveChild(node, at)
    }
  }
}

/** Sets a property of a node. Steps of one drag merge into one. */
final class SetProperty(val node: Node, val property: Property[Node, Any], val before: Any, val after: Any) extends EditCommand {
  def name: String = s"Set ${property.name}"
  def run(): Unit = property.set(node, after)
  def undo(): Unit = property.set(node, before)
  override def mergeWith(next: EditCommand): Option[EditCommand] = next match {
    case s: SetProperty if (s.node eq node) && s.property.name == property.name =>
      Some(new SetProperty(node, property, before, s.after))
    case _ => None
  }
}

object SetProperty {
  /** Sets `name` of `node` to `value`, from what it has now. */
  def apply(doc: SceneDocument, node: Node, name: String, value: Any): SetProperty = {
    val property = Properties.find(doc.registry, node, name)
      .getOrElse(throw new IllegalArgumentException(s"$node has no property '$name'"))
    new SetProperty(node, property, property.get(node), value)
  }
}

/** Adds a node, with what is below it, to the scene: a new node, a
  * duplicate, an instance of another scene. Without a parent, it becomes
  * the root of an empty scene; an instance made root makes the scene inherit
  * its scene, as Godot's "New Inherited Scene".
  *
  * Owners are set as Godot sets them: the scene root owns the node and the
  * nodes below it that have no owner; the nodes an instance made keep the
  * instance root as theirs.
  */
final class AddNode(doc: SceneDocument, val parent: Option[Node], val node: Node, where: Insert = Insert.End, label: String = "")
    extends EditCommand {
  private val plannedOwners: Vector[(Node, Option[Node])] = node.selfAndDescendants.map(n => n -> n.owner).toVector
  private val instancedScene: String = node.sceneFilePath

  def name: String = if(label.nonEmpty) label else s"Add ${node.name}"

  def run(): Unit = parent match {
    case None =>
      if(doc.root.isDefined) throw new IllegalStateException("The scene already has a root")
      if(instancedScene.nonEmpty) {
        // The scene inherits the instanced one: the nodes it made are its
        // own already, those of the instances in it stay theirs.
        node.sceneInheritedPath = instancedScene
        node.sceneFilePath = ""
      } else node.selfAndDescendants.foreach(n => if((n ne node) && n.owner.isEmpty) n.owner = Some(node))
      node.owner = None
      doc.setRoot(Some(node))
    case Some(p) =>
      val sceneRoot = doc.root.getOrElse(throw new IllegalStateException("The scene has no root"))
      p.addChild(node)
      Insert.place(p, node, where)
      plannedOwners.foreach { (n, owner) =>
        val wanted = if(n eq node) Some(sceneRoot) else owner.filter(_.isAncestorOf(n)).orElse(Some(sceneRoot))
        n.owner = wanted
      }
  }

  def undo(): Unit = parent match {
    case None =>
      doc.setRoot(None)
      if(instancedScene.nonEmpty) {
        node.sceneFilePath = instancedScene
        node.sceneInheritedPath = ""
      }
    case Some(p) => if(node.getParent eq p) p.removeChild(node)
  }
}

/** Removes a node and what is below it. Undo puts it back at its index,
  * with its name, owners and connections (which removing does not drop: the
  * nodes are kept, not freed).
  */
final class RemoveNode(doc: SceneDocument, val node: Node) extends EditCommand {
  private var parent: Node | Null = null
  private var index = 0
  private var oldName = ""
  private var owners: OwnerSnapshot | Null = null
  private var wasRoot = false

  def name: String = s"Remove ${node.name}"

  def run(): Unit = {
    oldName = node.name
    owners = new OwnerSnapshot(node)
    wasRoot = doc.root.exists(_ eq node)
    if(wasRoot) doc.setRoot(None)
    else {
      val p = node.getParent.nn
      parent = p
      index = node.index
      p.removeChild(node)
    }
  }

  def undo(): Unit = {
    if(wasRoot) doc.setRoot(Some(node))
    else {
      val p = parent.nn
      p.addChild(node)
      p.moveChild(node, index.min(p.childCount - 1))
      node.name = oldName
    }
    owners.nn.restore()
  }
}

/** Moves a node under another parent, keeping where it is on screen (as the
  * scene dock does), its owners, and its name if it can.
  */
final class Reparent(val node: Node, val newParent: Node, where: Insert = Insert.End) extends EditCommand {
  private var oldParent: Node | Null = null
  private var oldIndex = 0
  private var oldName = ""
  private var owners: OwnerSnapshot | Null = null
  private var oldTransform: Option[Transform2D] = None

  def name: String = s"Reparent ${node.name}"

  def run(): Unit = {
    val p = node.getParent.nn
    oldParent = p
    oldIndex = node.index
    oldName = node.name
    owners = new OwnerSnapshot(node)
    val global = node match {
      case n: Node2D =>
        oldTransform = Some(n.transform)
        Some(n.globalTransform)
      case _ => None
    }
    p.removeChild(node)
    newParent.addChild(node)
    Insert.place(newParent, node, where)
    owners.nn.restore()
    (node, global) match {
      case (n: Node2D, Some(g)) => n.globalTransform = g
      case _ => ()
    }
  }

  def undo(): Unit = {
    val p = oldParent.nn
    newParent.removeChild(node)
    p.addChild(node)
    p.moveChild(node, oldIndex.min(p.childCount - 1))
    node.name = oldName
    owners.nn.restore()
    (node, oldTransform) match {
      case (n: Node2D, Some(t)) => n.transform = t
      case _ => ()
    }
  }
}

/** Moves a node among its siblings, Godot's "Move Up" and "Move Down". */
final class MoveNode(val node: Node, val toIndex: Int) extends EditCommand {
  private var fromIndex = 0
  def name: String = s"Move ${node.name}"
  def run(): Unit = {
    fromIndex = node.index
    val p = node.getParent.nn
    p.moveChild(node, toIndex.max(0).min(p.childCount - 1))
  }
  def undo(): Unit = node.getParent.nn.moveChild(node, fromIndex)
}

/** Renames a node. The engine makes a name unique among the siblings. */
final class Rename(val node: Node, val newName: String) extends EditCommand {
  private var oldName = ""
  def name: String = s"Rename ${node.name}"
  def run(): Unit = {
    oldName = node.name
    node.name = newName
  }
  def undo(): Unit = node.name = oldName
}

/** Adds a node to a group saved with the scene, or removes it. Undo gives
  * the groups back in their order, which the scene file keeps.
  */
final class SetGroup(val node: Node, val group: String, val add: Boolean) extends EditCommand {
  private var before: Vector[(String, Boolean)] = Vector.empty
  def name: String = if(add) s"Add to group $group" else s"Remove from group $group"
  def run(): Unit = {
    val saved = node.persistentGroups.toSet
    before = node.groups.map(g => g -> saved(g))
    if(add) node.addToGroup(group, persistent = true) else node.removeFromGroup(group)
  }
  def undo(): Unit = {
    node.groups.foreach(node.removeFromGroup)
    before.foreach((g, persistent) => node.addToGroup(g, persistent))
  }
}

/** A connection of a signal to a slot by name, as a scene file holds one. */
final case class SlotConnection(from: Node, signal: String, to: Node, slot: String, oneShot: Boolean = false, deferred: Boolean = false)

/** Connects a signal of a node to a slot of another, saved with the scene. */
final class Connect(doc: SceneDocument, val connection: SlotConnection) extends EditCommand {
  def name: String = s"Connect ${connection.signal} to ${connection.slot}"
  def run(): Unit = {
    val c = connection
    val _ = doc.registry.connect(c.from, c.signal, c.to, c.slot, c.oneShot, None, c.deferred)
      .fold(e => throw new IllegalArgumentException(e), identity)
  }
  // Found again by its ends: an undo of a Disconnect may have made it anew.
  def undo(): Unit = Connections.find(doc, connection).foreach(_.disconnect())
}

/** Disconnects a saved connection. Undo makes it again as it was (one-shot,
  * deferred, the scene that made it) at its place among the connections of
  * the signal, which the scene file keeps: those after it are made again
  * after it.
  */
final class Disconnect(doc: SceneDocument, val connection: SlotConnection) extends EditCommand {
  private final case class Made(persist: Connection.Persist, oneShot: Boolean, deferred: Boolean)
  private var removed: Option[Made] = None
  private var after: Vector[Made] = Vector.empty

  def name: String = s"Disconnect ${connection.signal} from ${connection.slot}"

  private def made(c: Connection): Option[Made] = c.persist.map(p => Made(p, c.oneShot, c.deferred))

  def run(): Unit = {
    val all = Connections.ofSignal(doc, connection.from, connection.signal)
    val at = all.indexWhere(c => c.persist.exists(p => (p.target eq connection.to) && p.slot == connection.slot))
    if(at >= 0) {
      removed = made(all(at))
      after = all.drop(at + 1).flatMap(made)
      all(at).disconnect()
    } else removed = None
  }

  def undo(): Unit = removed.foreach { r =>
    val c = connection
    def connect(m: Made): Unit = {
      val _ = doc.registry.connect(c.from, c.signal, m.persist.target, m.persist.slot, m.oneShot, m.persist.origin, m.deferred)
    }
    val later = Connections.ofSignal(doc, c.from, c.signal)
      .filter(x => x.persist.exists(p => after.exists(a => (a.persist.target eq p.target) && a.persist.slot == p.slot)))
    later.foreach(_.disconnect())
    connect(r)
    after.foreach(connect)
  }
}

/** Properties by name, typed for any node. */
object Properties {
  def find(registry: NodeRegistry, node: Node, name: String): Option[Property[Node, Any]] =
    registry.nodeTypeOf(node).flatMap(_.property(name)).map(_.asInstanceOf[Property[Node, Any]])

  def all(registry: NodeRegistry, node: Node): Vector[Property[Node, Any]] =
    registry.nodeTypeOf(node).map(_.properties.map(_.asInstanceOf[Property[Node, Any]])).getOrElse(Vector.empty)
}

/** The connections a scene saves, as the Node tab lists them. */
object Connections {
  /** The saved connections of the signals of a node. */
  def of(doc: SceneDocument, node: Node): Vector[(SignalInfo[Node], Connection)] =
    doc.typeOf(node).map { t =>
      t.signals.flatMap { info =>
        info.signalOf(node).connections.filter(c => c.isConnected && c.persist.isDefined).map(c => info -> c)
      }
    }.getOrElse(Vector.empty)

  /** The saved connections of one signal of a node, in their order. */
  def ofSignal(doc: SceneDocument, node: Node, signal: String): Vector[Connection] =
    doc.typeOf(node).flatMap(_.signal(signal))
      .map(_.signalOf(node).connections.filter(c => c.isConnected && c.persist.isDefined))
      .getOrElse(Vector.empty)

  def describe(info: SignalInfo[Node], c: Connection): Option[SlotConnection] = (c.signal.emitter, c.persist) match {
    case (Some(from), Some(p)) => Some(SlotConnection(from, info.name, p.target, p.slot, c.oneShot, c.deferred))
    case _ => None
  }

  def find(doc: SceneDocument, wanted: SlotConnection): Option[Connection] =
    of(doc, wanted.from).collectFirst {
      case (info, c) if info.name == wanted.signal && c.persist.exists(p => (p.target eq wanted.to) && p.slot == wanted.slot) => c
    }

  /** The slots of `to` that the signal can be connected to: those without
    * parameter, and those with one if the signal carries a value.
    */
  def compatibleSlots(doc: SceneDocument, from: Node, signal: String, to: Node): Vector[SlotInfo[Node]] = {
    val carries = doc.typeOf(from).flatMap(_.signal(signal)).exists(_.argType != "Unit")
    doc.typeOf(to).map(_.slots.filter(s => s.arity == 0 || carries)).getOrElse(Vector.empty)
  }
}
