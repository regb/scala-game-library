package sgl.engine.scenetree

import scala.annotation.StaticAnnotation
import scala.collection.mutable
import scala.compiletime.{erasedValue, summonInline}
import scala.reflect.ClassTag

/** Marks a `var` of a node class as a property: listed by its [[NodeType]],
  * shown in the inspector and saved in scene files, Godot's `@export`.
  */
final class exported extends StaticAnnotation

/** Marks a method of a node class that a signal connection saved in a scene
  * file can call by name. It takes no parameter or one, the value of the
  * signal.
  */
final class slot extends StaticAnnotation

/** Bounds and step of a number property, Godot's `@export_range`. A step of 0
  * means none.
  */
final class range(min: Double, max: Double, step: Double = 0) extends StaticAnnotation

/** The heading a property is listed under in the inspector, Godot's
  * `@export_category`.
  */
final class category(name: String) extends StaticAnnotation

/** A text property edited on several lines, Godot's `@export_multiline`. */
final class multiline extends StaticAnnotation

/** What annotations add to what the codec says about a property. */
final case class PropertyHints(
  range: Option[(Double, Double, Double)] = None,
  category: Option[String] = None,
  multiline: Boolean = false
) {
  /** The codec's kind with these hints. */
  def applyTo(kind: PropertyKind): PropertyKind = {
    val ranged = range match {
      case None => kind
      case Some((min, max, step)) =>
        def bounded(k: PropertyKind): PropertyKind = k match {
          case PropertyKind.Integer(_, _, _) =>
            PropertyKind.Integer(Some(min.toLong), Some(max.toLong), if(step > 0) Some(step.toLong) else None)
          case PropertyKind.Number(_, _, _) =>
            PropertyKind.Number(Some(min), Some(max), if(step > 0) Some(step) else None)
          case PropertyKind.Optional(of) => PropertyKind.Optional(bounded(of))
          case PropertyKind.List(of) => PropertyKind.List(bounded(of))
          case other => throw new IllegalArgumentException(s"A range applies to numbers, not to $other")
        }
        bounded(kind)
    }
    if(!multiline) ranged
    else {
      def lines(k: PropertyKind): PropertyKind = k match {
        case PropertyKind.Text(_) => PropertyKind.Text(true)
        case PropertyKind.Optional(of) => PropertyKind.Optional(lines(of))
        case other => throw new IllegalArgumentException(s"Multiline applies to text, not to $other")
      }
      lines(ranged)
    }
  }
}

/** A property of nodes of type `A` holding a `T`: its name, typed access, its
  * codec and its kind.
  *
  * The default value depends on the concrete class of the node (a subclass
  * can start with another position), so it is asked of the node type:
  * [[NodeType.defaultValue]].
  */
final class Property[-A, T] private (
  val name: String,
  val codec: PropertyCodec[T],
  getter: A => T,
  setter: (A, T) => Unit,
  val hints: PropertyHints,
  /** Where it is declared: the `@exported var` of a derived type, the
    * description of a built-in one.
    */
  val source: Option[SourceLocation]
) {
  /** The codec's kind refined by the hints. */
  val kind: PropertyKind = hints.applyTo(codec.kind)

  def category: Option[String] = hints.category

  def get(node: A): T = getter(node)

  def set(node: A, value: T): Unit = setter(node, value)

  def encode(node: A, context: EncodeContext): Json = codec.encode(get(node), context)

  /** Decodes `json` and sets it, or says what is wrong with it. */
  def decodeInto(node: A, json: Json, context: DecodeContext): Either[String, Unit] =
    codec.decode(json, context).map(set(node, _))

  /** Whether two nodes have the same value for this property. */
  def sameValue(a: A, b: A): Boolean = codec.same(get(a), get(b))

  /** Copies the value of one node to another. */
  def copyValue(from: A, to: A): Unit = set(to, get(from))

  override def toString: String = s"Property($name: $kind)"
}

object Property {
  /** A property described where this is called, which is its source. */
  def apply[A, T](name: String, get: A => T, set: (A, T) => Unit, hints: PropertyHints = PropertyHints())(using
    codec: PropertyCodec[T],
    source: SourceLocation
  ): Property[A, T] = new Property[A, T](name, codec, get, set, hints, Some(source))

  /** A property with its source given, or none. */
  def at[A, T](name: String, get: A => T, set: (A, T) => Unit, hints: PropertyHints, source: Option[SourceLocation])(using
    codec: PropertyCodec[T]
  ): Property[A, T] = new Property[A, T](name, codec, get, set, hints, source)
}

/** A signal of nodes of type `A`, for connections by name.
  *
  * @param argType the name of the type the signal carries, for display.
  * @param argClass the class of what it carries, if known, to refuse a
  *        connection to a slot that takes something else.
  * @param source where it is declared, if known.
  */
final case class SignalInfo[-A](
  name: String,
  argType: String,
  signalOf: A => SignalBase[?],
  argClass: Option[Class[?]] = None,
  source: Option[SourceLocation] = None
)

/** A method of nodes of type `A` that connections can call by name.
  *
  * @param arity 0 or 1: a slot without parameter can listen to any signal.
  * @param invoke calls the slot on a node with the value of the signal; it
  *        throws if the value is not of the parameter's type.
  * @param paramClass the class of the parameter, if known.
  * @param source where the method is defined, if known.
  */
final case class SlotInfo[-A](
  name: String,
  arity: Int,
  paramType: String,
  invoke: (A, Any) => Unit,
  paramClass: Option[Class[?]] = None,
  source: Option[SourceLocation] = None
)

/** The description of a node class: its name, how to create one, and its
  * properties, signals and slots, Godot's `ClassDB` entry for a class.
  *
  * Scala.js and Scala Native have no runtime reflection, so this is derived
  * at compile time by a macro:
  *
  * {{{
  * class Player extends Node2D {
  *   @exported @range(0, 500) var speed: Float = 120f
  *   val died = Signal0()
  *   @slot def onCoinPicked(coin: Node): Unit = ...
  * }
  * object Player { given NodeType[Player] = NodeType.derived }
  * }}}
  *
  * The type links to the one of its superclass: `properties` lists the
  * inherited properties first.
  */
trait NodeType[A <: Node] {
  /** The name in scene files: `Node2D` for the built-in types, the full
    * class name (`game.Player`) for game types.
    */
  def name: String
  def parent: Option[NodeType[?]]
  /** An abstract class has a type for its properties but cannot be created. */
  def isAbstract: Boolean
  /** Whether its callbacks run in edit mode, see [[Tool]]. */
  def isTool: Boolean
  def create(): A
  def isInstance(node: Node): Boolean

  /** The class this type describes, if known: a node of a subclass that has
    * no type of its own is not saved as this type, which would lose what the
    * subclass adds.
    */
  def nodeClass: Option[Class[?]] = None

  /** Where the class is defined, Godot's script of a node: recorded by
    * [[NodeType.derived]] and [[NodeType.builtin]] at compile time.
    */
  def source: Option[SourceLocation] = None

  /** The properties declared by this class, not the inherited ones. */
  def ownProperties: Vector[Property[A, ?]]
  def ownSignals: Vector[SignalInfo[A]]
  def ownSlots: Vector[SlotInfo[A]]

  /** All properties, the ones of the topmost class first. */
  lazy val properties: Vector[Property[A, ?]] =
    parent.map(_.properties.asInstanceOf[Vector[Property[A, ?]]]).getOrElse(Vector.empty) ++ ownProperties

  lazy val signals: Vector[SignalInfo[A]] =
    parent.map(_.signals.asInstanceOf[Vector[SignalInfo[A]]]).getOrElse(Vector.empty) ++ ownSignals

  lazy val slots: Vector[SlotInfo[A]] =
    parent.map(_.slots.asInstanceOf[Vector[SlotInfo[A]]]).getOrElse(Vector.empty) ++ ownSlots

  def property(name: String): Option[Property[A, ?]] = properties.find(_.name == name)
  def signal(name: String): Option[SignalInfo[A]] = signals.find(_.name == name)
  def slot(name: String): Option[SlotInfo[A]] = slots.find(_.name == name)

  /** This type, then its parent, up to `Node`. */
  def ancestry: Vector[NodeType[?]] = this +: parent.map(_.ancestry).getOrElse(Vector.empty)

  def inherits(other: NodeType[?]): Boolean = ancestry.exists(_ eq other)

  // A fresh instance, never put in a tree, that holds the default values.
  private lazy val template: A = {
    if(isAbstract) throw new UnsupportedOperationException(s"$name is abstract, it has no default values")
    create()
  }

  /** The value of a property on a fresh instance of this type. */
  def defaultValue[T](property: Property[A, T]): T = property.get(template)

  /** Whether a node has the default value of this type for a property. */
  def isDefault(node: A, property: Property[A, ?]): Boolean = property.sameValue(node, template)

  /** The node as an `A`; it must be one. */
  def cast(node: Node): A = {
    if(!isInstance(node)) throw new ClassCastException(s"$node is not a $name")
    node.asInstanceOf[A]
  }

  override def toString: String = s"NodeType($name)"
}

object NodeType {

  def apply[A <: Node](using nodeType: NodeType[A]): NodeType[A] = nodeType

  /** Derives the node type of a class at compile time.
    *
    * It collects the `@exported var`s (with `@range`, `@category`,
    * `@multiline`), the public `Signal` and `Signal0` vals and the `@slot` methods declared
    * by the class, and links to the given `NodeType` of the superclass. The
    * class needs a public constructor without parameters, unless it is
    * abstract, and must be top-level or in an object. Every property type
    * needs a [[PropertyCodec]].
    */
  inline def derived[A <: Node]: NodeType[A] = ${ NodeTypeMacro.derive[A] }

  /** A node type written by hand, as the built-in ones are. Its source is
    * where the class is defined.
    */
  inline def builtin[A <: Node](name: String, parent: Option[NodeType[?]], create: () => A)(
    properties: Vector[Property[A, ?]] = Vector.empty,
    signals: Vector[SignalInfo[A]] = Vector.empty,
    slots: Vector[SlotInfo[A]] = Vector.empty
  )(using tag: ClassTag[A]): NodeType[A] =
    builtinAt[A](name, parent, create, properties, signals, slots, Some(SourceLocation.ofClass[A]))

  /** [[builtin]] with its source given. */
  def builtinAt[A <: Node](name: String, parent: Option[NodeType[?]], create: () => A,
    properties: Vector[Property[A, ?]], signals: Vector[SignalInfo[A]], slots: Vector[SlotInfo[A]],
    source: Option[SourceLocation]
  )(using tag: ClassTag[A]): NodeType[A] =
    new Impl[A](name, parent, false, false, create, tag.runtimeClass.isInstance(_), properties, signals, slots,
      tag.runtimeClass, source)

  /** The implementation behind [[derived]] and [[builtin]]. Public because
    * the code the macro generates is in the game's package.
    */
  final class Impl[A <: Node](
    val name: String,
    val parent: Option[NodeType[?]],
    val isAbstract: Boolean,
    val isTool: Boolean,
    creator: () => A,
    instanceTest: Node => Boolean,
    val ownProperties: Vector[Property[A, ?]],
    val ownSignals: Vector[SignalInfo[A]],
    val ownSlots: Vector[SlotInfo[A]],
    runtimeClass: Class[?] | Null = null,
    override val source: Option[SourceLocation] = None
  ) extends NodeType[A] {
    def create(): A = {
      if(isAbstract) throw new UnsupportedOperationException(s"$name is abstract and cannot be created")
      creator()
    }
    def isInstance(node: Node): Boolean = instanceTest(node)
    override def nodeClass: Option[Class[?]] = Option(runtimeClass)
  }

  /** Whether a signal carrying `signalClass` can be connected to a slot
    * taking `slotClass`: unless one class is an interface (a trait), one
    * must extend the other, so that a value can be of both.
    */
  def compatible(signalClass: Class[?], slotClass: Class[?]): Boolean = {
    val from = boxed(signalClass)
    val to = boxed(slotClass)
    to.isAssignableFrom(from) || from.isAssignableFrom(to) || from.isInterface || to.isInterface
  }

  private def boxed(c: Class[?]): Class[?] =
    if(!c.isPrimitive) c
    else if(c == classOf[Int]) classOf[java.lang.Integer]
    else if(c == classOf[Long]) classOf[java.lang.Long]
    else if(c == classOf[Float]) classOf[java.lang.Float]
    else if(c == classOf[Double]) classOf[java.lang.Double]
    else if(c == classOf[Boolean]) classOf[java.lang.Boolean]
    else if(c == classOf[Short]) classOf[java.lang.Short]
    else if(c == classOf[Byte]) classOf[java.lang.Byte]
    else if(c == classOf[Char]) classOf[java.lang.Character]
    else c

  /** The value a signal passed to a slot with a parameter of type `P`. Used
    * by the code that the macro generates.
    */
  def slotArgument[P](arg: Any, tag: ClassTag[P], typeName: String, slotName: String): P = arg match {
    case null => null.asInstanceOf[P]
    case tag(value) => value
    case other =>
      throw new IllegalArgumentException(
        s"The slot $slotName of $typeName takes a ${tag.runtimeClass.getSimpleName}, it was given $other")
  }
}

/** The node types a game uses, by name, Godot's `ClassDB`.
  *
  * Without classpath scanning, a game lists its types:
  *
  * {{{
  * val registry = NodeTypes.builtin ++ NodeTypes.of[(Player, Enemy, Coin)]
  * }}}
  *
  * The ancestors of a listed type are added with it.
  */
final class NodeRegistry private (val types: Vector[NodeType[?]]) {
  private val byName: Map[String, NodeType[?]] = types.iterator.map(t => t.name -> t).toMap
  private val byClass = mutable.HashMap.empty[Class[?], Option[NodeType[?]]]

  def get(name: String): Option[NodeType[?]] = byName.get(name)

  def apply(name: String): NodeType[?] =
    byName.getOrElse(name, throw new NoSuchElementException(s"No node type named '$name'"))

  def contains(name: String): Boolean = byName.contains(name)

  def names: Vector[String] = types.map(_.name)

  /** The most specific registered type of a node: its class's own if
    * registered, else the closest registered ancestor.
    */
  def typeOf(node: Node): Option[NodeType[?]] = {
    val cls = node.getClass
    byClass.get(cls) match {
      case Some(found) => found
      case None =>
        val matching = types.filter(_.isInstance(node))
        val found = if(matching.isEmpty) None else Some(matching.maxBy(_.ancestry.size))
        // Only the classes of this registry's own types are kept: a class it
        // does not list (a game's node in the built-in registry) would stay
        // loaded for as long as the registry lives, which for the built-in
        // one is forever, and an editor that loads the game's code again
        // would keep every version of it.
        if(found.exists(_.nodeClass.exists(_ eq cls))) byClass(cls) = found
        found
    }
  }

  /** The type of a node seen as a `NodeType[Node]`, to use its properties on
    * the node.
    */
  def nodeTypeOf(node: Node): Option[NodeType[Node]] = typeOf(node).map(_.asInstanceOf[NodeType[Node]])

  /** The type of the class of a node, to save it or copy it, or why there is
    * none: its class is not registered (only an ancestor is), or abstract.
    * An anonymous class (`new Node2D { ... }`) counts as its superclass.
    */
  def exactTypeOf(node: Node): Either[String, NodeType[Node]] = nodeTypeOf(node) match {
    case None => Left(s"${node.getClass.getName} has no registered node type")
    case Some(nodeType) =>
      // Scala names an anonymous class Outer$$anon$1 on every platform (its
      // simple name differs between them).
      val anonymous = node.getClass.getName.contains("$anon")
      val subclass = nodeType.nodeClass.exists(c => !(c eq node.getClass)) && !anonymous
      if(subclass) {
        Left(s"${node.getClass.getName} has no registered node type, only its ancestor ${nodeType.name}: " +
          "give it one (NodeType.derived) and register it")
      } else if(nodeType.isAbstract) {
        Left(s"${Node.className(node)} has no registered node type, only the abstract ${nodeType.name}")
      } else Right(nodeType)
  }

  def ++(other: NodeRegistry): NodeRegistry = NodeRegistry((types ++ other.types)*)

  def +(nodeType: NodeType[?]): NodeRegistry = NodeRegistry((types :+ nodeType)*)

  /** Connects a signal of `from` to a slot of `to` by name, as a scene file
    * does, Godot's `connect` with `CONNECT_PERSIST`. The connection is saved
    * with the scene.
    *
    * It is refused if the slot takes a value of a type the signal does not
    * carry, or if the same signal is already connected to the same slot of
    * the same node, as Godot does.
    *
    * In edit mode the slot is not called unless `to` is a [[Tool]].
    *
    * @param origin the root of the scene whose instantiation makes this
    *        connection, if any.
    * @param deferred call the slot at the end of the frame, Godot's
    *        `CONNECT_DEFERRED`.
    */
  def connect(
    from: Node,
    signal: String,
    to: Node,
    slot: String,
    oneShot: Boolean = false,
    origin: Option[Node] = None,
    deferred: Boolean = false
  ): Either[String, Connection] = {
    for {
      fromType <- nodeTypeOf(from).toRight(s"$from has no registered node type")
      signalInfo <- fromType.signal(signal).toRight(s"${fromType.name} has no signal '$signal'")
      toType <- nodeTypeOf(to).toRight(s"$to has no registered node type")
      slotInfo <- toType.slot(slot).toRight(s"${toType.name} has no slot '$slot'")
      _ <- if(slotInfo.arity == 1 && signalInfo.argType == "Unit")
             Left(s"the slot '$slot' of ${toType.name} takes a ${slotInfo.paramType}, the signal '$signal' carries nothing")
           else Right(())
      _ <- (signalInfo.argClass, slotInfo.paramClass) match {
             case (Some(carried), Some(taken)) if slotInfo.arity == 1 && !NodeType.compatible(carried, taken) =>
               Left(s"the slot '$slot' of ${toType.name} takes a ${slotInfo.paramType}, the signal '$signal' carries a ${signalInfo.argType}")
             case _ => Right(())
           }
      target = signalInfo.signalOf(from)
      persist = Connection.Persist(to, slot, origin)
      _ <- if(target.connections.exists(_.persist.exists(_.sameAs(persist))))
             Left(s"the signal '$signal' of $from is already connected to the slot '$slot' of $to")
           else Right(())
    } yield {
      val listener: Any => Unit = value => {
        val t = to.getTree
        if(t == null || !t.notNull.isEditMode || to.isInstanceOf[Tool]) slotInfo.invoke(to, value)
      }
      target.add(listener, Some(to), oneShot, Some(persist), deferred)
    }
  }

  /** Whether a signal of `from` is connected to a slot of `to` by name, as
    * [[connect]] connects them.
    */
  def isConnected(from: Node, signal: String, to: Node, slot: String): Boolean =
    nodeTypeOf(from).flatMap(_.signal(signal)).exists { info =>
      info.signalOf(from).connections.exists(_.persist.exists(p => (p.target eq to) && p.slot == slot))
    }

  override def toString: String = names.mkString("NodeRegistry(", ", ", ")")
}

object NodeRegistry {
  val empty: NodeRegistry = new NodeRegistry(Vector.empty)

  /** A registry of these types and their ancestors.
    *
    * @throws IllegalArgumentException if two different types have the same name.
    */
  def apply(types: NodeType[?]*): NodeRegistry = {
    val all = mutable.LinkedHashMap.empty[String, NodeType[?]]
    // Ancestors first, so that listings go from Node down.
    types.foreach { t =>
      t.ancestry.reverseIterator.foreach { a =>
        all.get(a.name) match {
          case Some(existing) if existing ne a =>
            throw new IllegalArgumentException(s"Two node types are named '${a.name}'")
          case Some(_) => ()
          case None => all(a.name) = a
        }
      }
    }
    new NodeRegistry(all.valuesIterator.toVector)
  }
}

object NodeTypes {
  /** The node types of the engine. */
  lazy val builtin: NodeRegistry = NodeRegistry((Vector[NodeType[?]](
    Node.nodeType, CanvasItem.nodeType, Node2D.nodeType, Timer.nodeType,
    CanvasLayer.nodeType, Sprite2D.nodeType, AnimatedSprite2D.nodeType, Camera2D.nodeType,
    Polygon2D.nodeType, Line2D.nodeType,
    Control.nodeType, ColorRect.nodeType, Panel.nodeType, Label.nodeType, TextureRect.nodeType, Button.nodeType,
    Container.nodeType, BoxContainer.nodeType, VBoxContainer.nodeType, HBoxContainer.nodeType,
    CenterContainer.nodeType, MarginContainer.nodeType,
    CollisionObject2D.nodeType, Area2D.nodeType, CollisionShape2D.nodeType,
    AudioStreamPlayer.nodeType
    // The other controls and the bodies, listed with the visual nodes.
  ) ++ VisualNodeTypes.more)*)

  /** A registry of the node types of a tuple of classes, found as givens:
    * `NodeTypes.of[(Player, Enemy)]`. For one class, `NodeTypes.of[Player *: EmptyTuple]`
    * or `NodeRegistry(NodeType[Player])`.
    */
  inline def of[T <: Tuple]: NodeRegistry = NodeRegistry(collect[T]*)

  private inline def collect[T <: Tuple]: Vector[NodeType[?]] = inline erasedValue[T] match {
    case _: EmptyTuple => Vector.empty
    case _: (h *: t) => summonInline[NodeType[h & Node]] +: collect[t]
  }
}
