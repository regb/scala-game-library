/** The part of the Stainless library that SGL's verified sources use, for the
  * builds that do not run Stainless.
  *
  * Stainless verifies the sources against its own library. That library is
  * compiled with the nightly compiler of Stainless, which the compilers of SGL
  * cannot read, so the regular builds (JVM, Scala.js, Native, Android) compile
  * the same sources against this file instead. Contracts are inline and empty:
  * nothing of them is left in the class files.
  *
  * The collections are Scala's. Stainless verifies against its own `List` and
  * `Option`, which have the same interface: that they behave the same is trusted.
  */
package stainless

package annotation {
  import scala.annotation.StaticAnnotation

  /** Only used in proofs. */
  class ghost extends StaticAnnotation
  /** The body is hidden from the callers, which only know the contract. */
  class opaque extends StaticAnnotation
}

package lang {
  /** Runs nothing: the argument is a proof. */
  inline def ghost(inline proof: Any): Unit = ()

  /** The measure that proves a recursion terminates. */
  inline def decreases(inline measure: Any): Unit = ()
  inline def decreases(inline measure1: Any, inline measure2: Any): Unit = ()

  object StaticChecks {
    inline def require(inline condition: Boolean): Unit = ()
    inline def assert(inline condition: Boolean): Unit = ()

    extension [A](inline value: A)
      inline def ensuring(inline condition: A => Boolean): A = value
  }
}

package object covcollection {
  type List[+A] = scala.collection.immutable.List[A]
  val Nil: scala.collection.immutable.Nil.type = scala.collection.immutable.Nil
  type ::[A] = scala.collection.immutable.::[A]
  val :: : scala.collection.immutable.::.type = scala.collection.immutable.::

  type Option[+A] = scala.Option[A]
  type Some[+A] = scala.Some[A]
  val Some: scala.Some.type = scala.Some
  val None: scala.None.type = scala.None
}
