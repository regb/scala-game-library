package sgl.engine.scenetree

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.Keys
import sgl.geometry.Vec2

/** A node that runs hooks given by the test. */
class QaHooked extends Node2D {
  var onEnter: QaHooked => Unit = _ => ()
  var onReady: QaHooked => Unit = _ => ()
  var onExit: QaHooked => Unit = _ => ()
  var onProcess: QaHooked => Unit = _ => ()
  var onPhysics: QaHooked => Unit = _ => ()
  var onInput: (QaHooked, InputEvent) => Unit = (_, _) => ()
  var log: mutable.Buffer[String] = mutable.ArrayBuffer.empty
  override def enterTree(): Unit = { log += s"$name:enter"; onEnter(this) }
  override def ready(): Unit = { log += s"$name:ready"; onReady(this) }
  override def exitTree(): Unit = { log += s"$name:exit"; onExit(this) }
  override def process(delta: Float): Unit = { log += s"$name:process"; onProcess(this) }
  override def physicsProcess(delta: Float): Unit = { log += s"$name:physics"; onPhysics(this) }
  override def input(event: InputEvent): Unit = { log += s"$name:input"; onInput(this, event) }
}

object QaHooked {
  def apply(name: String, log: mutable.Buffer[String]): QaHooked = {
    val n = new QaHooked
    n.name = name
    n.log = log
    n
  }
}

class QaLifecycleSuite extends AnyFunSuite {

  def node(name: String): Node = { val n = new Node; n.name = name; n }

  // ---------------------------------------------------------------------------
  // Lifecycle.

  test("enter/exit on every add and remove, ready once, requestReady once more") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val p = QaHooked("P", log)
    val c = QaHooked("C", log)
    p.addChild(c)
    tree.root.addChild(p)
    assert(log === Seq("P:enter", "C:enter", "C:ready", "P:ready"))
    log.clear()
    tree.root.removeChild(p)
    assert(log === Seq("C:exit", "P:exit"))
    log.clear()
    tree.root.addChild(p)
    assert(log === Seq("P:enter", "C:enter"))
    log.clear()
    p.requestReady()
    tree.root.removeChild(p)
    tree.root.addChild(p)
    assert(log === Seq("C:exit", "P:exit", "P:enter", "C:enter", "P:ready"), "requestReady is for the node only")
  }

  test("KNOWN BUG: a child added in the parent's enterTree is ready only once all of its siblings are in the tree") {
    // Godot: the parent is not ready_notified during _enter_tree, so the new
    // child is not readied by add_child; it is readied with the others, after
    // the whole subtree entered. Here it is readied at once, before its
    // siblings entered the tree.
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val p = QaHooked("P", log)
    val s = QaHooked("S", log)
    p.addChild(s)
    var siblingInTreeAtReady: Option[Boolean] = None
    p.onEnter = self => {
      val c = QaHooked("C", log)
      c.onReady = me => siblingInTreeAtReady = Some(me.getParent.notNull.getNode[Node]("S").isInsideTree)
      self.addChild(c)
    }
    tree.root.addChild(p)
    assert(siblingInTreeAtReady === Some(true), s"log: $log")
  }

  test("removing and re-adding inside callbacks: ready of a node removed in its own enterTree") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val a = QaHooked("A", log)
    a.onEnter = self => self.getParent.notNull.removeChild(self)
    tree.root.addChild(a)
    assert(!a.isInsideTree)
    assert(!a.isNodeReady, s"a node that left in enterTree must not be ready: $log")
  }

  test("freeing a later node and adding one during process; the added one waits for the next frame") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val a = QaHooked("A", log)
    val b = QaHooked("B", log)
    tree.root.addChild(a)
    tree.root.addChild(b)
    a.onProcess = self => {
      if(!b.isFreed) b.free()
      if(self.getParent.notNull.getChildNamed("N") == null) self.getParent.notNull.addChild(QaHooked("N", log))
    }
    log.clear()
    tree.frame(1f / 60)
    assert(log.filter(_.endsWith(":process")) === Seq("A:process"))
    log.clear()
    tree.frame(1f / 60)
    assert(log.filter(_.endsWith(":process")) === Seq("A:process", "N:process"))
  }

  test("KNOWN BUG: queueFree in physicsProcess takes effect before the process step (Godot flushes after each physics step)") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val bullet = QaHooked("Bullet", log)
    bullet.onPhysics = _.queueFree()
    tree.root.addChild(bullet)
    log.clear()
    tree.frame(3f / 60) // three physics steps
    assert(log.count(_ == "Bullet:physics") === 1, s"log: $log")
    assert(!log.contains("Bullet:process"), s"log: $log")
  }

  test("queueFree twice and free after queueFree are harmless; freed nodes are invalid") {
    val tree = new SceneTree
    val a = node("A")
    tree.root.addChild(a)
    a.queueFree()
    a.queueFree()
    assert(a.isQueuedForDeletion && a.isInsideTree)
    a.free()
    tree.frame(0)
    assert(a.isFreed && !Node.isInstanceValid(a))
  }

  test("KNOWN BUG: a deferred call that throws does not drop the other deferred calls") {
    val tree = new SceneTree
    var ran = false
    tree.callDeferred(throw new RuntimeException("boom"))
    tree.callDeferred { ran = true }
    intercept[RuntimeException](tree.frame(0))
    tree.frame(0)
    assert(ran, "the second deferred call was lost")
  }

  test("an exception in process does not leave the tree stuck") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val a = QaHooked("A", log)
    var fail = true
    a.onProcess = _ => if(fail) { fail = false; throw new RuntimeException("boom") }
    tree.root.addChild(a)
    intercept[RuntimeException](tree.frame(0))
    tree.frame(0)
    assert(log.count(_ == "A:process") === 2)
  }

  test("deferred calls run in order, a call deferred from a deferred call runs in the same frame") {
    val tree = new SceneTree
    val order = mutable.ArrayBuffer.empty[Int]
    tree.callDeferred { order += 1; tree.callDeferred(order += 3) }
    tree.callDeferred(order += 2)
    tree.frame(0)
    assert(order === Seq(1, 2, 3))
  }

  // ---------------------------------------------------------------------------
  // Reparent, replaceBy and owners.

  test("KNOWN BUG: reparent to the same parent does nothing (Godot returns early)") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val p = node("P")
    tree.root.addChild(p)
    val a = QaHooked("A", log)
    p.addChild(a)
    p.addChild(node("B"))
    log.clear()
    a.reparent(p)
    assert(a.index === 0, "the node moved to the end")
    assert(log.isEmpty, s"the node left and entered the tree: $log")
  }

  test("KNOWN BUG: reparent keeps the owner of the moved node's descendants (editor drag and drop)") {
    val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty)
    val root = new Node2D
    root.name = "Scene"
    val a = new Node2D; a.name = "A"
    val a1 = new Node2D; a1.name = "A1"
    val b = new Node2D; b.name = "B"
    root.addChild(a); a.addChild(a1); root.addChild(b)
    Seq(a, a1, b).foreach(_.owner = Some(root))
    a.reparent(b)
    assert(a.owner.exists(_ eq root))
    assert(a1.owner.exists(_ eq root), "A1 lost its owner: it is no longer saved")
    assert(loader.pack(root).data.nodes.map(_.path) === Vector(".", "B", "B/A", "B/A/A1"))
  }

  test("KNOWN BUG: replaceBy keeps the owners of the children it moves") {
    val root = new Node2D
    root.name = "Scene"
    val old = new Node2D; old.name = "Old"
    val child = new Node2D; child.name = "Child"
    val grandchild = new Node2D; grandchild.name = "Grandchild"
    root.addChild(old); old.addChild(child); child.addChild(grandchild)
    Seq(old, child, grandchild).foreach(_.owner = Some(root))
    val fresh = new Node2D
    old.replaceBy(fresh)
    assert(fresh.owner.exists(_ eq root))
    assert(child.getParent eq fresh)
    assert(child.owner.exists(_ eq root), "Child lost its owner")
    assert(grandchild.owner.exists(_ eq root), "Grandchild lost its owner")
  }

  // ---------------------------------------------------------------------------
  // Names and paths.

  test("names: numbering like Godot, invalid characters, rename to a sibling's name") {
    val p = node("P")
    val names = (1 to 4).map { _ => val n = new Node; n.name = "Enemy"; p.addChild(n); n.name }
    assert(names === Seq("Enemy", "Enemy2", "Enemy3", "Enemy4"))
    val n9 = new Node; n9.name = "Item9"; p.addChild(n9)
    val n9b = new Node; n9b.name = "Item9"; p.addChild(n9b)
    assert(n9b.name === "Item10")
    val odd = new Node; odd.name = "a/b.c:d@e\"f%g"
    assert(odd.name === "a_b_c_d_e_f_g")
    p.getChild(1).name = "Enemy"
    assert(p.getChild(1).name !== "Enemy")
    intercept[IllegalArgumentException] { odd.name = "" }
  }

  test("paths: ., .., beyond the root, trailing slashes, absolute from inside and outside a tree") {
    val tree = new SceneTree
    val level = node("Level")
    val player = node("Player")
    val sprite = node("Sprite")
    level.addChild(player); player.addChild(sprite)
    // Outside a tree.
    assert(sprite.getNode[Node]("/Level/Player") eq player)
    assert(sprite.getNodeOrNull[Node]("/root/Level") == null)
    tree.root.addChild(level)
    assert(sprite.getNode[Node](".") eq sprite)
    assert(sprite.getNode[Node]("..") eq player)
    assert(sprite.getNode[Node]("../..") eq level)
    assert(sprite.getNode[Node]("../../..") eq tree.root)
    assert(sprite.getNodeOrNull[Node]("../../../..") == null)
    assert(sprite.getNodeOrNull[Node]("../../../../root") == null)
    assert(level.getNode[Node]("Player/") eq player)
    assert(level.getNode[Node]("./Player/./Sprite") eq sprite)
    assert(level.getNode[Node]("/root/Level/Player") eq player)
    assert(level.getNode[Node]("/root") eq tree.root)
    assert(level.getNodeOrNull[Node]("/Level") == null)
    assert(level.getNodeOrNull[Node]("") == null)
    assert(!level.hasNode("Nope/Player"))
    assert(sprite.getPathTo(level) === "../..")
    assert(level.getPathTo(sprite) === "Player/Sprite")
    assert(sprite.path === "/root/Level/Player/Sprite")
  }

  // ---------------------------------------------------------------------------
  // Groups, process modes, priorities.

  test("groups survive leaving and entering the tree; persistent flag is sticky") {
    val tree = new SceneTree
    val a = node("A")
    a.addToGroup("g", persistent = true)
    a.addToGroup("g")
    assert(a.persistentGroups === Vector("g"))
    tree.root.addChild(a)
    assert(tree.getNodesInGroup("g") === Vector(a))
    tree.root.removeChild(a)
    assert(!tree.hasGroup("g"))
    tree.root.addChild(a)
    assert(tree.getNodesInGroup("g") === Vector(a))
    a.removeFromGroup("g")
    assert(!tree.hasGroup("g") && !a.isInGroup("g"))
  }

  test("process modes with pause: inherit, when paused, always, disabled under always") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val menu = QaHooked("Menu", log); menu.processMode = ProcessMode.WhenPaused
    val item = QaHooked("Item", log)
    val game = QaHooked("Game", log)
    val hud = QaHooked("Hud", log); hud.processMode = ProcessMode.Always
    val off = QaHooked("Off", log); off.processMode = ProcessMode.Disabled
    menu.addChild(item); hud.addChild(off)
    Seq(menu, game, hud).foreach(tree.root.addChild)
    log.clear()
    tree.frame(0)
    assert(log.filter(_.endsWith(":process")) === Seq("Game:process", "Hud:process"))
    log.clear()
    tree.paused = true
    tree.frame(0)
    assert(log.filter(_.endsWith(":process")) === Seq("Menu:process", "Item:process", "Hud:process"))
  }

  test("physics: fixed steps, cap drops the rest, small frames accumulate") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    tree.root.addChild(QaHooked("A", log))
    log.clear()
    (1 to 4).foreach(_ => tree.frame(1f / 240))
    assert(log.count(_ == "A:physics") === 1)
    log.clear()
    tree.frame(1f)
    assert(log.count(_ == "A:physics") === 8)
    log.clear()
    tree.frame(1f / 60)
    assert(log.count(_ == "A:physics") === 1, "nothing was carried over from the capped frame")
  }

  // ---------------------------------------------------------------------------
  // Scene changes.

  test("changeSceneToNode twice in a frame keeps the last; the first pending scene is freed") {
    val tree = new SceneTree
    val a = node("A")
    val b = node("B")
    tree.changeSceneToNode(a)
    tree.changeSceneToNode(b)
    tree.frame(0)
    assert(tree.currentScene.contains(b))
    assert(a.isFreed)
    assert(tree.root.children === Vector(b))
  }

  test("changeSceneToNode from the scene's own process: the rest of the scene stops at once") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val old = QaHooked("Old", log)
    val later = QaHooked("Later", log)
    old.addChild(later)
    tree.root.addChild(old)
    tree.currentScene = Some(old)
    val next = QaHooked("Next", log)
    old.onProcess = _ => tree.changeSceneToNode(next)
    log.clear()
    tree.frame(0)
    assert(!log.contains("Later:process"))
    assert(old.isFreed && tree.currentScene.contains(next))
    assert(log.contains("Next:ready"))
  }

  // ---------------------------------------------------------------------------
  // Timers.

  test("a one-shot Timer restarted in its own timeout runs again; a repeating one stopped in it stops") {
    val tree = new SceneTree
    val once = new Timer
    once.waitTime = 0.5f
    once.oneShot = true
    var onceCount = 0
    once.timeout.connect { () => onceCount += 1; if(onceCount < 3) once.start() }
    val repeat = new Timer
    repeat.waitTime = 0.5f
    var repeatCount = 0
    repeat.timeout.connect { () => repeatCount += 1; repeat.stop() }
    tree.root.addChild(once); tree.root.addChild(repeat)
    once.start(); repeat.start()
    (1 to 10).foreach(_ => tree.frame(0.25f))
    assert(onceCount === 3)
    assert(repeatCount === 1)
    assert(once.isStopped && repeat.isStopped)
  }

  test("timers: zero and negative times, paused tree, Always process mode") {
    val tree = new SceneTree
    val t = new Timer
    t.waitTime = 0f
    intercept[IllegalArgumentException](t.start())
    t.waitTime = 1f
    t.start(-5f) // a non-positive time means waitTime
    assert(t.timeLeft === 1f)
    tree.root.addChild(t)
    tree.paused = true
    tree.frame(0.5f)
    assert(t.timeLeft === 1f, "a pausable timer does not count down while paused")
    t.processMode = ProcessMode.Always
    tree.frame(0.5f)
    assert(t.timeLeft === 0.5f)
    var fired = 0
    tree.createTimer(0f).timeout.connect(() => fired += 1)
    tree.createTimer(-1f, processAlways = false).timeout.connect(() => fired += 10)
    tree.frame(0f)
    assert(fired === 1, "the second one respects the pause")
    tree.paused = false
    tree.frame(0f)
    assert(fired === 11)
  }

  // ---------------------------------------------------------------------------
  // Input.

  test("KNOWN BUG: a press and a release between two frames is still just pressed (Godot 4.3+)") {
    val tree = new SceneTree
    tree.input.addAction("jump", InputTrigger.Key(Keys.Space))
    tree.frame(1f / 60)
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true))
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = false))
    var justPressed = false
    var justReleased = false
    tree.processFrame.connect { () =>
      justPressed = tree.input.isActionJustPressed("jump")
      justReleased = tree.input.isActionJustReleased("jump")
    }
    tree.frame(1f / 60)
    assert(justReleased)
    assert(justPressed, "a quick tap is lost")
  }

  test("input: two triggers on one action, releasing one keeps it pressed; echoes are ignored") {
    val tree = new SceneTree
    tree.input.addAction("jump", InputTrigger.Key(Keys.Space), InputTrigger.Key(Keys.Up))
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true))
    tree.dispatchInput(InputEvent.Key(Keys.Up, pressed = true))
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = false))
    assert(tree.input.isActionPressed("jump"))
    tree.dispatchInput(InputEvent.Key(Keys.Up, pressed = true, echo = true))
    tree.frame(0)
    tree.frame(0)
    assert(!tree.input.isActionJustPressed("jump"), "the press was before the previous frame")
    tree.dispatchInput(InputEvent.Key(Keys.Up, pressed = false))
    assert(!tree.input.isActionPressed("jump"))
  }

  test("input: handled in input stops unhandledInput; nodes freed during dispatch are skipped") {
    val tree = new SceneTree
    val log = mutable.ArrayBuffer.empty[String]
    val a = QaHooked("A", log)
    val b = QaHooked("B", log)
    val c = QaHooked("C", log)
    Seq(a, b, c).foreach(tree.root.addChild)
    c.onInput = (_, _) => b.free()
    log.clear()
    tree.dispatchInput(InputEvent.Text("x"))
    assert(log === Seq("C:input", "B:exit", "A:input"))
    log.clear()
    a.onInput = (_, _) => tree.setInputAsHandled()
    tree.dispatchInput(InputEvent.Text("y"))
    assert(log === Seq("C:input", "A:input"))
    assert(tree.isInputHandled)
  }

  test("KNOWN BUG: an event dispatched from an input callback (virtual button) does not decide the outer event") {
    // A touch button turns a touch into an action event. The action is
    // handled by another node; the touch itself was not handled and must go
    // on to the nodes below.
    val tree = new SceneTree
    tree.input.addAction("jump")
    val log = mutable.ArrayBuffer.empty[String]
    val below = QaHooked("Below", log)
    val player = QaHooked("Player", log)
    val button = QaHooked("Button", log)
    Seq(below, player, button).foreach(tree.root.addChild)
    button.onInput = (_, e) => e match {
      case InputEvent.Touch(_, pressed, _) => tree.dispatchInput(InputEvent.Action("jump", pressed))
      case _ => ()
    }
    player.onInput = (_, e) => if(tree.input.isAction(e, "jump")) tree.setInputAsHandled()
    log.clear()
    tree.dispatchInput(InputEvent.Touch(0, pressed = true, Vec2(1, 1)))
    assert(log.count(_ == "Below:input") === 1, s"the touch stopped: $log")
  }

  test("KNOWN BUG: isActionJustPressed is true inside input() for the event that pressed the action") {
    val tree = new SceneTree
    tree.input.addAction("jump", InputTrigger.Key(Keys.Space))
    tree.frame(1f / 60)
    val n = QaHooked("N", mutable.ArrayBuffer.empty)
    var seen: Option[Boolean] = None
    n.onInput = (_, _) => seen = Some(tree.input.isActionJustPressed("jump"))
    tree.root.addChild(n)
    tree.dispatchInput(InputEvent.Key(Keys.Space, pressed = true))
    assert(seen === Some(true))
  }

  // ---------------------------------------------------------------------------
  // Signals.

  test("signals: one-shot disconnected before its listener runs, even if the listener emits again") {
    given SignalScope = SignalScope.none
    val s = Signal0()
    var count = 0
    s.connect(() => { count += 1; s.emit() }, oneShot = true)
    s.emit()
    assert(count === 1)
    assert(!s.hasConnections)
  }

  test("signals: freeing a listening node during an emission skips its later connection") {
    val emitter = new Node
    var bCalls = 0
    val b = new QaHooked
    val c1 = emitter.childOrderChanged.connect(() => b.free())(using SignalScope.none)
    val c2 = emitter.childOrderChanged.connect(() => bCalls += 1)(using b)
    emitter.addChild(new Node)
    assert(bCalls === 0)
    assert(!c2.isConnected && c1.isConnected)
  }

  test("Node2D: reparent keeps the global transform") {
    val a = new Node2D; a.position = Vec2(10, 0)
    val b = new Node2D; b.position = Vec2(0, 10); b.scale = Vec2(2, 2)
    val root = new Node
    root.addChild(a); root.addChild(b)
    val c = new Node2D; c.position = Vec2(1, 1)
    a.addChild(c)
    c.reparent(b)
    assert(c.globalPosition === Vec2(11, 1))
  }
}
