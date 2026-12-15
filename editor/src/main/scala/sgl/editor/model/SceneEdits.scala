package sgl.editor.model

import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** The edits of the scene dock and the viewport, made into commands: what
  * the panels call. Each returns an error message instead of a command when
  * the edit does not make sense, and runs nothing then.
  */
object SceneEdits {

  /** Creates a node of a type: as the root of an empty scene, or as a child
    * of `parent` (the root by default), Godot's "Add Child Node".
    */
  def addNode(doc: SceneDocument, typeName: String, parent: Option[Node] = None): Either[String, Node] =
    for {
      nodeType <- doc.registry.get(typeName).toRight(s"No node type named '$typeName'")
      _ <- if(nodeType.isAbstract) Left(s"$typeName is abstract and cannot be created") else Right(())
      under <- parentFor(doc, parent)
    } yield {
      val node: Node = nodeType.create()
      node.name = shortName(typeName)
      doc.execute(new AddNode(doc, under, node, label = s"Create $typeName"))
      doc.selectOnly(node)
      node
    }

  /** Where new nodes go: the given parent, else the root; None for an empty
    * scene, where the node becomes the root.
    */
  private def parentFor(doc: SceneDocument, parent: Option[Node]): Either[String, Option[Node]] =
    parent match {
      case Some(p) if !doc.contains(p) => Left(s"$p is not in the scene")
      case Some(p) => Right(Some(p))
      case None => Right(doc.root)
    }

  /** The name a node of a type gets: the class name without its package. */
  def shortName(typeName: String): String = typeName.substring(typeName.lastIndexOf('.') + 1)

  /** Instances the scene at `path` as a child of `parent` (the root by
    * default), Godot's "Instantiate Child Scene". In an empty scene, the
    * instance becomes the root, as "inherits" would in Godot.
    */
  def instanceScene(doc: SceneDocument, path: String, parent: Option[Node] = None, at: Option[Vec2] = None): Either[String, Node] =
    for {
      under <- parentFor(doc, parent)
      _ <- if(doc.path.nonEmpty && path == doc.path) Left("A scene cannot instance itself") else Right(())
      node <-
        try {
          doc.loader.forget(path)
          Right(doc.loader.loadScene(path).instantiate())
        } catch { case e: SceneError => Left(e.getMessage) }
      _ <- under match {
        case None => Right(())
        case Some(p) => if(instancesScene(doc, p, path)) Left(s"$path would instance itself") else Right(())
      }
    } yield {
      (node, at) match {
        case (n: Node2D, Some(p)) => n.globalPosition = p
        case _ => ()
      }
      doc.execute(new AddNode(doc, under, node, label = s"Instantiate ${ProjectName(path)}"))
      doc.selectOnly(node)
      node
    }

  // Whether `node` or one of its ancestors is an instance of `path`, so that
  // adding an instance of `path` under it would recurse.
  private def instancesScene(doc: SceneDocument, node: Node, path: String): Boolean = {
    var current: Node | Null = node
    var found = false
    while(current != null && !found) {
      found = current.nn.sceneFilePath == path && !doc.root.exists(_ eq current)
      current = current.nn.getParent
    }
    found
  }

  /** A Sprite2D showing the texture at `path`, at `at` in the canvas,
    * as dropping an image on Godot's viewport makes.
    */
  def addSprite(doc: SceneDocument, texturePath: String, at: Vec2, parent: Option[Node] = None): Either[String, Node] =
    for {
      under <- parentFor(doc, parent)
      texture <- doc.loader.load(ResourceKinds.Texture, texturePath).flatMap {
        case t: Texture2D => Right(t)
        case other => Left(s"$texturePath is not a texture: $other")
      }
    } yield {
      val sprite = new Sprite2D
      sprite.name = {
        val file = texturePath.substring(texturePath.lastIndexOf('/') + 1)
        val dot = file.lastIndexOf('.')
        val base = if(dot > 0) file.substring(0, dot) else file
        if(base.isEmpty) "Sprite2D" else base.capitalize
      }
      sprite.texture = Some(texture)
      under.foreach(p => p.addChild(sprite))
      sprite.globalPosition = at
      under.foreach(p => p.removeChild(sprite))
      doc.execute(new AddNode(doc, under, sprite, label = s"Create Sprite2D"))
      doc.selectOnly(sprite)
      sprite
    }

  /** Removes nodes; a node below another one removed goes with it. */
  def remove(doc: SceneDocument, nodes: Seq[Node]): Either[String, Unit] = {
    val tops = topmost(doc, nodes)
    val foreign = tops.flatMap(doc.foreignReason(_, "deleted")).headOption
    if(tops.isEmpty) Left("Nothing to delete")
    else if(foreign.isDefined) Left(foreign.get)
    else {
      doc.execute(new Batch(if(tops.size == 1) s"Remove ${tops.head.name}" else s"Remove ${tops.size} nodes",
        tops.map(n => new RemoveNode(doc, n))))
      doc.clearSelection()
      Right(())
    }
  }

  /** Duplicates nodes next to themselves, Godot's "Duplicate" (Ctrl+D): the
    * copies have the properties, groups and children the scene saves of the
    * originals; an instance is instanced again with its overrides.
    * Connections are not copied.
    */
  def duplicate(doc: SceneDocument, nodes: Seq[Node]): Either[String, Vector[Node]] = {
    val tops = topmost(doc, nodes).filterNot(n => doc.root.exists(_ eq n))
    if(tops.isEmpty) Left("Select nodes other than the root to duplicate")
    else {
      val root = doc.root.get
      val copies = tops.map(n => n -> NodeCopier.copy(n, root, doc.loader))
      doc.execute(new Batch(if(tops.size == 1) s"Duplicate ${tops.head.name}" else s"Duplicate ${tops.size} nodes",
        copies.map((original, copy) => new AddNode(doc, Some(original.getParent.nn), copy, Insert.After(original)))))
      doc.select(copies.map(_._2))
      Right(copies.map(_._2))
    }
  }

  /** Renames a node. */
  def rename(doc: SceneDocument, node: Node, newName: String): Either[String, Unit] = {
    val clean = newName.trim
    if(clean.isEmpty) Left("A name cannot be empty")
    else if(clean == node.name) Right(())
    else if(doc.isForeign(node)) Left(doc.foreignReason(node, "renamed").get)
    else {
      doc.execute(new Rename(node, clean))
      Right(())
    }
  }

  /** Moves nodes onto, above or below another, as rows dropped in the scene
    * dock: under it, or next to it under its parent.
    */
  def move(doc: SceneDocument, nodes: Seq[Node], target: Node, position: DropTarget): Either[String, Unit] = {
    val moved = topmost(doc, nodes).filterNot(n => doc.root.exists(_ eq n))
    val (parent, insertAt) = position match {
      case DropTarget.Onto => (Some(target), None)
      case DropTarget.Above => (target.parent, Some(target))
      case DropTarget.Below => (target.parent, Some(target))
    }
    val foreign = moved.flatMap(doc.foreignReason(_, "moved")).headOption
    parent match {
      case _ if moved.isEmpty => Left("Nothing to move")
      case _ if foreign.isDefined => Left(foreign.get)
      case None => Left("Nothing can be put next to the root")
      case Some(p) if !doc.contains(p) => Left("Nodes can only go under nodes of the scene")
      case Some(p) if moved.exists(n => (n eq p) || n.isAncestorOf(p)) => Left("A node cannot go under itself")
      case Some(p) =>
        // Commands run in order: each goes after the one before.
        var previous: Option[Node] = None
        val commands = moved.map { n =>
          val where = (previous, insertAt, position) match {
            case (Some(prev), _, _) => Insert.After(prev)
            case (None, Some(t), DropTarget.Below) => Insert.After(t)
            case (None, Some(t), _) => Insert.Before(t)
            case (None, None, _) => Insert.End
          }
          previous = Some(n)
          if(n.getParent eq p) new MoveTo(n, where) else new Reparent(n, p, where)
        }
        doc.execute(new Batch(if(moved.size == 1) s"Move ${moved.head.name}" else s"Move ${moved.size} nodes", commands))
        Right(())
    }
  }

  /** Moves a node among its siblings by one, Godot's Move Up (Ctrl+Up) and
    * Move Down (Ctrl+Down).
    */
  def moveBy(doc: SceneDocument, node: Node, delta: Int): Either[String, Unit] = node.getParent match {
    case null => Left("The root cannot move")
    case p: Node =>
      val to = node.index + delta
      if(doc.isForeign(node)) Left(doc.foreignReason(node, "moved").get)
      else if(to < 0 || to >= p.childCount || !doc.contains(p)) Left("It cannot move further")
      else {
        doc.execute(new MoveNode(node, to))
        Right(())
      }
  }

  /** The nodes of the scene among `nodes`, without those below another one,
    * in tree order.
    */
  def topmost(doc: SceneDocument, nodes: Seq[Node]): Vector[Node] = {
    val inScene = nodes.filter(doc.contains).distinct
    val tops = inScene.filterNot(n => inScene.exists(o => (o ne n) && o.isAncestorOf(n)))
    val order = doc.root.map(_.selfAndDescendants.zipWithIndex.map((n, i) => (n: AnyRef) -> i).toMap).getOrElse(Map.empty)
    tops.sortBy(n => order.getOrElse(n, Int.MaxValue)).toVector
  }

  // Why a node cannot be replaced or moved out of where it is: made by
  // another scene, or the root of an instance.
  private def structural(doc: SceneDocument, node: Node, verb: String): Option[String] =
    doc.foreignReason(node, verb).orElse(
      if(doc.isInstance(node)) Some(s"${node.name} is an instance of ${node.sceneFilePath}: it cannot be $verb (Make Local first)")
      else None)

  /** Gives a node another type, Godot's "Change Type": a new node of that
    * type in its place, with its name, children, groups, the values of the
    * properties both types have, and the connections the new type can keep.
    */
  def changeType(doc: SceneDocument, node: Node, typeName: String): Either[String, (Node, Vector[String])] =
    for {
      nodeType <- doc.registry.get(typeName).toRight(s"No node type named '$typeName'")
      _ <- if(nodeType.isAbstract) Left(s"$typeName is abstract and cannot be created") else Right(())
      _ <- if(!doc.contains(node)) Left(s"$node is not in the scene") else Right(())
      _ <- structural(doc, node, "given another type").toLeft(())
      _ <- if(doc.root.exists(r => (r eq node) && r.sceneInheritedPath.nonEmpty)) Left("The root of an inherited scene keeps its type") else Right(())
    } yield {
      val made: Node = nodeType.create()
      val context = DecodeContext.standalone(doc.loader)
      (doc.typeOf(node), doc.typeOf(made)) match {
        case (Some(from), Some(to)) =>
          from.properties.foreach { p =>
            to.property(p.name).foreach { q =>
              val _ = q.asInstanceOf[Property[Node, Any]].decodeInto(made, p.asInstanceOf[Property[Node, Any]].encode(node, EncodeContext.standalone), context)
            }
          }
        case _ => ()
      }
      node.persistentGroups.foreach(made.addToGroup(_, persistent = true))
      val command = new ReplaceNode(doc, node, made, s"Change type of ${node.name} to ${shortName(typeName)}", moveChildren = true)
      doc.execute(command)
      doc.selectOnly(made)
      (made, command.lost.map(l => s"The connection $l does not fit ${shortName(typeName)}: dropped"))
    }

  /** Makes a node the root of the scene, Godot's "Make Scene Root". */
  def makeRoot(doc: SceneDocument, node: Node): Either[String, Unit] =
    if(doc.root.exists(_ eq node)) Left(s"${node.name} is the root already")
    else if(!doc.contains(node)) Left(s"$node is not in the scene")
    else if(doc.root.exists(_.sceneInheritedPath.nonEmpty)) Left("An inherited scene keeps its root")
    else structural(doc, node, "made the root").toLeft(()).map { _ =>
      doc.execute(new MakeRoot(doc, node))
    }

  /** Moves nodes under a new node of a type, made where the first one was,
    * Godot's "Reparent to New Node".
    */
  def reparentToNew(doc: SceneDocument, nodes: Seq[Node], typeName: String): Either[String, Node] = {
    val moved = topmost(doc, nodes).filterNot(n => doc.root.exists(_ eq n))
    for {
      nodeType <- doc.registry.get(typeName).toRight(s"No node type named '$typeName'")
      _ <- if(nodeType.isAbstract) Left(s"$typeName is abstract and cannot be created") else Right(())
      first <- moved.headOption.toRight("Select nodes other than the root")
      _ <- moved.flatMap(doc.foreignReason(_, "moved")).headOption.toLeft(())
    } yield {
      val made: Node = nodeType.create()
      made.name = shortName(typeName)
      val parent = first.getParent.nn
      val commands = new AddNode(doc, Some(parent), made, Insert.Before(first)) +: moved.map(n => new Reparent(n, made))
      doc.execute(new Batch(s"Reparent to new ${shortName(typeName)}", commands))
      doc.selectOnly(made)
      made
    }
  }

  /** Makes an instance the scene's own nodes, Godot's "Make Local". */
  def makeLocal(doc: SceneDocument, node: Node): Either[String, Unit] =
    if(!doc.isInstance(node)) Left(s"${node.name} is not an instance of another scene")
    else {
      doc.execute(new MakeLocal(doc, node))
      doc.editableInstances -= node
      Right(())
    }

  /** Copies of nodes for the clipboard, Godot's Copy (Ctrl+C): what the
    * scene saves of them, kept apart, each pasted as often as wanted.
    */
  def copy(doc: SceneDocument, nodes: Seq[Node]): Either[String, Vector[Node]] = {
    val tops = topmost(doc, nodes).filterNot(n => doc.root.exists(_ eq n))
    if(tops.isEmpty) Left("Select nodes other than the root to copy")
    else {
      // Each copy under a holder that owns it as a scene root would, so that
      // pasting copies it again, an instance as an instance.
      Right(tops.map { n =>
        val holder = new Node
        val c = NodeCopier.copy(n, doc.root.get, doc.loader)
        holder.addChild(c)
        c.selfAndDescendants.foreach(d => if(d.owner.isEmpty) d.owner = Some(holder))
        c
      })
    }
  }

  /** Pastes copies of what [[copy]] made under a node (the root by
    * default), Godot's Paste (Ctrl+V).
    */
  def paste(doc: SceneDocument, clipboard: Seq[Node], parent: Option[Node]): Either[String, Vector[Node]] =
    if(clipboard.isEmpty) Left("Nothing to paste")
    else parentFor(doc, parent).flatMap {
      case None => Left("Create a root node first")
      case Some(under) =>
        val made = clipboard.toVector.map(c => NodeCopier.copy(c, c.getParent.nn, doc.loader))
        doc.execute(new Batch(if(made.size == 1) s"Paste ${made.head.name}" else s"Paste ${made.size} nodes",
          made.map(n => new AddNode(doc, Some(under), n))))
        doc.select(made)
        Right(made)
    }

  /** Connects a signal to a slot, for the Node tab's dialog. */
  def connect(doc: SceneDocument, connection: SlotConnection): Either[String, Unit] = {
    val c = connection
    if(!doc.contains(c.from) || !doc.contains(c.to)) Left("Both nodes must be in the scene")
    else if(Connections.find(doc, c).isDefined) Left(s"${c.signal} is already connected to ${c.slot}")
    else if(!Connections.compatibleSlots(doc, c.from, c.signal, c.to).exists(_.name == c.slot))
      Left(s"The slot ${c.slot} cannot take the signal ${c.signal}")
    else {
      doc.execute(new Connect(doc, c))
      Right(())
    }
  }

  def disconnect(doc: SceneDocument, connection: SlotConnection): Either[String, Unit] =
    if(Connections.find(doc, connection).isEmpty) Left("No such connection")
    else if(doc.isForeignConnection(connection))
      Left(s"Can't operate on connections from a foreign scene! ${connection.signal} of ${doc.pathOf(connection.from)} " +
        s"to ${connection.slot} is made by the scene it comes from: disconnect it there")
    else {
      doc.execute(new Disconnect(doc, connection))
      Right(())
    }

  def addToGroup(doc: SceneDocument, node: Node, group: String): Either[String, Unit] = {
    val g = group.trim
    if(g.isEmpty) Left("A group needs a name")
    else if(node.persistentGroups.contains(g)) Left(s"${node.name} is already in $g")
    else {
      doc.execute(new SetGroup(node, g, add = true))
      Right(())
    }
  }

  def removeFromGroup(doc: SceneDocument, node: Node, group: String): Either[String, Unit] =
    if(!node.isInGroup(group)) Left(s"${node.name} is not in $group")
    else {
      doc.execute(new SetGroup(node, group, add = false))
      Right(())
    }
}

/** Where rows dropped in the scene dock go, relative to the row under them. */
enum DropTarget {
  case Above, Onto, Below
}

/** Moves a node among its siblings to a place given as an [[Insert]]. */
final class MoveTo(val node: Node, where: Insert) extends EditCommand {
  private var fromIndex = 0
  def name: String = s"Move ${node.name}"
  def run(): Unit = {
    fromIndex = node.index
    val p = node.getParent.nn
    Insert.place(p, node, where)
  }
  def undo(): Unit = node.getParent.nn.moveChild(node, fromIndex)
}

/** The name of a scene from its path, for labels. */
object ProjectName {
  def apply(path: String): String = path.substring(path.lastIndexOf('/') + 1).stripSuffix(".scene.json")
}
