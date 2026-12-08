package sgl.engine.gameobject.render3d

import java.nio.charset.StandardCharsets

import scala.collection.mutable

import sgl.engine.gameobject.Color
import sgl.engine.gameobject.spatial3d.Transform3D
import sgl.geometry.{Mat4, Quaternion, Vec3}
import sgl.util.SimpleJsonProvider

private object GlbParser {
  import GlbModel._

  private object JsonProvider extends SimpleJsonProvider
  import JsonProvider.SimpleJson._

  private val Magic = 0x46546c67
  private val JsonChunk = 0x4e4f534a
  private val BinChunk = 0x004e4942
  private val MaxVertices = 65535

  private val UnsignedByte = 5121
  private val UnsignedShort = 5123
  private val UnsignedInt = 5125
  private val FloatComponent = 5126

  private def invalid(message: String): Nothing = throw new GlbException(message)
  private def check(ok: Boolean, message: => String): Unit = if(!ok) invalid(message)
  private def u8(bytes: Array[Byte], i: Int): Int = bytes(i) & 0xff
  private def u16(bytes: Array[Byte], i: Int): Int = u8(bytes, i) | (u8(bytes, i + 1) << 8)
  private def i32(bytes: Array[Byte], i: Int): Int = u16(bytes, i) | (u16(bytes, i + 2) << 16)

  final case class Node(index: Int, name: String, parent: Option[Int], local: Transform3D, matrix: Option[Mat4]) {
    def localMatrix: Mat4 = matrix.getOrElse(local.matrix)
  }

  final case class ParsedPart(primitive: Primitive, bounds: Bounds3D, node: Int)
  final case class Parsed(parts: Vector[ParsedPart], nodes: Vector[Node], warnings: Vector[String])

  def parse(bytes: Array[Byte], keepHierarchy: Boolean): Parsed = {
    check(bytes.length >= 12, "Truncated GLB header")
    check(i32(bytes, 0) == Magic, "Invalid GLB magic (expected glTF)")
    check(i32(bytes, 4) == 2, "Only GLB version 2 is supported")
    check(i32(bytes, 8) == bytes.length, "GLB header length does not match file size")
    var json: Option[Value] = None
    var bin: Option[View] = None
    var offset = 12
    while(offset < bytes.length) {
      check(bytes.length - offset >= 8, "Truncated GLB chunk header")
      val length = i32(bytes, offset)
      val kind = i32(bytes, offset + 4)
      val start = offset + 8
      check(length >= 0 && (length & 3) == 0 && length <= bytes.length - start, "Invalid GLB chunk length")
      check(offset != 12 || kind == JsonChunk, "The first GLB chunk must be JSON")
      kind match {
        case JsonChunk =>
          check(json.isEmpty, "GLB contains more than one JSON chunk")
          val raw = new String(bytes, start, length, StandardCharsets.UTF_8)
          val ast = try JsonProvider.SimpleJson.parse(raw)
          catch { case e: JsonProvider.SimpleJson.ParseException => throw new GlbException(s"Invalid GLB JSON: ${e.getMessage}", e) }
          json = Some(Value(ast, "glTF"))
        case BinChunk =>
          check(bin.isEmpty && offset != 12, "Unexpected GLB BIN chunk")
          bin = Some(View(start, length, None))
        case _ => () // glTF readers must ignore unknown chunk types.
      }
      offset = start + length
    }
    new SceneReader(bytes, json.getOrElse(invalid("GLB is missing the JSON chunk")), bin).read(keepHierarchy)
  }

  /** Keep the JSON path with each value so errors identify the offending field. */
  private final case class Value(value: JValue, path: String) {
    private def fields: List[(String, JValue)] = value match {
      case SimpleJObject(fields) => fields
      case _ => invalid(s"$path must be an object")
    }
    def optional(key: String): Option[Value] =
      fields.collectFirst { case (`key`, v) => Value(v, s"$path.$key") }
    def apply(key: String): Value = optional(key).getOrElse(invalid(s"Missing $path.$key"))
    def int(key: String, default: Int): Int = optional(key).fold(default)(_.int)
    def children(key: String): Vector[Value] = optional(key).fold(Vector.empty)(_.array)
    def extension(key: String): Option[Value] = optional("extensions").flatMap(_.optional(key))
    def int: Int = value match {
      case SimpleJNumber(n) if n >= 0 && n <= Int.MaxValue && n == n.toInt => n.toInt
      case _ => invalid(s"$path must be a non-negative integer")
    }
    def number: Float = value match {
      case SimpleJNumber(n) if n.toFloat.isFinite => n.toFloat
      case _ => invalid(s"$path must be a finite number")
    }
    def string: String = value match {
      case SimpleJString(s) => s
      case _ => invalid(s"$path must be a string")
    }
    def boolean: Boolean = value match {
      case SimpleJBoolean(b) => b
      case _ => invalid(s"$path must be a boolean")
    }
    def array: Vector[Value] = value match {
      case SimpleJArray(elements) => elements.iterator.zipWithIndex.map { case (v, i) => Value(v, s"$path[$i]") }.toVector
      case _ => invalid(s"$path must be an array")
    }
    def floats(count: Int): Vector[Float] = {
      val values = array
      check(values.size == count, s"$path must contain $count numbers")
      values.map(_.number)
    }
    def ref(table: Vector[Value]): Value = {
      val i = int
      check(i < table.size, s"$path refers to missing entry $i")
      table(i)
    }
  }

  private final case class View(start: Int, length: Int, stride: Option[Int])

  private final class SceneReader(bytes: Array[Byte], root: Value, bin: Option[View]) {
    private val accessors = root.children("accessors")
    private val views = root.children("bufferViews")
    private val nodes = root.children("nodes")
    private val meshes = root.children("meshes")
    private val materials = root.children("materials")
    private val textures = root.children("textures")
    private val images = root.children("images")
    private val imageCache = mutable.HashMap.empty[Int, Image]
    private val draco = "KHR_draco_mesh_compression"
    private val meshopt = "EXT_meshopt_compression"
    private val textureTransform = "KHR_texture_transform"

    private val buffers = root.children("buffers")
    check(buffers.size <= 1 && buffers.forall(_.optional("uri").isEmpty), "GLB external buffers are not supported")
    private val buffer = buffers.headOption.map { b =>
      val chunk = bin.getOrElse(invalid("GLB buffer is missing its BIN chunk"))
      val length = b("byteLength").int
      check(chunk.length >= length && chunk.length - length <= 3, "GLB BIN length does not match buffer.byteLength")
      chunk.copy(length = length)
    }

    private val warnings = mutable.LinkedHashSet.empty[String]

    def read(keepHierarchy: Boolean): Parsed = {
      val asset = root("asset")
      val version = asset("version").string
      val minVersion = asset.optional("minVersion").fold(version)(_.string)
      check(version.takeWhile(_ != '.') == "2" && minVersion == "2.0", s"Unsupported glTF asset version $version (minVersion $minVersion)")
      check(root.children("skins").isEmpty && nodes.forall(_.optional("skin").isEmpty), "GLB skins are not supported")
      check(nodes.forall(_.optional("weights").isEmpty), "GLB morph targets are not supported")
      accessors.foreach(a => check(a.optional("sparse").isEmpty, s"${a.path}: sparse accessors are not supported"))
      val requiredExtensions = root.children("extensionsRequired").map(_.string)
      val usedExtensions = root.children("extensionsUsed").map(_.string)
      (usedExtensions ++ requiredExtensions).foreach { name =>
        check(name != draco && name != meshopt && name != "KHR_meshopt_compression", s"GLB compression $name is not supported")
      }
      requiredExtensions.foreach { name =>
        check(name == textureTransform, s"Required glTF extension $name is not supported")
      }
      views.foreach { v =>
        check(v.extension(meshopt).isEmpty && v.extension("KHR_meshopt_compression").isEmpty,
          s"${v.path}: meshopt compression is not supported")
      }
      meshes.foreach { m =>
        check(m.optional("weights").isEmpty, s"${m.path}: morph targets are not supported")
        m("primitives").array.foreach { p =>
          check(p.optional("targets").isEmpty, s"${p.path}: morph targets are not supported")
          check(p.extension(draco).isEmpty, s"${p.path}: Draco compression is not supported")
        }
      }

      val animations = root.children("animations").size
      if(animations > 0) warnings += s"Animations ignored ($animations); only the static pose is loaded"
      usedExtensions.filterNot(_ == textureTransform).foreach { name =>
        warnings += s"Optional glTF extension $name ignored"
      }

      val scenes = root.children("scenes")
      val scene = root.optional("scene").map(_.ref(scenes)).orElse(scenes.headOption)
      val parts = Vector.newBuilder[ParsedPart]
      val hierarchy = Vector.newBuilder[Node]
      val localPrimitives = mutable.HashMap.empty[String, Primitive]
      val visited = mutable.BitSet.empty
      var pending = scene.toList.flatMap(_.children("nodes")).map(link => (link, Option.empty[Int], Mat4.Identity))
      while(pending.nonEmpty) {
        val (link, parentIndex, parentMatrix) = pending.head
        val node = link.ref(nodes)
        val index = link.int
        check(visited.add(index), s"${node.path}: cycle or multiple parents in the scene hierarchy")
        val imported = readNode(node, index, parentIndex)
        val world = parentMatrix * imported.localMatrix
        if(keepHierarchy) hierarchy += imported
        node.optional("mesh").foreach { ref =>
          ref.ref(meshes)("primitives").array.foreach { p =>
            val data =
              if(keepHierarchy) localPrimitives.getOrElseUpdate(p.path, primitive(p, Mat4.Identity))
              else primitive(p, world)
            val bounds = Bounds3D.fromMesh(data.mesh, if(keepHierarchy) world else Mat4.Identity, p.path)
            parts += ParsedPart(data, bounds, index)
          }
        }
        pending = node.children("children").map(child => (child, Some(index), world)).toList ::: pending.tail
      }
      Parsed(parts.result(), hierarchy.result(), warnings.toVector)
    }

    private def readNode(node: Value, index: Int, parent: Option[Int]): Node = {
      val name = node.optional("name").fold(s"Node $index")(_.string)
      node.optional("matrix") match {
        case Some(m) =>
          check(Vector("translation", "rotation", "scale").forall(node.optional(_).isEmpty), s"${node.path}: matrix and TRS cannot be combined")
          val a = m.floats(16).toArray
          check(a(3) == 0f && a(7) == 0f && a(11) == 0f && a(15) == 1f, s"${m.path} must be affine")
          Node(index, name, parent, Transform3D.Identity, Some(Mat4(a)))
        case None =>
          def vec3(key: String, default: Vec3): Vec3 = node.optional(key).fold(default) { v =>
            val a = v.floats(3)
            Vec3(a(0), a(1), a(2))
          }
          val q = node.optional("rotation").fold(Quaternion.Identity) { v =>
            val a = v.floats(4)
            val len = math.sqrt(a.map(x => x.toDouble * x).sum)
            check(len > 0, s"${v.path} must be a non-zero quaternion")
            Quaternion((a(0) / len).toFloat, (a(1) / len).toFloat, (a(2) / len).toFloat, (a(3) / len).toFloat)
          }
          Node(index, name, parent, Transform3D(vec3("translation", Vec3.Zero), q, vec3("scale", Vec3.One)), None)
      }
    }

    private def view(value: Value): View = {
      check(value("buffer").int == 0 && buffer.nonEmpty, s"${value.path} refers to a missing GLB buffer")
      val b = buffer.get
      val offset = value.int("byteOffset", 0)
      val length = value("byteLength").int
      check(offset.toLong + length <= b.length, s"${value.path} exceeds buffer bounds")
      val stride = value.optional("byteStride").map(_.int)
      check(stride.forall(s => s >= 4 && s <= 252 && s % 4 == 0), s"${value.path}: invalid byteStride")
      View(b.start + offset, length, stride)
    }

    private final class Accessor(ref: Value, kind: String, components: Int, allowed: Set[Int]) {
      private val a = ref.ref(accessors)
      val count: Int = a("count").int
      private val component = a("componentType").int
      private val normalized = a.optional("normalized").exists(_.boolean)
      check(count > 0 && a("type").string == kind && allowed(component), s"${a.path}: unsupported $kind accessor type or count")
      check(normalized == (kind == "VEC2" && component != FloatComponent), s"${a.path}: invalid normalization for $kind")
      private val width = component match {
        case UnsignedByte => 1
        case UnsignedShort => 2
        case _ => 4
      }
      private val elementSize = components * width
      private val offset = a.int("byteOffset", 0)
      private val source = a.optional("bufferView").map(v => view(v.ref(views)))
      private val stride = source.flatMap(_.stride).getOrElse(elementSize)
      check(source.nonEmpty || (offset == 0 && kind != "SCALAR"), s"${a.path}: indices and byteOffset require a bufferView")
      source.foreach { v =>
        check(kind != "SCALAR" || v.stride.isEmpty, s"${a.path}: indices cannot be strided")
        check(stride >= elementSize && offset % width == 0 && (v.start + offset.toLong) % width == 0,
          s"${a.path}: invalid accessor stride or alignment")
        check(offset.toLong + (count - 1L) * stride + elementSize <= v.length, s"${a.path} exceeds bufferView bounds")
      }
      private def read(i: Int, c: Int): Long = source.fold(0L) { v =>
        val pos = v.start + offset + i * stride + c * width
        width match {
          case 1 => u8(bytes, pos).toLong
          case 2 => u16(bytes, pos).toLong
          case _ => i32(bytes, pos) & 0xffffffffL
        }
      }
      def value(i: Int, c: Int): Float = {
        val raw = read(i, c)
        val f = component match {
          case FloatComponent => java.lang.Float.intBitsToFloat(raw.toInt)
          case UnsignedByte => raw.toFloat / 255f
          case UnsignedShort => raw.toFloat / 65535f
        }
        check(f.isFinite, s"${a.path}: non-finite component at element $i")
        f
      }
      def index(i: Int): Long = read(i, 0)
    }

    private final case class UVTransform(offsetX: Float = 0f, offsetY: Float = 0f, scaleX: Float = 1f, scaleY: Float = 1f, angle: Float = 0f) {
      private val cos = math.cos(angle).toFloat
      private val sin = math.sin(angle).toFloat
      def u(x: Float, y: Float): Float = offsetX + cos * scaleX * x - sin * scaleY * y
      def v(x: Float, y: Float): Float = offsetY + sin * scaleX * x + cos * scaleY * y
    }

    private final case class PrimitiveMaterial(surface: Surface, uv: UVTransform = UVTransform())
    private val defaultMaterial = PrimitiveMaterial(Surface(Color.White, None))
    private val materialCache = mutable.HashMap.empty[Int, PrimitiveMaterial]

    private def material(ref: Value): PrimitiveMaterial = materialCache.getOrElseUpdate(ref.int, {
      val m = ref.ref(materials)
      val pbr = m.optional("pbrMetallicRoughness")
      m.optional("alphaMode").map(_.string).filter(_ != "OPAQUE").foreach { mode =>
        warnings += s"${m.path}: alphaMode $mode ignored; the material draws opaque"
      }
      val ignored = Vector("normalTexture", "occlusionTexture", "emissiveTexture", "emissiveFactor").flatMap(m.optional) ++
        Vector("metallicRoughnessTexture", "metallicFactor", "roughnessFactor").flatMap(key => pbr.flatMap(_.optional(key)))
      if(ignored.nonEmpty) warnings += s"${m.path}: PBR inputs ignored: ${ignored.map(_.path.stripPrefix(m.path + ".")).mkString(", ")}"
      val color = pbr.flatMap(_.optional("baseColorFactor")).fold(Color.White) { v =>
        val a = v.floats(4)
        check(a.forall(x => x >= 0 && x <= 1), s"${v.path} must contain values between 0 and 1")
        Color(a(0), a(1), a(2), a(3))
      }
      pbr.flatMap(_.optional("baseColorTexture")) match {
        case None => PrimitiveMaterial(Surface(color, None))
        case Some(info) =>
          texturedMaterial(color, info)
      }
    })

    private def texturedMaterial(color: Color, info: Value): PrimitiveMaterial = {
      val transform = info.extension(textureTransform)
      val uvSet = transform.flatMap(_.optional("texCoord")).fold(info.int("texCoord", 0))(_.int)
      check(uvSet == 0, s"${info.path}: only TEXCOORD_0 is supported")
      val uv = transform.fold(UVTransform()) { t =>
        val offset = t.optional("offset").fold(Vector(0f, 0f))(_.floats(2))
        val scale = t.optional("scale").fold(Vector(1f, 1f))(_.floats(2))
        UVTransform(offset(0), offset(1), scale(0), scale(1), t.optional("rotation").fold(0f)(_.number))
      }
      val texture = info("index").ref(textures)
      val source = texture.optional("source").getOrElse(invalid(s"${texture.path}: unsupported texture without an image source"))
      val image = imageCache.getOrElseUpdate(source.int, readImage(source.ref(images)))
      PrimitiveMaterial(Surface(color, Some(image)), uv)
    }

    private def readImage(image: Value): Image = image.optional("uri") match {
      case Some(uri) =>
        check(image.optional("bufferView").isEmpty, s"${image.path}: image cannot have both a URI and a bufferView")
        check(!uri.string.startsWith("data:"), s"${uri.path}: data URI images are not supported; use a PNG bufferView")
        ExternalImage(uri.string)
      case None =>
        check(image("mimeType").string == "image/png", s"${image.path}: only embedded PNG images are supported")
        val v = view(image("bufferView").ref(views))
        val signature = Array(0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        check(v.stride.isEmpty && v.length >= signature.length && signature.indices.forall(i => u8(bytes, v.start + i) == signature(i)),
          s"${image.path}: invalid embedded PNG bufferView")
        EmbeddedPng(bytes.slice(v.start, v.start + v.length))
    }

    private def primitive(p: Value, world: Mat4): Primitive = {
      check(p.int("mode", 4) == 4, s"${p.path}: only TRIANGLES primitives are supported")
      val attributes = p("attributes")
      if(attributes.optional("COLOR_0").nonEmpty) warnings += s"${attributes.path}.COLOR_0 ignored"
      val position = new Accessor(attributes("POSITION"), "VEC3", 3, Set(FloatComponent))
      val count = position.count
      check(count <= MaxVertices, s"${p.path}: more than 65,535 vertices in one primitive")
      val normal = attributes.optional("NORMAL").map(new Accessor(_, "VEC3", 3, Set(FloatComponent)))
      val uv = attributes.optional("TEXCOORD_0").map(new Accessor(_, "VEC2", 2, Set(FloatComponent, UnsignedByte, UnsignedShort)))
      check(normal.forall(_.count == count) && uv.forall(_.count == count), s"${p.path}: attribute counts must match POSITION")
      val PrimitiveMaterial(surface, uvTransform) = p.optional("material").fold(defaultMaterial)(material)
      check(surface.image.isEmpty || uv.nonEmpty, s"${p.path}: a base color texture requires TEXCOORD_0")

      val indices = p.optional("indices").map(new Accessor(_, "SCALAR", 1, Set(UnsignedByte, UnsignedShort, UnsignedInt)))
      val indexCount = indices.fold(count)(_.count)
      check(indexCount % 3 == 0, s"${p.path}: triangle index count must be a multiple of three")
      check(normal.nonEmpty || indexCount <= MaxVertices, s"${p.path}: flat normals would expand the primitive past 65,535 vertices")

      val m = world.values
      val x = Vec3(m(0), m(1), m(2))
      val y = Vec3(m(4), m(5), m(6))
      val z = Vec3(m(8), m(9), m(10))
      val nx = Mat4.cross(y, z)
      val ny = Mat4.cross(z, x)
      val nz = Mat4.cross(x, y)
      val mirrored = Mat4.dot(x, nx) < 0f
      val origin = Vec3(m(12), m(13), m(14))
      val vertices = new Array[Float](count * 8)
      def writePoint(data: Array[Float], i: Int, v: Vec3): Unit = {
        check(v.x.isFinite && v.y.isFinite && v.z.isFinite, s"${p.path}: non-finite transformed vertex")
        data(i) = v.x
        data(i + 1) = v.y
        data(i + 2) = v.z
      }
      def unit(v: Vec3): Vec3 = {
        val length = math.sqrt(v.x.toDouble * v.x + v.y.toDouble * v.y + v.z.toDouble * v.z)
        if(length == 0) Vec3.UnitY // A degenerate face has no normal.
        else Vec3((v.x / length).toFloat, (v.y / length).toFloat, (v.z / length).toFloat)
      }
      for(i <- 0 until count) {
        val offset = i * 8
        writePoint(vertices, offset, origin + x * position.value(i, 0) + y * position.value(i, 1) + z * position.value(i, 2))
        normal.foreach { n =>
          // The cofactor matrix is proportional to the inverse transpose.
          // Correct its sign for reflections, and reverse winding below.
          val v = nx * n.value(i, 0) + ny * n.value(i, 1) + nz * n.value(i, 2)
          writePoint(vertices, offset + 3, unit(v * (if(mirrored) -1f else 1f)))
        }
        uv.foreach { a =>
          val u = a.value(i, 0)
          val v = a.value(i, 1)
          // Both glTF and SGL images use row 0 at the top.
          val outU = uvTransform.u(u, v)
          val outV = uvTransform.v(u, v)
          check(outU.isFinite && outV.isFinite, s"${p.path}: non-finite transformed UV")
          vertices(offset + 6) = outU
          vertices(offset + 7) = outV
        }
      }
      val triangles = Array.tabulate[Short](indexCount) { i =>
        val source = if(!mirrored || i % 3 == 0) i else if(i % 3 == 1) i + 1 else i - 1
        val index = indices.fold(source.toLong)(_.index(source))
        check(index <= MaxVertices, s"${p.path}: index $index does not fit in 16 bits")
        check(index < count, s"${p.path}: index $index is outside the $count vertices")
        index.toShort
      }
      val mesh = if(normal.nonEmpty) MeshData(vertices, triangles) else {
        val flat = new Array[Float](indexCount * 8)
        def point(i: Int): Vec3 = Vec3(flat(i), flat(i + 1), flat(i + 2))
        var i = 0
        while(i < indexCount) {
          val start = i * 8
          for(j <- 0 until 3) Array.copy(vertices, (triangles(i + j) & 0xffff) * 8, flat, start + j * 8, 8)
          val a = point(start)
          val n = unit(Mat4.cross(point(start + 8) - a, point(start + 16) - a))
          for(j <- 0 until 3) writePoint(flat, start + j * 8 + 3, n)
          i += 3
        }
        MeshData(flat, Array.tabulate(indexCount)(_.toShort))
      }
      Primitive(mesh, surface)
    }
  }
}
