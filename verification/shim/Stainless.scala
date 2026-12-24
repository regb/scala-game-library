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
  /** Only the contract is verified: the body is trusted. */
  class extern extends StaticAnnotation
  /** Has no side effect, and always returns the same value for the same arguments. */
  class pure extends StaticAnnotation
  object contracts {
    /** The method only calls the functions that it takes, and only evaluates its by-name arguments, before it returns. */
    class immediate extends StaticAnnotation
    /** Always returns the same value for the same arguments, until a `changesStable` method runs: during a frame, for SGL. */
    class stable extends StaticAnnotation
    /** May change what the `stable` methods return: only such methods, and what runs between frames, may call it. */
    class changesStable extends StaticAnnotation
  }
}

package lang {
  object StaticChecks {
    inline def require(inline condition: Boolean): Unit = ()
    inline def assert(inline condition: Boolean): Unit = ()
    /** Trusted, without a proof. */
    inline def assume(inline condition: Boolean): Unit = ()

    extension [A](inline value: A)
      inline def ensuring(@scala.annotation.unused inline condition: A => Boolean): A = value

    /** What holds before each iteration of a loop, and after it. */
    extension (inline loop: Unit)
      inline def invariant(@scala.annotation.unused inline condition: Boolean): Unit = loop
  }
}

package object lang {
  /** Runs nothing: the argument is a proof. */
  inline def ghost(inline proof: Any): Unit = ()

  /** Shows the body of an opaque function to a proof. */
  inline def unfold(@scala.annotation.unused inline call: Any): Unit = ()

  /** The measure that proves a recursion terminates. */
  inline def decreases(inline measure: Any): Unit = ()
  inline def decreases(inline measure1: Any, inline measure2: Any): Unit = ()

  /** The body of an abstract method that has a contract. The implementations replace it, so it never runs. */
  def AbstractMethodBody[T](): T = throw new NotImplementedError("the body of an abstract method")

  // For the contracts on the functions that a method takes: `forall((x: Int) => (x >= 0) ==> f.pre(x))` says that `f` is
  // only called with such arguments. Nothing evaluates them.
  private def proofOnly: Nothing = throw new UnsupportedOperationException("a proof does not run")
  def forall[A](p: A => Boolean): Boolean = proofOnly
  def forall[A, B](p: (A, B) => Boolean): Boolean = proofOnly
  def forall[A, B, C, D, E, F](p: (A, B, C, D, E, F) => Boolean): Boolean = proofOnly
  implicit class BooleanDecorations(val underlying: Boolean) { def ==>(that: => Boolean): Boolean = proofOnly }
  implicit class Function1Specs[A](@scala.annotation.unused f: A => Any) { def pre(a: A): Boolean = proofOnly }
  implicit class Function2Specs[A, B](@scala.annotation.unused f: (A, B) => Any) { def pre(a: A, b: B): Boolean = proofOnly }
  implicit class Function6Specs[A, B, C, D, E, F](@scala.annotation.unused x: (A, B, C, D, E, F) => Any) { def pre(a: A, b: B, c: C, d: D, e: E, f: F): Boolean = proofOnly }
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
