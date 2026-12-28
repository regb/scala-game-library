package sgl

import stainless.annotation._
import stainless.lang.AbstractMethodBody
import stainless.lang.StaticChecks._

/** Provides a local save for the game progress.
  *
  * This is an abstraction over a local persistence system,
  * such as the file system on a Desktop, or something like
  * SharedPreferences on Android. It provides primitives to
  * save basic datatypes.
  *
  * This is a very basic typed key-value store. Names must
  * be globally unique and you must use them with the right
  * typed method, otherwise the system will fail to find them.
  */
trait AbstractSave {
  import AbstractSave._

  def putInt(name: String, value: Int): Unit = {
    AbstractMethodBody[Unit]()
  }.ensuring(_ => wasPutInt(name, value))

  def getInt(name: String): Option[Int] = {
    AbstractMethodBody[Option[Int]]()
  }.ensuring(res => res.forall(v => wasPutInt(name, v)))

  //can be easily defined with put/get primitives, but concrete
  //save implementations could override with a more "efficient" implementation
  //(typically, only using one disk operation instead of read+write)
  def getIntOrElse(name: String, default: Int): Int = {
    getInt(name).getOrElse(default)
  }.ensuring(res => res == default || wasPutInt(name, res))

  /** always increment the corresponding int value.
    *
    * If not set, default is 0 and so first call to incInt will set it to
    * 0+increment = increment.
    * Returns the new value of the Int. It is a common pattern to inc the value
    * without necessarly knowing it in advance, but then needing to check
    * new value for some other processing.
    * Default value for increment is 1, so that we can simply use it to
    * increment a counter (like level, stats, etc) as such: incInt(name)
    */
  def incInt(name: String, increment: Int = 1): Int = {
    val current = getIntOrElse(name, 0)
    val newValue = current + increment
    putInt(name, newValue)
    newValue
  }.ensuring(res => wasPutInt(name, res))

  def putLong(name: String, value: Long): Unit = {
    AbstractMethodBody[Unit]()
  }.ensuring(_ => wasPutLong(name, value))

  def getLong(name: String): Option[Long] = {
    AbstractMethodBody[Option[Long]]()
  }.ensuring(res => res.forall(v => wasPutLong(name, v)))

  def getLongOrElse(name: String, default: Long): Long = {
    getLong(name).getOrElse(default)
  }.ensuring(res => res == default || wasPutLong(name, res))

  def incLong(name: String, increment: Long = 1): Long = {
    val current = getLongOrElse(name, 0)
    val newValue = current + increment
    putLong(name, newValue)
    newValue
  }.ensuring(res => wasPutLong(name, res))

  def putBoolean(name: String, value: Boolean): Unit = {
    AbstractMethodBody[Unit]()
  }.ensuring(_ => wasPutBoolean(name, value))

  def getBoolean(name: String): Option[Boolean] = {
    AbstractMethodBody[Option[Boolean]]()
  }.ensuring(res => res.forall(v => wasPutBoolean(name, v)))

  def getBooleanOrElse(name: String, default: Boolean): Boolean = {
    getBoolean(name).getOrElse(default)
  }.ensuring(res => res == default || wasPutBoolean(name, res))

  def putString(name: String, value: String): Unit = {
    AbstractMethodBody[Unit]()
  }.ensuring(_ => wasPutString(name, value))

  def getString(name: String): Option[String] = {
    AbstractMethodBody[Option[String]]()
  }.ensuring(res => res.forall(v => wasPutString(name, v)))

  def getStringOrElse(name: String, default: String): String = {
    getString(name).getOrElse(default)
  }.ensuring(res => res == default || wasPutString(name, res))
}

/** What the contracts of a save are about.
  *
  * Each of these says that a value has been put under this name, in this run or in an earlier one. Once true it stays
  * true, so that a game can have it in the invariant of a class, such as
  * `require(best == 0 || AbstractSave.wasPutInt("best", best))`: the best score that it shows has been saved.
  * It does not say that the value is still there: it may have been replaced, and some implementations keep nothing.
  *
  * That a save only contains what was put in it, with the method of the same type, is trusted. These are only for
  * contracts: they can't be computed, and give `true` when they are called.
  */
object AbstractSave {
  @pure @extern
  def wasPutInt(name: String, value: Int): Boolean = true
  @pure @extern
  def wasPutLong(name: String, value: Long): Boolean = true
  @pure @extern
  def wasPutBoolean(name: String, value: Boolean): Boolean = true
  @pure @extern
  def wasPutString(name: String, value: String): Boolean = true
}

trait SaveComponent {

  type Save <: AbstractSave

  /** The global Save object.
    *
    * If you just mix-in one SaveComponent, you get access to one
    * global Save object which shares the key namespace for all
    * persisted value. This is enough for small games but you may
    * want to combine several saves into more structured persistence
    * data for very large games.
    */
  def Save: Save

  /** A boolean-saved value with default and lazy loading.
    *
    * This implements a common pattern of reading a field name and defaulting
    * to a default value if it is not there, then keeping that value in a
    * lazy variable and persisting it when necessary. This saves on reading
    * from the persistent store on each get (it only reads the first time).
    *
    * This also provide a clean way to group the most common data about
    * a particular value that must be persisted (the key name and the default)
    * and makes it more concise on the client side.
    *
    * Note that it implicitly depends on the Save object. The alternative would be
    * to define these classes outside the SaveComponent, but then the constructore
    * would need to receive the Save object as a parameter, and this is a sure way
    * to end up with bad initialization order and thus null pointer exceptions. This
    * comes from the fact that it is very tempting to define these SavedValues at the top
    * level of the cake, given their static nature.
    */
  case class BooleanSavedValue(name: String, default: Boolean) extends SavedValue(name, default) {
    protected override def getOrElse(name: String, default: Boolean): Boolean = Save.getBooleanOrElse(name, default)
    protected override def _put(name: String, v: Boolean): Unit = Save.putBoolean(name, v)
  }
  /** A int-saved value with default and lazy loading. */
  case class IntSavedValue(name: String, default: Int) extends SavedValue(name, default) {
    protected override def getOrElse(name: String, default: Int): Int = Save.getIntOrElse(name, default)
    protected override def _put(name: String, v: Int): Unit = Save.putInt(name, v)
  }
  /** A long-saved value with default and lazy loading. */
  case class LongSavedValue(name: String, default: Long) extends SavedValue(name, default) {
    protected override def getOrElse(name: String, default: Long): Long = Save.getLongOrElse(name, default)
    protected override def _put(name: String, v: Long): Unit = Save.putLong(name, v)
  }
  /** A string-saved value with default and lazy loading. */
  case class StringSavedValue(name: String, default: String) extends SavedValue(name, default) {
    protected override def getOrElse(name: String, default: String): String = Save.getStringOrElse(name, default)
    protected override def _put(name: String, v: String): Unit = Save.putString(name, v)
  }

}

/*
 * Since the Save abstraction is very primitive, We provide some helper
 * classes for common pattern that can be
 * implemented on top of the Save abstraction.
 */
abstract class SavedValue[A](name: String, default: A) {
  protected def getOrElse(name: String, default: A): A
  protected def _put(name: String, v: A): Unit

  private var _value: Option[A] = None

  final def get: A = _value.getOrElse{
    val v = getOrElse(name, default)
    _value = Some(v)
    v
  }

  final def put(v: A): Unit = {
    _value = Some(v)
    _put(name, v)
  }
}

/** A placeholder implementation that does not save
  *
  * Useful if you need quick testing, developing for an
  * esoteric platform where you cannot persist anything, or
  * for unit testing and you need to wire dependencies.
  */
trait NoSaveComponent extends SaveComponent {

  class NoSave extends AbstractSave {
    override def putInt(name: String, value: Int): Unit = {}
    override def getInt(name: String): Option[Int] = None
  
    override def putLong(name: String, value: Long): Unit = {}
    override def getLong(name: String): Option[Long] = None
  
    override def putBoolean(name: String, value: Boolean): Unit = {}
    override def getBoolean(name: String): Option[Boolean] = None
  
    override def putString(name: String, value: String): Unit = {}
    override def getString(name: String): Option[String] = None
  }
  type Save = NoSave
  // Usable while traits are being initialized, and overridable with a val.
  private lazy val noSave = new NoSave
  override def Save: Save = noSave
}

/** A save implementation that stores data in RAM.
  *
  * Useful in similar situations as NoSaveComponent. Does
  * not actually persist anything, but could be nicer over
  * long sessions as the data is actually stored.
  */
trait MemorySaveComponent extends SaveComponent {

  class MemorySave extends AbstractSave {
    import scala.collection.mutable.HashMap
    private val intStore = new HashMap[String, Int]
    override def putInt(name: String, value: Int): Unit = { intStore(name) = value }
    override def getInt(name: String): Option[Int] = intStore.get(name)
  
    private val longStore = new HashMap[String, Long]
    override def putLong(name: String, value: Long): Unit = { longStore(name) = value }
    override def getLong(name: String): Option[Long] = longStore.get(name)
  
    // Could use a HashSet, but honestly code is simpler with a HashMap here.
    private val booleanStore = new HashMap[String, Boolean]
    override def putBoolean(name: String, value: Boolean): Unit = { booleanStore(name) = value }
    override def getBoolean(name: String): Option[Boolean] = booleanStore.get(name)
  
    private val stringStore = new HashMap[String, String]
    override def putString(name: String, value: String): Unit = { stringStore(name) = value }
    override def getString(name: String): Option[String] = stringStore.get(name)
  }
  type Save = MemorySave
  // Usable while traits are being initialized, and overridable with a val.
  private lazy val memorySave = new MemorySave
  override def Save: Save = memorySave
}
