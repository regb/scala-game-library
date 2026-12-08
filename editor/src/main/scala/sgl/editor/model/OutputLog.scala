package sgl.editor.model

import scala.collection.mutable

/** How bad a line of the Output panel is. */
enum LogLevel {
  case Info, Warning, Error
}

/** One line of the Output panel. */
final case class LogLine(level: LogLevel, text: String, source: String = "editor")

/** The lines of the Output panel: what the editor says, and what the game
  * logs while it runs. Only the last lines are kept.
  *
  * Safe to append from another thread (a logger may be called from one).
  */
final class OutputLog(val capacity: Int = 2000) {
  private val buffer = mutable.ArrayBuffer.empty[LogLine]
  private var total = 0L

  def info(text: String, source: String = "editor"): Unit = add(LogLine(LogLevel.Info, text, source))
  def warning(text: String, source: String = "editor"): Unit = add(LogLine(LogLevel.Warning, text, source))
  def error(text: String, source: String = "editor"): Unit = add(LogLine(LogLevel.Error, text, source))

  def add(line: LogLine): Unit = synchronized {
    buffer += line
    total += 1
    if(buffer.length > capacity) buffer.remove(0, buffer.length - capacity)
  }

  def lines: Vector[LogLine] = synchronized(buffer.toVector)

  /** Lines added since the log was made, cleared ones included. */
  def count: Long = synchronized(total)

  def clear(): Unit = synchronized(buffer.clear())

  def last: Option[LogLine] = synchronized(buffer.lastOption)
}
