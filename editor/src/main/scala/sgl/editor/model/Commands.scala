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
  * the root of an empty scene.
  *
  * Owners are set as Godot sets them: the scene root owns the node and the
  * nodes below it that have no owner; the nodes an instance made keep the
  * instance root as theirs.
  */
final class AddNode(doc: SceneDocument, val parent: Option[Node], val node: Node, where: Insert = Insert.End, label: String = "")
    extends EditCommand {
  private val plannedOwners: Vector[(Node, Option[Node])] = node.selfAndDescendants.map(n => n -> n.owner).toVector

  def name: String = if(label.nonEmpty) label else s"Add ${node.name}"

  def run(): Unit = parent match {
    case None =>
      if(doc.root.isDefined) throw new IllegalStateException("The scene already has a root")
      doc.setRoot(Some(node))
      // The nodes of an instance made root are the scene's own.
      node.selfAndDescendants.foreach(n => if(n ne node) n.owner = Some(node))
      node.owner = None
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
    case None => doc.setRoot(None)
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

/** Adds a node to a group saved with the scene, or removes it. */
final class SetGroup(val node: Node, val group: String, val add: Boolean) extends EditCommand {
  private var wasIn = false
  private var wasPersistent = false
  def name: String = if(add) s"Add to group $group" else s"Remove from group $group"
  def run(): Unit = {
    wasIn = node.isInGroup(group)
    wasPersistent = node.persistentGroups.contains(group)
    if(add) node.addToGroup(group, persistent = true) else node.removeFromGroup(group)
  }
  def undo(): Unit = {
    node.removeFromGroup(group)
    if(wasIn) node.addToGroup(group, persistent = wasPersistent)
  }
}

/** A connection of a signal to a slot by name, as a scene file holds one. */
final case class SlotConnection(from: Node, signal: String, to: Node, slot: String, oneShot: Boolean = false)

/** Connects a signal of a node to a slot of another, saved with the scene. */
final class Connect(doc: SceneDocument, val connection: SlotConnection) extends EditCommand {
  private var made: Option[Connection] = None
  def name: String = s"Connect ${connection.signal} to ${connection.slot}"
  def run(): Unit = {
    val c = connection
    made = Some(doc.registry.connect(c.from, c.signal, c.to, c.slot, c.oneShot).fold(e => throw new IllegalArgumentException(e), identity))
  }
  def undo(): Unit = {
    made.foreach(_.disconnect())
    made = None
  }
}

/** Disconnects a saved connection. */
final class Disconnect(doc: SceneDocument, val connection: SlotConnection) extends EditCommand {
  private var origin: Option[Node] = None
  def name: String = s"Disconnect ${connection.signal} from ${connection.slot}"
  def run(): Unit = Connections.find(doc, connection).foreach { found =>
    origin = found.persist.flatMap(_.origin)
    found.disconnect()
  }
  def undo(): Unit = {
    val c = connection
    val _ = doc.registry.connect(c.from, c.signal, c.to, c.slot, c.oneShot, origin)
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

  def describe(info: SignalInfo[Node], c: Connection): Option[SlotConnection] = (c.signal.emitter, c.persist) match {
    case (Some(from), Some(p)) => Some(SlotConnection(from, info.name, p.target, p.slot, c.oneShot))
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
