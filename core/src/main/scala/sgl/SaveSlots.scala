package sgl

/** Named checkpoints on an existing save backend. Use one instance on the
  * game thread with a single writer per namespace. Keep settings under other
  * Save keys. Each commit or recency update is one `putString`, so it has the
  * atomicity of that backend (desktop FileSave replaces atomically where supported).
  */
final class SaveSlots[A](save: AbstractSave, val ids: Vector[String], codec: SaveSlots.Codec[A], namespace: String = "slot") {
  import SaveSlots.*

  require(namespace.nonEmpty, "Save slots need a namespace")
  require(ids.nonEmpty && ids.forall(_.nonEmpty) && ids.distinct == ids, "Save slots need distinct nonempty IDs")

  private def key(id: String): String = s"$namespace.$id"
  private def known(id: String): Unit = require(ids.contains(id), s"Unknown save slot: $id")
  private def records: Vector[(String, Option[String])] = ids.map(id => id -> save.getString(key(id)))

  def read(id: String): Slot[A] = {
    known(id)
    state(save.getString(key(id)))
  }

  def entries: Vector[(String, Slot[A])] = records.map { case (id, raw) => id -> state(raw) }

  /** The most recently committed or explicitly marked checkpoint. Reading
    * a slot does not change its recency. Unreadable slots are skipped.
    */
  def latest: Option[(String, Checkpoint[A])] = SaveSlots.latest(entries)

  /** Writes the payload, its schema version, display timestamp and recency
    * together. Cannot overwrite a corrupt or unsupported slot.
    */
  def commit(id: String, value: A, updatedAtMillis: Long): Unit = {
    known(id)
    val current = records
    val prior = current.find(_._1 == id).get._2
    require(state(prior) != Slot.Unreadable, s"Cannot overwrite unreadable save slot: $id")
    val record = Record(codec.version, nextOrder(current), updatedAtMillis, codec.encode(value))
    save.putString(key(id), record.encoded)
  }

  /** Makes an existing readable slot the latest without changing its payload,
    * version or display time. Returns false and writes nothing for an empty or
    * unreadable slot. Call only if opening a slot should affect Continue.
    */
  def markUsed(id: String): Boolean = {
    known(id)
    val current = records
    val prior = current.find(_._1 == id).get._2.flatMap(Record.parse)
    prior.filter(r => codec.decode(r.version, r.payload).nonEmpty) match {
      case None => false
      case Some(record) =>
        save.putString(key(id), record.copy(order = nextOrder(current)).encoded)
        true
    }
  }

  private def nextOrder(current: Vector[(String, Option[String])]): Long =
    Math.addExact(current.iterator.flatMap(_._2.flatMap(Record.parse)).map(_.order).maxOption.getOrElse(0L), 1L)

  private def state(raw: Option[String]): Slot[A] = raw match {
    case None => Slot.Empty
    case Some(data) =>
      val checkpoint = for {
        record <- Record.parse(data)
        value <- codec.decode(record.version, record.payload)
      } yield Checkpoint(value, record.updatedAtMillis, record.order)
      checkpoint.fold[Slot[A]](Slot.Unreadable)(Slot.Saved(_))
  }
}

object SaveSlots {
  /** Encode the current payload and decode the versions the game supports.
    * Return None for an unsupported version or an invalid payload.
    */
  final case class Codec[A](version: Int, encode: A => String, decode: (Int, String) => Option[A]) {
    require(version > 0, "Save schema version must be positive")
  }

  final case class Checkpoint[+A](value: A, updatedAtMillis: Long, order: Long)

  enum Slot[+A] {
    case Empty, Unreadable
    case Saved[A](checkpoint: Checkpoint[A]) extends Slot[A]
  }

  /** Choose Continue from entries already read for a slot menu. */
  def latest[A](entries: Vector[(String, Slot[A])]): Option[(String, Checkpoint[A])] =
    entries.collect { case (id, Slot.Saved(checkpoint)) => id -> checkpoint }.maxByOption(_._2.order)

  private final case class Record(version: Int, order: Long, updatedAtMillis: Long, payload: String) {
    def encoded: String = s"SGL-slot|$version|$order|$updatedAtMillis|$payload"
  }

  private object Record {
    def parse(value: String): Option[Record] = value.split("\\|", 5) match {
      case Array("SGL-slot", version, order, updated, payload) =>
        for {
          v <- version.toIntOption.filter(_ > 0)
          o <- order.toLongOption.filter(_ > 0L)
          t <- updated.toLongOption
        } yield Record(v, o, t, payload)
      case _ => None
    }
  }
}
