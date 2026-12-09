package sgl.ui

import scala.collection.mutable

/** Text on lines, with pictures and colors within it for text that is rich.
  *
  *   - `[name]` is the image of that name, as tall as the text. What is between
  *     brackets stays text when there is no such image.
  *   - `{+text}`, `{-text}`, `{*text}` and `{~text}` are in the good, bad, accent
  *     and dim colors of the theme.
  *   - `\` before one of these characters has it shown as it is.
  *   - a line break starts a new line, in text that is not rich too.
  *
  * Only what a game writes should be rich: [[escape]] what comes from elsewhere,
  * such as a name the player typed, before putting it in.
  */
object RichText {
  enum Tone {
    case Plain, Good, Bad, Accent, Dim
  }
  final case class Piece(value: String, icon: Boolean, tone: Tone, width: Float)
  final case class Line(pieces: Vector[Piece], width: Float)
  final case class Laid(lines: Vector[Line], width: Float, lineHeight: Float) {
    def height: Float = lines.size * lineHeight
  }

  /** What is shown as it is in rich text. */
  def escape(text: String): String = text.flatMap(c => if("[]{}\\".indexOf(c.toInt) >= 0) "\\" + c else c.toString)

  def layout(s: Surface, value: String, maxWidth: Float, size: Float, font: Typeface, rich: Boolean): Laid = {
    val lines = Vector.newBuilder[Line]
    val current = mutable.ArrayBuffer.empty[Piece]
    var width = 0f
    val space = s.textWidth(" ", size, font)

    def endLine(): Unit = {
      // Spaces at the end of a line do not count.
      while(current.nonEmpty && !current.last.icon && current.last.value.forall(_ == ' ')) {
        width -= current.last.width
        current.remove(current.size - 1)
      }
      lines += Line(merged(current.toVector), width)
      current.clear()
      width = 0f
    }
    def add(piece: Piece): Unit = {
      current += piece
      width += piece.width
    }
    def word(text: String, tone: Tone): Unit = {
      val w = s.textWidth(text, size, font)
      if(width > 0f && width + w > maxWidth) endLine()
      if(w <= maxWidth) add(Piece(text, icon = false, tone, w))
      else {
        // A word wider than the line is cut where it has to be.
        var rest = text
        while(rest.nonEmpty) {
          var n = rest.length
          while(n > 1 && s.textWidth(rest.take(n), size, font) > maxWidth) n -= 1
          if(Character.isHighSurrogate(rest.charAt(n - 1)) && n < rest.length) n += 1
          val part = rest.take(n)
          add(Piece(part, icon = false, tone, s.textWidth(part, size, font)))
          rest = rest.drop(n)
          if(rest.nonEmpty) endLine()
        }
      }
    }

    parse(s, value, rich).foreach {
      case Token.Break => endLine()
      case Token.Space(tone) => if(width > 0f) add(Piece(" ", icon = false, tone, space))
      case Token.Word(text, tone) => word(text, tone)
      case Token.Icon(name) =>
        val w = iconSize(size)
        if(width > 0f && width + w > maxWidth) endLine()
        add(Piece(name, icon = true, Tone.Plain, w))
    }
    endLine()
    val result = lines.result()
    Laid(result, result.iterator.map(_.width).max, s.lineHeight(size, font))
  }

  def draw(s: Surface, laid: Laid, x: Float, y: Float, width: Float, align: Float, size: Float, font: Typeface, color: Ink, theme: Theme): Unit = {
    var top = y
    laid.lines.foreach { line =>
      var left = x + (width - line.width) * align
      line.pieces.foreach { piece =>
        if(piece.icon) {
          val side = iconSize(size)
          s.image(piece.value, left, top + (laid.lineHeight - side) / 2f, side, side, Ink.White.fade(color.alpha / 255f))
        } else s.text(piece.value, left, top, size, toned(piece.tone, color, theme), font)
        left += piece.width
      }
      top += laid.lineHeight
    }
  }

  private def iconSize(size: Float): Float = size * 1.3f

  private def toned(tone: Tone, color: Ink, theme: Theme): Ink = {
    def of(c: Ink): Ink = c.fade(color.alpha / 255f)
    tone match {
      case Tone.Plain => color
      case Tone.Good => of(theme.good)
      case Tone.Bad => of(theme.bad)
      case Tone.Accent => of(theme.accent)
      case Tone.Dim => of(theme.dim)
    }
  }

  // Runs of text of the same color are drawn at once.
  private def merged(pieces: Vector[Piece]): Vector[Piece] = pieces.foldLeft(Vector.empty[Piece]) { (result, piece) =>
    result.lastOption match {
      case Some(last) if !last.icon && !piece.icon && last.tone == piece.tone =>
        result.init :+ Piece(last.value + piece.value, icon = false, last.tone, last.width + piece.width)
      case _ => result :+ piece
    }
  }

  private enum Token {
    case Break
    case Space(tone: Tone)
    case Word(text: String, tone: Tone)
    case Icon(name: String)
  }

  private def parse(s: Surface, value: String, rich: Boolean): Vector[Token] = {
    val tokens = Vector.newBuilder[Token]
    val word = new StringBuilder
    var tones = List(Tone.Plain)
    def flush(): Unit = if(word.nonEmpty) {
      tokens += Token.Word(word.toString, tones.head)
      word.clear()
    }
    var i = 0
    while(i < value.length) {
      val c = value.charAt(i)
      c match {
        case '\n' => flush(); tokens += Token.Break
        case ' ' => flush(); tokens += Token.Space(tones.head)
        case '\\' if rich && i + 1 < value.length && "[]{}\\".indexOf(value.charAt(i + 1).toInt) >= 0 =>
          word += value.charAt(i + 1)
          i += 1
        case '[' if rich =>
          val end = value.indexOf(']', i)
          val name = if(end > i) value.substring(i + 1, end) else ""
          if(name.nonEmpty && s.hasImage(name)) {
            flush()
            tokens += Token.Icon(name)
            i = end
          } else word += c
        case '{' if rich && i + 1 < value.length && "+-*~".indexOf(value.charAt(i + 1).toInt) >= 0 =>
          flush()
          tones = (value.charAt(i + 1) match {
            case '+' => Tone.Good
            case '-' => Tone.Bad
            case '*' => Tone.Accent
            case _ => Tone.Dim
          }) :: tones
          i += 1
        case '}' if rich && tones.size > 1 =>
          flush()
          tones = tones.tail
        case _ =>
          word += c
          // Scripts written without spaces can break anywhere.
          if(c >= '⺀' && c <= '鿿') flush()
      }
      i += 1
    }
    flush()
    tokens.result()
  }
}
