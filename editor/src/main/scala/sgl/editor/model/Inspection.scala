package sgl.editor.model

import scala.util.control.NonFatal

import sgl.engine.scenetree._

/** One class of properties in the inspector, Godot's section headed by the
  * class name, with its properties grouped by `@category`.
  */
final case class InspectorSection(className: String, groups: Vector[(Option[String], Vector[Property[Node, Any]])])

/** What the inspector shows and how it edits, without any widget: the
  * properties of the selection by class, their values as JSON, and the
  * commands that change them.
  *
  * Every edit goes through the property's codec: a widget gives a value as
  * JSON (a number, `[x, y]`, a resource reference), the codec decodes it into
  * the property's type. A kind without its own widget is edited as JSON text.
  */
object Inspection {

  /** The type all the nodes are instances of: the most derived one their
    * types have in common.
    */
  def commonType(registry: NodeRegistry, nodes: Seq[Node]): Option[NodeType[Node]] = {
    val types = nodes.flatMap(registry.nodeTypeOf)
    if(types.isEmpty || types.size != nodes.size) None
    else types.head.ancestry.find(t => types.forall(_.inherits(t))).map(_.asInstanceOf[NodeType[Node]])
  }

  /** The sections of the properties the nodes have in common, the most
    * derived class first, as Godot lists them.
    */
  def sections(registry: NodeRegistry, nodes: Seq[Node]): Vector[InspectorSection] =
    commonType(registry, nodes).map { t =>
      t.ancestry.flatMap { cls =>
        val own = cls.ownProperties.map(_.asInstanceOf[Property[Node, Any]])
        if(own.isEmpty) None
        else {
          val groups = own.groupBy(_.category).toVector
            .sortBy((category, props) => (category.isDefined, own.indexOf(props.head)))
          Some(InspectorSection(cls.name, groups))
        }
      }
    }.getOrElse(Vector.empty)

  /** A property name as the inspector shows it: `processMode` is "Process Mode". */
  def label(name: String): String = {
    val b = new StringBuilder
    name.iterator.zipWithIndex.foreach { (c, i) =>
      if(i == 0) b += c.toUpper
      else {
        if(c.isUpper && !name.charAt(i - 1).isUpper) b += ' '
        b += c
      }
    }
    b.result()
  }

  /** The value of a property as JSON, resources written in full. */
  def json(node: Node, property: Property[Node, Any]): Json = property.encode(node, EncodeContext.standalone)

  /** Whether the nodes all have the same value. */
  def sameOnAll(nodes: Seq[Node], property: Property[Node, Any]): Boolean =
    nodes.isEmpty || nodes.forall(n => property.sameValue(n, nodes.head))

  /** Whether the node has its default value, so that no revert arrow shows:
    * that of the scene that makes it for a node of an instance (or of the
    * inherited scene), else that of its type.
    */
  def isDefault(registry: NodeRegistry, node: Node, property: Property[Node, Any]): Boolean =
    reference(registry, node) match {
      case Some(ref) => property.sameValue(node, ref)
      case None =>
        registry.nodeTypeOf(node) match {
          case Some(t) if !t.isAbstract => t.isDefault(node, property)
          case _ => true
        }
    }

  /** The value the revert arrow gives back: see [[isDefault]]. */
  def defaultValue(registry: NodeRegistry, node: Node, property: Property[Node, Any]): Option[Any] =
    reference(registry, node) match {
      case Some(ref) => Some(property.get(ref))
      case None => registry.nodeTypeOf(node).filterNot(_.isAbstract).map(_.defaultValue(property))
    }

  /** The node that gives a node its values when this scene does not
    * override them, Godot's per-instance default: the same node in a fresh
    * instance of the scene that makes it. None for a node the scene makes
    * itself, whose default is that of its type.
    *
    * The scenes come from the loader of the node's tree, the editor's: what
    * the instances were made from.
    */
  def reference(registry: NodeRegistry, node: Node): Option[Node] = {
    val loader: Option[SceneLoader] = node.getTree match {
      case null => None
      case t => t.nn.host.resources match {
        case l: SceneLoader => Some(l)
        case _ => None
      }
    }
    loader.flatMap { l =>
      // The node, its owner, the owner of that... up to the scene root.
      val chain = Iterator.iterate(Option(node))(_.flatMap(_.owner)).takeWhile(_.isDefined).map(_.get).toVector
      val sceneRoot = chain.last
      def at(scene: String, from: Node): Option[Node] =
        fresh(l, scene).flatMap(f => if(from eq node) Some(f) else Option(f.getNodeOrNull[Node](from.getPathTo(node))))
      val inherited =
        if(sceneRoot.sceneInheritedPath.isEmpty) None
        else at(sceneRoot.sceneInheritedPath, sceneRoot)
      val found = inherited.orElse {
        if(chain.size < 2) None
        else {
          // The instance, owned by the scene, that made the node.
          val top = chain(chain.size - 2)
          if(top.sceneFilePath.nonEmpty) at(top.sceneFilePath, top) else None
        }
      }
      found.filter(ref => registry.nodeTypeOf(ref).exists(t => registry.nodeTypeOf(node).exists(_ eq t)))
    }
  }

  // Fresh instances of the scenes, by the parsed scene the loader keeps:
  // one that the loader reads again is a new one.
  private val freshInstances = new java.util.WeakHashMap[PackedScene, Node]()

  /** Drops the fresh instances kept: the game's code was loaded again, and
    * they are of its old classes.
    */
  def forget(): Unit = freshInstances.synchronized(freshInstances.clear())

  private def fresh(loader: SceneLoader, scene: String): Option[Node] =
    try {
      val packed = loader.loadScene(scene)
      Option(freshInstances.get(packed)).orElse {
        val made = packed.instantiate()
        freshInstances.put(packed, made)
        Some(made)
      }
    } catch { case NonFatal(_) => None }

  /** Decodes a value given as JSON for a property, loading resources with
    * the loader.
    */
  def decode(property: Property[Node, Any], json: Json, resources: ResourceLoader): Either[String, Any] =
    property.codec.decode(json, DecodeContext.standalone(resources))

  /** Sets a property of the nodes to a value: one command, or one step with
    * the commands before it while `mergeable` (during a drag).
    */
  def set(doc: SceneDocument, nodes: Seq[Node], property: Property[Node, Any], value: Any, mergeable: Boolean = false): Unit = {
    val targets = nodes.filter(doc.contains).toVector
    if(targets.nonEmpty) {
      val commands = targets.map(n => new SetProperty(n, property, property.get(n), value))
      val command = if(commands.size == 1) commands.head else new Batch(s"Set ${property.name}", commands)
      doc.execute(command, mergeable)
    }
  }

  /** Sets a property from JSON, as a text field or a dropped file gives it. */
  def setJson(doc: SceneDocument, nodes: Seq[Node], property: Property[Node, Any], json: Json, mergeable: Boolean = false): Either[String, Unit] =
    decode(property, json, doc.loader).map(v => set(doc, nodes, property, v, mergeable))

  /** Sets a property from JSON text, the fallback editor of every kind. */
  def setText(doc: SceneDocument, nodes: Seq[Node], property: Property[Node, Any], text: String): Either[String, Unit] =
    (try Right(Json.parse(text)) catch { case e: Exception => Left(s"Not JSON: ${e.getMessage}") })
      .flatMap(setJson(doc, nodes, property, _))

  /** Sets a resource property to the file at `path`, or clears an optional
    * one with an empty path.
    */
  def setResource(doc: SceneDocument, nodes: Seq[Node], property: Property[Node, Any], path: String): Either[String, Unit] =
    resourceKind(property.kind) match {
      case None => Left(s"${property.name} does not hold a resource")
      case Some((kind, optional)) =>
        if(path.isEmpty) {
          if(optional) setJson(doc, nodes, property, Json.Null) else Left(s"${property.name} cannot be empty")
        } else setJson(doc, nodes, property, Json.obj("type" -> Json.Str(kind), "path" -> Json.Str(path)))
    }

  /** The kind of resource a property holds, and whether it can be empty. */
  def resourceKind(kind: PropertyKind): Option[(String, Boolean)] = kind match {
    case PropertyKind.Resource(k) => Some((k, false))
    case PropertyKind.Optional(PropertyKind.Resource(k)) => Some((k, true))
    case _ => None
  }

  /** The path of the resource a property holds, "" for none. */
  def resourcePath(node: Node, property: Property[Node, Any]): String =
    json(node, property) match {
      case obj @ Json.Obj(_) => obj.field("path").collect { case Json.Str(p) => p }.getOrElse("")
      case _ => ""
    }

  /** Gives the nodes their default value back ([[defaultValue]]), Godot's
    * revert arrow.
    */
  def revert(doc: SceneDocument, nodes: Seq[Node], property: Property[Node, Any]): Unit = {
    val commands = nodes.filter(doc.contains).flatMap { n =>
      defaultValue(doc.registry, n, property).filterNot(v => property.codec.same(property.get(n), v))
        .map(v => new SetProperty(n, property, property.get(n), v))
    }.toVector
    if(commands.nonEmpty) doc.execute(if(commands.size == 1) commands.head else new Batch(s"Revert ${property.name}", commands))
  }

  /** Changes nodes with code that sets several properties (a preset), made
    * into one command over the properties `names`: what it changed, from the
    * values before.
    */
  def mutate(doc: SceneDocument, nodes: Seq[Node], names: Seq[String], label: String)(change: Node => Unit): Unit = {
    val targets = nodes.filter(doc.contains).toVector
    // Every property when none is named.
    def properties(n: Node) = if(names.isEmpty) Properties.all(doc.registry, n) else names.flatMap(Properties.find(doc.registry, n, _))
    val before = targets.map(n => n -> properties(n).map(p => p -> p.get(n)))
    targets.foreach(change)
    val commands = before.flatMap { (n, values) =>
      values.flatMap { (p, old) =>
        val now = p.get(n)
        if(p.codec.same(old, now)) None else Some(new SetProperty(n, p, old, now))
      }
    }
    commands.reverseIterator.foreach(_.undo())
    if(commands.nonEmpty) doc.execute(new Batch(label, commands))
  }

  /** Sets a property of each node to its own value, as an edit of one
    * component of a vector does on several nodes: one command.
    */
  def setEach(doc: SceneDocument, nodes: Seq[Node], property: Property[Node, Any], valueFor: Node => Either[String, Any],
      mergeable: Boolean = false): Either[String, Unit] = {
    val targets = nodes.filter(doc.contains).toVector
    val values = targets.map(n => valueFor(n).map(v => n -> v))
    values.collectFirst { case Left(e) => e } match {
      case Some(error) => Left(error)
      case None =>
        val commands = values.collect { case Right((n, v)) => new SetProperty(n, property, property.get(n), v) }
        if(commands.nonEmpty) doc.execute(if(commands.size == 1) commands.head else new Batch(s"Set ${property.name}", commands), mergeable)
        Right(())
    }
  }

  /** The value of a vector property of a node with one component replaced,
    * Godot's multi-node edit of `x` or `y`: the other stays the node's own.
    */
  def withComponent(node: Node, property: Property[Node, Any], component: Int, value: Double, resources: ResourceLoader): Either[String, Any] =
    json(node, property) match {
      case Json.Arr(values) if component >= 0 && component < values.size =>
        decode(property, Json.Arr(values.updated(component, Json.Num(value))), resources)
      case other => Left(s"${property.name} is not a vector: ${other.write}")
    }
}
