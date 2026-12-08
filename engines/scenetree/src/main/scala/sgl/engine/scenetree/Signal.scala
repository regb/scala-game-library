package sgl.engine.scenetree


/** The node on whose behalf a signal is declared or a connection is made.
  *
  * Every [[Node]] is one and makes itself available as a given inside its
  * class body, so that `val died = Signal[Unit]()` knows the node that emits
  * it, and `coin.picked.connect(onPicked)` written in a node knows the node
  * that listens, without passing `this` around. This plays the part of the
  * object a Godot `Callable` is bound to: when the listening node is freed,
  * its connections go with it.
  *
  * Outside of a node (in a test, in the host) there is no scope node, and
  * connections live until disconnected.
  */
trait SignalScope {
  private[scenetree] def scopeNode: Node | Null
}

object SignalScope {
  /** The scope outside of any node. */
  given none: SignalScope with {
    private[scenetree] def scopeNode: Node | Null = null
  }
}

/** One listener of a [[Signal]], returned by `connect` so that it can be
  * disconnected.
  */
final class Connection private[scenetree] (
  val signal: SignalBase[?],
  private val listener: Any => Unit,
  /** The node that listens: the connection is dropped when it is freed. */
  val listenerNode: Option[Node],
  val oneShot: Boolean,
  /** Set for a connection that a scene file can describe: a signal wired to
    * a `@slot` of a node by name. [[PackedScene.pack]] saves these.
    */
  val persist: Option[Connection.Persist],
  /** The listener runs at the end of the frame instead of during the
    * emission, Godot's `CONNECT_DEFERRED`.
    */
  val deferred: Boolean = false,
  // The function given to `connect`, to find the connection by it.
  private[scenetree] val callable: AnyRef | Null = null
) {
  private var connected = true

  def isConnected: Boolean = connected

  def disconnect(): Unit = {
    if(connected) {
      connected = false
      signal.connectionRemoved()
      listenerNode.foreach(_.forgetConnection(this))
    }
  }

  // Disconnects without telling the signal, which drops all its connections.
  private[scenetree] def detach(): Unit = {
    if(connected) {
      connected = false
      listenerNode.foreach(_.forgetConnection(this))
    }
  }

  private[scenetree] def invoke(value: Any): Unit = {
    if(oneShot) disconnect()
    if(!deferred) listener(value)
    else {
      // The tree of the listening node, else of the emitter; outside of any
      // tree there is no end of frame to wait for.
      val t: SceneTree | Null = listenerNode match {
        case Some(node) if node.getTree != null => node.getTree
        case _ => signal.emitter match {
          case Some(node) => node.getTree
          case None => null
        }
      }
      if(t == null) listener(value)
      else t.notNull.callDeferred(listener(value))
    }
  }
}

object Connection {
  /** What makes a connection savable: its target node and slot, and the
    * scene root whose instantiation made it (if any), so that a scene does not
    * save again the connections of a scene instanced in it.
    */
  final case class Persist(target: Node, slot: String, origin: Option[Node]) {
    // The same target and slot, whatever scene made it.
    private[scenetree] def sameAs(other: Persist): Boolean = (target eq other.target) && slot == other.slot
  }
}

/** What every signal has: its emitter, its connections and emission.
  *
  * The two kinds differ only by how listeners are connected:
  * [[Signal]] carries a value, [[Signal0]] carries none. They are two classes
  * rather than one with overloaded `connect`, because Scala does not turn a
  * method into a function for an overloaded parameter, and Godot code connects
  * methods: `timer.timeout.connect(onTimeout)`.
  *
  * Listeners run in the order they were connected. A listener may connect or
  * disconnect during an emission: that emission still reaches the listeners
  * connected when it started, except those disconnected in the meantime.
  *
  * A connection made inside a node class is owned by that node and dropped
  * when the node is freed. A signal declared inside a node class drops all its
  * connections when that node is freed.
  */
sealed abstract class SignalBase[A] private[scenetree] (val emitter: Option[Node]) {
  // Disconnected connections stay in the list until enough of them are
  // there to drop them in one pass, so that disconnecting one is not linear.
  private var connectionList: Vector[Connection] = Vector.empty
  private var disconnectedCount = 0

  emitter.foreach(_.registerSignal(this))

  protected def emitValue(value: A): Unit = {
    val snapshot = connectionList
    var i = 0
    while(i < snapshot.length) {
      val connection = snapshot(i)
      if(connection.isConnected) connection.invoke(value)
      i += 1
    }
  }

  def connections: Vector[Connection] =
    if(disconnectedCount == 0) connectionList else connectionList.filter(_.isConnected)

  def connectionCount: Int = connectionList.size - disconnectedCount

  def hasConnections: Boolean = connectionCount > 0

  def disconnectAll(): Unit = {
    val all = connectionList
    connectionList = Vector.empty
    disconnectedCount = 0
    all.foreach(_.detach())
  }

  /** Whether a function given to `connect` is connected, Godot's
    * `is_connected`. A function is found by identity: keep the one given to
    * `connect` (a method passed as `onHit` is a new function each time).
    */
  def isConnected(listener: AnyRef): Boolean = findConnection(listener) != null

  /** Disconnects the first connection of a function given to `connect`,
    * Godot's `disconnect`. False if it was not connected. See
    * [[isConnected]] for how functions are found.
    */
  def disconnect(listener: AnyRef): Boolean = findConnection(listener) match {
    case null => false
    case connection: Connection =>
      connection.disconnect()
      true
  }

  private def findConnection(listener: AnyRef): Connection | Null = {
    var i = 0
    while(i < connectionList.length) {
      val connection = connectionList(i)
      if(connection.isConnected && (connection.callable eq listener)) return connection
      i += 1
    }
    null
  }

  private[scenetree] def add(
    listener: Any => Unit,
    listenerNode: Option[Node],
    oneShot: Boolean,
    persist: Option[Connection.Persist],
    deferred: Boolean = false,
    callable: AnyRef | Null = null
  ): Connection = {
    val connection = new Connection(this, listener, listenerNode, oneShot, persist, deferred, callable)
    connectionList = connectionList :+ connection
    listenerNode.foreach(_.rememberConnection(connection))
    connection
  }

  // One of the connections was disconnected.
  private[scenetree] def connectionRemoved(): Unit = {
    disconnectedCount += 1
    if(disconnectedCount > 8 && disconnectedCount * 2 > connectionList.size) {
      connectionList = connectionList.filter(_.isConnected)
      disconnectedCount = 0
    }
  }
}

/** A signal that carries a value of type `A`, Godot's signal with one
  * argument.
  *
  * {{{
  * class Coin extends Node2D {
  *   val picked = Signal[Node]()
  * }
  * coin.picked.connect(onCoinPicked)   // def onCoinPicked(by: Node): Unit
  * coin.picked.emit(player)
  * }}}
  *
  * Listeners may return anything; the result is ignored, so that
  * `connect(n => count += n)` needs no `()`.
  */
final class Signal[A] private (emitter: Option[Node]) extends SignalBase[A](emitter) {

  /** Connects a listener and returns the connection.
    *
    * @param oneShot disconnect after the first emission, Godot's
    *        `CONNECT_ONE_SHOT`.
    * @param deferred run the listener at the end of the frame, Godot's
    *        `CONNECT_DEFERRED`: of the listening node's tree, else of the
    *        emitter's; at once if neither is in a tree.
    */
  def connect(listener: A => Any, oneShot: Boolean = false, deferred: Boolean = false)(using
    scope: SignalScope
  ): Connection =
    add(value => listener(value.asInstanceOf[A]), Option(scope.scopeNode), oneShot, None, deferred, listener)

  /** Connects a listener that runs once. */
  def connectOnce(listener: A => Any)(using scope: SignalScope): Connection = connect(listener, oneShot = true)

  def emit(value: A): Unit = emitValue(value)
}

object Signal {
  /** A new signal, owned by the node whose class body declares it (if any). */
  def apply[A]()(using scope: SignalScope): Signal[A] = new Signal[A](Option(scope.scopeNode))
}

/** A signal without value, Godot's signal without arguments.
  *
  * {{{
  * val timeout = Signal0()
  * timer.timeout.connect(onTimeout)      // def onTimeout(): Unit
  * timer.timeout.connect(() => count += 1)
  * timeout.emit()
  * }}}
  */
final class Signal0 private (emitter: Option[Node]) extends SignalBase[Unit](emitter) {

  /** Connects a listener and returns the connection. See [[Signal.connect]]. */
  def connect(listener: () => Any, oneShot: Boolean = false, deferred: Boolean = false)(using
    scope: SignalScope
  ): Connection =
    add(_ => listener(), Option(scope.scopeNode), oneShot, None, deferred, listener)

  def connectOnce(listener: () => Any)(using scope: SignalScope): Connection = connect(listener, oneShot = true)

  def emit(): Unit = emitValue(())
}

object Signal0 {
  /** A new signal, owned by the node whose class body declares it (if any). */
  def apply()(using scope: SignalScope): Signal0 = new Signal0(Option(scope.scopeNode))
}
