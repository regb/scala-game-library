package sgl.engine.scenetree

import scala.collection.mutable
import scala.util.control.NonFatal

/** A problem with a scene, naming the file, the node and the property it is
  * about when known.
  */
final class SceneError(val file: String, val nodePath: Option[String], val property: Option[String], val detail: String)
  extends RuntimeException({
    val where = List(
      Some(if(file.isEmpty) "<scene>" else file),
      nodePath.map(p => s"node '$p'"),
      property.map(p => s"property '$p'")
    ).flatten.mkString(", ")
    s"$where: $detail"
  })

/** A resource a scene refers to, by `{"res": id}`. */
final case class SceneResource(id: Int, kind: String, path: String)

/** One node of a scene file.
  *
  * It is one of three things: a new node of a type (`nodeType`), an instance
  * of another scene (`instance`, a resource id), or neither, the overrides of
  * a node that an instanced scene already made. A root that is an instance
  * makes an inherited scene.
  *
  * @param parent the path of the parent from the scene root, `.` for the
  *        root itself; None for the root.
  * @param props the properties that differ from the default, in the order of
  *        the type's properties.
  * @param unique the node has a unique name in the scene, Godot's
  *        `unique_name_in_owner`.
  * @param index where the node goes among the children of its parent, for
  *        a node added under a node that an instanced (or inherited) scene
  *        makes, as Godot saves `index`: the nodes of that scene come first
  *        otherwise.
  */
final case class SceneNode(
  name: String,
  parent: Option[String],
  nodeType: Option[String] = None,
  instance: Option[Int] = None,
  props: Vector[(String, Json)] = Vector.empty,
  groups: Vector[String] = Vector.empty,
  unique: Boolean = false,
  index: Option[Int] = None
) {
  /** The path of the node from the scene root. */
  def path: String = parent match {
    case None => "."
    case Some(".") => name
    case Some(p) => s"$p/$name"
  }
}

/** A signal of one node wired to a slot of another, paths from the scene
  * root. `deferred` is Godot's `CONNECT_DEFERRED`.
  */
final case class SceneConnection(
  from: String,
  signal: String,
  to: String,
  slot: String,
  oneShot: Boolean = false,
  deferred: Boolean = false
)

/** The content of a scene file, as data.
  *
  * {{{
  * {
  *   "format": 1,
  *   "resources": [
  *     {"id": 1, "type": "Scene", "path": "scenes/coin.scene.json"}
  *   ],
  *   "nodes": [
  *     {"name": "Level", "type": "Node2D"},
  *     {"name": "Player", "type": "game.Player", "parent": ".", "props": {
  *       "position": [120, 80],
  *       "speed": 140
  *     }},
  *     {"name": "Coin1", "instance": {"res": 1}, "parent": ".", "props": {
  *       "position": [300, 80]
  *     }}
  *   ],
  *   "connections": [
  *     {"from": "Coin1", "signal": "picked", "to": "Player", "slot": "onCoinPicked"}
  *   ]
  * }
  * }}}
  *
  * Nodes come after their parent, in tree order. `write` gives the same text
  * for the same data: one line per node and one per property, so that diffs
  * stay readable.
  */
final case class SceneData(
  resources: Vector[SceneResource],
  nodes: Vector[SceneNode],
  connections: Vector[SceneConnection]
) {

  def resource(id: Int): Option[SceneResource] = resources.find(_.id == id)

  /** The path of the scene this one inherits, when its root is an instance. */
  def inheritedScene: Option[String] = nodes.headOption.flatMap(_.instance).flatMap(resource).map(_.path)

  def toJson: Json = Json.obj(
    "format" -> Json.Num(SceneData.Format),
    "resources" -> Json.Arr(resources.map(SceneData.resourceJson)),
    "nodes" -> Json.Arr(nodes.map(SceneData.nodeJson)),
    "connections" -> Json.Arr(connections.map(SceneData.connectionJson))
  )

  /** The text of the scene file. */
  def write: String = {
    val out = new java.lang.StringBuilder
    out.append("{\n")
    out.append("  \"format\": ").append(SceneData.Format).append(",\n")
    def section(name: String, entries: Vector[String], last: Boolean): Unit = {
      out.append("  ").append(Json.quote(name)).append(": [")
      if(entries.nonEmpty) {
        out.append('\n')
        entries.iterator.zipWithIndex.foreach { (entry, i) =>
          out.append("    ").append(entry)
          if(i < entries.size - 1) out.append(',')
          out.append('\n')
        }
        out.append("  ")
      }
      out.append(']')
      if(!last) out.append(',')
      out.append('\n')
    }
    section("resources", resources.map(r => SceneData.resourceJson(r).write), last = false)
    section("nodes", nodes.map(SceneData.writeNode), last = false)
    section("connections", connections.map(c => SceneData.connectionJson(c).write), last = true)
    out.append("}\n")
    out.toString
  }
}

object SceneData {
  val Format = 1

  val empty: SceneData = SceneData(Vector.empty, Vector.empty, Vector.empty)

  private def resourceJson(r: SceneResource): Json =
    Json.obj("id" -> Json.Num(r.id), "type" -> Json.Str(r.kind), "path" -> Json.Str(r.path))

  private def connectionJson(c: SceneConnection): Json = {
    val fields = Vector(
      "from" -> Json.Str(c.from),
      "signal" -> Json.Str(c.signal),
      "to" -> Json.Str(c.to),
      "slot" -> Json.Str(c.slot)
    )
    val flags = Vector(
      Option.when(c.oneShot)("oneShot" -> Json.Bool(true)),
      Option.when(c.deferred)("deferred" -> Json.Bool(true))
    ).flatten
    Json.Obj(fields ++ flags)
  }

  private def nodeHeader(n: SceneNode): Vector[(String, Json)] = {
    val fields = Vector.newBuilder[(String, Json)]
    fields += "name" -> Json.Str(n.name)
    n.nodeType.foreach(t => fields += "type" -> Json.Str(t))
    n.instance.foreach(id => fields += "instance" -> Json.obj("res" -> Json.Num(id)))
    n.parent.foreach(p => fields += "parent" -> Json.Str(p))
    n.index.foreach(i => fields += "index" -> Json.Num(i))
    if(n.unique) fields += "unique" -> Json.Bool(true)
    if(n.groups.nonEmpty) fields += "groups" -> Json.Arr(n.groups.map(Json.Str(_)))
    fields.result()
  }

  private def nodeJson(n: SceneNode): Json = {
    val header = nodeHeader(n)
    Json.Obj(if(n.props.isEmpty) header else header :+ ("props" -> Json.Obj(n.props)))
  }

  // A node on one line, its properties one per line below.
  private def writeNode(n: SceneNode): String = {
    val header = Json.Obj(nodeHeader(n)).write
    if(n.props.isEmpty) header
    else {
      val props = n.props.map((key, value) => s"      ${Json.quote(key)}: ${value.write}").mkString(",\n")
      s"${header.dropRight(1)}, \"props\": {\n$props\n    }}"
    }
  }

  /** Parses the text of a scene file.
    *
    * @param file names the file in errors.
    * @throws SceneError if it is not a valid scene.
    */
  def parse(text: String, file: String = ""): SceneData = {
    val json =
      try Json.parse(text)
      catch { case e: Json.ParseError => throw new SceneError(file, None, None, s"invalid JSON: ${e.getMessage}") }
    fromJson(json, file)
  }

  /** Reads a scene from parsed JSON. */
  def fromJson(json: Json, file: String = ""): SceneData = {
    def fail(message: String, node: Option[String] = None, property: Option[String] = None): Nothing =
      throw new SceneError(file, node, property, message)

    json match {
      case Json.Obj(_) => ()
      case other => fail(s"a scene is a JSON object, got ${other.describe}")
    }
    json.field("format") match {
      case Some(Json.Num(n)) if n == Format => ()
      case Some(other) => fail(s"unsupported format $other, this engine reads format $Format")
      case None => fail("missing \"format\"")
    }

    def array(name: String): Vector[Json] = json.field(name) match {
      case None => Vector.empty
      case Some(Json.Arr(values)) => values
      case Some(other) => fail(s"\"$name\" must be an array, got ${other.describe}")
    }
    def string(obj: Json, key: String, what: String, node: Option[String] = None): String = obj.field(key) match {
      case Some(Json.Str(s)) => s
      case Some(other) => fail(s"\"$key\" of $what must be a string, got ${other.describe}", node)
      case None => fail(s"$what has no \"$key\"", node)
    }
    def optString(obj: Json, key: String, what: String, node: Option[String]): Option[String] = obj.field(key) match {
      case None => None
      case Some(Json.Str(s)) => Some(s)
      case Some(other) => fail(s"\"$key\" of $what must be a string, got ${other.describe}", node)
    }
    def int(value: Json, what: String, node: Option[String] = None): Int = value match {
      case Json.Num(n) if n == math.rint(n) => n.toInt
      case other => fail(s"$what must be a whole number, got ${other.describe}", node)
    }

    val resources = array("resources").zipWithIndex.map { (r, i) =>
      val what = s"resource #$i"
      SceneResource(
        int(r.field("id").getOrElse(fail(s"$what has no \"id\"")), s"the id of $what"),
        string(r, "type", what),
        string(r, "path", what)
      )
    }
    resources.groupBy(_.id).collectFirst { case (id, rs) if rs.size > 1 => id }
      .foreach(id => fail(s"two resources have the id $id"))

    def bool(obj: Json, key: String, what: String, node: Option[String] = None): Boolean = obj.field(key) match {
      case None => false
      case Some(Json.Bool(b)) => b
      case Some(other) => fail(s"\"$key\" of $what must be a boolean, got ${other.describe}", node)
    }

    val nodes = array("nodes").zipWithIndex.map { (n, i) =>
      val name = string(n, "name", s"node #$i")
      if(name.isEmpty) fail(s"node #$i has an empty name")
      val parent = optString(n, "parent", s"node '$name'", Some(name))
      val where = Some(SceneNode(name, parent).path)
      val nodeType = optString(n, "type", s"node '$name'", where)
      val instance = n.field("instance").map {
        case ref @ Json.Obj(_) =>
          val id = int(ref.field("res").getOrElse(fail("\"instance\" must be {\"res\": id}", where)), "the instance id", where)
          if(!resources.exists(_.id == id)) fail(s"the instance refers to the resource $id, which is not listed", where)
          id
        case other => fail(s"\"instance\" must be {\"res\": id}, got ${other.describe}", where)
      }
      val props = n.field("props") match {
        case None => Vector.empty
        case Some(Json.Obj(fields)) => fields
        case Some(other) => fail(s"\"props\" must be an object, got ${other.describe}", where)
      }
      val groups = n.field("groups") match {
        case None => Vector.empty
        case Some(Json.Arr(values)) => values.map {
          case Json.Str(g) => g
          case other => fail(s"a group must be a string, got ${other.describe}", where)
        }
        case Some(other) => fail(s"\"groups\" must be an array, got ${other.describe}", where)
      }
      if(nodeType.isDefined && instance.isDefined) fail("a node has a \"type\" or an \"instance\", not both", where)
      val index = n.field("index").map { value =>
        val i = int(value, "\"index\"", where)
        if(i < 0) fail(s"\"index\" must not be negative, got $i", where)
        i
      }
      if(index.isDefined && parent.isEmpty) fail("the root has no \"index\"", where)
      SceneNode(name, parent, nodeType, instance, props, groups, bool(n, "unique", s"node '$name'", where), index)
    }
    if(nodes.isEmpty) fail("a scene needs at least one node")
    if(nodes.head.parent.isDefined) fail("the first node is the root and has no \"parent\"", Some(nodes.head.name))
    nodes.tail.find(_.parent.isEmpty).foreach(n => fail("only the first node can be without \"parent\"", Some(n.name)))
    if(nodes.head.nodeType.isEmpty && nodes.head.instance.isEmpty) fail("the root needs a \"type\"", Some("."))

    val connections = array("connections").zipWithIndex.map { (c, i) =>
      val what = s"connection #$i"
      SceneConnection(
        string(c, "from", what),
        string(c, "signal", what),
        string(c, "to", what),
        string(c, "slot", what),
        bool(c, "oneShot", what),
        bool(c, "deferred", what)
      )
    }
    SceneData(resources, nodes, connections)
  }
}

/** A scene ready to be turned into nodes, Godot's `PackedScene`.
  *
  * Made by a [[SceneLoader]], from a file (`loadScene`), a text (`parse`) or a
  * tree (`pack`), and instantiated through the loader's registry.
  */
final class PackedScene private[scenetree] (val data: SceneData, val path: String, val loader: SceneLoader) extends Resource {

  def resourceKind: String = ResourceKinds.Scene
  def resourcePath: String = path

  /** The text of the scene file. */
  def write: String = data.write

  /** A new tree of nodes from the scene, Godot's `instantiate`.
    *
    * The nodes are not in a tree: add the root to one. Every node of the
    * scene has the root as `owner`; the nodes of an instanced scene keep the
    * root of that instance as theirs. The root's `sceneFilePath` is the path
    * of this scene. Signal connections are made, and saved again by `pack`.
    *
    * As in Godot, a property that the type of its node does not have (it was
    * renamed or removed since the scene was saved) is skipped with a
    * warning, given to the loader's [[SceneLoader.onWarning]]; see
    * [[instantiateWithWarnings]].
    *
    * @throws SceneError naming the file, node and property of a problem.
    */
  def instantiate(): Node = instantiate(Nil, loader.onWarning)

  /** [[instantiate]], and the problems it skipped (unknown properties, a
    * connection listed twice), each naming its file, node and property.
    */
  def instantiateWithWarnings(): (Node, Vector[SceneError]) = {
    val warnings = Vector.newBuilder[SceneError]
    val root = instantiate(Nil, warnings += _)
    (root, warnings.result())
  }

  /** A new scene that inherits this one, Godot's "New Inherited Scene": the
    * nodes of this scene, whose root has no `sceneFilePath` but this scene as
    * its `sceneInheritedPath`. Packed, it is saved as an instance of this
    * scene with what was changed and added.
    */
  def instantiateInherited(): Node = {
    if(path.isEmpty) throw new IllegalStateException("A scene without a path cannot be inherited")
    val root = instantiate()
    root.sceneFilePath = ""
    root.sceneInheritedPath = path
    root
  }

  private[scenetree] def instantiate(stack: List[String], warn: SceneError => Unit): Node = {
    val here = SceneLoader.normalizePath(path)
    if(path.nonEmpty && stack.contains(here)) {
      throw new SceneError(path, None, None, s"the scene instances itself: ${(here :: stack).reverse.mkString(" -> ")}")
    }
    val innerStack = if(path.isEmpty) stack else here :: stack
    val registry = loader.registry
    val decode = new DecodeContext {
      def resolveResource(ref: Json, kind: String): Either[String, Any] = ref.field("res") match {
        case Some(Json.Num(id)) =>
          data.resource(id.toInt) match {
            case None => Left(s"the resource ${id.toInt} is not listed")
            case Some(r) if r.kind != kind => Left(s"the resource ${r.id} is a ${r.kind}, not a $kind")
            case Some(r) => loader.load(kind, r.path)
          }
        case _ => Left(s"expected a resource reference {\"res\": id}, got ${ref.describe}")
      }
    }

    var root: Node | Null = null
    val byPath = mutable.HashMap.empty[String, Node]
    def lookup(p: String): Option[Node] =
      byPath.get(p).orElse(if(root == null) None else Option(root.notNull.resolvePath(p)))

    data.nodes.foreach { entry =>
      val nodePath = entry.path
      def fail(message: String, property: Option[String] = None): Nothing =
        throw new SceneError(path, Some(nodePath), property, message)

      val parentNode = entry.parent.map { p =>
        lookup(p).getOrElse(fail(s"the parent '$p' is not in the scene (a node comes after its parent)"))
      }
      val (node, isNew) = (entry.nodeType, entry.instance) match {
        case (Some(typeName), _) =>
          val nodeType = registry.get(typeName).getOrElse(fail(s"unknown node type '$typeName'"))
          if(nodeType.isAbstract) fail(s"the node type '$typeName' is abstract")
          (nodeType.create(): Node, true)
        case (None, Some(id)) =>
          val resource = data.resource(id).getOrElse(fail(s"the resource $id is not listed"))
          if(resource.kind != ResourceKinds.Scene) fail(s"the instance refers to a ${resource.kind}, not a Scene")
          val sub =
            try loader.loadScene(resource.path)
            catch { case e: SceneError => fail(s"cannot load the instanced scene: ${e.getMessage}") }
          val instanced =
            try sub.instantiate(innerStack, warn)
            catch { case e: SceneError => fail(s"cannot instance ${resource.path}: ${e.getMessage}") }
          // A root that is an instance: this scene inherits that one.
          if(entry.parent.isEmpty) instanced.sceneInheritedPath = resource.path
          (instanced, true)
        case (None, None) =>
          val existing = parentNode.flatMap(p => Option(p.getChildNamed(entry.name)))
          (existing.getOrElse(fail("no node of an instanced scene to override here")), false)
      }

      if(isNew) {
        parentNode.foreach { p =>
          if(p.getChildNamed(entry.name) != null) fail(s"two nodes are named '${entry.name}' under '${entry.parent.get}'")
        }
        node.name = entry.name
      }

      val nodeType = registry.nodeTypeOf(node).getOrElse(fail(s"${Node.className(node)} has no registered node type"))
      entry.props.foreach { (key, value) =>
        nodeType.property(key) match {
          // Godot drops what it does not know, so that a scene still opens
          // after a property of its classes was renamed or removed.
          case None => warn(new SceneError(path, Some(nodePath), Some(key), s"${nodeType.name} has no property '$key'"))
          case Some(property) => property.decodeInto(node, value, decode).left.foreach { message =>
            if(loader.lenientValues) warn(new SceneError(path, Some(nodePath), Some(key), message)) else fail(message, Some(key))
          }
        }
      }
      entry.groups.foreach(node.addToGroup(_, persistent = true))

      if(isNew) parentNode match {
        case None => root = node
        case Some(p) =>
          p.addChild(node)
          // Among the nodes an instanced scene made, where it was saved.
          entry.index.foreach(i => if(i < p.childCount - 1) p.moveChild(node, i))
          node.owner = Some(root.notNull)
      }
      if(entry.unique) {
        try node.uniqueNameInOwner = true
        catch { case e: IllegalStateException => fail(e.getMessage) }
      }
      byPath(nodePath) = node
    }

    val sceneRoot = root.notNull
    data.connections.foreach { c =>
      val described = s"connection ${c.from}.${c.signal} -> ${c.to}.${c.slot}"
      def fail(message: String): Nothing = throw new SceneError(path, None, None, s"$described: $message")
      val from = lookup(c.from).getOrElse(fail(s"no node '${c.from}'"))
      val to = lookup(c.to).getOrElse(fail(s"no node '${c.to}'"))
      if(registry.isConnected(from, c.signal, to, c.slot)) warn(new SceneError(path, None, None, s"$described: listed twice"))
      else registry.connect(from, c.signal, to, c.slot, c.oneShot, Some(sceneRoot), c.deferred).left.foreach(fail)
    }
    sceneRoot.sceneFilePath = path
    sceneRoot
  }

  override def toString: String = s"PackedScene(${if(path.isEmpty) "<memory>" else path})"
}

object PackedScene {
  /** Scene properties hold scenes by path. */
  given PropertyCodec[PackedScene] = PropertyCodec.resource[PackedScene](ResourceKinds.Scene)

  /** Saves a tree as a scene, Godot's `PackedScene.pack`, with the loader's
    * registry. See [[ScenePacker]] for what is saved.
    */
  def pack(root: Node, loader: SceneLoader, path: String = ""): PackedScene = loader.pack(root, path)
}

/** Turns a tree of nodes into [[SceneData]], with Godot's rules:
  *
  *  - the root is saved with its type, or, for an inherited scene (its
  *    `sceneInheritedPath` is set), as an instance of the inherited scene;
  *  - a node is saved if its owner is the root; a node without owner (added
  *    by code) is not, nor what is below it;
  *  - a node with a `sceneFilePath` is saved as an instance of that scene,
  *    with the properties that differ from a fresh instance; the nodes the
  *    instance made are saved only for what differs from a fresh instance.
  *    Such a node cannot be renamed or moved: it would be lost, so it is an
  *    error;
  *  - a typed node is saved with the properties that differ from a fresh
  *    node of its type, in the order of the type's properties. Its class must
  *    be registered: a subclass would be saved as its registered ancestor;
  *  - a node added under a node made by an instance, before some of the
  *    nodes that the instance makes there, is saved with its `index` among
  *    the children, as Godot does;
  *  - persistent groups and unique names are saved, and persistent
  *    connections whose two ends are saved, once each, except those an
  *    instanced or inherited scene made itself;
  *  - resources are numbered in the order they are first met, but those of
  *    `keep` (the resources of the file the scene was read from), which keep
  *    their ids, as Godot keeps them: a new resource takes an id after them.
  *    They are listed by id.
  */
private[scenetree] object ScenePacker {

  def pack(root: Node, path: String, loader: SceneLoader, keep: Vector[SceneResource] = Vector.empty): SceneData = {
    val registry = loader.registry
    val resourceIds = mutable.LinkedHashMap.empty[(String, String), Int]
    val kept = keep.iterator.map(r => (r.kind, r.path) -> r.id).toMap
    var nextId = (keep.iterator.map(_.id) ++ Iterator(0)).max + 1
    def resourceId(kind: String, resourcePath: String): Int =
      resourceIds.getOrElseUpdate((kind, resourcePath), kept.get((kind, resourcePath)) match {
        case Some(id) => id
        case None if keep.isEmpty => resourceIds.size + 1
        case None =>
          nextId += 1
          nextId - 1
      })
    val encode = new EncodeContext {
      def resourceRef(kind: String, resourcePath: String): Json =
        Json.obj("res" -> Json.Num(resourceId(kind, resourcePath)))
    }
    def fail(node: Node, message: String, property: Option[String] = None): Nothing =
      throw new SceneError(path, Some(root.getPathTo(node)), property, message)

    def typeOf(node: Node): NodeType[Node] = registry.exactTypeOf(node) match {
      case Right(nodeType) => nodeType
      case Left(message) => fail(node, message)
    }

    def parentPath(node: Node): Option[String] =
      if(node eq root) None else Some(root.getPathTo(node.getParent.notNull))

    def finite(json: Json): Boolean = json match {
      case Json.Num(n) => !n.isNaN && !n.isInfinite
      case Json.Arr(values) => values.forall(finite)
      case Json.Obj(fields) => fields.forall((_, v) => finite(v))
      case _ => true
    }

    def encodeValue(node: Node, property: Property[Node, ?]): Json = {
      val json =
        try property.encode(node, encode)
        catch { case NonFatal(e) => fail(node, s"cannot be saved: ${e.getMessage}", Some(property.name)) }
      if(!finite(json)) fail(node, s"the codec wrote a number JSON cannot hold: ${property.get(node)}", Some(property.name))
      json
    }

    // Properties of `node` that differ from `reference`, or from defaults.
    def diff(node: Node, nodeType: NodeType[Node], reference: Option[Node]): Vector[(String, Json)] =
      nodeType.properties.flatMap { property =>
        val same = reference match {
          case Some(ref) => property.sameValue(node, ref)
          case None => nodeType.isDefault(node, property)
        }
        if(same) None else Some(property.name -> encodeValue(node, property))
      }

    def freshInstance(node: Node, scenePath: String): Node =
      try loader.loadScene(scenePath).instantiate(Nil, _ => ())
      catch { case e: SceneError => fail(node, s"cannot load its scene $scenePath: ${e.getMessage}") }

    val entries = Vector.newBuilder[SceneNode]
    // The nodes that the file makes again, saved or made by an instance.
    val present = mutable.HashSet.empty[Node]

    // A node the root owns; `index` for one under a node of an instance.
    def visitOwned(node: Node, index: Option[Int] = None): Unit = {
      present += node
      val nodeType = typeOf(node)
      if(node.sceneFilePath.nonEmpty) {
        val fresh = freshInstance(node, node.sceneFilePath)
        // A root of another type than the scene's is compared with defaults.
        val reference = if(registry.nodeTypeOf(fresh).exists(_ eq nodeType)) Some(fresh) else None
        entries += SceneNode(
          node.name,
          parentPath(node),
          instance = Some(resourceId(ResourceKinds.Scene, node.sceneFilePath)),
          props = diff(node, nodeType, reference),
          groups = node.persistentGroups.filterNot(fresh.persistentGroups.contains),
          unique = node.uniqueNameInOwner && !fresh.uniqueNameInOwner,
          index = index
        )
        visitInstanceChildren(node, fresh, node, inherited = false)
        fresh.free()
      } else {
        entries += SceneNode(
          node.name,
          parentPath(node),
          nodeType = Some(nodeType.name),
          props = diff(node, nodeType, None),
          groups = node.persistentGroups,
          unique = node.uniqueNameInOwner,
          index = index
        )
        node.children.foreach(child => if(child.owner.exists(_ eq root)) visitOwned(child))
      }
    }

    // The children of a node made by an instance (or by the inherited scene),
    // `reference` being the same node in a fresh instance.
    def visitInstanceChildren(node: Node, reference: Node, instanceRoot: Node, inherited: Boolean): Unit =
      node.children.foreach { child =>
        val ownedHere = child.owner.exists(_ eq root)
        val counterpart = reference.getChildNamed(child.name)
        // In an inherited scene, the root owns the nodes of the inherited
        // scene too: a node is from there if it is in a fresh copy.
        if(ownedHere && !(inherited && counterpart != null)) {
          // Saved with its index if a node of the scene comes after it: it
          // would come back after them otherwise.
          def madeByScene(sibling: Node): Boolean =
            if(inherited) reference.getChildNamed(sibling.name) != null
            else sibling.owner.exists(o => (o eq instanceRoot) || instanceRoot.isAncestorOf(o))
          val later = node.children.drop(child.index + 1)
          visitOwned(child, if(later.exists(madeByScene)) Some(child.index) else None)
        }
        else if(counterpart != null) visitInstanced(child, counterpart.notNull, instanceRoot, inherited)
        else if(child.owner.exists(o => (o eq instanceRoot) || instanceRoot.isAncestorOf(o))) {
          val scene = if(inherited) instanceRoot.sceneInheritedPath else instanceRoot.sceneFilePath
          fail(child, s"$scene makes no node at this place: a node made by an instance was renamed or moved, " +
            "which a scene cannot save (it would be lost)")
        }
        // Else it was added by code, and is not saved.
      }

    def visitInstanced(node: Node, reference: Node, instanceRoot: Node, inherited: Boolean): Unit = {
      present += node
      val nodeType = typeOf(node)
      val sameType = registry.nodeTypeOf(reference).exists(_ eq nodeType)
      val props = diff(node, nodeType, if(sameType) Some(reference) else None)
      val groups = node.persistentGroups.filterNot(reference.persistentGroups.contains)
      val unique = node.uniqueNameInOwner && !reference.uniqueNameInOwner
      if(props.nonEmpty || groups.nonEmpty || unique) {
        entries += SceneNode(node.name, parentPath(node), props = props, groups = groups, unique = unique)
      }
      visitInstanceChildren(node, reference, instanceRoot, inherited)
    }

    // The persistent connections between nodes of `top` that `saved` accepts,
    // made by `top` itself (or by code), paths from `top`.
    def persistentConnections(top: Node, saved: Node => Boolean): Vector[SceneConnection] = {
      val found = Vector.newBuilder[SceneConnection]
      top.selfAndDescendants.filter(saved).foreach { from =>
        registry.nodeTypeOf(from).foreach { fromType =>
          fromType.signals.foreach { info =>
            info.signalOf(from).connections.foreach { connection =>
              connection.persist.foreach { persist =>
                val madeHere = persist.origin.forall(_ eq top)
                if(madeHere && connection.isConnected && saved(persist.target)) {
                  found += SceneConnection(
                    top.getPathTo(from),
                    info.name,
                    top.getPathTo(persist.target),
                    persist.slot,
                    connection.oneShot,
                    connection.deferred
                  )
                }
              }
            }
          }
        }
      }
      found.result()
    }

    val rootName = if(root.name.isEmpty) root.defaultName else root.name
    val rootType = typeOf(root)
    present += root
    // The connections that the inherited scene makes itself.
    var inheritedConnections = Set.empty[SceneConnection]
    if(root.sceneInheritedPath.nonEmpty) {
      val base = root.sceneInheritedPath
      val fresh = freshInstance(root, base)
      val reference = if(registry.nodeTypeOf(fresh).exists(_ eq rootType)) Some(fresh) else None
      entries += SceneNode(
        rootName,
        None,
        instance = Some(resourceId(ResourceKinds.Scene, base)),
        props = diff(root, rootType, reference),
        groups = root.persistentGroups.filterNot(fresh.persistentGroups.contains),
        unique = root.uniqueNameInOwner && !fresh.uniqueNameInOwner
      )
      visitInstanceChildren(root, fresh, root, inherited = true)
      inheritedConnections = persistentConnections(fresh, _ => true).toSet
      fresh.free()
    } else {
      entries += SceneNode(
        rootName,
        None,
        nodeType = Some(rootType.name),
        props = diff(root, rootType, None),
        groups = root.persistentGroups,
        unique = root.uniqueNameInOwner
      )
      root.children.foreach(child => if(child.owner.exists(_ eq root)) visitOwned(child))
    }

    // Once each, as Godot refuses to connect the same twice.
    val connections = mutable.LinkedHashSet.empty[SceneConnection]
    persistentConnections(root, present.contains).foreach { c =>
      if(!inheritedConnections.contains(c)) connections += c
    }

    val nodes = entries.result()
    val resources = resourceIds.iterator.map { case ((kind, resourcePath), id) => SceneResource(id, kind, resourcePath) }.toVector
    SceneData(resources.sortBy(_.id), nodes, connections.toVector)
  }
}

/** Copies of nodes, see [[Node.duplicate]]. */
private[scenetree] object NodeCopies {

  def copy(source: Node, registry: NodeRegistry): Node = {
    val copies = mutable.HashMap.empty[Node, Node]
    def exact(node: Node): NodeType[Node] = registry.exactTypeOf(node) match {
      case Right(nodeType) if nodeType.nodeClass.forall(_ eq node.getClass) => nodeType
      case Right(nodeType) => throw new IllegalStateException(s"Cannot copy $node: its class has no node type, only ${nodeType.name}")
      case Left(message) => throw new IllegalStateException(s"Cannot copy $node: $message")
    }
    def build(node: Node): Node = {
      val nodeType = exact(node)
      val made: Node = nodeType.create()
      nodeType.properties.foreach(_.copyValue(node, made))
      node.copyStateTo(made)
      copies(node) = made
      node.children.foreach(child => made.addChild(build(child)))
      made
    }
    val top = build(source)
    val originals = source.selfAndDescendants.toVector
    // Owners inside the copy, then the unique names they hold.
    originals.foreach { node =>
      node.ownerOrNull match {
        case null => ()
        case o: Node => copies.get(o).foreach(c => copies(node).owner = Some(c))
      }
    }
    originals.foreach(node => if(node.uniqueNameInOwner) copies(node).uniqueNameInOwner = true)
    // The persistent connections from inside, to the copy of their target if
    // it is inside too, as Godot's duplicate does.
    originals.foreach { node =>
      registry.nodeTypeOf(node).foreach { nodeType =>
        nodeType.signals.foreach { info =>
          info.signalOf(node).connections.foreach { connection =>
            connection.persist.foreach { persist =>
              val target = copies.getOrElse(persist.target, persist.target)
              val origin = persist.origin.flatMap(copies.get)
              val _ = registry.connect(copies(node), info.name, target, persist.slot, connection.oneShot, origin, connection.deferred)
            }
          }
        }
      }
    }
    top
  }
}
