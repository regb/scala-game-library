package sgl.editor.model

import sgl.engine.scenetree._

/** A scene open in the editor: real nodes, instantiated from its file into a
  * tree in [[TreeMode.Edit]], with the selection and the undo history.
  *
  * Its nodes are those of the game's classes, so a custom node is drawn in
  * the viewport by its own `draw` with its real properties; only the
  * callbacks of [[Tool]] nodes run. Everything that changes the nodes goes
  * through [[execute]]; saving packs the nodes with Godot's rules
  * ([[SceneLoader.pack]]), so the file is exactly what the engine writes.
  *
  * A new scene has no root until one is created.
  *
  * @param initialPath where it is saved, "" until it is.
  */
final class SceneDocument private (initialPath: String, val loader: SceneLoader, host: TreeHost) {

  /** The asset path of the file, "" for a scene never saved. */
  var path: String = initialPath

  /** The tree that holds the nodes, in edit mode. The scene root is its
    * current scene.
    */
  val tree: SceneTree = new SceneTree(host, TreeMode.Edit)

  val history: UndoHistory = new UndoHistory

  /** What was wrong in the file but could be read past, such as a property
    * the type no longer has: dropped at the next save, as in Godot.
    */
  var loadWarnings: Vector[String] = Vector.empty

  private var rootNode: Option[Node] = None
  private var selected: Vector[Node] = Vector.empty

  def registry: NodeRegistry = loader.registry

  /** The root of the scene, None for an empty new scene. */
  def root: Option[Node] = rootNode

  /** Replaces the root, as the commands that create or delete it do. */
  private[model] def setRoot(node: Option[Node]): Unit = {
    rootNode.foreach { old => if(old.getParent eq tree.root) tree.root.removeChild(old) }
    rootNode = node
    node.foreach { n =>
      tree.root.addChild(n)
      tree.currentScene = Some(n)
    }
    if(node.isEmpty) tree.currentScene = None
  }

  /** The name shown on its tab: the file name without `.scene.json`. */
  def title: String =
    if(path.isEmpty) root.map(_.name).getOrElse("[empty]")
    else {
      val file = path.substring(path.lastIndexOf('/') + 1)
      file.stripSuffix(".scene.json").stripSuffix(".json")
    }

  /** Whether it changed since it was saved or opened. */
  def isDirty: Boolean = !history.isAtSaved || (path.isEmpty && root.isDefined)

  // ---------------------------------------------------------------------------
  // Selection.

  /** The selected nodes, in the order they were selected. */
  def selection: Vector[Node] = { prune(); selected }

  def select(nodes: Iterable[Node]): Unit = {
    selected = nodes.iterator.filter(contains).toVector.distinct
  }

  def selectOnly(node: Node): Unit = select(Seq(node))

  def clearSelection(): Unit = selected = Vector.empty

  private def prune(): Unit = if(selected.exists(n => !contains(n))) selected = selected.filter(contains)

  /** Whether the node is part of this scene now. */
  def contains(node: Node): Boolean = root.exists(r => (r eq node) || r.isAncestorOf(node))

  // ---------------------------------------------------------------------------
  // What the nodes are to the scene.

  /** Whether the node is saved by this scene: the root, or owned by it. */
  def isOwned(node: Node): Boolean = root.exists(r => (node eq r) || node.owner.exists(_ eq r))

  /** Whether the node is the root of an instance of another scene. */
  def isInstance(node: Node): Boolean = !root.exists(_ eq node) && node.sceneFilePath.nonEmpty && isOwned(node)

  /** Whether the node was made by an instance of another scene, which owns
    * it: Godot shows those only with "Editable Children", and saves only what
    * differs from that scene.
    */
  def isInsideInstance(node: Node): Boolean = contains(node) && !isOwned(node)

  /** The node a click picks for `node`: itself if the scene owns it, else
    * the outermost instance root it is inside of.
    */
  def selectableFor(node: Node): Option[Node] = {
    var current: Node | Null = node
    var found: Option[Node] = None
    while(current != null && found.isEmpty) {
      if(isOwned(current.nn)) found = Some(current.nn)
      else current = current.nn.getParent
    }
    found.filter(contains)
  }

  /** The type of a node, as the registry knows it. */
  def typeOf(node: Node): Option[NodeType[Node]] = registry.nodeTypeOf(node)

  /** The path of a node from the root, `.` for the root. */
  def pathOf(node: Node): String = root.map(_.getPathTo(node)).getOrElse(node.name)

  /** The node at a path from the root. */
  def nodeAt(path: String): Option[Node] = root.flatMap(_.findNode[Node](path))

  // ---------------------------------------------------------------------------
  // Changes.

  /** Runs a command and keeps it for undo.
    *
    * @param mergeable whether it is a step of a gesture (a drag of a number,
    *   typing) that later steps merge into until [[sealHistory]].
    */
  def execute(command: EditCommand, mergeable: Boolean = false): Unit = {
    history.execute(command, mergeable)
    prune()
  }

  def sealHistory(): Unit = history.seal()

  def undo(): Option[String] = { val r = history.undo(); prune(); r }

  def redo(): Option[String] = { val r = history.redo(); prune(); r }

  // ---------------------------------------------------------------------------
  // Saving.

  /** The scene as the engine packs it. */
  def pack(): PackedScene = root match {
    case Some(r) => loader.pack(r, path)
    case None => throw new SceneError(path, None, None, "the scene is empty: create a root node first")
  }

  /** The text of the scene file, exactly as [[PackedScene.write]] makes it. */
  def text: String = pack().write

  /** Drops the nodes: the document is closed. */
  def dispose(): Unit = {
    rootNode.foreach(r => if(r.getParent eq tree.root) tree.root.removeChild(r))
    rootNode = None
    selected = Vector.empty
    history.clear()
  }

  override def toString: String = s"SceneDocument(${if(path.isEmpty) "<new>" else path})"
}

object SceneDocument {
  /** A new scene without nodes, Godot's "New Scene". */
  def empty(loader: SceneLoader, host: TreeHost): SceneDocument = new SceneDocument("", loader, host)

  /** A document of the scene at `path`, read through the loader.
    *
    * @throws SceneError if it cannot be read or instantiated.
    */
  def open(path: String, loader: SceneLoader, host: TreeHost): SceneDocument = {
    // Read again: the file may have changed since the loader kept it.
    loader.forget(path)
    val (root, warnings) = loader.loadScene(path).instantiateWithWarnings()
    val doc = new SceneDocument(path, loader, host)
    doc.loadWarnings = warnings.map(_.getMessage)
    doc.setRoot(Some(root))
    doc.history.markSaved()
    doc
  }

  /** A document of a scene given as text, not saved anywhere yet. */
  def fromText(text: String, path: String, loader: SceneLoader, host: TreeHost): SceneDocument = {
    val root = loader.parse(text, path).instantiate()
    val doc = new SceneDocument(path, loader, host)
    doc.setRoot(Some(root))
    doc.history.markSaved()
    doc
  }
}
