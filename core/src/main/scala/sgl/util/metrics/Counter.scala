package sgl.util.metrics

import stainless.lang.StaticChecks

class Counter(_name: String) extends Metrics(_name) {

  private var c: Int = 0

  def incr(): Unit = {
    c += 1
  }

  def add(amount: Int): Unit = {
    StaticChecks.require(amount >= 0)
    require(amount >= 0)
    c += amount
  }

  def += (amount: Int): Unit = { StaticChecks.require(amount >= 0); add(amount) }

  def get: Int = c

  override def reset(): Unit = {
    c = 0
  }

  override def toString: String = s"$name => $c"

  override def renderString: String = s"$name $c"

}
