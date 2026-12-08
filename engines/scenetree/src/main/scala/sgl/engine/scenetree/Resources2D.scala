package sgl.engine.scenetree

import sgl.geometry.Vec2
import sgl.render.{Color, Renderer}

/** Colors from text, Godot's `Color.html`. */
object ColorNames {
  /** A color from `"#rrggbb"` or `"#rrggbbaa"` (the `#` is optional). */
  def fromHex(text: String): Option[Color] = {
    val hex = text.stripPrefix("#")
    def channel(i: Int): Option[Float] = {
      val digits = hex.substring(i, i + 2)
      if(digits.forall(c => Character.digit(c, 16) >= 0)) Some(Integer.parseInt(digits, 16) / 255f) else None
    }
    hex.length match {
      case 6 => for(r <- channel(0); g <- channel(2); b <- channel(4)) yield Color(r, g, b)
      case 8 => for(r <- channel(0); g <- channel(2); b <- channel(4); a <- channel(6)) yield Color(r, g, b, a)
      case _ => None
    }
  }

  /** `"#rrggbbaa"`. */
  def toHex(color: Color): String = {
    def channel(v: Float): String = {
      val n = math.round(v.max(0f).min(1f) * 255f)
      val s = Integer.toHexString(n)
      if(s.length == 1) "0" + s else s
    }
    "#" + channel(color.red) + channel(color.green) + channel(color.blue) + channel(color.alpha)
  }
}

/** An image to draw, Godot's `Texture2D`, loaded from the assets by path.
  *
  * It is a handle: what it shows and its size come once the image has loaded,
  * and nothing is drawn with it until then (see [[isLoaded]]). A scene saves
  * it as a reference to its path, in the `resources` of the file:
  * `{"id": 1, "type": "Texture", "path": "sprites/player.png"}`.
  *
  * The same path gives the same texture: loaders keep them.
  */
final class Texture2D private (
  val resourcePath: String,
  /** What the renderer draws, None without a renderer (headless). */
  val handle: Option[sgl.render.Texture2D],
  sizeOf: () => Option[Vec2]
) extends Resource {
  def resourceKind: String = ResourceKinds.Texture

  private var missing = false

  /** Whether the image could not be loaded. Such a texture is drawn as a
    * magenta and black checker of [[Texture2D.MissingSize]], as Godot shows a
    * missing texture, so that the game runs and the problem shows.
    */
  def isMissing: Boolean = missing

  private[scenetree] def markMissing(): Unit = missing = true

  /** The size in pixels, once loaded. */
  def size: Option[Vec2] = if(missing) Some(Texture2D.MissingSize) else sizeOf()

  /** The size in pixels, (0, 0) until loaded, Godot's `get_size`. */
  def getSize: Vec2 = size.getOrElse(Vec2(0, 0))
  def getWidth: Int = getSize.x.toInt
  def getHeight: Int = getSize.y.toInt

  def isLoaded: Boolean = size.isDefined

  override def equals(other: Any): Boolean = other match {
    case t: Texture2D => (t eq this) || (resourcePath.nonEmpty && t.resourcePath == resourcePath)
    case _ => false
  }
  override def hashCode(): Int = if(resourcePath.nonEmpty) resourcePath.hashCode else System.identityHashCode(this)
  override def toString: String = s"Texture2D(${if(resourcePath.isEmpty) "<memory>" else resourcePath})"
}

object Texture2D {
  /** The size of a texture that could not be loaded. */
  val MissingSize: Vec2 = Vec2(64, 64)

  /** A texture the renderer loaded for an asset path. */
  def apply(path: String, handle: sgl.render.Texture2D, renderer: Renderer): Texture2D =
    new Texture2D(path, Some(handle), () => renderer.textureSize(handle))

  /** A texture that is not from a file, such as the texture of a render
    * target, which shows a scene drawn into it. It is not saved in scenes.
    */
  def fromHandle(handle: sgl.render.Texture2D, size: => Option[Vec2]): Texture2D =
    new Texture2D("", Some(handle), () => size)

  /** A texture with a size and nothing to draw, for trees without a renderer. */
  def placeholder(path: String, size: Vec2): Texture2D = new Texture2D(path, None, () => Some(size))

  given PropertyCodec[Texture2D] = PropertyCodec.resource[Texture2D](ResourceKinds.Texture)
}

/** A sound to play, Godot's `AudioStream`, by the path of its file in the
  * assets: `{"id": 2, "type": "Audio", "path": "sounds/coin.wav"}`.
  */
final class AudioStream(val resourcePath: String) extends Resource {
  def resourceKind: String = ResourceKinds.Audio
  override def equals(other: Any): Boolean = other match {
    case a: AudioStream => a.resourcePath == resourcePath
    case _ => false
  }
  override def hashCode(): Int = resourcePath.hashCode
  override def toString: String = s"AudioStream($resourcePath)"
}

object AudioStream {
  given PropertyCodec[AudioStream] = PropertyCodec.resource[AudioStream](ResourceKinds.Audio)
}

/** One frame of an animation: a texture, or a region of it for a sprite
  * sheet (Godot's `AtlasTexture`), shown for `duration` times the frame time.
  */
final case class SpriteFrame(texture: Texture2D, region: Option[Rect2] = None, duration: Float = 1f)

/** A named animation of [[SpriteFrames]]. */
final case class SpriteAnimation(name: String, fps: Float = 5f, loop: Boolean = true, frames: Vector[SpriteFrame] = Vector.empty)

/** The animations of an [[AnimatedSprite2D]], Godot's `SpriteFrames`.
  *
  * Unlike in Godot it is a value, saved inside the node that uses it rather
  * than as a sub-resource of the scene; the textures it shows are references
  * to the `resources` of the scene file:
  *
  * {{{
  * "spriteFrames": {"animations": [
  *   {"name": "walk", "fps": 8, "loop": true, "frames": [{"res": 1}, {"res": 2}]},
  *   {"name": "idle", "fps": 5, "loop": true, "frames": [
  *     {"texture": {"res": 3}, "region": [0, 0, 16, 16], "duration": 2}
  *   ]}
  * ]}
  * }}}
  *
  * A frame is a texture reference, or an object for a region or a duration.
  */
final case class SpriteFrames(animations: Vector[SpriteAnimation] = Vector.empty) {
  def animation(name: String): Option[SpriteAnimation] = animations.find(_.name == name)
  def hasAnimation(name: String): Boolean = animations.exists(_.name == name)
  def getAnimationNames: Vector[String] = animations.map(_.name)
  def getFrameCount(name: String): Int = animation(name).map(_.frames.size).getOrElse(0)

  /** With an animation added, or replaced if one has its name. */
  def withAnimation(animation: SpriteAnimation): SpriteFrames =
    if(hasAnimation(animation.name)) SpriteFrames(animations.map(a => if(a.name == animation.name) animation else a))
    else SpriteFrames(animations :+ animation)
}

object SpriteFrames {
  given PropertyCodec[SpriteFrames] = new PropertyCodec[SpriteFrames] {
    private val textures = PropertyCodec[Texture2D]
    private val rects = PropertyCodec[Rect2]

    def kind: PropertyKind = PropertyKind.Custom("SpriteFrames")

    def encode(value: SpriteFrames, context: EncodeContext): Json = Json.obj(
      "animations" -> Json.Arr(value.animations.map { a =>
        Json.obj(
          "name" -> Json.Str(a.name),
          "fps" -> PropertyCodec.floatJson(a.fps),
          "loop" -> Json.Bool(a.loop),
          "frames" -> Json.Arr(a.frames.map { f =>
            val ref = textures.encode(f.texture, context)
            if(f.region.isEmpty && f.duration == 1f) ref
            else {
              val fields = Vector("texture" -> ref) ++
                f.region.map(r => "region" -> rects.encode(r, context)) ++
                (if(f.duration != 1f) Some("duration" -> PropertyCodec.floatJson(f.duration)) else None)
              Json.Obj(fields)
            }
          })
        )
      })
    )

    def decode(json: Json, context: DecodeContext): Either[String, SpriteFrames] = {
      def frame(j: Json, where: String): Either[String, SpriteFrame] = j.field("texture") match {
        case Some(ref) =>
          for {
            texture <- textures.decode(ref, context).left.map(m => s"$where: $m")
            region <- j.field("region") match {
              case None | Some(Json.Null) => Right(None)
              case Some(r) => rects.decode(r, context).map(Some(_)).left.map(m => s"$where: $m")
            }
            duration <- j.field("duration") match {
              case None => Right(1f)
              case Some(Json.Num(d)) => Right(d.toFloat)
              case Some(other) => Left(s"$where: the duration must be a number, got ${other.describe}")
            }
          } yield SpriteFrame(texture, region, duration)
        case None => textures.decode(j, context).map(SpriteFrame(_)).left.map(m => s"$where: $m")
      }
      def animation(j: Json, i: Int): Either[String, SpriteAnimation] = {
        val where = s"animation #$i"
        for {
          name <- j.field("name") match {
            case Some(Json.Str(n)) => Right(n)
            case _ => Left(s"$where needs a \"name\"")
          }
          fps <- j.field("fps") match {
            case None => Right(5f)
            case Some(Json.Num(n)) => Right(n.toFloat)
            case Some(other) => Left(s"the fps of '$name' must be a number, got ${other.describe}")
          }
          loop <- j.field("loop") match {
            case None => Right(true)
            case Some(Json.Bool(b)) => Right(b)
            case Some(other) => Left(s"the loop of '$name' must be a boolean, got ${other.describe}")
          }
          frames <- j.field("frames") match {
            case None => Right(Vector.empty)
            case Some(Json.Arr(values)) =>
              values.zipWithIndex.foldLeft[Either[String, Vector[SpriteFrame]]](Right(Vector.empty)) {
                case (acc, (f, k)) => acc.flatMap(done => frame(f, s"frame $k of '$name'").map(done :+ _))
              }
            case Some(other) => Left(s"the frames of '$name' must be an array, got ${other.describe}")
          }
        } yield SpriteAnimation(name, fps, loop, frames)
      }
      json.field("animations") match {
        case Some(Json.Arr(values)) =>
          values.zipWithIndex.foldLeft[Either[String, Vector[SpriteAnimation]]](Right(Vector.empty)) {
            case (acc, (a, i)) => acc.flatMap(done => animation(a, i).map(done :+ _))
          }.map(SpriteFrames(_))
        case _ => Left(s"expected sprite frames {\"animations\": [...]}, got ${json.describe}")
      }
    }
  }
}

/** The shape of a [[CollisionShape2D]], Godot's `Shape2D`.
  *
  * Unlike in Godot, shapes are values saved inside the node that uses them,
  * `{"type": "CircleShape2D", "radius": 12}`, not sub-resources shared by
  * nodes. Change a shape by giving the node a new one.
  */
sealed trait Shape2D {
  /** The rectangle around the shape, in the space of its node. */
  def getRect: Rect2
}

final case class CircleShape2D(radius: Float = 10f) extends Shape2D {
  def getRect: Rect2 = Rect2(-radius, -radius, 2 * radius, 2 * radius)
}

/** A rectangle centered on its node. */
final case class RectangleShape2D(size: Vec2 = Vec2(20, 20)) extends Shape2D {
  def getRect: Rect2 = Rect2(size * -0.5f, size)
}

object Shape2D {
  given PropertyCodec[Shape2D] = new PropertyCodec[Shape2D] {
    def kind: PropertyKind = PropertyKind.Custom("Shape2D")
    def encode(value: Shape2D, context: EncodeContext): Json = value match {
      case CircleShape2D(r) => Json.obj("type" -> Json.Str("CircleShape2D"), "radius" -> PropertyCodec.floatJson(r))
      case RectangleShape2D(s) => Json.obj("type" -> Json.Str("RectangleShape2D"), "size" -> PropertyCodec[Vec2].encode(s, context))
    }
    def decode(json: Json, context: DecodeContext): Either[String, Shape2D] = json.field("type") match {
      case Some(Json.Str("CircleShape2D")) => json.field("radius") match {
        case Some(Json.Num(r)) => Right(CircleShape2D(r.toFloat))
        case None => Right(CircleShape2D())
        case Some(other) => Left(s"the radius must be a number, got ${other.describe}")
      }
      case Some(Json.Str("RectangleShape2D")) => json.field("size") match {
        case Some(s) => PropertyCodec[Vec2].decode(s, context).map(RectangleShape2D(_))
        case None => Right(RectangleShape2D())
      }
      case Some(other) => Left(s"unknown shape type $other, expected CircleShape2D or RectangleShape2D")
      case None => Left(s"expected a shape {\"type\": \"CircleShape2D\", ...}, got ${json.describe}")
    }
  }
}
