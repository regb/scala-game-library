package sgl.editor

import sgl.editor.model.{LogLine, OutputLog}
import sgl.util.LoggingProvider

/** The logging of an app inside the editor: every line goes to the Output
  * panel, Info and above, and to the standard error as before. The game's
  * `logger.info(...)` shows in the editor this way.
  *
  * `sgl_editor` mixes it in last; [[EditorApp]] finds the log through it.
  */
trait EditorLoggingProvider extends LoggingProvider {

  /** Where the lines go, read by the Output panel. What the editor and the
    * builds say goes to the standard error too, as the game's lines do.
    */
  lazy val editorOutput: OutputLog = {
    val log = new OutputLog
    log.echo = line => if(line.source != "game") Console.err.println(s"[Output] [${line.source}] ${line.level}: ${line.text}")
    log
  }

  override val logger: Logger = EditorLogger

  object EditorLogger extends Logger {
    import Logger._

    override val logLevel: LogLevel = Debug

    override protected def log(level: LogLevel, tag: Tag, msg: String): Unit = {
      val shown = level match {
        case Error => Some(sgl.editor.model.LogLevel.Error)
        case Warning => Some(sgl.editor.model.LogLevel.Warning)
        case Info => Some(sgl.editor.model.LogLevel.Info)
        case _ => None
      }
      shown.foreach(l => editorOutput.add(LogLine(l, s"[${tag.name}] $msg", "game")))
      val name = level match {
        case Error => "Error"
        case Warning => "Warning"
        case Info => "Info"
        case Debug => "Debug"
        case _ => "Trace"
      }
      Console.err.println(s"[$name] [${tag.name}] $msg")
    }
  }
}
