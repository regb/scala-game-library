package sgl
package util

import org.scalatest.Assertions

/** What every save respects: a get returns the last value that was put. */
object SaveRule extends Assertions {
  def check(save: AbstractSave): Unit = {
    for(name <- Vector("a", "b"); value <- Vector(42, -1, Int.MinValue, Int.MaxValue)) {
      save.putInt(name, value)
      assert(save.getInt(name) == Some(value) && save.getIntOrElse(name, 7) == value)
      assert(save.incInt(name, 3) == value + 3 && save.getInt(name) == Some(value + 3))
    }
    for(value <- Vector(42L, Long.MinValue, Long.MaxValue)) {
      save.putLong("long", value)
      assert(save.getLong("long") == Some(value) && save.getLongOrElse("long", 7L) == value)
      assert(save.incLong("long", 3L) == value + 3L && save.getLong("long") == Some(value + 3L))
    }
    for(value <- Vector(true, false)) {
      save.putBoolean("boolean", value)
      assert(save.getBoolean("boolean") == Some(value) && save.getBooleanOrElse("boolean", !value) == value)
    }
    for(value <- Vector("text", "", "two\nlines")) {
      save.putString("string", value)
      assert(save.getString("string") == Some(value) && save.getStringOrElse("string", "other") == value)
    }
    // A put to a name leaves the others alone.
    assert(save.getInt("a") == Some(Int.MaxValue + 3))
    assert(save.getInt("absent") == None && save.getIntOrElse("absent", 7) == 7)
  }
}
