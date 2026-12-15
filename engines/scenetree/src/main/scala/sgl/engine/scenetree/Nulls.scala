package sgl.engine.scenetree

/** The engine's `.nn`.
  *
  * Scala's `.nn` calls `Scala3RunTime.nnFail`, which the Scala 3 library for
  * Scala.js in this build (3.1.3, brought by scalajs-dom) has with another
  * signature than the 3.3 compiler expects, so a program using it fails to
  * link. The engine checks for null itself before every use, so a cast is
  * enough.
  */
extension [A](value: A | Null) {
  private[scenetree] inline def notNull: A = value.asInstanceOf[A]
}
