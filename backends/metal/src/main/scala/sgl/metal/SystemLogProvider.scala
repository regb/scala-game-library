package sgl.metal

import sgl.util.LoggingProvider

/** Logs to the log of the system, which the console of Xcode and the terminal
  * a game was started from show.
  */
trait SystemLogProvider extends LoggingProvider {
  object SystemLogger extends Logger {
    override def logLevel: Logger.LogLevel = SystemLogLevel

    override protected def log(level: Logger.LogLevel, tag: Logger.Tag, message: String): Unit = {
      val name = level match {
        case Logger.Error => "Error"
        case Logger.Warning => "Warning"
        case Logger.Info => "Info"
        case Logger.Debug => "Debug"
        case _ => "Trace"
      }
      MetalText.withCString(s"[$name] [${tag.name}] $message")(MetalBridge.sgl_log)
    }
  }
  override val logger: Logger = SystemLogger

  /** The least important messages that are logged. */
  protected def SystemLogLevel: Logger.LogLevel = Logger.Debug
}
