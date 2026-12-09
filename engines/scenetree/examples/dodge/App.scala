package sgl.examples.scenetree.dodge
package core

import sgl.Input.{Keys, MouseButtons}
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** "Dodge the Creeps", the first 2D game of Godot's documentation, made of
  * scene files (in `assets/scenes`) and these node classes.
  *
  * The project says what the game is made of; the game lives in the nodes.
  * The editor loads it by name (`sgl_editor(project = ...)` in the BUILD),
  * which lets it load the classes again after a build.
  */
object DodgeProject extends SceneTreeProject {
  override def nodeTypes: NodeRegistry = DodgeTypes.registry
  override def mainScene: String = "scenes/main.scene.json"
  override def stretch: Option[Stretch] = Some(Stretch(Vec2(480, 720)))
  override def configureInput(input: InputMap): Unit = DodgeTypes.configureInput(input)
}

/** The game's app on every platform. */
trait AbstractApp extends SceneTreeApp {
  override def project: Option[SceneTreeProject] = Some(DodgeProject)
}

/** Kept out of the objects of the node classes: see the lazy val trap in the
  * engine's test nodes.
  */
object DodgeTypes {
  val registry: NodeRegistry = NodeTypes.builtin ++ NodeTypes.of[(Main, Player, Mob, Hud)]

  def configureInput(input: InputMap): Unit = {
    input.addAction("move_left", InputTrigger.Key(Keys.Left), InputTrigger.Key(Keys.A))
    input.addAction("move_right", InputTrigger.Key(Keys.Right), InputTrigger.Key(Keys.D))
    input.addAction("move_up", InputTrigger.Key(Keys.Up), InputTrigger.Key(Keys.W))
    input.addAction("move_down", InputTrigger.Key(Keys.Down), InputTrigger.Key(Keys.S))
    input.addAction("start", InputTrigger.Key(Keys.Enter), InputTrigger.Key(Keys.Space))
  }

  def rotated(v: Vec2, angle: Float): Vec2 = {
    val c = math.cos(angle.toDouble).toFloat
    val s = math.sin(angle.toDouble).toFloat
    Vec2(v.x * c - v.y * s, v.x * s + v.y * c)
  }
}

/** The player: moved by the actions, or towards the pointer held down on
  * the playfield. It is hit by any creep it overlaps.
  */
class Player extends Area2D {
  @exported var speed: Float = 400f

  val hit: Signal0 = Signal0()

  private var screenSize = Vec2(480, 720)
  // Where the pointer holds the player towards, in the canvas.
  private var pointer: Option[Vec2] = None

  private def sprite = getNode[AnimatedSprite2D]("AnimatedSprite2D")
  private def shape = getNode[CollisionShape2D]("CollisionShape2D")

  override def ready(): Unit = {
    screenSize = getViewportRect.size
    hide()
  }

  override def unhandledInput(event: InputEvent): Unit = event match {
    case InputEvent.MouseButton(MouseButtons.Left, pressed, at) => pointer = if(pressed) Some(toCanvas(at)) else None
    case InputEvent.MouseMotion(at, _) if pointer.isDefined => pointer = Some(toCanvas(at))
    case InputEvent.Touch(_, pressed, at) => pointer = if(pressed) Some(toCanvas(at)) else None
    case InputEvent.Drag(_, at, _) => pointer = Some(toCanvas(at))
    case _ => ()
  }

  private def toCanvas(viewportPoint: Vec2): Vec2 = getCanvasTransform.inverse(viewportPoint)

  override def process(delta: Float): Unit = {
    val keys = tree.input.getVector("move_left", "move_right", "move_up", "move_down")
    val toPointer = pointer.map(_ - position).filter(_.norm > 4f).map(_.normalized).getOrElse(Vec2(0, 0))
    val direction = if(keys.nonZero) keys else toPointer
    val velocity = direction * speed
    if(velocity.nonZero) sprite.play() else sprite.stop()
    val moved = position + velocity * delta
    position = Vec2(moved.x.max(0f).min(screenSize.x), moved.y.max(0f).min(screenSize.y))
    if(velocity.x != 0f) {
      sprite.animation = "walk"
      sprite.flipV = false
      sprite.flipH = velocity.x < 0f
    } else if(velocity.y != 0f) {
      sprite.animation = "up"
      sprite.flipV = velocity.y > 0f
    }
  }

  @slot def onAreaEntered(area: Area2D): Unit = if(visible && area.isInstanceOf[Mob]) {
    hide()
    hit.emit()
    // Not during the overlap checks, as Godot's set_deferred.
    callDeferred(shape.disabled = true)
  }

  def start(at: Vec2): Unit = {
    position = at
    pointer = None
    show()
    shape.disabled = false
  }
}

/** A creep: flies straight and leaves when out of the screen. */
class Mob extends Area2D {
  var velocity: Vec2 = Vec2(0, 0)

  override def ready(): Unit = {
    val sprite = getNode[AnimatedSprite2D]("AnimatedSprite2D")
    val names = sprite.spriteFrames.map(_.getAnimationNames).getOrElse(Vector.empty)
    if(names.nonEmpty) sprite.play(names((math.abs(name.hashCode) + index) % names.size))
  }

  override def physicsProcess(delta: Float): Unit = {
    position = position + velocity * delta
    val size = getViewportRect.size
    val margin = 80f
    if(position.x < -margin || position.y < -margin || position.x > size.x + margin || position.y > size.y + margin) queueFree()
  }
}

/** The interface over the game: score, messages and the start button. */
class Hud extends CanvasLayer {
  val startGame: Signal0 = Signal0()

  private var gameOver = false

  private def message = getNode[Label]("Message")
  private def scoreLabel = getNode[Label]("ScoreLabel")
  private def startButton = getNode[Button]("StartButton")
  private def messageTimer = getNode[Timer]("MessageTimer")

  def showMessage(text: String): Unit = {
    message.text = text
    message.show()
    messageTimer.start()
  }

  def showGameOver(): Unit = {
    showMessage("Game Over")
    gameOver = true
  }

  def updateScore(score: Int): Unit = scoreLabel.text = score.toString

  def isStartButtonShown: Boolean = startButton.visible

  @slot def onStartButtonPressed(): Unit = {
    startButton.hide()
    startGame.emit()
  }

  @slot def onMessageTimerTimeout(): Unit = {
    message.hide()
    if(gameOver) {
      gameOver = false
      message.text = "Dodge the Creeps!"
      message.show()
      tree.createTimer(1f).timeout.connect(() => startButton.show())
    }
  }

  override def unhandledInput(event: InputEvent): Unit =
    if(startButton.visible && tree.input.isActionPressed(event, "start")) {
      tree.setInputAsHandled()
      onStartButtonPressed()
    }
}

/** The game: spawns creeps, counts the score, starts and ends. */
class Main extends Node {
  @exported var mobScene: Option[PackedScene] = None
  @exported var seed: Int = 1
  @exported var minSpeed: Float = 150f
  @exported var maxSpeed: Float = 250f

  var score: Int = 0
  /** Creeps spawned since the start. */
  var spawned: Int = 0

  private var random = new scala.util.Random(1)
  private var shake = 0f

  private def player = getNode[Player]("Player")
  private def hud = getNode[Hud]("HUD")
  private def mobTimer = getNode[Timer]("MobTimer")
  private def scoreTimer = getNode[Timer]("ScoreTimer")
  private def startTimer = getNode[Timer]("StartTimer")
  private def camera = getNode[Camera2D]("Camera2D")

  override def ready(): Unit = random = new scala.util.Random(seed.toLong)

  @slot def newGame(): Unit = {
    score = 0
    tree.callGroup[Node]("mobs")(_.queueFree())
    player.start(getNode[Node2D]("StartPosition").position)
    startTimer.start()
    hud.updateScore(score)
    hud.showMessage("Get Ready")
  }

  @slot def gameOver(): Unit = {
    scoreTimer.stop()
    mobTimer.stop()
    hud.showGameOver()
    getNode[AudioStreamPlayer]("DeathSound").play()
    shake = 0.4f
  }

  @slot def onStartTimerTimeout(): Unit = {
    mobTimer.start()
    scoreTimer.start()
  }

  @slot def onScoreTimerTimeout(): Unit = {
    score += 1
    hud.updateScore(score)
  }

  @slot def onMobTimerTimeout(): Unit = mobScene.foreach { scene =>
    val mob = scene.instantiate().asInstanceOf[Mob]
    val size = getViewport
    // A point on the edge of the screen, going round it clockwise.
    val perimeter = 2 * (size.x + size.y)
    val along = random.nextFloat() * perimeter
    val (at, inward) =
      if(along < size.x) (Vec2(along, 0), math.Pi / 2)
      else if(along < size.x + size.y) (Vec2(size.x, along - size.x), math.Pi)
      else if(along < 2 * size.x + size.y) (Vec2(2 * size.x + size.y - along, size.y), -math.Pi / 2)
      else (Vec2(0, perimeter - along), 0.0)
    val direction = (inward + (random.nextDouble() - 0.5) * math.Pi / 2).toFloat
    mob.position = at
    mob.rotation = direction
    mob.velocity = DodgeTypes.rotated(Vec2(minSpeed + random.nextFloat() * (maxSpeed - minSpeed), 0), direction)
    spawned += 1
    addChild(mob)
  }

  private def getViewport: Vec2 = tree.viewportSize

  override def process(delta: Float): Unit = {
    // The background reaches 16 pixels past the screen (main.scene.json), so
    // that the shake does not uncover the edges.
    if(shake > 0f) {
      shake = (shake - delta).max(0f)
      val amount = 8f * shake
      camera.offset = Vec2((random.nextFloat() - 0.5f) * amount, (random.nextFloat() - 0.5f) * amount)
    } else camera.offset = Vec2(0, 0)
  }
}

object Player {
  given NodeType[Player] = NodeType.derived
}

object Mob {
  given NodeType[Mob] = NodeType.derived
}

object Hud {
  given NodeType[Hud] = NodeType.derived
}

object Main {
  given NodeType[Main] = NodeType.derived
}
