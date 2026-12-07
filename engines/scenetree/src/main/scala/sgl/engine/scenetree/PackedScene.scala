package sgl.engine.scenetree

import scala.collection.mutable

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
  * a node that an instanced scene already made.
  *
  * @param parent the path of the parent from the scene root, `.` for the
  *        root itself; None for the root.
  * @param props the properties that differ from the default, in the order of
  *        the type's properties.
  */
final case class SceneNode(
  name: String,
  parent: Option[String],
  nodeType: Option[String] = None,
  instance: Option[Int] = None,
  props: Vector[(String, Json)] = Vector.empty,
  groups: Vector[String] = Vector.empty
) {
  /** The path of the node from the scene root. */
  def path: String = parent match {
    case None => "."
    case Some(".") => name
    case Some(p) => s"$p/$name"
  }
}

/** A signal of one node wired to a slot of another, paths from the scene root. */
final case class SceneConnection(from: String, signal: String, to: String, slot: String, oneShot: Boolean = false)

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
    Json.Obj(if(c.oneShot) fields :+ ("oneShot" -> Json.Bool(true)) else fields)
  }

  private def nodeHeader(n: SceneNode): Vector[(String, Json)] = {
    val fields = Vector.newBuilder[(String, Json)]
    fields += "name" -> Json.Str(n.name)
    n.nodeType.foreach(t => fields += "type" -> Json.Str(t))
    n.instance.foreach(id => fields += "instance" -> Json.obj("res" -> Json.Num(id)))
    n.parent.foreach(p => fields += "parent" -> Json.Str(p))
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

    val nodes = array("nodes").zipWithIndex.map { (n, i) =>
      val name = string(n, "name", s"node #$i")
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
      SceneNode(name, parent, nodeType, instance, props, groups)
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
        c.field("oneShot") match {
          case None => false
          case Some(Json.Bool(b)) => b
          case Some(other) => fail(s"\"oneShot\" of $what must be a boolean, got ${other.describe}")
        }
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
    * @throws SceneError naming the file, node and property of a problem.
    */
  def instantiate(): Node = instantiate(Nil)

  private[scenetree] def instantiate(stack: List[String]): Node = {
    if(path.nonEmpty && stack.contains(path)) {
      throw new SceneError(path, None, None, s"the scene instances itself: ${(path :: stack).reverse.mkString(" -> ")}")
    }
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
            try sub.instantiate(if(path.isEmpty) stack else path :: stack)
            catch { case e: SceneError => fail(s"cannot instance ${resource.path}: ${e.getMessage}") }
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
        val property = nodeType.property(key).getOrElse(fail(s"${nodeType.name} has no property '$key'", Some(key)))
        property.decodeInto(node, value, decode).left.foreach(message => fail(message, Some(key)))
      }
      entry.groups.foreach(node.addToGroup(_, persistent = true))

      if(isNew) parentNode match {
        case None => root = node
        case Some(p) =>
          p.addChild(node)
          node.owner = Some(root.notNull)
      }
      byPath(nodePath) = node
    }

    val sceneRoot = root.notNull
    data.connections.foreach { c =>
      def fail(message: String): Nothing =
        throw new SceneError(path, None, None, s"connection ${c.from}.${c.signal} -> ${c.to}.${c.slot}: $message")
      val from = lookup(c.from).getOrElse(fail(s"no node '${c.from}'"))
      val to = lookup(c.to).getOrElse(fail(s"no node '${c.to}'"))
      registry.connect(from, c.signal, to, c.slot, c.oneShot, Some(sceneRoot)).left.foreach(fail)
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
  *  - the root is saved with its type;
  *  - a node is saved if its owner is the root; a node without owner (added
  *    by code) is not, nor what is below it;
  *  - a node with a `sceneFilePath` is saved as an instance of that scene,
  *    with the properties that differ from a fresh instance; the nodes the
  *    instance made are saved only for what differs from a fresh instance;
  *  - a typed node is saved with the properties that differ from a fresh
  *    node of its type, in the order of the type's properties;
  *  - persistent groups are saved, and persistent connections whose two ends
  *    are saved, except those an instanced scene made itself;
  *  - resources are numbered in the order they are first met.
  */
private[scenetree] object ScenePacker {

  def pack(root: Node, path: String, loader: SceneLoader): SceneData = {
    val registry = loader.registry
    val resourceIds = mutable.LinkedHashMap.empty[(String, String), Int]
    def resourceId(kind: String, resourcePath: String): Int =
      resourceIds.getOrElseUpdate((kind, resourcePath), resourceIds.size + 1)
    val encode = new EncodeContext {
      def resourceRef(kind: String, resourcePath: String): Json =
        Json.obj("res" -> Json.Num(resourceId(kind, resourcePath)))
    }
    def fail(node: Node, message: String): Nothing =
      throw new SceneError(path, Some(root.getPathTo(node)), None, message)

    def typeOf(node: Node): NodeType[Node] = {
      val nodeType = registry.nodeTypeOf(node).getOrElse(fail(node, s"${Node.className(node)} has no registered node type"))
      if(nodeType.isAbstract) fail(node, s"${Node.className(node)} has no registered node type, only the abstract ${nodeType.name}")
      nodeType
    }

    def parentPath(node: Node): Option[String] =
      if(node eq root) None else Some(root.getPathTo(node.getParent.notNull))

    // Properties of `node` that differ from `reference`, or from defaults.
    def diff(node: Node, nodeType: NodeType[Node], reference: Option[Node]): Vector[(String, Json)] =
      nodeType.properties.flatMap { property =>
        val same = reference match {
          case Some(ref) => property.sameValue(node, ref)
          case None => nodeType.isDefault(node, property)
        }
        if(same) None else Some(property.name -> property.encode(node, encode))
      }

    val entries = Vector.newBuilder[SceneNode]

    def visitOwned(node: Node): Unit = {
      val nodeType = typeOf(node)
      if((node ne root) && node.sceneFilePath.nonEmpty) {
        val fresh =
          try loader.loadScene(node.sceneFilePath).instantiate()
          catch { case e: SceneError => fail(node, s"cannot load its scene ${node.sceneFilePath}: ${e.getMessage}") }
        val freshType = registry.nodeTypeOf(fresh)
        // A root of another type than the scene's is compared with defaults.
        val reference = if(freshType.exists(_ eq nodeType)) Some(fresh) else None
        entries += SceneNode(
          node.name,
          parentPath(node),
          instance = Some(resourceId(ResourceKinds.Scene, node.sceneFilePath)),
          props = diff(node, nodeType, reference),
          groups = node.persistentGroups.filterNot(fresh.persistentGroups.contains)
        )
        node.children.foreach(visitInInstance(_, node, fresh))
        fresh.free()
      } else {
        entries += SceneNode(
          node.name,
          parentPath(node),
          nodeType = Some(nodeType.name),
          props = diff(node, nodeType, None),
          groups = node.persistentGroups
        )
        node.children.foreach(child => if(child.owner.exists(_ eq root)) visitOwned(child))
      }
    }

    def visitInInstance(node: Node, instanceRoot: Node, fresh: Node): Unit = {
      if(node.owner.exists(_ eq root)) visitOwned(node)
      else {
        // Made by the instance (or by code, then it is not in the fresh copy).
        fresh.resolvePath(instanceRoot.getPathTo(node)) match {
          case null => ()
          case reference: Node =>
            val nodeType = typeOf(node)
            val sameType = registry.nodeTypeOf(reference).exists(_ eq nodeType)
            val props = diff(node, nodeType, if(sameType) Some(reference) else None)
            val groups = node.persistentGroups.filterNot(reference.persistentGroups.contains)
            if(props.nonEmpty || groups.nonEmpty) entries += SceneNode(node.name, parentPath(node), props = props, groups = groups)
            node.children.foreach(visitInInstance(_, instanceRoot, fresh))
        }
      }
    }

    visitOwned(root)

    // Whether a node is part of what is saved: the root, or owned by
    // something saved.
    def isSaved(node: Node): Boolean =
      (node eq root) || node.owner.exists(o => (o eq root) || (root.isAncestorOf(o) && isSaved(o)))

    val connections = Vector.newBuilder[SceneConnection]
    root.selfAndDescendants.filter(isSaved).foreach { from =>
      registry.nodeTypeOf(from).foreach { fromType =>
        fromType.signals.foreach { info =>
          info.signalOf(from).connections.foreach { connection =>
            connection.persist.foreach { persist =>
              val madeHere = persist.origin.forall(_ eq root)
              if(madeHere && connection.isConnected && isSaved(persist.target)) {
                connections += SceneConnection(
                  root.getPathTo(from),
                  info.name,
                  root.getPathTo(persist.target),
                  persist.slot,
                  connection.oneShot
                )
              }
            }
          }
        }
      }
    }

    val nodes = entries.result()
    val connectionList = connections.result()
    val resources = resourceIds.iterator.map { case ((kind, resourcePath), id) => SceneResource(id, kind, resourcePath) }.toVector
    SceneData(resources, nodes, connectionList)
  }
}
