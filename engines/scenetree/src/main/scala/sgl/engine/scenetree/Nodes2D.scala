package sgl.engine.scenetree

import sgl.geometry.Vec2
import sgl.render.Color

/** A textured rectangle, Godot's `Sprite2D`.
  *
  * The texture is cut in `hframes` by `vframes` frames and `frame` is shown,
  * of the `regionRect` part of it when `regionEnabled`. Nothing is drawn
  * until the texture has loaded.
  */
class Sprite2D extends Node2D {
  var texture: Option[Texture2D] = None
  /** The texture's center is on the node, rather than its top left corner. */
  var centered: Boolean = true
  var offset: Vec2 = Vec2(0, 0)
  var flipH: Boolean = false
  var flipV: Boolean = false
  var hframes: Int = 1
  var vframes: Int = 1
  var frame: Int = 0
  var regionEnabled: Boolean = false
  var regionRect: Rect2 = Rect2.Zero

  /** Emitted when `texture` is given another value through [[setTexture]]. */
  val textureChanged: Signal0 = Signal0()

  /** Sets the texture and emits `textureChanged`. */
  def setTexture(value: Option[Texture2D]): Unit = {
    texture = value
    textureChanged.emit()
  }

  /** The column and row of `frame`. */
  def frameCoords: (Int, Int) = {
    val columns = hframes.max(1)
    (frame % columns, frame / columns)
  }

  def frameCoords_=(coords: (Int, Int)): Unit = frame = coords._2 * hframes.max(1) + coords._1

  /** The part of the texture shown, in its pixels. None until it has loaded. */
  def sourceRect: Option[Rect2] = texture.flatMap(_.size).map { size =>
    val whole = if(regionEnabled) regionRect else Rect2(Vec2(0, 0), size)
    val w = whole.width / hframes.max(1)
    val h = whole.height / vframes.max(1)
    val (column, row) = frameCoords
    Rect2(whole.x + column * w, whole.y + row * h, w, h)
  }

  /** Where the frame is drawn, in the node's space, Godot's `get_rect`.
    * Empty until the texture has loaded.
    */
  def getRect: Rect2 = sourceRect match {
    case Some(src) =>
      val corner = if(centered) offset - src.size * 0.5f else offset
      Rect2(corner, src.size)
    case None => Rect2(offset, Vec2(0, 0))
  }

  override def editorBounds: Option[Rect2] = if(texture.isDefined) Some(getRect) else None

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    for(t <- texture; src <- sourceRect) canvas.texture(t, getRect, Color.White, Some(src), flipH, flipV)
}

object Sprite2D {
  given nodeType: NodeType[Sprite2D] = NodeType.builtin[Sprite2D]("Sprite2D", Some(Node2D.nodeType), () => new Sprite2D)(
    properties = Vector(
      Property[Sprite2D, Option[Texture2D]]("texture", _.texture, _.texture = _),
      Property[Sprite2D, Boolean]("centered", _.centered, _.centered = _),
      Property[Sprite2D, Vec2]("offset", _.offset, _.offset = _),
      Property[Sprite2D, Boolean]("flipH", _.flipH, _.flipH = _),
      Property[Sprite2D, Boolean]("flipV", _.flipV, _.flipV = _),
      Property[Sprite2D, Int]("hframes", _.hframes, _.hframes = _, PropertyHints(range = Some((1, 16384, 1)))),
      Property[Sprite2D, Int]("vframes", _.vframes, _.vframes = _, PropertyHints(range = Some((1, 16384, 1)))),
      Property[Sprite2D, Int]("frame", _.frame, _.frame = _),
      Property[Sprite2D, Boolean]("regionEnabled", _.regionEnabled, _.regionEnabled = _),
      Property[Sprite2D, Rect2]("regionRect", _.regionRect, _.regionRect = _)
    ),
    signals = Vector(SignalInfo[Sprite2D]("textureChanged", "Unit", _.textureChanged))
  )
}

/** A sprite that plays animations, Godot's `AnimatedSprite2D`.
  *
  * The animations are [[SpriteFrames]]. `autoplay` names the animation that
  * starts when the node is ready. Animations advance in the process step and
  * not in the editor.
  */
class AnimatedSprite2D extends Node2D {
  var spriteFrames: Option[SpriteFrames] = None
  /** The current animation. */
  var animation: String = "default"
  /** The animation played when the node is ready, none if empty. */
  var autoplay: String = ""
  /** The current frame of the animation. */
  var frame: Int = 0
  /** How far into the current frame, from 0 to 1. */
  var frameProgress: Float = 0f
  var speedScale: Float = 1f
  var centered: Boolean = true
  var offset: Vec2 = Vec2(0, 0)
  var flipH: Boolean = false
  var flipV: Boolean = false

  val animationFinished: Signal0 = Signal0()
  val animationLooped: Signal0 = Signal0()
  val animationChanged: Signal0 = Signal0()
  val frameChanged: Signal0 = Signal0()

  private var playing = false
  private var customSpeed = 1f
  private var backwards = false

  def isPlaying: Boolean = playing

  /** Plays an animation, the current one if `name` is empty, Godot's `play`.
    * A negative speed plays it backwards.
    */
  def play(name: String = "", customSpeed: Float = 1f, fromEnd: Boolean = false): Unit = {
    val wanted = if(name.isEmpty) animation else name
    if(wanted != animation) {
      animation = wanted
      frame = 0
      frameProgress = 0f
      animationChanged.emit()
    }
    this.customSpeed = math.abs(customSpeed)
    backwards = customSpeed < 0
    if(fromEnd || backwards) {
      val count = frameCount
      if(fromEnd && count > 0) { frame = count - 1; frameProgress = 1f }
    }
    playing = true
  }

  def playBackwards(name: String = ""): Unit = play(name, -1f, fromEnd = true)

  /** Stops, and goes back to the first frame. */
  def stop(): Unit = {
    playing = false
    frame = 0
    frameProgress = 0f
  }

  /** Stops where it is. */
  def pause(): Unit = playing = false

  private def current: Option[SpriteAnimation] = spriteFrames.flatMap(_.animation(animation))

  private def frameCount: Int = current.map(_.frames.size).getOrElse(0)

  override private[scenetree] def internalReady(): Unit = if(autoplay.nonEmpty) play(autoplay)

  override private[scenetree] def internalProcess(delta: Float): Unit = if(playing) advance(delta)

  private def advance(delta: Float): Unit = current match {
    case Some(anim) if anim.frames.nonEmpty && anim.fps > 0f =>
      var time = delta * speedScale * customSpeed * anim.fps
      if(frame >= anim.frames.size) frame = anim.frames.size - 1
      // A frame of duration d lasts d / fps seconds.
      var guard = 0
      while(time > 0f && playing && guard < 1000) {
        guard += 1
        val duration = anim.frames(frame).duration.max(0.0001f)
        val left = if(backwards) frameProgress * duration else (1f - frameProgress) * duration
        if(time < left) {
          frameProgress += (if(backwards) -time else time) / duration
          time = 0f
        } else {
          time -= left
          val last = if(backwards) frame == 0 else frame == anim.frames.size - 1
          if(last) {
            if(anim.loop) {
              frame = if(backwards) anim.frames.size - 1 else 0
              frameProgress = if(backwards) 1f else 0f
              frameChanged.emit()
              animationLooped.emit()
            } else {
              frameProgress = if(backwards) 0f else 1f
              playing = false
              animationFinished.emit()
            }
          } else {
            frame += (if(backwards) -1 else 1)
            frameProgress = if(backwards) 1f else 0f
            frameChanged.emit()
          }
        }
      }
    case _ => ()
  }

  private def currentFrame: Option[SpriteFrame] =
    current.flatMap(a => if(a.frames.isEmpty) None else Some(a.frames(frame.max(0).min(a.frames.size - 1))))

  private def frameRect(f: SpriteFrame): Option[(Rect2, Rect2)] = f.texture.size.map { size =>
    val src = f.region.getOrElse(Rect2(Vec2(0, 0), size))
    val corner = if(centered) offset - src.size * 0.5f else offset
    (Rect2(corner, src.size), src)
  }

  override def editorBounds: Option[Rect2] = currentFrame.flatMap(frameRect).map(_._1)

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    for(f <- currentFrame; (rect, src) <- frameRect(f)) canvas.texture(f.texture, rect, Color.White, Some(src), flipH, flipV)
}

object AnimatedSprite2D {
  given nodeType: NodeType[AnimatedSprite2D] = NodeType.builtin[AnimatedSprite2D](
    "AnimatedSprite2D", Some(Node2D.nodeType), () => new AnimatedSprite2D)(
    properties = Vector(
      Property[AnimatedSprite2D, Option[SpriteFrames]]("spriteFrames", _.spriteFrames, _.spriteFrames = _),
      Property[AnimatedSprite2D, String]("animation", _.animation, _.animation = _),
      Property[AnimatedSprite2D, String]("autoplay", _.autoplay, _.autoplay = _),
      Property[AnimatedSprite2D, Int]("frame", _.frame, _.frame = _),
      Property[AnimatedSprite2D, Float]("frameProgress", _.frameProgress, _.frameProgress = _, PropertyHints(range = Some((0, 1, 0)))),
      Property[AnimatedSprite2D, Float]("speedScale", _.speedScale, _.speedScale = _),
      Property[AnimatedSprite2D, Boolean]("centered", _.centered, _.centered = _),
      Property[AnimatedSprite2D, Vec2]("offset", _.offset, _.offset = _),
      Property[AnimatedSprite2D, Boolean]("flipH", _.flipH, _.flipH = _),
      Property[AnimatedSprite2D, Boolean]("flipV", _.flipV, _.flipV = _)
    ),
    signals = Vector(
      SignalInfo[AnimatedSprite2D]("animationFinished", "Unit", _.animationFinished),
      SignalInfo[AnimatedSprite2D]("animationLooped", "Unit", _.animationLooped),
      SignalInfo[AnimatedSprite2D]("animationChanged", "Unit", _.animationChanged),
      SignalInfo[AnimatedSprite2D]("frameChanged", "Unit", _.frameChanged)
    ),
    slots = Vector(
      SlotInfo[AnimatedSprite2D]("play", 0, "", (s, _) => s.play()),
      SlotInfo[AnimatedSprite2D]("stop", 0, "", (s, _) => s.stop()),
      SlotInfo[AnimatedSprite2D]("pause", 0, "", (s, _) => s.pause())
    )
  )
}

/** Where a [[Camera2D]] is on the screen. */
enum AnchorMode {
  /** The camera's position is the top left of the screen. */
  case FixedTopLeft
  /** The camera's position is the center of the screen. */
  case DragCenter
}

/** The view of the main canvas, Godot's `Camera2D`.
  *
  * The tree shows the main canvas through its current camera: the one made
  * current with [[makeCurrent]], or else the first enabled camera in tree
  * order. A larger `zoom` shows things larger (Godot 4). The camera can
  * follow its position smoothly and stay within limits. Its rotation is
  * ignored, as with Godot's default `ignore_rotation`.
  */
class Camera2D extends Node2D {
  var offset: Vec2 = Vec2(0, 0)
  var anchorMode: AnchorMode = AnchorMode.DragCenter
  var enabled: Boolean = true
  var zoom: Vec2 = Vec2(1, 1)
  var limitLeft: Int = -10000000
  var limitTop: Int = -10000000
  var limitRight: Int = 10000000
  var limitBottom: Int = 10000000
  var positionSmoothingEnabled: Boolean = false
  var positionSmoothingSpeed: Float = 5f

  private var smoothed: Option[Vec2] = None

  /** Whether the tree sees through this camera. */
  def isCurrent: Boolean = getTree match {
    case null => false
    case t => t.notNull.isCurrent(this)
  }

  /** Makes this the camera of the tree, Godot's `make_current`. */
  def makeCurrent(): Unit = {
    enabled = true
    tree.makeCurrent(this)
    resetSmoothing()
  }

  /** Puts the camera where it should be at once, Godot's `reset_smoothing`. */
  def resetSmoothing(): Unit = smoothed = None

  /** Where the camera looks at before smoothing and limits. */
  private def target: Vec2 = globalPosition

  private def zoomOf: Vec2 = Vec2(if(zoom.x == 0f) 1f else zoom.x, if(zoom.y == 0f) 1f else zoom.y)

  /** The center of the screen on the canvas, after smoothing, offset and
    * limits, Godot's `get_screen_center_position`.
    */
  def getScreenCenterPosition: Vec2 = {
    val viewport = if(isInsideTree) tree.viewportSize else Vec2(0, 0)
    val half = Geometry2D.div(viewport * 0.5f, zoomOf)
    val position = smoothed.getOrElse(target)
    val anchored = anchorMode match {
      case AnchorMode.DragCenter => position
      case AnchorMode.FixedTopLeft => position + half
    }
    val center = anchored + offset
    def clamp(v: Float, low: Float, high: Float, halfSize: Float): Float =
      if(high - low < 2 * halfSize) (low + high) / 2f
      else v.max(low + halfSize).min(high - halfSize)
    Vec2(clamp(center.x, limitLeft.toFloat, limitRight.toFloat, half.x), clamp(center.y, limitTop.toFloat, limitBottom.toFloat, half.y))
  }

  /** From the canvas to the viewport. */
  def canvasTransform: Transform2D = {
    val viewport = if(isInsideTree) tree.viewportSize else Vec2(0, 0)
    val z = zoomOf
    val center = getScreenCenterPosition
    Transform2D(Vec2(z.x, 0), Vec2(0, z.y), viewport * 0.5f - Geometry2D.mul(center, z))
  }

  override private[scenetree] def internalEnterTree(): Unit = resetSmoothing()

  override private[scenetree] def internalProcess(delta: Float): Unit =
    if(positionSmoothingEnabled) {
      val goal = target
      val from = smoothed.getOrElse(goal)
      val t = (positionSmoothingSpeed * delta).max(0f).min(1f)
      smoothed = Some(from + (goal - from) * t)
    } else smoothed = None

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    if(isInsideTree && tree.isEditMode) {
      // The frame of the screen, as the editor shows a camera.
      val viewport = tree.viewportSize
      val size = Geometry2D.div(viewport, zoomOf)
      val corner = anchorMode match {
        case AnchorMode.DragCenter => size * -0.5f
        case AnchorMode.FixedTopLeft => Vec2(0, 0)
      }
      canvas.rect(Rect2(corner + offset, size), Color(0.8f, 0.4f, 0.9f, 0.8f), filled = false)
    }
}

object Camera2D {
  given nodeType: NodeType[Camera2D] = NodeType.builtin[Camera2D]("Camera2D", Some(Node2D.nodeType), () => new Camera2D)(
    properties = Vector(
      Property[Camera2D, Vec2]("offset", _.offset, _.offset = _),
      Property[Camera2D, AnchorMode]("anchorMode", _.anchorMode, _.anchorMode = _),
      Property[Camera2D, Boolean]("enabled", _.enabled, _.enabled = _),
      Property[Camera2D, Vec2]("zoom", _.zoom, _.zoom = _),
      Property[Camera2D, Int]("limitLeft", _.limitLeft, _.limitLeft = _),
      Property[Camera2D, Int]("limitTop", _.limitTop, _.limitTop = _),
      Property[Camera2D, Int]("limitRight", _.limitRight, _.limitRight = _),
      Property[Camera2D, Int]("limitBottom", _.limitBottom, _.limitBottom = _),
      Property[Camera2D, Boolean]("positionSmoothingEnabled", _.positionSmoothingEnabled, _.positionSmoothingEnabled = _),
      Property[Camera2D, Float]("positionSmoothingSpeed", _.positionSmoothingSpeed, _.positionSmoothingSpeed = _)
    ),
    slots = Vector(SlotInfo[Camera2D]("makeCurrent", 0, "", (c, _) => c.makeCurrent()))
  )
}

/** A filled polygon, Godot's `Polygon2D`, convex or not. */
class Polygon2D extends Node2D {
  var polygon: Vector[Vec2] = Vector.empty
  var color: Color = Color.White
  var offset: Vec2 = Vec2(0, 0)

  override def editorBounds: Option[Rect2] =
    if(polygon.isEmpty) None
    else {
      val min = polygon.reduce(_.pmin(_)) + offset
      val max = polygon.reduce(_.pmax(_)) + offset
      Some(Rect2(min, max - min))
    }

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    if(polygon.size >= 3) canvas.polygon(if(offset.isZero) polygon else polygon.map(_ + offset), color)
}

object Polygon2D {
  given nodeType: NodeType[Polygon2D] = NodeType.builtin[Polygon2D]("Polygon2D", Some(Node2D.nodeType), () => new Polygon2D)(
    properties = Vector(
      Property[Polygon2D, Color]("color", _.color, _.color = _),
      Property[Polygon2D, Vec2]("offset", _.offset, _.offset = _),
      Property[Polygon2D, Vector[Vec2]]("polygon", _.polygon, _.polygon = _)
    )
  )
}

/** A line through points, Godot's `Line2D`. Joints and caps are not drawn. */
class Line2D extends Node2D {
  var points: Vector[Vec2] = Vector.empty
  var closed: Boolean = false
  var width: Float = 10f
  var defaultColor: Color = Color(0.4f, 0.5f, 1f)

  def addPoint(point: Vec2): Unit = points = points :+ point
  def clearPoints(): Unit = points = Vector.empty
  def getPointCount: Int = points.size

  override private[scenetree] def internalDraw(canvas: CanvasContext): Unit =
    canvas.polyline(points, defaultColor, width, closed)
}

object Line2D {
  given nodeType: NodeType[Line2D] = NodeType.builtin[Line2D]("Line2D", Some(Node2D.nodeType), () => new Line2D)(
    properties = Vector(
      Property[Line2D, Vector[Vec2]]("points", _.points, _.points = _),
      Property[Line2D, Boolean]("closed", _.closed, _.closed = _),
      Property[Line2D, Float]("width", _.width, _.width = _),
      Property[Line2D, Color]("defaultColor", _.defaultColor, _.defaultColor = _)
    )
  )
}
