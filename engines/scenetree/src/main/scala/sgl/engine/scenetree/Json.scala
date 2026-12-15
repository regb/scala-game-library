package sgl.engine.scenetree

import sgl.util.SimpleJsonProvider

/** A JSON value, as scene files and property codecs see it.
  *
  * Parsing goes through core's `SimpleJsonProvider`, which needs no app and
  * runs on every platform. Core has no writer, and its values are
  * path-dependent types of a provider instance, so the engine converts them to
  * this plain ADT, which it can build, compare and write.
  *
  * Objects keep their fields in order: what is read is written back in the
  * same order, and what the engine writes comes out the same every time.
  * Numbers are doubles, as in core (see `sgl.util.JsonProvider`).
  */
enum Json {
  case Null
  case Bool(value: Boolean)
  case Num(value: Double)
  case Str(value: String)
  case Arr(values: Vector[Json])
  case Obj(fields: Vector[(String, Json)])

  /** The field `name` of an object, if this is an object that has one. */
  def field(name: String): Option[Json] = this match {
    case Obj(fields) => fields.collectFirst { case (key, value) if key == name => value }
    case _ => None
  }

  /** A short description of the value for error messages. */
  def describe: String = this match {
    case Null => "null"
    case Bool(_) => "a boolean"
    case Num(_) => "a number"
    case Str(_) => "a string"
    case Arr(_) => "an array"
    case Obj(_) => "an object"
  }

  /** Compact text, on one line, with a space after `,` and `:`. */
  def write: String = {
    val out = new java.lang.StringBuilder
    Json.writeTo(this, out)
    out.toString
  }

  override def toString: String = write
}

object Json {

  final class ParseError(message: String) extends RuntimeException(message)

  def obj(fields: (String, Json)*): Json = Obj(fields.toVector)
  def arr(values: Json*): Json = Arr(values.toVector)

  private object CoreJson extends SimpleJsonProvider

  /** Parses a JSON text.
    *
    * @throws ParseError with the position of the problem when the text is
    *         not JSON.
    */
  def parse(text: String): Json = {
    val json = CoreJson.Json
    import json._
    def convert(value: JValue): Json = value match {
      case JString(s) => Str(s)
      case JNumber(n) => Num(n)
      case JBoolean(b) => Bool(b)
      case JArray(values) => Arr(values.iterator.map(convert).toVector)
      case JObject(fields) => Obj(fields.iterator.map((key, v) => (key, convert(v))).toVector)
      case _ => Null
    }
    try convert(json.parse(text))
    catch { case e: json.ParseException => throw new ParseError(e.getMessage) }
  }

  /** Writes a number the way a person would: `140`, not `140.0`, and whole
    * numbers up to 2^53, where doubles hold every integer, in full.
    */
  def writeNumber(value: Double): String = {
    if(value.isNaN || value.isInfinite) {
      throw new IllegalArgumentException(s"JSON has no representation for $value")
    }
    if(value == math.rint(value) && math.abs(value) <= 9.007199254740992e15) value.toLong.toString
    else value.toString
  }

  def quote(s: String): String = {
    val out = new java.lang.StringBuilder
    quoteTo(s, out)
    out.toString
  }

  private def quoteTo(s: String, out: java.lang.StringBuilder): Unit = {
    out.append('"')
    var i = 0
    while(i < s.length) {
      val c = s.charAt(i)
      c match {
        case '"' => out.append("\\\"")
        case '\\' => out.append("\\\\")
        case '\n' => out.append("\\n")
        case '\r' => out.append("\\r")
        case '\t' => out.append("\\t")
        case '\b' => out.append("\\b")
        case '\f' => out.append("\\f")
        case ch if ch < ' ' =>
          val hex = Integer.toHexString(ch.toInt)
          out.append("\\u")
          var pad = hex.length
          while(pad < 4) { out.append('0'); pad += 1 }
          out.append(hex)
        case ch => out.append(ch)
      }
      i += 1
    }
    out.append('"')
  }

  private def writeTo(value: Json, out: java.lang.StringBuilder): Unit = value match {
    case Null => out.append("null")
    case Bool(b) => out.append(if(b) "true" else "false")
    case Num(n) => out.append(writeNumber(n))
    case Str(s) => quoteTo(s, out)
    case Arr(values) =>
      out.append('[')
      var first = true
      values.foreach { v =>
        if(!first) out.append(", ")
        first = false
        writeTo(v, out)
      }
      out.append(']')
    case Obj(fields) =>
      out.append('{')
      var first = true
      fields.foreach { (key, v) =>
        if(!first) out.append(", ")
        first = false
        quoteTo(key, out)
        out.append(": ")
        writeTo(v, out)
      }
      out.append('}')
  }
}
