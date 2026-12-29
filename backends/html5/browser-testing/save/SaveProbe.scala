package sgl.html5.testing.save
package core

import _root_.sgl.{Application, SaveComponent}

/** Puts values in the save, and writes what it gets back to the console. */
trait SaveProbe extends Application {
  this: SaveComponent =>

  override def create(): Unit = {
    println(s"runs ${Save.incInt("runs")}, then ${Save.getInt("runs")}")
    // Several times under one name: a value that was kept in memory must not hide a later one.
    val ints = Vector(1, -2, 3, 4).forall { n => Save.putInt("int", n); Save.getInt("int") == Some(n) }
    val longs = Vector(Long.MinValue, 5L).forall { n => Save.putLong("long", n); Save.getLong("long") == Some(n) }
    val booleans = Vector(true, false, true).forall { b => Save.putBoolean("boolean", b); Save.getBoolean("boolean") == Some(b) }
    val strings = Vector("text", "", "last").forall { s => Save.putString("string", s); Save.getString("string") == Some(s) }
    println(s"kept $ints $longs $booleans $strings, absent ${Save.getInt("absent")}")
    println("done")
  }

  override def frame(dt: Double): Unit = ()
}
