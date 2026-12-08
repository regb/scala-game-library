package sgl.engine.scenetree

import scala.compiletime.{constValueTuple, erasedValue, summonInline}
import scala.deriving.Mirror
import scala.reflect.ClassTag

import sgl.geometry.Vec2
import sgl.render.Color

/** What kind of value a property holds, as plain data.
  *
  * The editor maps a kind to a widget (a check box for [[Bool]], a slider for
  * a bounded [[Number]], a file picker for a [[Resource]]...), so the engine
  * knows nothing of the editor. A codec gives the kind of its type; hints on
  * the property (`@range`, `@multiline`) refine it.
  */
enum PropertyKind {
  case Bool
  /** A whole number, with optional bounds and step. */
  case Integer(min: Option[Long], max: Option[Long], step: Option[Long])
  /** A number with a fraction, with optional bounds and step. */
  case Number(min: Option[Double], max: Option[Double], step: Option[Double])
  case Text(multiline: Boolean)
  case Vec2
  /** A color, for the codec that comes with the renderer's `Color`. */
  case Color
  /** One of a fixed list of names, a Scala 3 enum for example. */
  case Enum(cases: Vector[String])
  /** A path to another node, relative to the node that has the property. */
  case NodePath
  /** A reference to a resource of the given kind (`Scene`, `Texture`...). */
  case Resource(kind: String)
  case List(of: PropertyKind)
  /** A value that can be absent, written `null`. */
  case Optional(of: PropertyKind)
  /** Anything else, named for whoever knows it. */
  case Custom(name: String)
}

/** The kinds of resources the engine itself knows. A module that adds a
  * resource type (textures, sounds) uses its own name.
  */
object ResourceKinds {
  val Scene = "Scene"
  /** An image, [[Texture2D]], by the path of its file in the assets. */
  val Texture = "Texture"
  /** A sound, [[AudioStream]], by the path of its file in the assets. */
  val Audio = "Audio"
}

/** A value loaded from an asset path and shared between nodes, Godot's
  * `Resource`. A property of a resource type is saved as a reference to the
  * path, not as the value.
  */
trait Resource {
  def resourceKind: String
  def resourcePath: String
}

/** A path to a node, kept as text and resolved relative to the node that
  * holds it, Godot's `NodePath`.
  */
final case class NodePath(path: String) {
  def isEmpty: Boolean = path.isEmpty
  /** The node at this path from `from`, if it is an `A`. */
  def resolve[A <: Node](from: Node)(using tag: ClassTag[A]): Option[A] =
    if(path.isEmpty) None else from.findNode[A](path)
  override def toString: String = path
}

object NodePath {
  val Empty: NodePath = NodePath("")
}

/** How a property value is written to a scene file. Encoding gets one to
  * write references to resources.
  */
trait EncodeContext {
  /** The JSON of a reference to the resource of `kind` at `path`. */
  def resourceRef(kind: String, path: String): Json
}

/** How a property value is read from a scene file. */
trait DecodeContext {
  /** The resource that a reference (as written by
    * [[EncodeContext.resourceRef]]) stands for.
    */
  def resolveResource(ref: Json, kind: String): Either[String, Any]
}

object EncodeContext {
  /** Writes references in full, `{"type": kind, "path": path}`, for values
    * written outside a scene file (a clipboard, a test).
    */
  val standalone: EncodeContext = new EncodeContext {
    def resourceRef(kind: String, path: String): Json =
      Json.obj("type" -> Json.Str(kind), "path" -> Json.Str(path))
  }
}

object DecodeContext {
  /** Reads references in full, as written by [[EncodeContext.standalone]],
    * and loads them with `loader`.
    */
  def standalone(loader: ResourceLoader): DecodeContext = new DecodeContext {
    def resolveResource(ref: Json, kind: String): Either[String, Any] =
      (ref.field("type"), ref.field("path")) match {
        case (Some(Json.Str(k)), Some(Json.Str(path))) =>
          if(k != kind) Left(s"expected a $kind resource, got a $k")
          else loader.load(kind, path)
        case _ => Left(s"expected a resource reference, got $ref")
      }
  }
}

/** Reads and writes values of `T` in scene files, and says what kind of
  * value they are for the inspector.
  *
  * This is an open type class: a module adds codecs for its own types (the
  * renderer for `Color` and textures) with a given in their companion, and a
  * game for its own value types. [[PropertyCodec.resource]] and
  * [[PropertyCodec.mapped]] build most of them.
  */
trait PropertyCodec[T] {
  def kind: PropertyKind
  def encode(value: T, context: EncodeContext): Json
  /** The value, or a message saying what is wrong with the JSON. */
  def decode(json: Json, context: DecodeContext): Either[String, T]
  /** Whether two values are the same for saving: a property whose value is
    * the same as the default is not written.
    */
  def same(a: T, b: T): Boolean = a == b
}

object PropertyCodec {

  def apply[T](using codec: PropertyCodec[T]): PropertyCodec[T] = codec

  /** A codec from plain functions, for values that need no context. */
  def simple[T](kindValue: PropertyKind)(write: T => Json)(read: PartialFunction[Json, T], expected: String): PropertyCodec[T] =
    new PropertyCodec[T] {
      def kind: PropertyKind = kindValue
      def encode(value: T, context: EncodeContext): Json = write(value)
      def decode(json: Json, context: DecodeContext): Either[String, T] =
        read.lift(json).toRight(s"expected $expected, got ${json.describe}")
    }

  /** A codec for `B` through one for `A`, for value types that are written
    * as another (an id as an Int, a wrapper as what it wraps).
    */
  def mapped[A, B](to: A => Either[String, B], from: B => A)(using base: PropertyCodec[A]): PropertyCodec[B] =
    new PropertyCodec[B] {
      def kind: PropertyKind = base.kind
      def encode(value: B, context: EncodeContext): Json = base.encode(from(value), context)
      def decode(json: Json, context: DecodeContext): Either[String, B] = base.decode(json, context).flatMap(to)
    }

  /** A codec for a resource type, written as a reference to its path and
    * loaded through the scene's resource loader.
    *
    * @param pathOf the asset path of a value.
    */
  def resourceOf[T](kindName: String, pathOf: T => String)(using tag: ClassTag[T]): PropertyCodec[T] =
    new PropertyCodec[T] {
      def kind: PropertyKind = PropertyKind.Resource(kindName)
      def encode(value: T, context: EncodeContext): Json = context.resourceRef(kindName, pathOf(value))
      def decode(json: Json, context: DecodeContext): Either[String, T] =
        context.resolveResource(json, kindName).flatMap {
          case tag(value) => Right(value)
          case other => Left(s"expected a $kindName resource, the loader gave $other")
        }
      override def same(a: T, b: T): Boolean = (a.asInstanceOf[AnyRef] eq b.asInstanceOf[AnyRef]) || pathOf(a) == pathOf(b)
    }

  /** The codec of a type that extends [[Resource]]. */
  def resource[T <: Resource](kindName: String)(using tag: ClassTag[T]): PropertyCodec[T] =
    resourceOf[T](kindName, _.resourcePath)

  given PropertyCodec[Boolean] = simple[Boolean](PropertyKind.Bool)(Json.Bool(_))({ case Json.Bool(b) => b }, "a boolean")

  given PropertyCodec[Int] = simple[Int](PropertyKind.Integer(None, None, None))(i => Json.Num(i.toDouble))(
    { case Json.Num(n) if n == math.rint(n) && n >= Int.MinValue && n <= Int.MaxValue => n.toInt },
    "a whole number"
  )

  // Numbers in JSON are doubles, exact up to 2^53: a Long beyond that is
  // written as a string of its digits.
  private val exactLongLimit = 1L << 53

  given PropertyCodec[Long] = simple[Long](PropertyKind.Integer(None, None, None))(l =>
    if(l >= -exactLongLimit && l <= exactLongLimit) Json.Num(l.toDouble) else Json.Str(l.toString)
  )(
    {
      case Json.Num(n) if n == math.rint(n) && math.abs(n) <= exactLongLimit.toDouble => n.toLong
      case Json.Str(digits) if digits.toLongOption.isDefined => digits.toLong
    },
    "a whole number"
  )

  /** A number of a scene file: JSON has no NaN nor infinities, so they are
    * written `"nan"`, `"inf"` and `"-inf"`, as Godot writes them.
    */
  private[scenetree] object JsonNumber {
    def apply(d: Double): Json =
      if(d.isNaN) Json.Str("nan")
      else if(d == Double.PositiveInfinity) Json.Str("inf")
      else if(d == Double.NegativeInfinity) Json.Str("-inf")
      else Json.Num(d)

    def unapply(json: Json): Option[Double] = json match {
      case Json.Num(n) => Some(n)
      case Json.Str("nan") => Some(Double.NaN)
      case Json.Str("inf") => Some(Double.PositiveInfinity)
      case Json.Str("-inf") => Some(Double.NegativeInfinity)
      case _ => None
    }
  }

  // Floats are written through their shortest decimal form, so that 0.1f is
  // saved as 0.1 and not as the double closest to the float.
  private[scenetree] def floatJson(f: Float): Json =
    if(f.isNaN || f.isInfinite) JsonNumber(f.toDouble)
    else Json.Num(java.lang.Double.parseDouble(java.lang.Float.toString(f)))

  // NaN is not equal to itself, but a NaN property has not changed.
  private[scenetree] def sameFloat(a: Float, b: Float): Boolean = a == b || (a.isNaN && b.isNaN)

  given PropertyCodec[Float] = new PropertyCodec[Float] {
    def kind: PropertyKind = PropertyKind.Number(None, None, None)
    def encode(value: Float, context: EncodeContext): Json = floatJson(value)
    def decode(json: Json, context: DecodeContext): Either[String, Float] = json match {
      case JsonNumber(n) => Right(n.toFloat)
      case other => Left(s"expected a number, got ${other.describe}")
    }
    override def same(a: Float, b: Float): Boolean = sameFloat(a, b)
  }

  given PropertyCodec[Double] = new PropertyCodec[Double] {
    def kind: PropertyKind = PropertyKind.Number(None, None, None)
    def encode(value: Double, context: EncodeContext): Json = JsonNumber(value)
    def decode(json: Json, context: DecodeContext): Either[String, Double] = json match {
      case JsonNumber(n) => Right(n)
      case other => Left(s"expected a number, got ${other.describe}")
    }
    override def same(a: Double, b: Double): Boolean = a == b || (a.isNaN && b.isNaN)
  }

  given PropertyCodec[String] = simple[String](PropertyKind.Text(false))(Json.Str(_))({ case Json.Str(s) => s }, "a string")

  given PropertyCodec[Vec2] = new PropertyCodec[Vec2] {
    def kind: PropertyKind = PropertyKind.Vec2
    def encode(v: Vec2, context: EncodeContext): Json = Json.arr(floatJson(v.x), floatJson(v.y))
    def decode(json: Json, context: DecodeContext): Either[String, Vec2] = json match {
      case Json.Arr(Vector(JsonNumber(x), JsonNumber(y))) => Right(Vec2(x.toFloat, y.toFloat))
      case other => Left(s"expected an array of two numbers [x, y], got ${other.describe}")
    }
    override def same(a: Vec2, b: Vec2): Boolean = sameFloat(a.x, b.x) && sameFloat(a.y, b.y)
  }

  /** Colors are written `[red, green, blue, alpha]`, each from 0 to 1, as
    * Godot's `Color(r, g, b, a)`. Reading also accepts `[red, green, blue]`
    * and the hexadecimal `"#rrggbb"` or `"#rrggbbaa"`.
    */
  given colorCodec: PropertyCodec[Color] = new PropertyCodec[Color] {
    def kind: PropertyKind = PropertyKind.Color
    def encode(c: Color, context: EncodeContext): Json =
      Json.arr(floatJson(c.red), floatJson(c.green), floatJson(c.blue), floatJson(c.alpha))
    def decode(json: Json, context: DecodeContext): Either[String, Color] = json match {
      case Json.Arr(Vector(JsonNumber(r), JsonNumber(g), JsonNumber(b), JsonNumber(a))) =>
        Right(Color(r.toFloat, g.toFloat, b.toFloat, a.toFloat))
      case Json.Arr(Vector(JsonNumber(r), JsonNumber(g), JsonNumber(b))) => Right(Color(r.toFloat, g.toFloat, b.toFloat))
      case Json.Str(hex) => ColorNames.fromHex(hex).toRight(s"expected a color \"#rrggbb\" or \"#rrggbbaa\", got \"$hex\"")
      case other => Left(s"expected a color [red, green, blue, alpha], got ${other.describe}")
    }
    override def same(a: Color, b: Color): Boolean =
      sameFloat(a.red, b.red) && sameFloat(a.green, b.green) && sameFloat(a.blue, b.blue) && sameFloat(a.alpha, b.alpha)
  }

  given PropertyCodec[NodePath] = simple[NodePath](PropertyKind.NodePath)(p => Json.Str(p.path))(
    { case Json.Str(s) => NodePath(s) },
    "a node path"
  )

  given optionCodec[T](using inner: PropertyCodec[T]): PropertyCodec[Option[T]] = new PropertyCodec[Option[T]] {
    def kind: PropertyKind = PropertyKind.Optional(inner.kind)
    def encode(value: Option[T], context: EncodeContext): Json = value match {
      case Some(v) => inner.encode(v, context)
      case None => Json.Null
    }
    def decode(json: Json, context: DecodeContext): Either[String, Option[T]] = json match {
      case Json.Null => Right(None)
      case other => inner.decode(other, context).map(Some(_))
    }
    override def same(a: Option[T], b: Option[T]): Boolean = (a, b) match {
      case (Some(x), Some(y)) => inner.same(x, y)
      case (None, None) => true
      case _ => false
    }
  }

  private def seqDecode[T](json: Json, context: DecodeContext, inner: PropertyCodec[T]): Either[String, Vector[T]] =
    json match {
      case Json.Arr(values) =>
        val out = Vector.newBuilder[T]
        var error: Option[String] = None
        var i = 0
        while(i < values.size && error.isEmpty) {
          inner.decode(values(i), context) match {
            case Right(v) => out += v
            case Left(message) => error = Some(s"at index $i: $message")
          }
          i += 1
        }
        error.toLeft(out.result())
      case other => Left(s"expected an array, got ${other.describe}")
    }

  given vectorCodec[T](using inner: PropertyCodec[T]): PropertyCodec[Vector[T]] = new PropertyCodec[Vector[T]] {
    def kind: PropertyKind = PropertyKind.List(inner.kind)
    def encode(value: Vector[T], context: EncodeContext): Json = Json.Arr(value.map(inner.encode(_, context)))
    def decode(json: Json, context: DecodeContext): Either[String, Vector[T]] = seqDecode(json, context, inner)
    override def same(a: Vector[T], b: Vector[T]): Boolean =
      a.size == b.size && a.iterator.zip(b.iterator).forall(inner.same(_, _))
  }

  given listCodec[T](using inner: PropertyCodec[T]): PropertyCodec[List[T]] =
    mapped[Vector[T], List[T]](v => Right(v.toList), _.toVector)

  /** A codec for the cases of a Scala 3 enum without parameters, written by
    * name. Its kind is [[PropertyKind.Enum]] with the names in order.
    */
  inline given enumCodec[E <: scala.reflect.Enum](using m: Mirror.SumOf[E]): PropertyCodec[E] = {
    val names = constValueTuple[m.MirroredElemLabels].productIterator.map(_.toString).toVector
    val values = enumValues[m.MirroredElemTypes].map(_.asInstanceOf[E])
    enumeration[E](names.zip(values))
  }

  private inline def enumValues[T <: Tuple]: Vector[Any] = inline erasedValue[T] match {
    case _: EmptyTuple => Vector.empty
    case _: (h *: t) => summonInline[ValueOf[h]].value +: enumValues[t]
  }

  /** A codec for a fixed set of values, written by name. */
  def enumeration[E](cases: Vector[(String, E)]): PropertyCodec[E] = new PropertyCodec[E] {
    private val names = cases.map(_._1)
    def kind: PropertyKind = PropertyKind.Enum(names)
    def encode(value: E, context: EncodeContext): Json =
      cases.collectFirst { case (name, v) if v == value => Json.Str(name) }
        .getOrElse(throw new IllegalArgumentException(s"$value is not one of ${names.mkString(", ")}"))
    def decode(json: Json, context: DecodeContext): Either[String, E] = json match {
      case Json.Str(s) =>
        cases.collectFirst { case (name, v) if name == s => v }
          .toRight(s"expected one of ${names.mkString(", ")}, got \"$s\"")
      case other => Left(s"expected one of ${names.mkString(", ")}, got ${other.describe}")
    }
  }
}
