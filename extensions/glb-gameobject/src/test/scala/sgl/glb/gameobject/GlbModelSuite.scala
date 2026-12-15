package sgl.glb.gameobject

import java.nio.{ByteBuffer, ByteOrder}
import java.nio.charset.StandardCharsets
import java.util.Base64

import org.scalatest.funsuite.AnyFunSuite

class GlbModelSuite extends AnyFunSuite {
  test("selects the default scene, bakes a parent TRS and child matrix, and fixes reflected winding") {
    val primitive = GlbModel.parse(triangle()).primitives.head
    val vertices = primitive.mesh.vertices.grouped(8).map(_.toVector).toVector
    approx(vertices(0).take(3), Vector(10f, 18f, 30f))
    approx(vertices(1).take(3), Vector(10f, 16f, 30f))
    approx(vertices(2).take(3), Vector(7f, 18f, 34f))
    vertices.foreach(v => approx(v.slice(3, 6), Vector(0.8f, 0f, 0.6f)))
    approx(vertices(1).drop(6), Vector(1f, 32768f / 65535f))
    assert(primitive.mesh.indices.toVector == Vector[Short](0, 2, 1))
    assert(primitive.surface.image.isEmpty)
  }

  test("a mesh used by two nodes is a part for each, with the box of where it is") {
    val bytes = triangle(edit = _.replace("\"children\":[1]", "\"children\":[1,3]")
      .replace("{\"mesh\":1}", "{\"mesh\":1},{\"mesh\":0,\"translation\":[3,0,2]}"))
    val parts = GlbParser.parse(bytes).parts
    assert(parts.size == 2)
    assert(parts(0).bounds != parts(1).bounds)
    for(part <- parts) {
      val points = part.primitive.mesh.vertices.grouped(8).map(_.take(3)).toVector
      for(axis <- 0 until 3) {
        val low = Vector(part.bounds.min.x, part.bounds.min.y, part.bounds.min.z)(axis)
        val high = Vector(part.bounds.max.x, part.bounds.max.y, part.bounds.max.z)(axis)
        assert(points.map(_(axis)).min == low && points.map(_(axis)).max == high)
      }
    }
  }

  test("reads relative and embedded textures and applies a base color UV transform") {
    val parts = GlbModel.parse(triangle(textured = true)).primitives
    assert(parts.size == 2)
    val factor = parts(0).surface.baseColorFactor
    assert(Vector(factor.red, factor.green, factor.blue, factor.alpha) == Vector(0.2f, 0.4f, 0.6f, 0.8f))
    assert(parts(0).surface.image.contains(GlbModel.ExternalImage("textures/warm.png")))
    approx(parts(0).mesh.vertices.slice(6, 8).toVector, Vector(0.3f, 0.4f))
    approx(parts(0).mesh.vertices.slice(14, 16).toVector, Vector(0.3f - 32768f / 65535f * 0.5f, 2.4f))
    parts(1).surface.image match {
      case Some(GlbModel.EmbeddedPng(bytes)) => assert(bytes.sameElements(png))
      case other => fail(s"Expected an embedded PNG, got $other")
    }
  }

  test("reads the cutoff of masked materials, a half unless the file has another") {
    def cutoffs(material: String): Vector[Float] =
      GlbModel.parse(triangle(textured = true, edit = _.replace("{\"pbrMetallicRoughness\":{\n", material + "\"pbrMetallicRoughness\":{\n")))
        .primitives.map(_.surface.alphaCutoff)
    assert(cutoffs("{\"alphaMode\":\"MASK\",").sorted == Vector(0f, 0.5f))
    assert(cutoffs("{\"alphaMode\":\"MASK\",\"alphaCutoff\":0.25,").sorted == Vector(0f, 0.25f))
    assert(cutoffs("{\"alphaMode\":\"OPAQUE\",\"alphaCutoff\":0.25,") == Vector(0f, 0f))
    val masked = GlbModel.parse(triangle(textured = true, edit = _.replace("{\"pbrMetallicRoughness\":{\n", "{\"alphaMode\":\"MASK\",\"pbrMetallicRoughness\":{\n")))
    assert(masked.warnings.isEmpty, masked.warnings)
    intercept[GlbException](cutoffs("{\"alphaMode\":\"MASK\",\"alphaCutoff\":-1,"))
  }

  test("reports ignored alpha, PBR and animation fields without rejecting the GLB") {
    val bytes = triangle(textured = true, edit = _.replace("\"scene\":1", "\"scene\":1,\"animations\":[{}]")
      .replace("{\"pbrMetallicRoughness\":{\n", "{\"alphaMode\":\"MASK\",\"normalTexture\":{\"index\":0},\"pbrMetallicRoughness\":{\"roughnessFactor\":0.4,\n")
      .replace("{\"pbrMetallicRoughness\":{\"baseColorTexture\"", "{\"alphaMode\":\"BLEND\",\"emissiveFactor\":[1,0,0],\"pbrMetallicRoughness\":{\"baseColorTexture\""))
    val model = GlbModel.parse(bytes)
    assert(model.primitives.size == 2)
    val messages = model.warnings
    assert(messages.size == 4)
    for(field <- Vector("Animations", "alphaMode BLEND", "normalTexture", "roughnessFactor", "emissiveFactor")) {
      assert(messages.exists(_.contains(field)), s"No warning about $field: $messages")
    }
  }

  test("supports u8, u16 and u32 indices and generates flat normals when omitted") {
    for(component <- Vector(5121, 5123, 5125)) {
      val mesh = GlbModel.parse(triangle(indexType = component, normals = false)).primitives.head.mesh
      assert(mesh.indices.toVector == Vector[Short](0, 1, 2))
      approx(mesh.vertices.slice(8, 11).toVector, Vector(7f, 18f, 34f))
      mesh.vertices.grouped(8).foreach(v => approx(v.slice(3, 6).toVector, Vector(0.8f, 0f, 0.6f)))
    }
  }

  test("supports non-indexed triangles") {
    val model = GlbModel.parse(triangle(edit = _.replace(",\"indices\":3", "")))
    assert(model.primitives.head.mesh.indices.toVector == Vector[Short](0, 2, 1))
  }

  test("rejects indices outside the vertex array") {
    rejects(triangle(indexType = 5125, lastIndex = 65536), "index 65536 is outside the 3 vertices")
    rejects(triangle(indexType = 5125, lastIndex = -1), "index 4294967295 is outside the 3 vertices")
    rejects(triangle(lastIndex = 3), "outside the 3 vertices")
  }

  test("a primitive of more vertices than 16 bits can number has 32-bit indices") {
    // Triangles side by side along X, without indices or normals.
    def strip(triangles: Int): Array[Byte] = {
      val binary = ByteBuffer.allocate(triangles * 36).order(ByteOrder.LITTLE_ENDIAN)
      for(i <- 0 until triangles; (x, y) <- Vector((0f, 0f), (1f, 0f), (0f, 1f))) binary.putFloat(i + x).putFloat(y).putFloat(0f)
      val json = s"""{
        "asset":{"version":"2.0"},"scenes":[{"nodes":[0]}],"nodes":[{"mesh":0}],
        "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],
        "accessors":[{"bufferView":0,"componentType":5126,"count":${triangles * 3},"type":"VEC3"}],
        "bufferViews":[{"buffer":0,"byteLength":${binary.capacity()}}],
        "buffers":[{"byteLength":${binary.capacity()}}]
      }""".getBytes(StandardCharsets.UTF_8)
      val paddedJson = (json.length + 3) / 4 * 4
      val glb = ByteBuffer.allocate(28 + paddedJson + binary.capacity()).order(ByteOrder.LITTLE_ENDIAN)
      glb.putInt(0x46546c67).putInt(2).putInt(glb.capacity())
      glb.putInt(paddedJson).putInt(0x4e4f534a).put(json).put(Array.fill[Byte](paddedJson - json.length)(32))
      glb.putInt(binary.capacity()).putInt(0x004e4942).put(binary.array()).array()
    }
    // 65,535 vertices still fit in shorts.
    val narrow = GlbModel.parse(strip(21845)).primitives.head.mesh
    assert(!narrow.isWide && narrow.indexCount == 65535 && narrow.index(65534) == 65534)
    val model = GlbModel.parse(strip(21846))
    val wide = model.primitives.head.mesh
    assert(wide.isWide && wide.indices.isEmpty && wide.indexCount == 65538 && wide.vertices.length == 65538 * 8)
    assert(wide.index(65537) == 65537)
    approx(wide.vertices.slice(65537 * 8, 65537 * 8 + 6).toVector, Vector(21845f, 1f, 0f, 0f, 0f, 1f))
  }

  test("reports truncated chunks and out of bounds accessors") {
    rejects(Array.emptyByteArray, "Truncated GLB header")
    val bytes = triangle()
    rejects(bytes.dropRight(1), "file size")
    val buffer = ByteBuffer.wrap(bytes.clone()).order(ByteOrder.LITTLE_ENDIAN)
    buffer.putInt(12, Int.MaxValue - 3)
    rejects(buffer.array(), "Invalid GLB chunk length")
    rejects(triangle(edit = _.replace("\"byteStride\":28", "\"byteStride\":32")), "exceeds bufferView bounds")
  }

  test("reports unsupported GLB features and cycles") {
    rejects(triangle(edit = _.replace("\"scene\":1", "\"scene\":1,\"skins\":[{}]")), "skins are not supported")
    rejects(triangle(edit = _.replace("\"indices\":3", "\"indices\":3,\"targets\":[{}]")), "morph targets are not supported")
    rejects(triangle(edit = _.replace("\"normalized\":true", "\"normalized\":true,\"sparse\":{}")), "sparse accessors are not supported")
    rejects(triangle(edit = _.replace("\"indices\":3", "\"indices\":3,\"extensions\":{\"KHR_draco_mesh_compression\":{}}")), "Draco compression")
    rejects(triangle(edit = _.replace("\"byteStride\":28", "\"byteStride\":28,\"extensions\":{\"EXT_meshopt_compression\":{}}")), "meshopt compression")
    rejects(triangle(edit = _.replace("\"children\":[1]", "\"children\":[0]")), "cycle or multiple parents")
  }

  test("resolves relative image URIs without escaping the resource root") {
    assert(GlbModel.resolveImage("binary/models/house.glb", "../maps/wall%20color.png") == "binary/maps/wall color.png")
    for(uri <- Vector("https://example.com/texture.png", "//example.com/texture.png", "../../escape.png", "/texture.png", "image.png?query")) {
      intercept[GlbException](GlbModel.resolveImage("binary/house.glb", uri))
    }
  }

  private def approx(actual: Vector[Float], expected: Vector[Float]): Unit = {
    assert(actual.length == expected.length)
    assert(actual.zip(expected).forall { case (a, e) => math.abs(a - e) < 1e-5f }, s"$actual != $expected")
  }

  private def rejects(bytes: Array[Byte], message: String): Unit =
    assert(intercept[GlbException](GlbModel.parse(bytes)).getMessage.contains(message))

  // Leading padding, interleaved attributes, normalized u16 UVs, and one scene
  // we must not visit. The little triangles are deliberately not axis-aligned.
  private def triangle(
      indexType: Int = 5123,
      lastIndex: Int = 2,
      normals: Boolean = true,
      textured: Boolean = false,
      edit: String => String = identity
  ): Array[Byte] = {
    val indexSize = Map(5121 -> 1, 5123 -> 2, 5125 -> 4)(indexType)
    val imageOffset = 96 + 4 * indexSize
    val binaryLength = imageOffset + (if(textured) png.length else 0)
    val binary = ByteBuffer.allocate((binaryLength + 3) / 4 * 4).order(ByteOrder.LITTLE_ENDIAN)
    binary.position(4)
    val normal = math.sqrt(0.5).toFloat
    for(((x, y, z), i) <- Vector((0f, 0f, 0f), (1f, 0f, 0f), (0f, 1f, 1f)).zipWithIndex) {
      binary.putFloat(x).putFloat(y).putFloat(z)
      binary.putFloat(0f).putFloat(-normal).putFloat(normal)
      val u = if(i == 1) 65535 else 0
      val v = if(i == 2) 65535 else if(i == 1) 32768 else 0
      binary.putShort(u.toShort).putShort(v.toShort)
    }
    binary.position(96 + indexSize)
    Vector(0, 1, lastIndex).foreach { i =>
      indexSize match {
        case 1 => binary.put(i.toByte)
        case 2 => binary.putShort(i.toShort)
        case _ => binary.putInt(i)
      }
    }
    val n = if(normals) "\"NORMAL\":1," else ""
    val primitive = s""""attributes":{${n}"POSITION":0,"TEXCOORD_0":2},"indices":3"""
    val primitives = if(textured) s"""{$primitive,"material":0},{$primitive,"material":1}""" else s"{$primitive}"
    val imageView = if(textured) {
      binary.put(png)
      s""",{"buffer":0,"byteOffset":$imageOffset,"byteLength":${png.length}}"""
    } else ""
    val materialFields = if(textured) """
      "extensionsRequired":["KHR_texture_transform"],
      "images":[{"uri":"textures/warm.png"},{"bufferView":2,"mimeType":"image/png"}],
      "textures":[{"source":0},{"source":1}],
      "materials":[
        {"pbrMetallicRoughness":{
          "baseColorFactor":[0.2,0.4,0.6,0.8],
          "baseColorTexture":{"index":0,"extensions":{
            "KHR_texture_transform":{"offset":[0.3,0.4],"rotation":1.5707963268,"scale":[2,0.5]}
          }}
        }},
        {"pbrMetallicRoughness":{"baseColorTexture":{"index":1}}}
      ],
    """ else ""
    val json = edit(s"""{
      "asset":{"version":"2.0"},"scene":1,
      "scenes":[{"nodes":[2]},{"nodes":[0]}],
      "nodes":[
        {"translation":[10,20,30],"rotation":[0,0,0.7071067812,0.7071067812],"scale":[-2,3,4],"children":[1]},
        {"matrix":[1,0,0,0,0,1,0,0,0,0,1,0,1,0,0,1],"mesh":0},
        {"mesh":1}
      ],
      "meshes":[{"primitives":[$primitives]},
        {"primitives":[{"mode":1,"attributes":{"POSITION":0}}]}],
      "accessors":[
        {"bufferView":0,"byteOffset":4,"componentType":5126,"count":3,"type":"VEC3"},
        {"bufferView":0,"byteOffset":16,"componentType":5126,"count":3,"type":"VEC3"},
        {"bufferView":0,"byteOffset":28,"componentType":5123,"count":3,"type":"VEC2","normalized":true},
        {"bufferView":1,"byteOffset":$indexSize,"componentType":$indexType,"count":3,"type":"SCALAR"}
      ],
      "bufferViews":[{"buffer":0,"byteLength":88,"byteStride":28},{"buffer":0,"byteOffset":96,"byteLength":${4 * indexSize}}$imageView],
      $materialFields
      "buffers":[{"byteLength":$binaryLength}]
    }""").getBytes(StandardCharsets.UTF_8)
    val paddedJson = (json.length + 3) / 4 * 4
    val glb = ByteBuffer.allocate(28 + paddedJson + binary.capacity()).order(ByteOrder.LITTLE_ENDIAN)
    glb.putInt(0x46546c67).putInt(2).putInt(glb.capacity())
    glb.putInt(paddedJson).putInt(0x4e4f534a).put(json).put(Array.fill[Byte](paddedJson - json.length)(32))
    glb.putInt(binary.capacity()).putInt(0x004e4942).put(binary.array()).array()
  }

  // The 2x2 PNG produced by the example's generate_assets.py.
  private lazy val png = Base64.getDecoder.decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAFklEQVR4nGP47mH666IFQ6uc4v82UwAtkwX2Ryi0twAAAABJRU5ErkJggg=="
  )
}
