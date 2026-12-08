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
    if(tops.isEmpty) Left("Nothing to delete")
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
    parent match {
      case _ if moved.isEmpty => Left("Nothing to move")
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
      if(to < 0 || to >= p.childCount || !doc.contains(p)) Left("It cannot move further")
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
