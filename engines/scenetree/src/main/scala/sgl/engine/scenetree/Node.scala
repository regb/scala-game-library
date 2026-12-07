package sgl.engine.scenetree

import scala.annotation.unused
import scala.collection.mutable
import scala.reflect.ClassTag

/** When a node runs `process`, `physicsProcess` and the input callbacks,
  * Godot's `Node.ProcessMode`.
  */
enum ProcessMode {
  /** Same as the parent. The root counts as [[Pausable]]. */
  case Inherit
  /** Runs while the tree is not paused. */
  case Pausable
  /** Runs only while the tree is paused, for a pause menu. */
  case WhenPaused
  /** Runs whether the tree is paused or not. */
  case Always
  /** Never runs. */
  case Disabled
}

/** Marker for node classes that run in the editor, Godot's `@tool`.
  *
  * In a tree in [[TreeMode.Edit]], the lifecycle callbacks (`enterTree`,
  * `ready`, `process`, `physicsProcess`, the input callbacks, `exitTree`) of a
  * node are called only if its class extends `Tool`. Such a node checks
  * `tree.isEditMode` for what it should do only in the game.
  */
trait Tool

/** Thrown by [[Node.getNode]] when no node is at the path. */
final class NodeNotFoundException(message: String) extends RuntimeException(message)

/** The base of everything in a scene, Godot's `Node`.
  *
  * A node has a name, unique among its siblings, a parent and ordered
  * children. It is in a [[SceneTree]] when its topmost ancestor is the root of
  * one; until then, none of its callbacks run.
  *
  * Game classes extend a node class and override the lifecycle callbacks,
  * which are named as in Godot without the leading underscore:
  *
  *  - `enterTree()` when the node enters the tree, parents before children;
  *  - `ready()` once, the first time the node enters the tree, after its
  *    children are ready;
  *  - `process(delta)` every frame and `physicsProcess(delta)` every fixed
  *    step, in tree order;
  *  - `input(event)` and `unhandledInput(event)`, in reverse tree order;
  *  - `exitTree()` when it leaves the tree, children before parents.
  *
  * A node class used in scene files needs a constructor without parameters
  * and a [[NodeType]], usually `given NodeType[Player] = NodeType.derived` in
  * its companion.
  *
  * Nodes are not thread-safe; everything happens on the thread that drives
  * the tree.
  */
class Node extends SignalScope {

  // Everything below is initialized before the signals that follow, which
  // register with the node when they are created.
  private var nameValue: String = ""
  private var parentNode: Node | Null = null
  // Immutable, so that reading the children costs nothing and a traversal is
  // not disturbed by a child leaving in the middle of it.
  private var childList: Vector[Node] = Vector.empty
  private var treeValue: SceneTree | Null = null
  private var ownerValue: Node | Null = null
  private var groupSet: mutable.LinkedHashMap[String, Boolean] | Null = null
  private var processModeValue: ProcessMode = ProcessMode.Inherit
  private var processPriorityValue: Int = 0
  private var processing = true
  private var physicsProcessing = true
  private var processingInput = true
  private var processingUnhandledInput = true
  private var readyDone = false
  private var readyEmitted = false
  private var queuedForDeletion = false
  private var freed = false
  private var signalList: Vector[SignalBase[?]] = Vector.empty
  private var listened: Vector[Connection] = Vector.empty

  /** Makes this node the scope of the signals it declares and of the
    * connections made in its code. See [[SignalScope]].
    */
  protected given signalScope: SignalScope = this
  private[scenetree] final def scopeNode: Node | Null = this

  /** The path of the scene file this node is the root of an instance of,
    * Godot's `scene_file_path`. Empty for a node that was not instanced from
    * a file. A scene that contains this node saves it as an instance.
    */
  var sceneFilePath: String = ""

  /** Emitted after the node entered the tree and `enterTree` ran. */
  val treeEntered: Signal0 = Signal0()
  /** Emitted when the node is about to leave the tree, after `exitTree`. */
  val treeExiting: Signal0 = Signal0()
  /** Emitted once the node has left the tree. */
  val treeExited: Signal0 = Signal0()
  /** Godot's `ready` signal, emitted after `ready()`. Named so because
    * `ready` is the callback; scene files call it `ready`.
    */
  val readySignal: Signal0 = Signal0()
  /** Emitted when the name changes. */
  val renamed: Signal0 = Signal0()
  /** Emitted by the parent when a child entered the tree. */
  val childEnteredTree: Signal[Node] = Signal[Node]()
  /** Emitted by the parent when a child is about to leave the tree. */
  val childExitingTree: Signal[Node] = Signal[Node]()
  /** Emitted when a child is added, removed or moved. */
  val childOrderChanged: Signal0 = Signal0()

  // ---------------------------------------------------------------------------
  // Lifecycle callbacks, for game classes to override.

  /** Called when the node enters the tree, before its children do. */
  protected def enterTree(): Unit = ()

  /** Called once, the first time the node is in the tree, after the `ready`
    * of its children. Other nodes of the scene can be looked up from here.
    */
  protected def ready(): Unit = ()

  /** Called every frame with the time since the previous one, in seconds. */
  protected def process(delta: Float): Unit = ()

  /** Called at a fixed rate, 60 times per second by default, with the
    * duration of a step in seconds.
    */
  protected def physicsProcess(delta: Float): Unit = ()

  /** Called with every input event, before `unhandledInput`. Calling
    * `tree.setInputAsHandled()` stops the event.
    */
  protected def input(event: InputEvent): Unit = ()

  /** Called with the events that no `input` handled. */
  protected def unhandledInput(event: InputEvent): Unit = ()

  /** Called when the node leaves the tree, after its children did. */
  protected def exitTree(): Unit = ()

  // Hooks for the built-in nodes of the engine, which must not depend on game
  // classes calling super. They run in edit mode only where stated.

  /** Runs on entering the tree, in every mode, before `enterTree`. */
  private[scenetree] def internalEnterTree(): Unit = ()
  /** Runs once when ready, in run mode only, before `ready`. */
  private[scenetree] def internalReady(): Unit = ()
  /** Runs every frame, in run mode only, before `process`. */
  private[scenetree] def internalProcess(delta: Float): Unit = ()
  /** Runs every physics step, in run mode only, before `physicsProcess`. */
  private[scenetree] def internalPhysicsProcess(delta: Float): Unit = ()
  /** Runs on leaving the tree, in every mode, after `exitTree`. */
  private[scenetree] def internalExitTree(): Unit = ()

  // ---------------------------------------------------------------------------
  // Name.

  def name: String = nameValue

  /** Renames the node. Characters that paths use (`. : @ / " %`) become `_`,
    * and a name already taken by a sibling gets a number, as in Godot.
    */
  def name_=(value: String): Unit = {
    val clean = Node.validName(value)
    if(clean.isEmpty) throw new IllegalArgumentException("A node name cannot be empty")
    val unique = parentNode match {
      case null => clean
      case p: Node => p.uniqueChildName(clean, this)
    }
    if(unique != nameValue) {
      nameValue = unique
      renamed.emit()
    }
  }

  private def uniqueChildName(wanted: String, self: Node): String = {
    def taken(n: String) = childList.exists(c => (c ne self) && c.nameValue == n)
    if(!taken(wanted)) wanted
    else {
      var digits = wanted.length
      while(digits > 0 && wanted.charAt(digits - 1).isDigit) digits -= 1
      val base = wanted.substring(0, digits)
      val number = wanted.substring(digits)
      var n = if(number.nonEmpty && number.length < 10) number.toInt + 1 else 2
      while(taken(base + n)) n += 1
      base + n
    }
  }

  private def defaultName: String = {
    val simple = Node.className(this)
    if(simple.isEmpty) "Node" else simple
  }

  // ---------------------------------------------------------------------------
  // Hierarchy.

  def parent: Option[Node] = Option(parentNode)

  /** The parent, or null, as Godot's `get_parent`. */
  def getParent: Node | Null = parentNode

  def children: IndexedSeq[Node] = childList

  def childCount: Int = childList.size

  def getChild(index: Int): Node = childList(if(index < 0) childList.size + index else index)

  /** The position of this node among its siblings, -1 without a parent. */
  def index: Int = parentNode match {
    case null => -1
    case p: Node => p.childList.indexWhere(_ eq this)
  }

  /** This node and everything below it, parents before children. */
  def selfAndDescendants: Iterator[Node] =
    Iterator.single(this) ++ childList.iterator.flatMap(_.selfAndDescendants)

  def isAncestorOf(node: Node): Boolean = {
    var current = node.parentNode
    while(current != null) {
      if(current eq this) return true
      current = current.notNull.parentNode
    }
    false
  }

  /** Adds a child at the end, Godot's `add_child`.
    *
    * An unnamed child is named after its class. If this node is inside the
    * tree, the child (and what is below it) enters it now: `enterTree`, then
    * `ready` for those not ready yet.
    */
  def addChild(child: Node): Unit = {
    checkAlive()
    if(child.freed) throw new IllegalStateException(s"Cannot add $child: it was freed")
    if(child eq this) throw new IllegalArgumentException(s"Cannot add $this as a child of itself")
    if(child.parentNode != null) {
      throw new IllegalStateException(
        s"Cannot add $child to $this: it already has the parent ${child.parentNode}; use reparent")
    }
    if(child.isAncestorOf(this)) {
      throw new IllegalArgumentException(s"Cannot add $child to $this: it is one of its ancestors")
    }
    if(child.nameValue.isEmpty) child.nameValue = child.defaultName
    child.nameValue = uniqueChildName(child.nameValue, child)
    childList = childList :+ child
    child.parentNode = this
    childOrderChanged.emit()
    treeValue match {
      case null => ()
      case t: SceneTree =>
        t.structureChanged()
        child.propagateEnterTree(t)
        child.propagateReady()
    }
  }

  /** Adds a child right after this node, Godot's `add_sibling`. */
  def addSibling(sibling: Node): Unit = parentNode match {
    case null => throw new IllegalStateException(s"$this has no parent")
    case p: Node =>
      p.addChild(sibling)
      p.moveChild(sibling, index + 1)
  }

  /** Removes a child without freeing it, Godot's `remove_child`. If this node
    * is inside the tree, the child leaves it now (`exitTree`, children first).
    * Owners outside the removed subtree are cleared.
    */
  def removeChild(child: Node): Unit = {
    if(child.parentNode ne this) throw new IllegalArgumentException(s"$child is not a child of $this")
    val t = treeValue
    if(t != null) child.propagateExitTree()
    childList = childList.filterNot(_ eq child)
    child.parentNode = null
    child.clearForeignOwners(child)
    childOrderChanged.emit()
    if(t != null) {
      t.structureChanged()
      child.emitTreeExited()
    }
  }

  /** Moves a child to another position among its siblings, Godot's
    * `move_child`. A negative index counts from the end.
    */
  def moveChild(child: Node, toIndex: Int): Unit = {
    if(child.parentNode ne this) throw new IllegalArgumentException(s"$child is not a child of $this")
    val size = childList.size
    val target = if(toIndex < 0) size + toIndex else toIndex
    if(target < 0 || target >= size) throw new IndexOutOfBoundsException(s"Index $toIndex for $size children")
    val without = childList.filterNot(_ eq child)
    childList = (without.take(target) :+ child) ++ without.drop(target)
    childOrderChanged.emit()
    treeValue match {
      case null => ()
      case t: SceneTree => t.structureChanged()
    }
  }

  /** Moves this node under another parent, Godot's `reparent`. The node
    * leaves the tree and enters it again; `ready` does not run again. The
    * owner is kept if it is still an ancestor.
    *
    * @param keepGlobalTransform for a [[Node2D]], keep its place on screen.
    */
  def reparent(newParent: Node, @unused keepGlobalTransform: Boolean = true): Unit = {
    val keptOwner = ownerValue
    parentNode match {
      case null => ()
      case p: Node => p.removeChild(this)
    }
    newParent.addChild(this)
    if(keptOwner != null && keptOwner.notNull.isAncestorOf(this)) ownerValue = keptOwner
  }

  /** Replaces this node by another at the same place, Godot's `replace_by`:
    * the children move to the new node. This node is not freed.
    */
  def replaceBy(node: Node): Unit = parentNode match {
    case null => throw new IllegalStateException(s"$this has no parent")
    case p: Node =>
      val at = index
      val movedChildren = childList
      val keptOwner = ownerValue
      p.removeChild(this)
      movedChildren.foreach(removeChild)
      p.addChild(node)
      p.moveChild(node, at)
      if(keptOwner != null) node.ownerValue = keptOwner
      movedChildren.foreach(node.addChild)
  }

  // ---------------------------------------------------------------------------
  // Freeing.

  /** Frees the node at the end of the frame, Godot's `queue_free`. A node that
    * is not inside a tree is freed now.
    */
  def queueFree(): Unit = {
    if(freed || queuedForDeletion) return
    treeValue match {
      case null => free()
      case t: SceneTree =>
        if(this eq t.root) throw new IllegalStateException("The root of a tree cannot be freed")
        queuedForDeletion = true
        t.queueDelete(this)
    }
  }

  /** Frees the node now, with everything below it, Godot's `free`.
    *
    * It leaves its parent (and the tree), then every node of the subtree is
    * marked freed and its connections are dropped: those of the signals it
    * declares and those it listens with. A freed node cannot be used again.
    */
  def free(): Unit = {
    if(freed) return
    treeValue match {
      case t: SceneTree if this eq t.root => throw new IllegalStateException("The root of a tree cannot be freed")
      case _ => ()
    }
    parentNode match {
      case null => ()
      case p: Node => p.removeChild(this)
    }
    freeSubtree()
  }

  private def freeSubtree(): Unit = {
    childList.reverseIterator.foreach { child =>
      child.parentNode = null
      child.freeSubtree()
    }
    childList = Vector.empty
    freed = true
    queuedForDeletion = false
    signalList.foreach(_.disconnectAll())
    listened.foreach(_.disconnect())
    listened = Vector.empty
    ownerValue = null
  }

  def isQueuedForDeletion: Boolean = queuedForDeletion

  /** Whether the node was freed. Godot's `is_instance_valid` is the opposite. */
  def isFreed: Boolean = freed

  private def checkAlive(): Unit =
    if(freed) throw new IllegalStateException(s"$this was freed")

  // ---------------------------------------------------------------------------
  // Tree.

  def isInsideTree: Boolean = treeValue != null

  /** The tree, while the node is inside one. */
  def tree: SceneTree = treeValue match {
    case null => throw new IllegalStateException(s"$this is not inside a tree")
    case t: SceneTree => t
  }

  /** The tree, or null, Godot's `get_tree`. */
  def getTree: SceneTree | Null = treeValue

  /** Whether `ready` already ran (or, in edit mode, would have). */
  def isNodeReady: Boolean = readyDone

  /** Calls `ready` again the next time the node enters the tree, Godot's
    * `request_ready`.
    */
  def requestReady(): Unit = {
    readyDone = false
    readyEmitted = false
  }

  /** Runs `action` at the end of the current frame, after the process step,
    * Godot's `call_deferred`. The node must be inside a tree.
    */
  def callDeferred(action: => Unit): Unit = tree.callDeferred(action)

  // ---------------------------------------------------------------------------
  // Paths.

  /** The absolute path of the node, like `/root/Level/Player`. The node must
    * be inside a tree.
    */
  def path: String = {
    if(!isInsideTree) throw new IllegalStateException(s"$this is not inside a tree, it has no absolute path")
    pathFromTop
  }

  // The path from the topmost ancestor, absolute when that is the root.
  private def pathFromTop: String = {
    val names = List.newBuilder[String]
    var current: Node | Null = this
    while(current != null) {
      names += current.notNull.nameValue
      current = current.notNull.parentNode
    }
    names.result().reverse.mkString("/", "/", "")
  }

  /** The relative path from this node to another of the same tree (in a
    * tree or not), Godot's `get_path_to`: `"."`, `"Child/Grandchild"`,
    * `"../Sibling"`.
    */
  def getPathTo(node: Node): String = {
    if(node eq this) return "."
    def chain(n: Node): List[Node] = {
      var result = List.empty[Node]
      var current: Node | Null = n
      while(current != null) {
        result = current.notNull :: result
        current = current.notNull.parentNode
      }
      result
    }
    val from = chain(this)
    val to = chain(node)
    if(from.head ne to.head) throw new IllegalArgumentException(s"$this and $node are not in the same tree")
    var common = 0
    while(common < from.size && common < to.size && (from(common) eq to(common))) common += 1
    val ups = List.fill(from.size - common)("..")
    val downs = to.drop(common).map(_.nameValue)
    (ups ++ downs).mkString("/")
  }

  /** The node at a Godot node path, Godot's `get_node`.
    *
    * Paths are relative to this node (`"Sprite"`, `"Player/Sprite"`,
    * `"../Enemy"`, `"."`) or absolute (`"/root/Level"`, inside a tree).
    *
    * The type is checked, and must be given: `getNode[Sprite2D]("Sprite")`,
    * or `getNode[Node]("Sprite")` for any node. (An overload without type
    * parameter would make the call without one ambiguous in Scala.)
    *
    * @throws NodeNotFoundException when there is no node at the path, or it
    *         is not an `A`.
    */
  def getNode[A <: Node](path: String)(using tag: ClassTag[A]): A = {
    val found = resolvePath(path)
    if(found == null) {
      throw new NodeNotFoundException(s"Node not found: '$path' (relative to ${describePath})")
    }
    val node = found.notNull
    if(!tag.runtimeClass.isInstance(node)) {
      throw new NodeNotFoundException(
        s"Node at '$path' (relative to ${describePath}) is a ${Node.className(node)}, not a ${tag.runtimeClass.getSimpleName}")
    }
    node.asInstanceOf[A]
  }

  /** The node at a path, or null if there is none or it is not an `A`,
    * Godot's `get_node_or_null`.
    */
  def getNodeOrNull[A <: Node](path: String)(using tag: ClassTag[A]): A | Null = {
    val found = resolvePath(path)
    if(found != null && tag.runtimeClass.isInstance(found)) found.asInstanceOf[A] else null
  }

  /** The node at a path, if there is one and it is an `A`. */
  def findNode[A <: Node](path: String)(using tag: ClassTag[A]): Option[A] =
    getNodeOrNull[A](path) match {
      case null => None
      case node => Some(node.asInstanceOf[A])
    }

  def hasNode(path: String): Boolean = resolvePath(path) != null

  /** The child with a name, or null. */
  def getChildNamed(name: String): Node | Null = {
    var i = 0
    while(i < childList.size) {
      val c = childList(i)
      if(c.nameValue == name) return c
      i += 1
    }
    null
  }

  private def describePath: String =
    if(isInsideTree) s"'$path'" else s"'$nameValue', outside the tree"

  private[scenetree] def resolvePath(path: String): Node | Null = {
    if(path.isEmpty) return null
    var current: Node | Null =
      if(path.startsWith("/")) {
        treeValue match {
          case null =>
            // Outside a tree, an absolute path starts from the topmost ancestor.
            var top: Node = this
            while(top.parentNode != null) top = top.parentNode.notNull
            top
          case t: SceneTree => t.root
        }
      } else this
    val segments = path.split('/').iterator.filter(_.nonEmpty)
    var first = path.startsWith("/")
    while(segments.hasNext && current != null) {
      val segment = segments.next()
      if(first) {
        // The first segment of an absolute path names the root itself.
        if(segment != current.notNull.nameValue) return null
        first = false
      } else segment match {
        case "." => ()
        case ".." => current = current.notNull.parentNode
        case child => current = current.notNull.getChildNamed(child)
      }
    }
    current
  }

  // ---------------------------------------------------------------------------
  // Owner.

  /** The root of the scene this node was saved with, Godot's `owner`. A scene
    * file contains the nodes whose owner is its root; nodes added by code
    * without an owner are not saved.
    */
  def owner: Option[Node] = Option(ownerValue)

  /** Sets the owner, which must be an ancestor. */
  def owner_=(value: Option[Node]): Unit = value match {
    case None => ownerValue = null
    case Some(o) =>
      if(!o.isAncestorOf(this)) throw new IllegalArgumentException(s"The owner of $this must be one of its ancestors, not $o")
      ownerValue = o
  }

  // Clears owners that are not inside the subtree of `top` anymore.
  private def clearForeignOwners(top: Node): Unit = {
    if(ownerValue != null && !(top eq ownerValue) && !top.isAncestorOf(ownerValue.notNull)) ownerValue = null
    childList.foreach(_.clearForeignOwners(top))
  }

  // ---------------------------------------------------------------------------
  // Groups.

  /** Adds the node to a group. A persistent group is saved with the scene,
    * as in Godot.
    */
  def addToGroup(group: String, persistent: Boolean = false): Unit = {
    if(groupSet == null) groupSet = mutable.LinkedHashMap.empty
    val already = groupSet.notNull.contains(group)
    groupSet.notNull(group) = persistent || groupSet.notNull.getOrElse(group, false)
    if(!already) treeValue match {
      case null => ()
      case t: SceneTree => t.addToGroup(group, this)
    }
  }

  def removeFromGroup(group: String): Unit = {
    if(groupSet != null && groupSet.notNull.remove(group).isDefined) treeValue match {
      case null => ()
      case t: SceneTree => t.removeFromGroup(group, this)
    }
  }

  def isInGroup(group: String): Boolean = groupSet != null && groupSet.notNull.contains(group)

  def groups: Vector[String] = if(groupSet == null) Vector.empty else groupSet.notNull.keysIterator.toVector

  /** The groups saved with the scene. */
  def persistentGroups: Vector[String] =
    if(groupSet == null) Vector.empty else groupSet.notNull.iterator.collect { case (g, true) => g }.toVector

  // ---------------------------------------------------------------------------
  // Processing.

  def processMode: ProcessMode = processModeValue
  def processMode_=(mode: ProcessMode): Unit = processModeValue = mode

  /** The order of `process` and `physicsProcess` among all nodes: lower
    * first, tree order for equal priorities. Godot's `process_priority`.
    */
  def processPriority: Int = processPriorityValue
  def processPriority_=(priority: Int): Unit = {
    processPriorityValue = priority
    treeValue match {
      case null => ()
      case t: SceneTree => t.structureChanged()
    }
  }

  /** Turns `process` on or off for this node, Godot's `set_process`. */
  def setProcess(enabled: Boolean): Unit = processing = enabled
  def isProcessing: Boolean = processing
  def setPhysicsProcess(enabled: Boolean): Unit = physicsProcessing = enabled
  def isPhysicsProcessing: Boolean = physicsProcessing
  def setProcessInput(enabled: Boolean): Unit = processingInput = enabled
  def isProcessingInput: Boolean = processingInput
  def setProcessUnhandledInput(enabled: Boolean): Unit = processingUnhandledInput = enabled
  def isProcessingUnhandledInput: Boolean = processingUnhandledInput

  /** Whether the node runs now given its process mode and whether the tree is
    * paused, Godot's `can_process`. False outside a tree.
    */
  def canProcess: Boolean = treeValue match {
    case null => false
    case t: SceneTree =>
      effectiveProcessMode match {
        case ProcessMode.Pausable => !t.paused
        case ProcessMode.WhenPaused => t.paused
        case ProcessMode.Always => true
        case ProcessMode.Disabled => false
        case ProcessMode.Inherit => !t.paused
      }
  }

  private def effectiveProcessMode: ProcessMode = {
    var current: Node | Null = this
    while(current != null) {
      val mode = current.notNull.processModeValue
      if(mode != ProcessMode.Inherit) return mode
      current = current.notNull.parentNode
    }
    ProcessMode.Pausable
  }

  // ---------------------------------------------------------------------------
  // Signals and connections the node is the scope of.

  /** The signals declared by this node's classes, in declaration order. */
  def signals: Vector[SignalBase[?]] = signalList

  /** The connections this node listens with, dropped when it is freed. */
  def listenedConnections: Vector[Connection] = listened

  private[scenetree] def registerSignal(signal: SignalBase[?]): Unit = signalList = signalList :+ signal

  private[scenetree] def rememberConnection(connection: Connection): Unit =
    listened = listened :+ connection

  private[scenetree] def forgetConnection(connection: Connection): Unit =
    listened = listened.filterNot(_ eq connection)

  // ---------------------------------------------------------------------------
  // Propagation, driven by addChild and removeChild.

  private[scenetree] def propagateEnterTree(t: SceneTree): Unit = {
    treeValue = t
    if(groupSet != null) groupSet.notNull.keysIterator.foreach(t.addToGroup(_, this))
    internalEnterTree()
    if(t.runsCallbacks(this)) enterTree()
    treeEntered.emit()
    parentNode match {
      case null => ()
      case p: Node => p.childEnteredTree.emit(this)
    }
    t.nodeAdded.emit(this)
    // A child added by enterTree above has already entered.
    childList.foreach { child =>
      if(child.treeValue == null && (child.parentNode eq this)) child.propagateEnterTree(t)
    }
  }

  private[scenetree] def propagateReady(): Unit = {
    childList.foreach { child =>
      if((child.parentNode eq this) && child.treeValue != null) child.propagateReady()
    }
    if(!readyDone && treeValue != null) {
      val t = treeValue.notNull
      // In edit mode a node that is not a tool is not ready, so that it gets
      // its ready if it later enters a running tree; the signal still goes
      // out once, as the editor shows it.
      if(t.runsCallbacks(this)) {
        readyDone = true
        readyEmitted = true
        if(!t.isEditMode) internalReady()
        ready()
        readySignal.emit()
      } else if(!readyEmitted) {
        readyEmitted = true
        readySignal.emit()
      }
    }
  }

  private[scenetree] def propagateExitTree(): Unit = {
    childList.reverseIterator.foreach { child =>
      if(child.treeValue != null) child.propagateExitTree()
    }
    val t = treeValue.notNull
    if(t.runsCallbacks(this)) exitTree()
    internalExitTree()
    treeExiting.emit()
    parentNode match {
      case null => ()
      case p: Node => p.childExitingTree.emit(this)
    }
    if(groupSet != null) groupSet.notNull.keysIterator.foreach(t.removeFromGroup(_, this))
    t.nodeRemoved.emit(this)
    treeValue = null
  }

  private def emitTreeExited(): Unit = {
    childList.foreach(_.emitTreeExited())
    treeExited.emit()
  }

  // Called by the tree on its root only.
  private[scenetree] def enterAsRoot(t: SceneTree): Unit = {
    nameValue = "root"
    processModeValue = ProcessMode.Pausable
    propagateEnterTree(t)
    propagateReady()
  }

  // The tree calls the callbacks through these, since they are protected.
  private[scenetree] final def runProcess(delta: Float, internal: Boolean, callbacks: Boolean): Unit = {
    if(internal) internalProcess(delta)
    if(callbacks && processing) process(delta)
  }
  private[scenetree] final def runPhysicsProcess(delta: Float, internal: Boolean, callbacks: Boolean): Unit = {
    if(internal) internalPhysicsProcess(delta)
    if(callbacks && physicsProcessing) physicsProcess(delta)
  }
  private[scenetree] final def runInput(event: InputEvent): Unit = if(processingInput) input(event)
  private[scenetree] final def runUnhandledInput(event: InputEvent): Unit =
    if(processingUnhandledInput) unhandledInput(event)

  override def toString: String = {
    val shown = if(nameValue.isEmpty) "<unnamed>" else nameValue
    s"$shown:${Node.className(this)}"
  }
}

object Node {
  given nodeType: NodeType[Node] = NodeType.builtin[Node]("Node", None, () => new Node)(
    properties = Vector(
      Property[Node, ProcessMode]("processMode", _.processMode, _.processMode = _),
      Property[Node, Int]("processPriority", _.processPriority, _.processPriority = _)
    ),
    signals = Vector(
      SignalInfo[Node]("ready", "Unit", _.readySignal),
      SignalInfo[Node]("treeEntered", "Unit", _.treeEntered),
      SignalInfo[Node]("treeExiting", "Unit", _.treeExiting),
      SignalInfo[Node]("treeExited", "Unit", _.treeExited),
      SignalInfo[Node]("renamed", "Unit", _.renamed),
      SignalInfo[Node]("childEnteredTree", "Node", _.childEnteredTree),
      SignalInfo[Node]("childExitingTree", "Node", _.childExitingTree),
      SignalInfo[Node]("childOrderChanged", "Unit", _.childOrderChanged)
    ),
    slots = Vector(
      SlotInfo[Node]("queueFree", 0, "", (node, _) => node.queueFree())
    )
  )

  /** Whether a node can still be used, Godot's `is_instance_valid`. */
  def isInstanceValid(node: Node | Null): Boolean = node != null && !node.notNull.isFreed

  private val invalidChars = Set('.', ':', '@', '/', '"', '%')

  private[scenetree] def validName(name: String): String = name.map(c => if(invalidChars(c)) '_' else c)

  /** The simple name of a node's class, without the `$` parts of nested
    * classes; empty for an anonymous class.
    */
  private[scenetree] def className(node: Node): String = {
    val simple = node.getClass.getSimpleName
    if(simple == null) "" else simple.takeWhile(_ != '$')
  }
}
