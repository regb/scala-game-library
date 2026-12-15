package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2

/** "Dodge the Creeps" played headlessly for a long scripted session with
  * random input: no exception, no growth of nodes or connections, the same
  * game twice from the same seeds.
  *
  * The node classes are copies of engines/scenetree/examples/dodge/App.scala
  * (renamed), and the scenes copies of its assets, since the example is not a
  * dependency of this test target.
  */
class QaVisualDodgeSuite extends AnyFunSuite {

  private def scenes: Map[String, String] = {
    def typed(text: String): String = text
      .replace("sgl.examples.scenetree.dodge.core.Main", NodeType[QaDodgeMain].name)
      .replace("sgl.examples.scenetree.dodge.core.Player", NodeType[QaDodgePlayer].name)
      .replace("sgl.examples.scenetree.dodge.core.Mob", NodeType[QaDodgeMob].name)
      .replace("sgl.examples.scenetree.dodge.core.Hud", NodeType[QaDodgeHud].name)
    QaDodgeScenes.all.map((k, v) => k -> typed(v))
  }

  private val resources = ResourceLoader.byKind(
    ResourceKinds.Texture -> ((path: String) => Right(Texture2D.placeholder(path, if(path.contains("mobs")) Vec2(80, 120) else Vec2(32, 32)))),
    ResourceKinds.Audio -> ((path: String) => Right(new AudioStream(path)))
  )

  private final case class Report(trace: Vector[String], maxNodes: Int, nodesAtGameStarts: Vector[Int],
      connectionsAtGameStarts: Vector[Int], games: Int, deaths: Int, frames: Int)

  private def connections(t: SceneTree): Int =
    t.root.selfAndDescendants.map(_.signals.map(_.connectionCount).sum).sum

  private def session(frames: Int, inputSeed: Long): Report = {
    val loader = SceneLoader.inMemory(QaDodgeTypes.registry, scenes, resources)
    val t = new SceneTree(TreeHost.headless(Vec2(480, 720), loader))
    QaDodgeTypes.configureInput(t.input)
    t.changeSceneToFile("scenes/main.scene.json")
    t.frame(1f / 60f)
    val main = t.currentScene.get.asInstanceOf[QaDodgeMain]
    val hud = main.getNode[QaDodgeHud]("HUD")
    val player = main.getNode[QaDodgePlayer]("Player")
    var games = 0
    var deaths = 0
    var nodesAtStarts = Vector.empty[Int]
    var connectionsAtStarts = Vector.empty[Int]
    hud.startGame.connect { () =>
      games += 1
      nodesAtStarts :+= t.nodeCount
      connectionsAtStarts :+= connections(t)
    }
    player.hit.connect(() => deaths += 1)
    val random = new scala.util.Random(inputSeed)
    val keys = Vector(Keys.Left, Keys.Right, Keys.Up, Keys.Down, Keys.A, Keys.D, Keys.W, Keys.S, Keys.Enter, Keys.Space)
    var trace = Vector.empty[String]
    var maxNodes = 0
    var mouse = Vec2(240, 360)
    (0 until frames).foreach { f =>
      random.nextInt(12) match {
        case 0 => t.dispatchInput(InputEvent.Key(keys(random.nextInt(keys.size)), pressed = true))
        case 1 | 2 => t.dispatchInput(InputEvent.Key(keys(random.nextInt(keys.size)), pressed = false))
        case 3 =>
          mouse = Vec2(random.nextFloat() * 520 - 20, random.nextFloat() * 760 - 20)
          t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = random.nextBoolean(), mouse))
        case 4 =>
          val next = Vec2(random.nextFloat() * 480, random.nextFloat() * 720)
          t.dispatchInput(InputEvent.MouseMotion(next, next - mouse))
          mouse = next
        case 5 => t.dispatchInput(InputEvent.Touch(random.nextInt(2), random.nextBoolean(), Vec2(random.nextFloat() * 480, random.nextFloat() * 720)))
        case 6 => t.dispatchInput(InputEvent.Drag(random.nextInt(2), Vec2(random.nextFloat() * 480, random.nextFloat() * 720), Vec2(1, 1)))
        case 7 if hud.isStartButtonShown && random.nextInt(4) == 0 =>
          // Click Start: 200 by 80, 80 from the bottom, in the middle.
          t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(240, 600)))
          t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(240, 600)))
        case _ => ()
      }
      // Frames of uneven length, as a real game gets.
      t.frame(if(f % 7 == 0) 1f / 30f else 1f / 60f)
      maxNodes = maxNodes.max(t.nodeCount)
      if(f % 50 == 0) {
        val mobs = t.getNodesInGroup("mobs")
        val counted = t.root.selfAndDescendants.count(_.isInstanceOf[QaDodgeMob])
        assert(mobs.size === counted, s"frame $f: group ${mobs.size}, nodes $counted")
        trace :+= f"$f ${main.score} ${main.spawned} ${player.position.x}%.3f ${player.position.y}%.3f ${t.nodeCount} ${player.visible}"
      }
    }
    Report(trace, maxNodes, nodesAtStarts, connectionsAtStarts, games, deaths, frames)
  }

  test("dodge: 30,000 frames of random input, no exception, no growth, the same game twice") {
    val start = System.nanoTime()
    val a = session(30000, 99)
    val ms = (System.nanoTime() - start) / 1e6
    info(f"${a.frames} frames in $ms%.0f ms; ${a.games} games, ${a.deaths} deaths, at most ${a.maxNodes} nodes")
    info(s"nodes at game starts: ${a.nodesAtGameStarts.take(12).mkString(", ")}")
    info(s"connections at game starts: ${a.connectionsAtGameStarts.take(12).mkString(", ")}")
    assert(a.games >= 3, "the random session should start a few games")
    assert(a.maxNodes < 200, s"${a.maxNodes} nodes")
    // Each game starts from the same tree: no node or connection left behind.
    if(a.nodesAtGameStarts.size >= 3) {
      val later = a.nodesAtGameStarts.drop(1)
      assert(later.max - later.min <= 40, s"nodes at game starts ${a.nodesAtGameStarts}")
      val conns = a.connectionsAtGameStarts.drop(1)
      assert(conns.max <= conns.min + 40, s"connections at game starts ${a.connectionsAtGameStarts}")
    }
    val b = session(30000, 99)
    val firstDiff = a.trace.indices.find(i => b.trace.lift(i) != a.trace.lift(i))
    assert(firstDiff.isEmpty, firstDiff.map(i => s"runs differ at ${a.trace(i)} vs ${b.trace.lift(i)}").getOrElse(""))
  }
}

object QaDodgeTypes {
  val registry: NodeRegistry = NodeTypes.builtin ++ NodeTypes.of[(QaDodgeMain, QaDodgePlayer, QaDodgeMob, QaDodgeHud)]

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

class QaDodgePlayer extends Area2D {
  @exported var speed: Float = 400f

  val hit: Signal0 = Signal0()

  private var screenSize = Vec2(480, 720)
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

  @slot def onAreaEntered(area: Area2D): Unit = if(visible && area.isInstanceOf[QaDodgeMob]) {
    hide()
    hit.emit()
    callDeferred(shape.disabled = true)
  }

  def start(at: Vec2): Unit = {
    position = at
    pointer = None
    show()
    shape.disabled = false
  }
}

class QaDodgeMob extends Area2D {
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

class QaDodgeHud extends CanvasLayer {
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

class QaDodgeMain extends Node {
  @exported var mobScene: Option[PackedScene] = None
  @exported var seed: Int = 1
  @exported var minSpeed: Float = 150f
  @exported var maxSpeed: Float = 250f

  var score: Int = 0
  var spawned: Int = 0

  private var random = new scala.util.Random(1)
  private var shake = 0f

  private def player = getNode[QaDodgePlayer]("Player")
  private def hud = getNode[QaDodgeHud]("HUD")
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
    val mob = scene.instantiate().asInstanceOf[QaDodgeMob]
    val size = tree.viewportSize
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
    mob.velocity = QaDodgeTypes.rotated(Vec2(minSpeed + random.nextFloat() * (maxSpeed - minSpeed), 0), direction)
    spawned += 1
    addChild(mob)
  }

  override def process(delta: Float): Unit = {
    if(shake > 0f) {
      shake = (shake - delta).max(0f)
      val amount = 8f * shake
      camera.offset = Vec2((random.nextFloat() - 0.5f) * amount, (random.nextFloat() - 0.5f) * amount)
    } else camera.offset = Vec2(0, 0)
  }
}

object QaDodgePlayer {
  given NodeType[QaDodgePlayer] = NodeType.derived
}

object QaDodgeMob {
  given NodeType[QaDodgeMob] = NodeType.derived
}

object QaDodgeHud {
  given NodeType[QaDodgeHud] = NodeType.derived
}

object QaDodgeMain {
  given NodeType[QaDodgeMain] = NodeType.derived
}

/** Copies of the scene files of the example. */
object QaDodgeScenes {
  val all: Map[String, String] = Map(
    "scenes/main.scene.json" -> """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Scene", "path": "scenes/player.scene.json"},
      |    {"id": 2, "type": "Scene", "path": "scenes/mob.scene.json"},
      |    {"id": 3, "type": "Scene", "path": "scenes/hud.scene.json"},
      |    {"id": 4, "type": "Audio", "path": "sounds/hit.wav"}
      |  ],
      |  "nodes": [
      |    {"name": "Main", "type": "sgl.examples.scenetree.dodge.core.Main", "props": {"mobScene": {"res": 2}, "seed": 7}},
      |    {"name": "ColorRect", "type": "ColorRect", "parent": ".", "props": {"anchorRight": 1, "anchorBottom": 1, "color": [0.21, 0.33, 0.4, 1]}},
      |    {"name": "Camera2D", "type": "Camera2D", "parent": ".", "props": {"position": [240, 360]}},
      |    {"name": "Player", "instance": {"res": 1}, "parent": "."},
      |    {"name": "StartPosition", "type": "Node2D", "parent": ".", "props": {"position": [240, 450]}},
      |    {"name": "MobTimer", "type": "Timer", "parent": ".", "props": {"waitTime": 0.5}},
      |    {"name": "ScoreTimer", "type": "Timer", "parent": "."},
      |    {"name": "StartTimer", "type": "Timer", "parent": ".", "props": {"waitTime": 2, "oneShot": true}},
      |    {"name": "HUD", "instance": {"res": 3}, "parent": "."},
      |    {"name": "DeathSound", "type": "AudioStreamPlayer", "parent": ".", "props": {"stream": {"res": 4}}}
      |  ],
      |  "connections": [
      |    {"from": "Player", "signal": "hit", "to": ".", "slot": "gameOver"},
      |    {"from": "MobTimer", "signal": "timeout", "to": ".", "slot": "onMobTimerTimeout"},
      |    {"from": "ScoreTimer", "signal": "timeout", "to": ".", "slot": "onScoreTimerTimeout"},
      |    {"from": "StartTimer", "signal": "timeout", "to": ".", "slot": "onStartTimerTimeout"},
      |    {"from": "HUD", "signal": "startGame", "to": ".", "slot": "newGame"}
      |  ]
      |}""".stripMargin,
    "scenes/mob.scene.json" -> """{
      |  "format": 1,
      |  "resources": [{"id": 1, "type": "Texture", "path": "sprites/mobs.png"}],
      |  "nodes": [
      |    {"name": "Mob", "type": "sgl.examples.scenetree.dodge.core.Mob", "groups": ["mobs"], "props": {"collisionLayer": 2, "collisionMask": 0, "monitoring": false}},
      |    {"name": "AnimatedSprite2D", "type": "AnimatedSprite2D", "parent": ".", "props": {
      |      "scale": [1.25, 1.25],
      |      "spriteFrames": {"animations": [
      |        {"name": "fly", "fps": 3, "loop": true, "frames": [{"texture": {"res": 1}, "region": [0, 0, 40, 40]}, {"texture": {"res": 1}, "region": [40, 0, 40, 40]}]},
      |        {"name": "swim", "fps": 3, "loop": true, "frames": [{"texture": {"res": 1}, "region": [0, 40, 40, 40]}, {"texture": {"res": 1}, "region": [40, 40, 40, 40]}]},
      |        {"name": "walk", "fps": 3, "loop": true, "frames": [{"texture": {"res": 1}, "region": [0, 80, 40, 40]}, {"texture": {"res": 1}, "region": [40, 80, 40, 40]}]}
      |      ]},
      |      "animation": "fly"
      |    }},
      |    {"name": "CollisionShape2D", "type": "CollisionShape2D", "parent": ".", "props": {"shape": {"type": "RectangleShape2D", "size": [32, 24]}}}
      |  ],
      |  "connections": []
      |}""".stripMargin,
    "scenes/player.scene.json" -> """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Texture", "path": "sprites/player_0.png"},
      |    {"id": 2, "type": "Texture", "path": "sprites/player_1.png"}
      |  ],
      |  "nodes": [
      |    {"name": "Player", "type": "sgl.examples.scenetree.dodge.core.Player", "props": {"collisionMask": 2}},
      |    {"name": "AnimatedSprite2D", "type": "AnimatedSprite2D", "parent": ".", "props": {
      |      "spriteFrames": {"animations": [
      |        {"name": "walk", "fps": 8, "loop": true, "frames": [{"res": 1}, {"res": 2}]},
      |        {"name": "up", "fps": 8, "loop": true, "frames": [{"res": 2}, {"res": 1}]}
      |      ]},
      |      "animation": "walk"
      |    }},
      |    {"name": "CollisionShape2D", "type": "CollisionShape2D", "parent": ".", "props": {"shape": {"type": "CircleShape2D", "radius": 15}}}
      |  ],
      |  "connections": [{"from": ".", "signal": "areaEntered", "to": ".", "slot": "onAreaEntered"}]
      |}""".stripMargin,
    "scenes/hud.scene.json" -> """{
      |  "format": 1,
      |  "resources": [],
      |  "nodes": [
      |    {"name": "HUD", "type": "sgl.examples.scenetree.dodge.core.Hud"},
      |    {"name": "ScoreLabel", "type": "Label", "parent": ".", "props": {"anchorLeft": 0.5, "anchorRight": 0.5, "offsetLeft": -100, "offsetTop": 10, "offsetRight": 100, "offsetBottom": 60, "text": "0", "fontSize": 48, "horizontalAlignment": "Center"}},
      |    {"name": "Message", "type": "Label", "parent": ".", "props": {"anchorTop": 0.5, "anchorRight": 1, "anchorBottom": 0.5, "offsetLeft": 20, "offsetTop": -100, "offsetRight": -20, "offsetBottom": 60, "text": "Dodge the Creeps!", "fontSize": 48, "horizontalAlignment": "Center", "verticalAlignment": "Center", "autowrapMode": "Word"}},
      |    {"name": "StartButton", "type": "Button", "parent": ".", "props": {"anchorLeft": 0.5, "anchorTop": 1, "anchorRight": 0.5, "anchorBottom": 1, "offsetLeft": -100, "offsetTop": -160, "offsetRight": 100, "offsetBottom": -80, "text": "Start", "fontSize": 40}},
      |    {"name": "MessageTimer", "type": "Timer", "parent": ".", "props": {"waitTime": 2, "oneShot": true}}
      |  ],
      |  "connections": [
      |    {"from": "StartButton", "signal": "pressed", "to": ".", "slot": "onStartButtonPressed"},
      |    {"from": "MessageTimer", "signal": "timeout", "to": ".", "slot": "onMessageTimerTimeout"}
      |  ]
      |}""".stripMargin
  )
}
