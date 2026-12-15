package sgl.engine.scenetree

import sgl.geometry.Vec2

/** What a kinematic body hit, Godot's `KinematicCollision2D`.
  *
  * @param position where the shapes touch, on the canvas.
  * @param normal the direction from what was hit to the body, of length 1.
  * @param travel how far the body moved.
  * @param remainder the part of the motion that was not done.
  * @param collider the body that was hit.
  * @param depth how deep the shapes were in each other when the motion
  *   stopped, before the body stopped short of the margin.
  */
final class KinematicCollision2D private[scenetree] (
  val position: Vec2,
  val normal: Vec2,
  val travel: Vec2,
  val remainder: Vec2,
  val collider: Node,
  val depth: Float
) {
  def getPosition: Vec2 = position
  def getNormal: Vec2 = normal
  def getTravel: Vec2 = travel
  def getRemainder: Vec2 = remainder
  def getCollider: Node = collider
  def getDepth: Float = depth

  /** The angle between the normal and `upDirection`, Godot's `get_angle`. */
  def getAngle(upDirection: Vec2 = Vec2(0, -1)): Float = {
    val up = upDirection.normalized
    math.acos((normal.x * up.x + normal.y * up.y).max(-1f).min(1f).toDouble).toFloat
  }

  override def toString: String = s"KinematicCollision2D($collider, normal $normal, travel $travel)"
}

/** A body of the physics, Godot's `PhysicsBody2D`: what areas see as a body
  * and what [[CharacterBody2D]] collides with.
  */
abstract class PhysicsBody2D extends CollisionObject2D {
  /** Moves the body by `motion` (on the canvas) until it hits a body in its
    * `collisionMask`, Godot's `move_and_collide`. It first gets out of what
    * it is in, and stops `safeMargin` away from what it hits.
    *
    * @param testOnly only say what would be hit; the body does not move.
    */
  def moveAndCollide(motion: Vec2, testOnly: Boolean = false, safeMargin: Float = 0.08f): Option[KinematicCollision2D] =
    tree.world2D.move(this, motion, safeMargin, testOnly)

  /** Whether moving by `motion` would hit something, Godot's `test_move`. */
  def testMove(motion: Vec2, safeMargin: Float = 0.08f): Boolean =
    moveAndCollide(motion, testOnly = true, safeMargin).isDefined
}

object PhysicsBody2D {
  given nodeType: NodeType[PhysicsBody2D] = new NodeType.Impl[PhysicsBody2D](
    "PhysicsBody2D", Some(CollisionObject2D.nodeType), isAbstract = true, isTool = false,
    () => throw new UnsupportedOperationException("PhysicsBody2D is abstract"),
    _.isInstanceOf[PhysicsBody2D], Vector.empty, Vector.empty, Vector.empty,
    source = Some(SourceLocation.ofClass[PhysicsBody2D])
  )
}

/** A body that does not move by itself, Godot's `StaticBody2D`: floors,
  * walls, platforms. Its shapes are circles and rectangles; rotated and
  * skewed rectangles are exact for the tests of areas and for collisions.
  */
class StaticBody2D extends PhysicsBody2D

object StaticBody2D {
  given nodeType: NodeType[StaticBody2D] =
    NodeType.builtin[StaticBody2D]("StaticBody2D", Some(PhysicsBody2D.nodeType), () => new StaticBody2D)()
}

/** How a [[CharacterBody2D]] sees what it hits, Godot's `MotionMode`. */
enum MotionMode {
  /** With floors, walls and ceilings, for a game seen from the side. */
  case Grounded
  /** Every collision is a wall, for a game seen from above. */
  case Floating
}

/** A body moved by code, Godot's `CharacterBody2D`: the player of a
  * platformer or of a top-down game.
  *
  * Set `velocity`, then call [[moveAndSlide]] from `physicsProcess`: the
  * body moves by it over the step and slides along what it hits, and
  * [[isOnFloor]], [[isOnWall]] and [[isOnCeiling]] say what it touched,
  * relative to `upDirection`.
  *
  * {{{
  * override def physicsProcess(delta: Float): Unit = {
  *   if(!isOnFloor) velocity = velocity + Vec2(0, 980) * delta
  *   if(Input.isActionJustPressed("jump") && isOnFloor) velocity = velocity.copy(y = -400)
  *   velocity = velocity.copy(x = Input.getAxis("left", "right") * 200)
  *   moveAndSlide()
  * }
  * }}}
  *
  * Unlike Godot's, it does not stop on slopes (`floor_stop_on_slope`), nor
  * follow moving platforms; snapping to the floor (`floorSnapLength`) is
  * done.
  */
class CharacterBody2D extends PhysicsBody2D {
  /** In units per second, Godot's `velocity`. */
  var velocity: Vec2 = Vec2(0, 0)
  /** Which way is up, for floors and ceilings. */
  var upDirection: Vec2 = Vec2(0, -1)
  var motionMode: MotionMode = MotionMode.Grounded
  /** The steepest a floor can be, in radians, 45 degrees by default. */
  var floorMaxAngle: Float = (math.Pi / 4).toFloat
  /** How far down the body looks for the floor it was on, to stay on it. */
  var floorSnapLength: Float = 1f
  /** The most collisions one `moveAndSlide` slides along. */
  var maxSlides: Int = 4
  /** How far it stays from what it touches. */
  var safeMargin: Float = 0.08f

  private var onFloor = false
  private var onWall = false
  private var onCeiling = false
  private var floorNormal = Vec2(0, 0)
  private var wallNormal = Vec2(0, 0)
  private var collisions = Vector.empty[KinematicCollision2D]
  private var realVelocity = Vec2(0, 0)
  private var positionDelta = Vec2(0, 0)
  private var processDelta = 1f / 60f

  def isOnFloor: Boolean = onFloor
  def isOnWall: Boolean = onWall
  def isOnCeiling: Boolean = onCeiling
  def isOnFloorOnly: Boolean = onFloor && !onWall && !onCeiling
  def isOnWallOnly: Boolean = onWall && !onFloor && !onCeiling
  def isOnCeilingOnly: Boolean = onCeiling && !onFloor && !onWall
  def getFloorNormal: Vec2 = floorNormal
  def getWallNormal: Vec2 = wallNormal
  /** The angle of the floor, Godot's `get_floor_angle`. */
  def getFloorAngle: Float = if(onFloor) angleTo(floorNormal, upDirection) else 0f
  def getSlideCollisionCount: Int = collisions.size
  def getSlideCollision(index: Int): KinematicCollision2D = collisions(index)
  def getLastSlideCollision: Option[KinematicCollision2D] = collisions.lastOption
  /** How fast it moved in the last `moveAndSlide`, Godot's `get_real_velocity`. */
  def getRealVelocity: Vec2 = realVelocity
  /** How far it moved in the last `moveAndSlide`. */
  def getPositionDelta: Vec2 = positionDelta

  private def angleTo(a: Vec2, b: Vec2): Float = {
    val bn = b.normalized
    math.acos((a.x * bn.x + a.y * bn.y).max(-1f).min(1f).toDouble).toFloat
  }

  private def slide(v: Vec2, n: Vec2): Vec2 = v - n * (v * n)

  override private[scenetree] def internalProcess(delta: Float): Unit = processDelta = delta

  /** Moves by `velocity` over the step (the physics step, or the last frame
    * when called from `process`), sliding along what it hits, Godot's
    * `move_and_slide`. The velocity loses what went into what it hit.
    *
    * @return whether it hit something.
    */
  def moveAndSlide(): Boolean = {
    val delta = if(tree.inPhysicsStep) tree.physicsStep else processDelta
    val wasOnFloor = onFloor
    onFloor = false
    onWall = false
    onCeiling = false
    collisions = Vector.empty
    val start = globalPosition
    val up = if(upDirection.isZero) Vec2(0, -1) else upDirection.normalized
    var motion = velocity * delta
    var slides = 0
    while(slides < maxSlides.max(1) && motion.norm > 1e-5f) {
      tree.world2D.move(this, motion, safeMargin, testOnly = false) match {
        case None => motion = Vec2(0, 0)
        case Some(c) =>
          collisions = collisions :+ c
          val n = c.normal
          if(motionMode == MotionMode.Floating) {
            onWall = true
            wallNormal = n
          } else if(angleTo(n, up) <= floorMaxAngle + 0.01f) {
            onFloor = true
            floorNormal = n
          } else if(angleTo(n, -up) <= floorMaxAngle + 0.01f) {
            onCeiling = true
          } else {
            onWall = true
            wallNormal = n
          }
          motion = slide(c.remainder, n)
          if(velocity * n < 0f) velocity = slide(velocity, n)
      }
      slides += 1
    }
    // Stays on the floor it was on, down a step smaller than the snap.
    if(motionMode == MotionMode.Grounded && wasOnFloor && !onFloor && velocity * up <= 0f && floorSnapLength > 0f) {
      tree.world2D.move(this, up * -floorSnapLength, safeMargin, testOnly = true).foreach { c =>
        if(angleTo(c.normal, up) <= floorMaxAngle + 0.01f) {
          globalPosition = globalPosition + c.travel
          onFloor = true
          floorNormal = c.normal
        }
      }
    }
    positionDelta = globalPosition - start
    realVelocity = if(delta > 0f) positionDelta * (1f / delta) else Vec2(0, 0)
    collisions.nonEmpty
  }
}

object CharacterBody2D {
  given nodeType: NodeType[CharacterBody2D] =
    NodeType.builtin[CharacterBody2D]("CharacterBody2D", Some(PhysicsBody2D.nodeType), () => new CharacterBody2D)(
      properties = Vector(
        Property[CharacterBody2D, MotionMode]("motionMode", _.motionMode, _.motionMode = _),
        Property[CharacterBody2D, Vec2]("upDirection", _.upDirection, _.upDirection = _),
        Property[CharacterBody2D, Vec2]("velocity", _.velocity, _.velocity = _),
        Property[CharacterBody2D, Float]("floorMaxAngle", _.floorMaxAngle, _.floorMaxAngle = _),
        Property[CharacterBody2D, Float]("floorSnapLength", _.floorSnapLength, _.floorSnapLength = _),
        Property[CharacterBody2D, Int]("maxSlides", _.maxSlides, _.maxSlides = _, PropertyHints(range = Some((1, 64, 1)))),
        Property[CharacterBody2D, Float]("safeMargin", _.safeMargin, _.safeMargin = _)
      ),
      slots = Vector(SlotInfo[CharacterBody2D]("moveAndSlide", 0, "", (c, _) => c.moveAndSlide()))
    )
}
