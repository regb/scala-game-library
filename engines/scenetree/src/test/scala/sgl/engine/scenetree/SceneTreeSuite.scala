package sgl.engine.scenetree

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.engine.scenetree.testnodes.{Counter, Gizmo}
import sgl.geometry.Vec2

class SceneTreeSuite extends AnyFunSuite {

  def recorders(tree: SceneTree, log: mutable.Buffer[String]): (Recorder, Recorder, Recorder) = {
    val a = Recorder("A", log)
    val b = Recorder("B", log)
    val c = Recorder("C", log)
    a.addChild(b)
    tree.root.addChild(a)
    tree.root.addChild(c)
    log.clear()
    (a, b, c)
  }

  test("process and physics process run in tree order, physics first") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    recorders(tree, log)
    tree.frame(1f / 60)
    assert(log.toVector === Vector("A:physics", "B:physics", "C:physics", "A:process", "B:process", "C:process"))
  }

  test("process priority orders nodes, lower first, tree order among equals") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val (a, _, c) = recorders(tree, log)
    c.processPriority = -1
    a.processPriority = 1
    tree.frame(0)
    assert(log.toVector === Vector("C:process", "B:process", "A:process"))
  }

  test("physics runs at a fixed step whatever the frame rate") {
    val tree = new SceneTree
    var steps = 0
    var stepDelta = 0f
    tree.root.addChild(new Node {
      override def physicsProcess(delta: Float): Unit = { steps += 1; stepDelta = delta }
    })
    (1 to 60).foreach(_ => tree.frame(1f / 60))
    assert(steps === 60)
    assert(stepDelta === 1f / 60)
    steps = 0
    (1 to 120).foreach(_ => tree.frame(1f / 120))
    assert(steps === 60)
    steps = 0
    (1 to 30).foreach(_ => tree.frame(1f / 30))
    assert(steps === 60)
    steps = 0
    tree.physicsTicksPerSecond = 10
    tree.frame(0.35f)
    assert(steps === 3)
    tree.frame(0.05f)
    assert(steps === 4, "the rest of the previous frame is kept")
  }

  test("a slow frame runs at most maxPhysicsStepsPerFrame steps") {
    val tree = new SceneTree
    var steps = 0
    tree.root.addChild(new Node {
      override def physicsProcess(delta: Float): Unit = steps += 1
    })
    tree.frame(10f)
    assert(steps === tree.maxPhysicsStepsPerFrame)
    tree.frame(0f)
    assert(steps === tree.maxPhysicsStepsPerFrame, "the backlog is dropped")
  }

  test("pause stops pausable nodes; process modes decide") {
    val tree = new SceneTree
    val inherit = new Counter
    val always = new Counter
    val whenPaused = new Counter
    val disabled = new Counter
    val underAlways = new Counter
    always.processMode = ProcessMode.Always
    whenPaused.processMode = ProcessMode.WhenPaused
    disabled.processMode = ProcessMode.Disabled
    always.addChild(underAlways)
    Seq(inherit, always, whenPaused, disabled).foreach(tree.root.addChild)

    tree.frame(0)
    assert(Seq(inherit, always, whenPaused, disabled, underAlways).map(_.processCount) === Seq(1, 1, 0, 0, 1))
    tree.paused = true
    tree.frame(0)
    assert(Seq(inherit, always, whenPaused, disabled, underAlways).map(_.processCount) === Seq(1, 2, 1, 0, 2))
    assert(!inherit.canProcess && always.canProcess && underAlways.canProcess)
    tree.dispatchInput(InputEvent.Key(Keys.A, pressed = true))
    assert(inherit.inputCount === 0 && always.inputCount === 1)
  }

  test("setProcess turns process off for one node") {
    val tree = new SceneTree
    val counter = new Counter
    tree.root.addChild(counter)
    counter.setProcess(false)
    tree.frame(0)
    assert(counter.processCount === 0)
    counter.setProcess(true)
    tree.frame(0)
    assert(counter.processCount === 1)
  }

  test("nodes added or freed during process") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val late = Recorder("Late", log)
    val spawner = new Node {
      override def process(delta: Float): Unit =
        if(late.getParent == null) getParent.nn.addChild(late)
    }
    val (a, b, _) = recorders(tree, log)
    tree.root.addChild(spawner)
    log.clear()
    b.getParent.nn.removeChild(b)
    tree.frame(0)
    // Late is added during the frame: it enters at once, and processes from
    // the next frame on.
    assert(log.toVector === Vector("B:exit", "A:process", "C:process", "Late:enter", "Late:ready"))
    log.clear()
    tree.frame(0)
    assert(log.toVector === Vector("A:process", "C:process", "Late:process"))
    assert(a.isInsideTree)
  }

  test("callDeferred runs at the end of the frame, before freeing") {
    val tree = new SceneTree
    val node = new Node
    tree.root.addChild(node)
    val log = mutable.ArrayBuffer.empty[String]
    node.treeExited.connect(() => log += "freed")
    tree.root.addChild(new Node {
      override def process(delta: Float): Unit = {
        log += "process"
        node.queueFree()
        callDeferred { log += "deferred"; this.tree.callDeferred(log += "deferred again") }
      }
    })
    tree.frame(0)
    assert(log.take(4).toVector === Vector("process", "deferred", "deferred again", "freed"))
  }

  test("input goes in reverse tree order, input before unhandledInput, until handled") {
    val log = mutable.ArrayBuffer.empty[String]
    val tree = new SceneTree
    val (_, b, _) = recorders(tree, log)
    tree.dispatchInput(InputEvent.Text("x"))
    assert(log.toVector === Vector(
      "C:input", "B:input", "A:input",
      "C:unhandled", "B:unhandled", "A:unhandled"
    ))
    log.clear()
    val stopper = new Node {
      override def unhandledInput(event: InputEvent): Unit = {
        log += "stop"
        this.tree.setInputAsHandled()
      }
    }
    b.addChild(stopper)
    tree.dispatchInput(InputEvent.Text("y"))
    assert(log.toVector === Vector("C:input", "B:input", "A:input", "C:unhandled", "stop"))
    assert(tree.isInputHandled)
  }

  test("input map: actions, just pressed for one frame, axes and vectors") {
    val tree = new SceneTree
    val input = tree.input
    input.addAction("jump", InputTrigger.Key(Keys.Space), InputTrigger.Key(Keys.Up))
    input.addAction("left", InputTrigger.Key(Keys.Left))
    input.addAction("right", InputTrigger.Key(Keys.Right))
    input.addAction("up", InputTrigger.Key(Keys.W))
    input.addAction("down", InputTrigger.Key(Keys.S))
    input.addAction("fire", InputTrigger.Mouse(MouseButtons.Left))

    val seen = mutable.ArrayBuffer.empty[String]
    tree.root.addChild(new Node {
      override def process(delta: Float): Unit = {
        if(this.tree.input.isActionJustPressed("jump")) seen += "just pressed"
        if(this.tree.input.isActionPressed("jump")) seen += "pressed"
        if(this.tree.input.isActionJustReleased("jump")) seen += "just released"
      }
      override def physicsProcess(delta: Float): Unit =
        if(this.tree.input.isActionJustPressed("jump")) seen += "physics just pressed"
      override def input(event: InputEvent): Unit =
        if(this.tree.input.isActionPressed(event, "jump")) seen += "event"
    })

    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true))
    assert(seen.toVector === Vector("event"))
    seen.clear()
    tree.frame(1f / 60)
    assert(seen.toVector === Vector("physics just pressed", "just pressed", "pressed"))
    seen.clear()
    tree.frame(1f / 60)
    assert(seen.toVector === Vector("pressed"))
    // A second key of the same action, released while the first is held.
    tree.dispatchInput(InputEvent.Key(Keys.Up, pressed = true))
    tree.dispatchInput(InputEvent.Key(Keys.Up, pressed = false))
    assert(input.isActionPressed("jump"))
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = false))
    seen.clear()
    tree.frame(1f / 60)
    assert(seen.toVector === Vector("just released"))
    // Echoes do not press.
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true, echo = true))
    assert(!input.isActionPressed("jump"))

    tree.dispatchInput(InputEvent.Key(Keys.Right, pressed = true))
    assert(input.getAxis("left", "right") === 1f)
    tree.dispatchInput(InputEvent.Key(Keys.Left, pressed = true))
    assert(input.getAxis("left", "right") === 0f)
    tree.dispatchInput(InputEvent.Key(Keys.Left, pressed = false))
    tree.dispatchInput(InputEvent.Key(Keys.S, pressed = true))
    val v = input.getVector("left", "right", "up", "down")
    assert(math.abs(v.norm - 1f) < 1e-5f && v.x > 0 && v.y > 0)
    assert(input.isKeyPressed(Keys.S))

    tree.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(10, 20)))
    assert(input.isActionPressed("fire"))
    assert(input.isMouseButtonPressed(MouseButtons.Left))
    assert(input.mousePosition === Vec2(10, 20))
    tree.dispatchInput(InputEvent.MouseMotion(Vec2(15, 25), Vec2(5, 5)))
    assert(input.mousePosition === Vec2(15, 25))

    input.releaseAll()
    assert(!input.isActionPressed("fire") && !input.isKeyPressed(Keys.S))
    assertThrows[NoSuchElementException](input.isActionPressed("nope"))
  }

  test("input map: action events and their strength, touches") {
    val tree = new SceneTree
    val input = tree.input
    input.addAction("throttle", 0.2f)
    input.addAction("tap", InputTrigger.Touch)
    tree.dispatchInput(InputEvent.Action("throttle", pressed = true, strength = 0.1f))
    assert(!input.isActionPressed("throttle"), "under the deadzone")
    assert(input.getActionStrength("throttle") === 0f)
    tree.dispatchInput(InputEvent.Action("throttle", pressed = true, strength = 0.6f))
    assert(input.isActionPressed("throttle"))
    assert(input.getActionStrength("throttle") === 0.6f)
    assert(input.isAction(InputEvent.Action("throttle", pressed = false), "throttle"))

    tree.dispatchInput(InputEvent.Touch(0, pressed = true, Vec2(1, 1)))
    tree.dispatchInput(InputEvent.Touch(1, pressed = true, Vec2(2, 2)))
    tree.dispatchInput(InputEvent.Touch(0, pressed = false, Vec2(1, 1)))
    assert(input.isActionPressed("tap"), "a finger is still down")
    tree.dispatchInput(InputEvent.Drag(1, Vec2(3, 3), Vec2(1, 1)))
    assert(input.touchPositions === Map(1 -> Vec2(3, 3)))
    tree.dispatchInput(InputEvent.Touch(1, pressed = false, Vec2(3, 3)))
    assert(!input.isActionPressed("tap"))
  }

  test("the Timer node emits timeout, repeats unless one shot, and stops with the pause") {
    val tree = new SceneTree
    val timer = new Timer
    timer.waitTime = 0.5f
    timer.autostart = true
    var timeouts = 0
    timer.timeout.connect(() => timeouts += 1)
    tree.root.addChild(timer)
    assert(!timer.isStopped)
    (1 to 10).foreach(_ => tree.frame(0.1f))
    assert(timeouts === 2)
    tree.paused = true
    (1 to 10).foreach(_ => tree.frame(0.1f))
    assert(timeouts === 2)
    tree.paused = false
    timer.oneShot = true
    timer.start(0.2f)
    (1 to 10).foreach(_ => tree.frame(0.1f))
    assert(timeouts === 3)
    assert(timer.isStopped)
    assert(timer.timeLeft === 0f)
  }

  test("a Timer in physics mode counts physics steps") {
    val tree = new SceneTree
    val timer = new Timer
    timer.processCallback = TimerProcessCallback.Physics
    timer.waitTime = 0.1f
    timer.oneShot = true
    var fired = false
    timer.timeout.connectOnce(() => fired = true)
    tree.root.addChild(timer)
    timer.start()
    tree.frame(0.05f)
    assert(!fired)
    tree.frame(0.07f)
    assert(fired)
  }

  test("createTimer fires once, and respects the pause when asked") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    tree.createTimer(0.25f).timeout.connect(() => log += "always")
    tree.createTimer(0.25f, processAlways = false).timeout.connect(() => log += "pausable")
    tree.paused = true
    (1 to 3).foreach(_ => tree.frame(0.1f))
    assert(log.toVector === Vector("always"))
    tree.paused = false
    (1 to 5).foreach(_ => tree.frame(0.1f))
    assert(log.toVector === Vector("always", "pausable"))
  }

  test("changeSceneToNode: the old scene leaves now, the new one comes at the end of the frame") {
    val tree = new SceneTree
    val first = new Node2D
    first.name = "First"
    tree.changeSceneToNode(first)
    assert(tree.currentScene.isEmpty)
    tree.frame(0)
    assert(tree.currentScene.contains(first))
    assert(first.path === "/root/First")

    val second = new Node2D
    second.name = "Second"
    val log = mutable.ArrayBuffer.empty[String]
    tree.root.addChild(new Node {
      override def process(delta: Float): Unit =
        if(this.tree.currentScene.contains(first)) {
          this.tree.changeSceneToNode(second)
          log += s"first inside: ${first.isInsideTree}, current: ${this.tree.currentScene}"
        }
    })
    tree.frame(0)
    assert(log.toVector === Vector("first inside: false, current: None"))
    assert(first.isFreed)
    assert(tree.currentScene.contains(second))

    tree.unloadCurrentScene()
    tree.frame(0)
    assert(second.isFreed && tree.currentScene.isEmpty)
  }

  test("edit mode: only tool nodes run their callbacks; built-in nodes do not act") {
    val tree = new SceneTree(mode = TreeMode.Edit)
    assert(tree.isEditMode)
    val counter = new Counter
    val gizmo = new Gizmo
    val timer = new Timer
    timer.autostart = true
    timer.waitTime = 0.1f
    var timeouts = 0
    timer.timeout.connect(() => timeouts += 1)
    var entered = 0
    counter.treeEntered.connect(() => entered += 1)
    Seq(counter, gizmo, timer).foreach(tree.root.addChild)
    (1 to 10).foreach(_ => tree.frame(0.1f))
    tree.dispatchInput(InputEvent.Text("x"))
    assert(counter.readyCount === 0 && counter.processCount === 0 && counter.inputCount === 0)
    assert(entered === 1, "signals are still emitted")
    assert(gizmo.readyCount === 1 && gizmo.processCount === 10)
    assert(timer.isStopped && timeouts === 0)

    var readySignals = 0
    val again = new Counter
    again.readySignal.connect(() => readySignals += 1)
    tree.root.addChild(again)
    tree.root.removeChild(again)
    tree.root.addChild(again)
    assert(readySignals === 1, "the ready signal goes out once")
    assert(!again.isNodeReady, "a game node is not ready in the editor")
    tree.root.removeChild(again)
    val running = new SceneTree
    running.root.addChild(again)
    assert(again.readyCount === 1, "it gets its ready in a running tree")
  }

  test("core's input callbacks become tree events") {
    val tree = new SceneTree
    tree.input.addAction("jump", InputTrigger.Key(Keys.Space))
    val events = mutable.ArrayBuffer.empty[InputEvent]
    tree.root.addChild(new Node {
      override def input(event: InputEvent): Unit = {
        events += event
        if(event.isInstanceOf[InputEvent.Text]) this.tree.setInputAsHandled()
      }
    })
    val processor = new TreeInputProcessor(tree)
    assert(!processor.keyDown(Keys.Space))
    assert(tree.input.isActionPressed("jump"))
    assert(processor.textInput("é"))
    processor.mouseMoved(10, 10)
    processor.mouseMoved(15, 12)
    processor.touchDown(1, 1, 0)
    processor.touchMoved(4, 5, 0)
    assert(events.toVector === Vector(
      InputEvent.Key(Keys.Space, pressed = true),
      InputEvent.Text("é"),
      InputEvent.MouseMotion(Vec2(10, 10), Vec2(0, 0)),
      InputEvent.MouseMotion(Vec2(15, 12), Vec2(5, 2)),
      InputEvent.Touch(0, pressed = true, Vec2(1, 1)),
      InputEvent.Drag(0, Vec2(4, 5), Vec2(3, 4))
    ))
  }

  test("a tree is driven without any platform: a host only gives a size") {
    val tree = new SceneTree(TreeHost.headless(Vec2(320, 200)))
    assert(tree.viewportSize === Vec2(320, 200))
    assert(tree.root.name === "root")
    assert(tree.nodeCount === 1)
    assertThrows[IllegalStateException] {
      tree.root.addChild(new Node {
        override def process(delta: Float): Unit = this.tree.frame(0)
      })
      tree.frame(0)
    }
  }
}
