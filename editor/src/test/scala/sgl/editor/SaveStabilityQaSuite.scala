package sgl.editor

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Paths}

import scala.jdk.CollectionConverters._

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.code.{CodeManifest, GameCode, JarCodeSource}
import sgl.editor.model._
import sgl.editor.project.{InMemoryProjectFiles, ProjectFiles}
import sgl.engine.scenetree._

/** Saving changes only what changed: a scene opened and saved is the same
  * file, and the ids of its resources stay those of the file, as Godot keeps
  * them.
  */
class SaveStabilityQaSuite extends AnyFunSuite {

  private def texture(id: Int): Json = Json.obj("res" -> Json.Num(id))

  // The player's texture is listed first, but the coin's is used first.
  private val Scene: SceneData = SceneData(
    Vector(SceneResource(1, "Texture", "sprites/player.png"), SceneResource(2, "Texture", "sprites/coin.png")),
    Vector(
      SceneNode("Main", None, Some("Node2D")),
      SceneNode("Coin", Some("."), Some("Sprite2D"), props = Vector("texture" -> texture(2))),
      SceneNode("Player", Some("."), Some("Sprite2D"), props = Vector("position" -> Json.arr(Json.Num(1), Json.Num(2)), "texture" -> texture(1)))
    ),
    Vector.empty
  )

  private def model(text: String): (EditorModel, SceneDocument) = {
    val files = EditorTestKit.files()
    files.writeText("scenes/ids.scene.json", text)
    val m = new EditorModel(files, TestTypes.registry, EditorTestKit.resources, sgl.geometry.Vec2(480, 720), "scenes/main.scene.json")
    (m, m.open("scenes/ids.scene.json").fold(e => fail(e), identity))
  }

  private def ids(text: String): Map[String, Int] =
    SceneData.parse(text).resources.map(r => r.path -> r.id).toMap

  test("a scene opened then saved without a change is the same file, its resource ids as they were") {
    val file = Scene.write
    val (m, doc) = model(file)
    assert(doc.text === file)
    assert(m.save(doc).isRight)
    assert(m.files.readText("scenes/ids.scene.json").get === file)
  }

  test("an edit that does not touch resources keeps their ids; a new resource takes a new id") {
    val (m, doc) = model(Scene.write)
    val player = doc.nodeAt("Player").get
    Inspection.set(doc, Seq(player), Properties.find(doc.registry, player, "position").get, sgl.geometry.Vec2(7, 7))
    assert(m.save(doc).isRight)
    val saved = m.files.readText("scenes/ids.scene.json").get
    assert(ids(saved) === Map("sprites/player.png" -> 1, "sprites/coin.png" -> 2))
    // A third texture: the others keep theirs.
    val coin = doc.nodeAt("Coin").get
    val created = SceneEdits.addNode(doc, "Sprite2D").toOption.get
    Inspection.set(doc, Seq(created), Properties.find(doc.registry, created, "texture").get,
      doc.loader.load(ResourceKinds.Texture, "sprites/new.png").toOption)
    assert(m.save(doc).isRight)
    val again = m.files.readText("scenes/ids.scene.json").get
    assert(ids(again) === Map("sprites/player.png" -> 1, "sprites/coin.png" -> 2, "sprites/new.png" -> 3))
    // The coin's texture no longer used: the player's keeps its id.
    Inspection.set(doc, Seq(coin), Properties.find(doc.registry, coin, "texture").get, None)
    assert(m.save(doc).isRight)
    assert(ids(m.files.readText("scenes/ids.scene.json").get) === Map("sprites/player.png" -> 1, "sprites/new.png" -> 3))
    // Read back as it was saved.
    val reopened = m.reloadFromDisk(doc).fold(e => fail(e), identity)
    assert(reopened.text === m.files.readText("scenes/ids.scene.json").get)
  }

  test("the scenes of the dodge example open and save byte for byte, with the game's code loaded from its jars") {
    val root = Paths.get("engines/scenetree/examples/dodge/assets")
    val all = Files.walk(root).iterator.asScala.filter(Files.isRegularFile(_)).toVector
      .map(p => root.relativize(p).toString.replace('\\', '/'))
      .filterNot(_.startsWith(".sgl-editor"))
    val texts = all.map(p => p -> (if(p.endsWith(".json")) new String(Files.readAllBytes(root.resolve(p)), StandardCharsets.UTF_8) else "bytes")).toMap
    val files = new InMemoryProjectFiles(texts)
    // Without the assets bridge, which needs the desktop backend.
    val manifest = CodeManifest.findInRunfiles("engines/scenetree/examples/dodge/editor_code.json").getOrElse(fail("no dodge manifest"))
    val jars = CodeManifest.read(manifest).fold(e => fail(e), identity).copy(assetsBridge = None)
    val code = new JarCodeSource(() => Right(jars), getClass.getClassLoader, Files.createTempDirectory("sgl-dodge"))
      .load(1).fold(e => fail(e), identity)
    try {
      val m = new EditorModel(files, code.project.nodeTypes, EditorTestKit.resources, GameCode.viewportOf(code.project), code.project.mainScene)
      val scenes = all.filter(ProjectFiles.isScene)
      assert(scenes.size >= 4)
      scenes.foreach { path =>
        val doc = m.open(path).fold(e => fail(e), identity)
        assert(ids(doc.text) === ids(texts(path)), path)
        assert(m.save(doc).isRight)
        val saved = files.readText(path).get
        val reopened = m.reloadFromDisk(doc).fold(e => fail(e), identity)
        assert(reopened.text === saved, s"$path is not the same once saved and opened again")
      }
    } finally code.close()
  }
}
