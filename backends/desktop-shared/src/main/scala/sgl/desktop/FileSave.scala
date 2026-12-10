package sgl
package desktop

import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths, StandardCopyOption}

/** Implement Save with a standard file
  *
  * The file has one `name:value` line per entry, after a line that says how
  * they are written: a backslash, a line break, and a colon in a name are
  * escaped, so that any string can be saved. A file without that line is from
  * before there were escapes, and is read as it is.
  *
  * Each put stages a complete file next to the target before replacing it.
  * One put commits atomically if the file system provider supports atomic
  * replacement. Otherwise it falls back to a regular replace. This does not coordinate
  * concurrent writers or guarantee durability across power loss.
  * Reading and writing throw an `IOException` when they fail.
  */
class FileSave(filename: String) extends AbstractSave {

  //TODO: should make this a generic putX[X], and it should take
  //      some implicit param to get the type and have the type info being
  //      part of the serialization, to make sure we don't parse back Int as String

  private val path: Path = Paths.get(filename)

  // Only a file that is not there is an empty save. One that cannot be read is
  // an error: a game would take it for a new player, and write over it.
  private def readEntries(): List[(String, String)] =
    if(Files.notExists(path)) Nil
    else FileSave.parse(new String(Files.readAllBytes(path), UTF_8), filename)

  override def putString(name: String, value: String): Unit = {
    val entries = readEntries()
    val newEntries =
      if(entries.exists(_._1 == name)) entries.map(entry => if(entry._1 == name) (name, value) else entry)
      else (name, value) :: entries

    FileSave.replaceFile(path) { temporary =>
      val _ = Files.write(temporary, FileSave.format(newEntries).getBytes(UTF_8))
    }
  }

  override def getString(name: String): Option[String] =
    readEntries().find(_._1 == name).map(_._2)

  override def putInt(name: String, value: Int): Unit = {
    putString(name, value.toString)
  }

  override def getInt(name: String): Option[Int] = {
    getString(name).flatMap(v => try {
      Some(v.toInt)
    } catch {
      case (_: Exception) => None
    })
  }

  override def putLong(name: String, value: Long): Unit = {
    putString(name, value.toString)
  }

  override def getLong(name: String): Option[Long] = {
    getString(name).flatMap(v => try {
      Some(v.toLong)
    } catch {
      case (_: Exception) => None
    })
  }
    
  override def putBoolean(name: String, value: Boolean): Unit = {
    putString(name, value.toString)
  }
  override def getBoolean(name: String): Option[Boolean] = {
    getString(name).flatMap(v => try {
      Some(v.toBoolean)
    } catch {
      case (_: Exception) => None
    })
  }

}

private object FileSave {

  /** Stage the data before touching the target. Write through an existing symlink. */
  def replaceFile(path: Path)(write: Path => Unit): Unit = {
    val target = if(Files.exists(path)) path.toRealPath() else path.toAbsolutePath
    val parent = target.getParent
    Files.createDirectories(parent)
    val temporary = Files.createTempFile(parent, ".sgl-save-", ".tmp")
    def move(options: StandardCopyOption*): Unit = {
      val _ = Files.move(temporary, target, options*)
    }
    try {
      write(temporary)
      try move(StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
      catch {
        // The file system cannot do it in one step, or ATOMIC_MOVE ignored
        // REPLACE_EXISTING, as some providers do. Any failure is tried again
        // the plain way, which fails for good if the cause was something else.
        // Scala Native has no AtomicMoveNotSupportedException to name here.
        case _: java.io.IOException =>
          move(StandardCopyOption.REPLACE_EXISTING)
      }
    } finally {
      val _ = Files.deleteIfExists(temporary)
    }
  }

  /** Where a game keeps the save named `filename`: in the user's data folder, in a folder
    * named after the file, unless `filename` is absolute.
    */
  def location(filename: String, osName: String, env: String => Option[String], home: String): Path = {
    val file = Paths.get(filename)
    if(file.isAbsolute) file
    else {
      val name = file.getFileName.toString
      val game = name.lastIndexOf('.') match {
        case dot if dot > 0 => name.substring(0, dot)
        case _ => name
      }
      def folder(variable: String): Option[Path] =
        env(variable).filter(_.nonEmpty).map(Paths.get(_)).filter(_.isAbsolute)
      val os = osName.toLowerCase
      val data =
        if(os.startsWith("windows")) folder("APPDATA").getOrElse(Paths.get(home, "AppData", "Roaming"))
        else if(os.startsWith("mac")) Paths.get(home, "Library", "Application Support")
        else folder("XDG_DATA_HOME").getOrElse(Paths.get(home, ".local", "share"))
      data.resolve(game).resolve(file)
    }
  }

  /** The location of `filename` on this system. A save that is not there yet starts as a copy of
    * `filename` in the folder the game is started from, where saves used to be.
    */
  def userLocation(filename: String): Path = {
    val path = location(filename, System.getProperty("os.name", ""), sys.env.get, System.getProperty("user.home", "."))
    val previous = Paths.get(filename).toAbsolutePath
    if(Files.notExists(path) && previous != path && Files.isRegularFile(previous)) {
      Option(path.getParent).foreach(Files.createDirectories(_))
      val _ = Files.copy(previous, path)
    }
    path
  }
  // Has no colon, so an SGL from before there was one skips it.
  private val HeaderStart = "#sgl-save-"
  private val Header = HeaderStart + "2"

  def format(entries: List[(String, String)]): String =
    (Header :: entries.map { case (name, value) => escape(name).replace(":", "\\c") + ":" + escape(value) }).mkString("\n")

  def parse(text: String, filename: String): List[(String, String)] = {
    def entry(line: String): Option[(String, String)] = {
      val separator = line.indexOf(':')
      if(separator < 0) None else Some((line.substring(0, separator), line.substring(separator + 1)))
    }
    text.split("\n").toList match {
      case Header :: lines => lines.filter(_.nonEmpty).map { line =>
        val (name, value) = entry(line).getOrElse(throw new IOException(s"$filename is not a valid save: it has the line '$line'"))
        (unescape(name), unescape(value))
      }
      case first :: _ if first.startsWith(HeaderStart) =>
        throw new IOException(s"$filename is a save of another version, $first, and not $Header")
      case lines => lines.flatMap(entry)
    }
  }

  private def escape(value: String): String =
    value.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r")

  private def unescape(value: String): String = {
    val result = new StringBuilder
    var i = 0
    while(i < value.length) {
      val c = value.charAt(i)
      val next = if(c == '\\' && i + 1 < value.length) value.charAt(i + 1) else ' '
      next match {
        case '\\' => result += '\\'; i += 2
        case 'n' => result += '\n'; i += 2
        case 'r' => result += '\r'; i += 2
        case 'c' => result += ':'; i += 2
        case _ => result += c; i += 1
      }
    }
    result.toString
  }
}

/** Saves in a file. */
trait FileSaveComponent extends SaveComponent {
  /** In the user's data folder, unless it is absolute: `mygame.save` is
    * `~/.local/share/mygame/mygame.save` on Linux, `~/Library/Application Support/mygame/mygame.save`
    * on macOS, and `%APPDATA%\mygame\mygame.save` on Windows.
    */
  protected def saveFile: String

  override type Save = FileSave
  // Usable while traits are being initialized, and overridable with a val.
  private lazy val fileSave = new FileSave(FileSave.userLocation(saveFile).toString)
  override def Save: Save = fileSave
}
