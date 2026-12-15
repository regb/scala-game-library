package sgl.editor.model

import scala.collection.mutable
import scala.util.control.NonFatal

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

  // The text of a scene that the game's code, loaded again, cannot make,
  // and why: kept as it was until code that can make it is loaded.
  private var unloadableValue: Option[(String, String)] = None

  /** Why the scene cannot be made with the game's code as it is now (a type
    * it uses is gone), if so. The document then has no nodes, and keeps the
    * text it had, unsaved changes included, for the next code that can make
    * it; it cannot be edited or saved meanwhile. Godot keeps such nodes as
    * `MissingNode`s.
    */
  def unloadable: Option[String] = unloadableValue.map(_._2)

  // What the game's code, loaded again, could not make of the scene: values
  // of properties and connections, with the nodes they were on, put back
  // when code that has them is loaded. See keptData.
  private var residue: SceneDocument.Residue[Node] = SceneDocument.Residue.empty
  private var dropsValue: Vector[String] = Vector.empty
  // Whether the scene's only unsaved change was what the code dropped.
  private var dirtyByCodeOnly = false

  /** What saving would drop that the file has: values of properties (gone,
    * or of another type now) and connections to slots that the game's code
    * no longer has, found when the code was loaded again. Until the scene is
    * saved by hand, the file keeps them, Save All (as before a run) leaves
    * the scene alone, and code that has them again puts them back
    * ([[keptData]]).
    */
  def dropsOnSave: Vector[String] = dropsValue

  /** Saved by hand: the file no longer has what the code dropped, which is
    * not put back any more.
    */
  private[model] def acceptDrops(): Unit = {
    dropsValue = Vector.empty
    residue = SceneDocument.Residue.empty
    dirtyByCodeOnly = false
  }

  /** Whether the scene's only unsaved change is what the code dropped, with
    * no edit since: it is clean again once code that has it puts it back.
    */
  def dirtyOnlyByCode: Boolean = dirtyByCodeOnly && isDirty && !history.canUndo && !history.canRedo

  /** Instances whose own nodes the Scene dock shows, Godot's "Editable
    * Children" (not saved in the scene: the engine has no field for it).
    * Their nodes can then be selected and their properties overridden; they
    * still cannot be renamed, moved or deleted.
    */
  val editableInstances: mutable.Set[Node] = mutable.Set.empty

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

  /** Whether the scene has, at any depth, an instance of the scene at
    * `scenePath`, or inherits it: what changes when that file changes.
    */
  def dependsOn(scenePath: String): Boolean = root.exists { r =>
    r.sceneInheritedPath == scenePath || r.selfAndDescendants.exists(n => (n ne r) && n.sceneFilePath == scenePath)
  }

  /** Whether the node was made by an instance of another scene, which owns
    * it: Godot shows those only with "Editable Children", and saves only what
    * differs from that scene.
    */
  def isInsideInstance(node: Node): Boolean = contains(node) && !isOwned(node)

  /** Whether the node comes from another scene, which saves where it is,
    * its name and its children: made by an instance, or by the scene this
    * one inherits. Only its properties, groups and the nodes added under it
    * can change here, as in Godot.
    */
  def isForeign(node: Node): Boolean = isInsideInstance(node) || isInherited(node)

  /** Whether the node is one the inherited scene makes (not its root). */
  def isInherited(node: Node): Boolean = root.exists { r =>
    r.sceneInheritedPath.nonEmpty && (node ne r) && isOwned(node) && inheritedPaths(r.sceneInheritedPath).contains(pathOf(node))
  }

  // The paths of the nodes that an inherited scene makes, by scene.
  private def inheritedPaths(scene: String): Set[String] =
    try loader.loadScene(scene).data.nodes.map(_.path).toSet
    catch { case _: SceneError => Set.empty }

  /** Whether a connection was made by another scene: by an instance, or by
    * the inherited scene. It is saved there, not here.
    */
  def isForeignConnection(c: SlotConnection): Boolean =
    Connections.find(this, c).exists { found =>
      found.persist.flatMap(_.origin).exists(o => !root.exists(_ eq o)) || root.exists { r =>
        r.sceneInheritedPath.nonEmpty && (try {
          loader.loadScene(r.sceneInheritedPath).data.connections
            .exists(sc => sc.from == pathOf(c.from) && sc.signal == c.signal && sc.to == pathOf(c.to) && sc.slot == c.slot)
        } catch { case _: SceneError => false })
      }
    }

  /** Why a node cannot be renamed, moved or deleted, if it cannot: Godot's
    * "Can't operate on nodes from a foreign scene!".
    */
  def foreignReason(node: Node, verb: String): Option[String] =
    if(!isForeign(node)) None
    else {
      val scene =
        if(isInherited(node)) root.map(_.sceneInheritedPath).getOrElse("")
        else outermostInstance(node).map(_.sceneFilePath).getOrElse("")
      Some(s"Can't operate on nodes from a foreign scene! ${pathOf(node)} belongs to $scene: it cannot be $verb here, " +
        "only its properties can change (open that scene to change it)")
    }

  /** The instance of another scene, owned by this one, that made the node. */
  def outermostInstance(node: Node): Option[Node] =
    if(!isInsideInstance(node)) None
    else {
      // The first ancestor this scene owns is the instance that made it.
      var current: Node | Null = node.getParent
      while(current != null && !isOwned(current.nn)) current = current.nn.getParent
      Option(current).map(_.nn).filter(isInstance)
    }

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

  // The resources of the file as it was read or last written: they keep
  // their ids when it is saved, as Godot keeps them.
  private var fileResources: Vector[SceneResource] = Vector.empty

  /** The file was written with `data`: its resources keep these ids. */
  private[model] def wrote(data: SceneData): Unit = fileResources = data.resources

  /** The scene as the engine packs it, its resources with the ids that the
    * file gives them.
    */
  def pack(): PackedScene = (root, unloadableValue) match {
    case (Some(r), _) => loader.pack(r, path, fileResources)
    case (None, Some((_, why))) =>
      throw new SceneError(path, None, None, s"the scene cannot be made with the game's code as it is: $why")
    case (None, None) => throw new SceneError(path, None, None, "the scene is empty: create a root node first")
  }

  /** The text of the scene file, exactly as [[PackedScene.write]] makes it;
    * for a scene that cannot be made, the text it was kept with.
    */
  def text: String = unloadableValue match {
    case Some((kept, _)) if root.isEmpty => kept
    case _ => pack().write
  }

  /** The scene as it is packed, with what the game's code dropped put
    * back ([[dropsOnSave]]): what a reload of the code makes it again from,
    * and what is kept aside for recovery. A value goes back on the node it
    * was on, wherever that node is now, unless it has another value for it
    * or is gone.
    */
  def keptData: SceneData = {
    val data = pack().data
    if(residue.isEmpty) data
    else SceneDocument.merge(data, residue.values.filter((n, _, _) => contains(n)).map((n, k, j) => (pathOf(n), k, j)),
      residue.links.filter(l => contains(l._1) && contains(l._3)).map { (from, signal, to, slot, oneShot, deferred) =>
        SceneConnection(pathOf(from), signal, pathOf(to), slot, oneShot, deferred)
      }, residue.resources)
  }

  /** The text of [[keptData]]; for a scene that cannot be made, the text it
    * was kept with.
    */
  def keptText: String = unloadableValue match {
    case Some((kept, _)) if root.isEmpty => kept
    case _ => keptData.write
  }

  // The residue found by paths, on the nodes of the scene now.
  private def bind(r: SceneDocument.Residue[String]): Unit =
    residue = SceneDocument.Residue(
      r.values.flatMap((p, k, j) => nodeAt(p).map(n => (n, k, j))),
      r.links.flatMap((f, s, t, sl, o, d) => for(a <- nodeAt(f); b <- nodeAt(t)) yield (a, s, b, sl, o, d)),
      r.resources
    )

  // What opening the file skipped, kept as a reload's drops are.
  private def keepSkipped(data: SceneData, warnings: Vector[SceneError]): Unit = {
    val found = SceneDocument.skipped(data, warnings, path)
    fileResources = data.resources
    bind(SceneDocument.Residue(found.map(_._2), Vector.empty, data.resources))
    dropsValue = found.map(_._1.getMessage)
  }

  /** Whether it has a text: a root, or a text kept while it cannot be made. */
  def hasText: Boolean = root.isDefined || unloadableValue.isDefined

  /** Makes the nodes again from `data`, the scene as it was packed: what an
    * instanced scene that changed on disk needs, its instances made again
    * from the new file with the overrides of this scene. The selection and
    * the editable instances follow by path. The undo history is cleared, its
    * steps holding the old nodes; whether the document has unsaved changes
    * does not change.
    *
    * What the new instanced scenes no longer have (an override of a node
    * renamed or removed there, a connection to it) is dropped, as Godot
    * does. Returns what was dropped, or why nothing could be made (the
    * document is then left as it was).
    */
  def rebuild(data: SceneData): Either[String, Vector[String]] = {
    val selectedPaths = selection.map(pathOf)
    val editablePaths = editableInstances.toVector.filter(contains).map(pathOf)
    val wasDirty = isDirty
    val byCodeOnly = dirtyOnlyByCode
    SceneDocument.instantiateKeeping(loader, data, path).map { made =>
      setRoot(Some(made.root))
      fileResources = data.resources
      history.clear()
      if(wasDirty) history.markUnsaved()
      dirtyByCodeOnly = byCodeOnly
      bind(made.residue)
      dropsValue = made.residueMessages
      selected = selectedPaths.flatMap(nodeAt)
      editableInstances.clear()
      editableInstances ++= editablePaths.flatMap(nodeAt)
      made.dropped
    }
  }

  /** Drops the nodes: the document is closed. */
  def dispose(): Unit = {
    rootNode.foreach(r => if(r.getParent eq tree.root) tree.root.removeChild(r))
    rootNode = None
    selected = Vector.empty
    editableInstances.clear()
    residue = SceneDocument.Residue.empty
    history.clear()
  }

  override def toString: String = s"SceneDocument(${if(path.isEmpty) "<new>" else path})"
}

object SceneDocument {
  /** What the game's code could not make of a scene: values of properties
    * (on a node `N`, its path or the node itself), connections, and the
    * resources the values refer to by id.
    */
  final case class Residue[N](
    values: Vector[(N, String, Json)],
    links: Vector[(N, String, N, String, Boolean, Boolean)],
    resources: Vector[SceneResource]
  ) {
    def isEmpty: Boolean = values.isEmpty && links.isEmpty
  }

  object Residue {
    def empty[N]: Residue[N] = Residue(Vector.empty, Vector.empty, Vector.empty)
  }

  /** A scene made by [[instantiateKeeping]].
    *
    * @param residue what this scene's own file has that the code could not
    *   make, put back by [[SceneDocument.keptData]].
    * @param residueMessages what the residue is, for the Output and
    *   [[SceneDocument.dropsOnSave]].
    * @param dropped what else was dropped: overrides of nodes an instanced
    *   scene no longer makes, and their connections.
    * @param warnings everything said, of the instanced scenes too.
    */
  final case class Made(root: Node, residue: Residue[String], residueMessages: Vector[String], dropped: Vector[String],
    warnings: Vector[String])

  /** A document made again from its text, as it was in the editor, with
    * other code: what loading the game's code again does to every open
    * scene. Properties and connections that the code no longer has, and
    * values it cannot read any more, are dropped from the nodes but kept
    * aside ([[dropsOnSave]], [[keptData]]), and the document is then
    * unsaved; a scene with a type the code no longer has, or whose nodes the
    * game's code fails to make, keeps its text ([[unloadable]]). Never
    * throws on what the scene holds.
    *
    * @param wasDirty whether it had unsaved changes, besides what code
    *   dropped before ([[dirtyOnlyByCode]]).
    * @param dropsMakeDirty whether what is dropped is an unsaved change: not
    *   for a scene that was opened, without changes, with values skipped.
    */
  def remade(text: String, path: String, wasDirty: Boolean, loader: SceneLoader, host: TreeHost,
      dropsMakeDirty: Boolean = true): SceneDocument = {
    val doc = new SceneDocument(path, loader, host)
    val made =
      try instantiateKeeping(loader, loader.parse(text, path).data, path)
      catch { case e: SceneError => Left(e.getMessage) }
    made match {
      case Right(m) =>
        doc.setRoot(Some(m.root))
        doc.fileResources = m.residue.resources
        doc.bind(m.residue)
        doc.dropsValue = m.residueMessages ++ m.dropped
        doc.loadWarnings = m.warnings
        doc.history.markSaved()
        val dropsDirty = dropsMakeDirty && doc.dropsValue.nonEmpty
        if(wasDirty || dropsDirty) doc.history.markUnsaved()
        doc.dirtyByCodeOnly = !wasDirty && dropsDirty
      case Left(why) =>
        doc.unloadableValue = Some((text, why))
        doc.history.markSaved()
        if(wasDirty) doc.history.markUnsaved()
    }
    doc
  }

  /** `data` with values and connections put back, the resources that the
    * values refer to (by the ids of `resources`) listed after its own.
    */
  def merge(data: SceneData, values: Vector[(String, String, Json)], links: Vector[SceneConnection],
      resources: Vector[SceneResource]): SceneData = {
    val listed = mutable.ArrayBuffer.from(data.resources)
    def idOf(r: SceneResource): Int = listed.find(l => l.kind == r.kind && l.path == r.path) match {
      case Some(l) => l.id
      case None =>
        val id = (listed.map(_.id) :+ 0).max + 1
        listed += SceneResource(id, r.kind, r.path)
        id
    }
    // A resource is referred to as {"res": id}, as the codecs write it.
    def remap(json: Json): Json = json match {
      case Json.Obj(Vector(("res", Json.Num(id)))) =>
        resources.find(_.id == id.toInt).map(r => Json.obj("res" -> Json.Num(idOf(r)))).getOrElse(json)
      case Json.Obj(fields) => Json.Obj(fields.map((k, v) => k -> remap(v)))
      case Json.Arr(items) => Json.Arr(items.map(remap))
      case other => other
    }
    val nodes = mutable.ArrayBuffer.from(data.nodes)
    values.foreach { (path, key, json) =>
      nodes.indexWhere(_.path == path) match {
        case i if i >= 0 =>
          if(!nodes(i).props.exists(_._1 == key)) nodes(i) = nodes(i).copy(props = nodes(i).props :+ (key -> remap(json)))
        case _ =>
          // A node made by an instance, without an override yet: after its
          // parent, as any node.
          val slash = path.lastIndexOf('/')
          val (parent, name) = if(slash < 0) (".", path) else (path.substring(0, slash), path.substring(slash + 1))
          nodes += SceneNode(name, Some(parent), props = Vector(key -> remap(json)))
      }
    }
    val connections = data.connections ++ links.distinct.filterNot(data.connections.contains)
    SceneData(listed.toVector, nodes.toVector, connections)
  }

  /** A new scene without nodes, Godot's "New Scene". */
  def empty(loader: SceneLoader, host: TreeHost): SceneDocument = new SceneDocument("", loader, host)

  /** A document of the scene at `path`, read through the loader.
    *
    * @throws SceneError if it cannot be read or instantiated.
    */
  def open(path: String, loader: SceneLoader, host: TreeHost): SceneDocument = {
    // Read again: the file may have changed since the loader kept it.
    loader.forget(path)
    val scene = loader.loadScene(path)
    val (root, warnings) = scene.instantiateWithWarnings()
    val doc = new SceneDocument(path, loader, host)
    doc.loadWarnings = warnings.map(_.getMessage)
    doc.setRoot(Some(root))
    doc.keepSkipped(scene.data, warnings)
    doc.history.markSaved()
    doc
  }

  // The values of this scene's own file that were skipped (a property the
  // type no longer has, a value it cannot read): saving drops them, so Save
  // All leaves the scene alone, and code that has them again puts them back.
  private def skipped(data: SceneData, warnings: Vector[SceneError], path: String): Vector[(SceneError, (String, String, Json))] =
    warnings.flatMap { w =>
      (w.nodePath, w.property) match {
        case (Some(p), Some(k)) if w.file == path =>
          data.nodes.find(_.path == p).flatMap(_.props.collectFirst { case (key, v) if key == k => v }).map(v => w -> (p, k, v))
        case _ => None
      }
    }

  /** Instantiates a scene, dropping what cannot be made any more: the
    * overrides of a node that an instanced scene no longer has, and the
    * connections of the nodes dropped. Returns the root and what was dropped,
    * or the error that left nothing to make.
    */
  def instantiateLenient(loader: SceneLoader, data: SceneData, path: String): Either[String, (Node, Vector[String])] =
    instantiateKeeping(loader, data, path).map(m => (m.root, m.warnings))

  /** Instantiates a scene with the game's code as it is, dropping what it
    * cannot make, as Godot does: values of properties that the types no
    * longer have or cannot read (a property of another type now, an enum
    * case renamed), and connections whose signal or slot is gone or does not
    * fit, kept in the [[Made.residue]]; and the overrides of nodes that an
    * instanced scene no longer makes. A type that is gone, or game code that
    * throws while a node is made, leaves nothing to make: the error.
    */
  def instantiateKeeping(loader: SceneLoader, data: SceneData, path: String): Either[String, Made] = {
    var current = data
    val values = Vector.newBuilder[(String, String, Json)]
    val links = Vector.newBuilder[SceneConnection]
    val messages = Vector.newBuilder[String]
    var dropped = Vector.empty[String]
    var result: Option[Either[String, Made]] = None
    var attempts = 0
    def valueOf(nodePath: String, key: String): Option[Json] =
      current.nodes.find(_.path == nodePath).flatMap(_.props.collectFirst { case (k, v) if k == key => v })
    while(result.isEmpty) {
      attempts += 1
      try {
        val (root, warnings) = loader.scene(current, path).instantiateWithWarnings()
        // A property that the type no longer has, a value it cannot read,
        // in this scene's own file.
        val found = skipped(current, warnings, path)
        val own = found.map(_._1)
        found.foreach { (w, value) =>
          values += value
          messages += w.getMessage
        }
        val residueMessages = messages.result()
        val residue = Residue[String](values.result(),
          links.result().map(c => (c.from, c.signal, c.to, c.slot, c.oneShot, c.deferred)), data.resources)
        val said = residueMessages ++ dropped ++ warnings.filterNot(own.contains).map(_.getMessage)
        result = Some(Right(Made(root, residue, residueMessages, dropped, said)))
      } catch {
        case e: SceneError if attempts < 1000 =>
          val connection = current.connections.find(c => e.getMessage.contains(s"${c.from}.${c.signal} -> ${c.to}.${c.slot}"))
          // Only what this scene adds to or changes in an instanced one is
          // dropped: an override, a node whose parent is gone. A node that
          // cannot be made is an error.
          def droppable(p: String): Boolean = current.nodes.find(_.path == p).exists { n =>
            (n.nodeType.isEmpty && n.instance.isEmpty) || e.detail.startsWith("the parent '")
          }
          (e.nodePath, e.property, connection) match {
            // A value that the code cannot read any more: of another type.
            case (Some(p), Some(k), _) if e.file == path && valueOf(p, k).isDefined =>
              values += ((p, k, valueOf(p, k).get))
              messages += e.getMessage
              current = current.copy(nodes = current.nodes.map(n =>
                if(n.path == p) n.copy(props = n.props.filterNot(_._1 == k)) else n))
            case (Some(p), _, _) if p != "." && droppable(p) =>
              def under(q: String): Boolean = q == p || q.startsWith(p + "/")
              current = current.copy(
                nodes = current.nodes.filterNot(n => under(n.path)),
                connections = current.connections.filterNot(c => under(c.from) || under(c.to))
              )
              dropped :+= e.getMessage
            case (None, _, Some(c)) =>
              current = current.copy(connections = current.connections.filterNot(_ == c))
              // Its two ends are there: what does not fit is of the code.
              if(e.detail.endsWith(s"no node '${c.from}'") || e.detail.endsWith(s"no node '${c.to}'")) dropped :+= e.getMessage
              else {
                links += c
                messages += e.getMessage
              }
            case _ => result = Some(Left(e.getMessage))
          }
        case e: SceneError => result = Some(Left(e.getMessage))
        // The game's code failed while a node was made or set.
        case NonFatal(e) => result = Some(Left(s"the game's code failed while making it: $e"))
        case e: LinkageError => result = Some(Left(s"the game's code failed while making it: $e"))
      }
    }
    result.get
  }

  /** A document of a scene given as text, not saved anywhere yet. */
  def fromText(text: String, path: String, loader: SceneLoader, host: TreeHost): SceneDocument = {
    val scene = loader.parse(text, path)
    val (root, warnings) = scene.instantiateWithWarnings()
    val doc = new SceneDocument(path, loader, host)
    doc.loadWarnings = warnings.map(_.getMessage)
    doc.setRoot(Some(root))
    doc.keepSkipped(scene.data, warnings)
    doc.history.markSaved()
    doc
  }
}
