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
  val persist: Option[Connection.Persist]
) {
  private var connected = true

  def isConnected: Boolean = connected

  def disconnect(): Unit = {
    if(connected) {
      connected = false
      signal.removeConnection(this)
      listenerNode.foreach(_.forgetConnection(this))
    }
  }

  private[scenetree] def invoke(value: Any): Unit = {
    if(oneShot) disconnect()
    listener(value)
  }
}

object Connection {
  /** What makes a connection savable: its target node and slot, and the
    * scene root whose instantiation made it (if any), so that a scene does not
    * save again the connections of a scene instanced in it.
    */
  final case class Persist(target: Node, slot: String, origin: Option[Node])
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
  private var connectionList: Vector[Connection] = Vector.empty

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

  def connections: Vector[Connection] = connectionList

  def connectionCount: Int = connectionList.size

  def hasConnections: Boolean = connectionList.nonEmpty

  def disconnectAll(): Unit = connectionList.foreach(_.disconnect())

  private[scenetree] def add(
    listener: Any => Unit,
    listenerNode: Option[Node],
    oneShot: Boolean,
    persist: Option[Connection.Persist]
  ): Connection = {
    val connection = new Connection(this, listener, listenerNode, oneShot, persist)
    connectionList = connectionList :+ connection
    listenerNode.foreach(_.rememberConnection(connection))
    connection
  }

  private[scenetree] def removeConnection(connection: Connection): Unit =
    connectionList = connectionList.filterNot(_ eq connection)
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
    */
  def connect(listener: A => Any, oneShot: Boolean = false)(using scope: SignalScope): Connection =
    add(value => listener(value.asInstanceOf[A]), Option(scope.scopeNode), oneShot, None)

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

  def connect(listener: () => Any, oneShot: Boolean = false)(using scope: SignalScope): Connection =
    add(_ => listener(), Option(scope.scopeNode), oneShot, None)

  def connectOnce(listener: () => Any)(using scope: SignalScope): Connection = connect(listener, oneShot = true)

  def emit(): Unit = emitValue(())
}

object Signal0 {
  /** A new signal, owned by the node whose class body declares it (if any). */
  def apply()(using scope: SignalScope): Signal0 = new Signal0(Option(scope.scopeNode))
}
