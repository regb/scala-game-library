package sgl.engine.scenetree

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

/** Listens to a signal from its ready, so the connection is its own. */
class Listener(source: Signal[Int]) extends Node {
  val received = mutable.ArrayBuffer.empty[Int]
  override def ready(): Unit = source.connect(received += _)
}

class Emitter extends Node {
  val fired = Signal[Int]()
  val done = Signal0()
}

class SignalSuite extends AnyFunSuite {

  test("listeners run in order with the value; a connection can be disconnected") {
    val signal = Signal[Int]()
    val log = mutable.ArrayBuffer.empty[String]
    val first = signal.connect(v => log += s"first $v")
    signal.connect(v => log += s"second $v")
    signal.emit(1)
    first.disconnect()
    assert(!first.isConnected)
    signal.emit(2)
    assert(log.toVector === Vector("first 1", "second 1", "second 2"))
    assert(signal.connectionCount === 1)
    first.disconnect()
    signal.disconnectAll()
    assert(!signal.hasConnections)
  }

  test("a signal without value: emit() and listeners without parameter, methods too") {
    val signal = Signal0()
    var count = 0
    def onDone(): Unit = count += 10
    signal.connect(() => count += 1)
    signal.connect(onDone)
    signal.emit()
    assert(count === 11)

    val values = Signal[Int]()
    var sum = 0
    def onValue(v: Int): Unit = sum += v
    values.connect(onValue)
    values.emit(5)
    assert(sum === 5)
  }

  test("one-shot connections run once") {
    val signal = Signal[Int]()
    var sum = 0
    signal.connect(sum += _, oneShot = true)
    signal.connectOnce(v => sum += 100 * v)
    signal.emit(1)
    signal.emit(2)
    assert(sum === 101)
    assert(!signal.hasConnections)
    val done = Signal0()
    var count = 0
    done.connectOnce(() => count += 1)
    done.emit()
    done.emit()
    assert(count === 1)
  }

  test("connecting and disconnecting during an emission") {
    val signal = Signal[Int]()
    val log = mutable.ArrayBuffer.empty[String]
    var second: Connection = null
    signal.connect { v =>
      log += s"a$v"
      second.disconnect()
      signal.connect(w => log += s"late$w")
    }
    second = signal.connect(v => log += s"b$v")
    signal.emit(1)
    assert(log.toVector === Vector("a1"), "a listener disconnected during the emission is skipped, a new one waits")
    log.clear()
    signal.emit(2)
    assert(log.toVector === Vector("a2", "late2"))
  }

  test("a connection made in a node belongs to it and goes when it is freed") {
    val tree = new SceneTree
    val emitter = new Emitter
    val listener = new Listener(emitter.fired)
    tree.root.addChild(emitter)
    tree.root.addChild(listener)
    emitter.fired.emit(1)
    assert(listener.received.toVector === Vector(1))
    assert(listener.listenedConnections.size === 1)

    // Leaving the tree does not disconnect, as in Godot.
    tree.root.removeChild(listener)
    emitter.fired.emit(2)
    assert(listener.received.toVector === Vector(1, 2))

    tree.root.addChild(listener)
    listener.queueFree()
    tree.frame(0)
    emitter.fired.emit(3)
    assert(listener.received.toVector === Vector(1, 2))
    assert(!emitter.fired.hasConnections)
  }

  test("a connection made outside any node has no listening node") {
    val emitter = new Emitter
    val connection = emitter.done.connect(() => ())
    assert(connection.listenerNode.isEmpty)
  }

  test("a node knows its signals, and freeing it drops their connections") {
    val emitter = new Emitter
    assert(emitter.signals.contains(emitter.fired))
    assert(emitter.signals.contains(emitter.treeEntered))
    assert(emitter.fired.emitter.contains(emitter))
    var count = 0
    emitter.fired.connect(_ => count += 1)
    emitter.free()
    emitter.fired.emit(1)
    assert(count === 0)
  }
}
