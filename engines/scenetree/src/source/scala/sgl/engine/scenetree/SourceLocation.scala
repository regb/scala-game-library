package sgl.engine.scenetree

import scala.quoted.*

/** Where something is defined in the source of a game: a file and a line
  * (from 1), Godot's script path and line. The editor opens it.
  *
  * The path is the one the compiler was given. Under Bazel it is relative to
  * the workspace (`game/App.scala`), or under `external/` for a file of
  * another repository, or under `bazel-out/` for a generated one.
  *
  * Recorded at compile time, as plain strings: it costs nothing at runtime
  * and is the same on the JVM, Scala.js and Scala Native.
  */
final case class SourceLocation(file: String, line: Int) {
  override def toString: String = s"$file:$line"
}

object SourceLocation {

  /** The place of the code that asks for one, as an implicit argument:
    * `def describe(name: String)(using at: SourceLocation)`.
    */
  inline given here: SourceLocation = ${ hereImpl }

  /** Where the class of `A` is defined, or the place of the call when the
    * compiler does not know it.
    */
  inline def ofClass[A]: SourceLocation = ${ ofClassImpl[A] }

  private def hereImpl(using Quotes): Expr[SourceLocation] = {
    import quotes.reflect.*
    at(Position.ofMacroExpansion)
  }

  private def ofClassImpl[A: Type](using Quotes): Expr[SourceLocation] = {
    import quotes.reflect.*
    TypeRepr.of[A].dealias.classSymbol.flatMap(s => of(s)).getOrElse(hereImpl)
  }

  /** For macros: where a symbol is defined, if the compiler knows it. */
  def of(using q: Quotes)(symbol: q.reflect.Symbol): Option[Expr[SourceLocation]] =
    symbol.pos.filter(p => p.sourceFile.path.nonEmpty).map(p => at(p))

  private def at(using q: Quotes)(pos: q.reflect.Position): Expr[SourceLocation] =
    '{ SourceLocation(${ Expr(relative(pos.sourceFile.path)) }, ${ Expr(pos.startLine + 1) }) }

  /** A path as the build gave it, relative to the workspace: a worker of
    * Bazel may see its sandbox (`.../execroot/_main/game/App.scala`), and a
    * compiler run by hand the absolute path in the current directory.
    */
  def relative(path: String): String = {
    val unix = path.replace('\\', '/')
    val execroot = unix.indexOf("/execroot/")
    if(execroot >= 0) {
      // execroot/<workspace name>/<path>
      val rest = unix.substring(execroot + "/execroot/".length)
      val slash = rest.indexOf('/')
      if(slash >= 0) rest.substring(slash + 1) else rest
    } else {
      val cwd = Option(java.lang.System.getProperty("user.dir")).getOrElse("").replace('\\', '/')
      if(cwd.nonEmpty && unix.startsWith(cwd + "/")) unix.substring(cwd.length + 1)
      else unix.stripPrefix("./")
    }
  }
}
