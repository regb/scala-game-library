package sgl.editor.code

import java.lang.ref.WeakReference
import java.nio.file.{Files, Path, StandardCopyOption}

import org.scalatest.funsuite.AnyFunSuite

import sgl.editor.model._
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Adversarial tests of loading the game's code again: what a reload must
  * never lose, the scenes it must leave as they were, and the old code it
  * must let go of. On the game of testdata/reload.
  */
class ReloadQaSuite extends AnyFunSuite {
  import ReloadSuite._
  import ReloadQaSuite._

  // A fixture whose version can start at v2.
  private final class Versioned(start: String) {
    var version: String = start
    val source = new JarCodeSource(() => CodeManifest.read(manifest(version)), getClass.getClassLoader,
      Files.createTempDirectory("sgl-reload-qa"))
    val f = new Fixture(source)
    Extra.foreach((p, t) => f.files.writeText(p, t))
    def reload(to: String): ReloadReport = {
      version = to
      f.code.reload("test").fold(e => throw new AssertionError(e), identity)
    }
  }

  private def withExtra(f: Fixture): Fixture = { Extra.foreach((p, t) => f.files.writeText(p, t)); f }

  test("identical code: every open scene keeps exactly its text and whether it has unsaved changes") {
    val f = withExtra(new Fixture)
    val paths = Vector("scenes/main.scene.json", "scenes/part.scene.json", "scenes/level.scene.json",
      "scenes/inherited.scene.json", "scenes/shapes.scene.json")
    paths.foreach(f.open)
    // One with a change, the others as opened.
    val level = f.model.documents.find(_.path == "scenes/level.scene.json").get
    val shape = level.nodeAt("Shape").get
    Inspection.set(level, Seq(shape), f.property(shape, "size"), 4.5f)
    val before = f.model.documents.map(d => d.path -> (d.text, d.isDirty))
    f.reload()
    val after = f.model.documents.map(d => d.path -> (d.text, d.isDirty))
    assert(after === before)
    assert(f.model.documents.forall(d => d.unloadable.isEmpty && d.dropsOnSave.isEmpty))
  }

  test("a property removed then restored comes back with its value, and the scene is as it was") {
    val v = new Versioned("v1")
    val doc = v.f.open("scenes/main.scene.json")
    val text = doc.text
    assert(text.contains("\"armor\": 3"))
    v.reload("v2")
    assert(v.f.model.current.get.dropsOnSave.exists(_.contains("armor")))
    v.reload("v1")
    val back = v.f.model.current.get
    val hero = back.nodeAt("Hero").get
    assert(v.f.property(hero, "armor").get(hero) === 3, "the value the file has is lost")
    assert(back.text === text)
    assert(!back.isDirty, "nothing changed: the scene has no unsaved change")
    assert(back.dropsOnSave.isEmpty)
  }

  test("Save All never writes a scene whose values a reload dropped, even after the code that has them is back") {
    val v = new Versioned("v1")
    v.f.open("scenes/main.scene.json")
    val file = v.f.files.readText("scenes/main.scene.json").get
    v.reload("v2")
    v.reload("v1")
    v.f.model.saveAll()
    val saved = v.f.files.readText("scenes/main.scene.json").get
    assert(saved.contains("\"armor\": 3"), s"Save All dropped the armor:\n$saved\nwas\n$file")
  }

  test("a value dropped by a reload comes back after edits made meanwhile, which are kept") {
    val v = new Versioned("v1")
    v.f.open("scenes/main.scene.json")
    v.reload("v2")
    val doc = v.f.model.current.get
    val hero = doc.nodeAt("Hero").get
    Inspection.set(doc, Seq(hero), v.f.property(hero, "speed"), 444f)
    // Renamed meanwhile: the value follows the node.
    assert(SceneEdits.rename(doc, hero, "Champion").isRight)
    v.reload("v1")
    val back = v.f.model.current.get
    val champion = back.nodeAt("Champion").get
    assert(v.f.property(champion, "speed").get(champion) === 444f)
    assert(v.f.property(champion, "armor").get(champion) === 3)
    assert(back.isDirty)
  }

  test("a connection whose slot is removed comes back when the slot does") {
    val v = new Versioned("v2")
    v.f.files.writeText("scenes/landing.scene.json", Landing)
    v.f.open("scenes/landing.scene.json")
    v.reload("v1")
    val dropped = v.f.model.current.get
    assert(dropped.dropsOnSave.exists(_.contains("onLanded")))
    assert(!dropped.text.contains("onLanded"))
    assert(v.f.model.saveAll().exists(_.contains("landing")))
    assert(v.f.files.readText("scenes/landing.scene.json").get.contains("onLanded"))
    v.reload("v2")
    val back = v.f.model.current.get
    assert(back.text.contains("\"slot\": \"onLanded\""), back.text)
    assert(!back.isDirty)
  }

  test("a property whose type changes, or an enum case renamed, drops that value only, and it comes back") {
    val v = new Versioned("v1")
    val doc = v.f.open("scenes/shapes.scene.json")
    val text = doc.text
    val report = v.reload("v2")
    // Said in the Output's summary of what changed.
    assert(report.changes.contains("Shape: property size changed type"), report.changes)
    assert(report.changes.contains("Shape: property mood has other cases"), report.changes)
    val changed = v.f.model.current.get
    assert(changed.unloadable.isEmpty, s"the whole scene is locked for one property: ${changed.unloadable}")
    assert(changed.nodeAt("Other").isDefined)
    assert(changed.dropsOnSave.exists(_.contains("size")))
    assert(changed.dropsOnSave.exists(_.contains("mood")))
    assert(v.f.model.saveAll().exists(_.contains("shapes")))
    val shape = changed.nodeAt("Shape").get
    assert(v.f.property(shape, "size").get(shape) === Vec2(1, 1))
    v.reload("v1")
    val back = v.f.model.current.get
    assert(back.text === text)
    assert(!back.isDirty)
  }

  test("game code that throws while a scene is made keeps that scene's text, and loses no other scene") {
    val v = new Versioned("v1")
    v.f.files.writeText("scenes/fragile.scene.json", Fragile)
    v.f.open("scenes/fragile.scene.json")
    val main = v.f.open("scenes/main.scene.json")
    val hero = main.nodeAt("Hero").get
    Inspection.set(main, Seq(hero), v.f.property(hero, "speed"), 321f)
    val fragileText = v.f.model.documents.head.text
    v.version = "v2"
    val result = v.f.code.reload("test")
    // Whatever the outcome, the model is whole: every scene has its nodes or
    // its text, and the node types are those of the code in use.
    assert(v.f.model.registry eq v.f.code.current.project.nodeTypes)
    assert(v.f.model.documents.size === 2)
    assert(v.f.model.documents.forall(_.hasText), v.f.model.documents.map(d => s"$d ${d.root} ${d.unloadable}"))
    val m = v.f.model.documents.find(_.path == "scenes/main.scene.json").get
    assert(m.text.contains("\"speed\": 321"))
    assert(m.isDirty)
    assert(result.isRight, result)
    val fragile = v.f.model.documents.find(_.path == "scenes/fragile.scene.json").get
    assert(fragile.unloadable.exists(_.contains("cannot be made in this version")))
    assert(fragile.text === fragileText)
    v.reload("v1")
    assert(v.f.model.documents.forall(_.unloadable.isEmpty))
  }

  test("an instanced scene whose type is gone: the scenes that instance it keep their text and changes") {
    val v = new Versioned("v1")
    v.f.files.writeText("scenes/gemroot.scene.json", GemRoot)
    v.f.files.writeText("scenes/vault.scene.json", Vault)
    val vault = v.f.open("scenes/vault.scene.json")
    val box = vault.nodeAt("Box").get
    Inspection.set(vault, Seq(box), v.f.property(box, "position"), Vec2(9, 9))
    val text = vault.text
    v.reload("v2")
    val locked = v.f.model.current.get
    assert(locked.unloadable.isDefined)
    assert(locked.text === text)
    assert(locked.isDirty)
    v.reload("v1")
    val back = v.f.model.current.get
    assert(back.text === text)
    assert(back.isDirty)
  }

  test("a scene with unsaved changes that cannot be packed stops the reload rather than losing them") {
    val f = withExtra(new Fixture)
    val doc = f.open("scenes/level.scene.json")
    val clock = doc.nodeAt("Clock").get
    Inspection.set(doc, Seq(clock), f.property(clock, "waitTime"), 3f)
    // A node made by the instance, renamed behind the commands' back (as a
    // tool script could): the scene cannot be packed.
    doc.nodeAt("Part/Hero").get.name = "Renamed"
    assert(doc.isDirty)
    assert(scala.util.Try(doc.text).isFailure)
    f.version = "v2"
    val result = f.code.reload("test")
    assert(result.isLeft, "the reload went on and dropped the changes")
    assert(f.model.current.contains(doc))
    assert(f.code.current.generation === 1)
    assert(f.property(doc.nodeAt("Clock").get, "waitTime").get(doc.nodeAt("Clock").get) === 3f)
    assert(f.log.lines.exists(l => l.level == LogLevel.Error && l.text.contains("level")))
    // Put right: the reload can go on.
    doc.nodeAt("Part/Renamed").get.name = "Hero"
    assert(f.code.reload("test").isRight)
    val back = f.model.current.get
    assert(f.property(back.nodeAt("Clock").get, "waitTime").get(back.nodeAt("Clock").get) === 3f)
  }

  test("a truncated jar (a build still writing it) is not loaded, and the code in use stays") {
    val dir = Files.createTempDirectory("sgl-reload-half")
    val jar = dir.resolve("game.jar")
    val v1 = CodeManifest.read(manifest("v1")).fold(e => fail(e), identity)
    val v2 = CodeManifest.read(manifest("v2")).fold(e => fail(e), identity)
    Files.copy(v1.jars.head, jar)
    jar.toFile.setWritable(true)
    val source = new JarCodeSource(() => Right(v1.copy(jars = Vector(jar))), getClass.getClassLoader, dir.resolve("shadow"))
    val f = new Fixture(source)
    f.open("scenes/main.scene.json")
    val bytes = Files.readAllBytes(v2.jars.head)
    Files.delete(jar)
    Files.write(jar, java.util.Arrays.copyOf(bytes, bytes.length / 2))
    assert(f.code.reload("test").isLeft)
    assert(f.code.current.generation === 1)
    assert(f.model.registry.contains("sgl.editor.testgame.Gem"))
    // Whole again: loaded.
    Files.copy(v2.jars.head, jar, StandardCopyOption.REPLACE_EXISTING)
    assert(f.code.reload("test").isRight)
  }

  test("the copies of the jars are deleted with the code that used them") {
    val shadow = Files.createTempDirectory("sgl-reload-shadow")
    var version = "v1"
    val source = new JarCodeSource(() => CodeManifest.read(manifest(version)), getClass.getClassLoader, shadow)
    val f = new Fixture(source)
    def generations(): Vector[Path] = {
      val s = Files.list(shadow)
      try s.toArray.toVector.map(_.asInstanceOf[Path]) finally s.close()
    }
    assert(generations().size === 1)
    version = "v2"
    f.reload()
    assert(generations().size === 1)
    f.code.dispose()
    assert(generations().isEmpty)
  }

  test("the folders of the copies of editors that were killed are deleted; those in use are not") {
    val tmp = Files.createTempDirectory("sgl-tmp")
    val mine = JarCodeSource.shadowFolder(tmp, "sgl-qa-code")
    // An editor that was killed: its lock file is there, no one holds it.
    val dead = Files.createDirectories(tmp.resolve("sgl-qa-code-dead"))
    Files.write(dead.resolve("lock"), Array.emptyByteArray)
    Files.write(dead.resolve("0-game.jar"), Array[Byte](1, 2, 3))
    // A folder of an older editor, without a lock, made just now.
    val fresh = Files.createDirectories(tmp.resolve("sgl-qa-code-fresh"))
    val other = Files.createDirectories(tmp.resolve("unrelated"))
    val again = JarCodeSource.shadowFolder(tmp, "sgl-qa-code")
    assert(!Files.exists(dead))
    assert(Files.exists(mine) && Files.exists(again) && Files.exists(fresh) && Files.exists(other))
    assert(mine != again)
  }

  test("a scene opened with a value its code does not have keeps it: not dirty, through a reload, and Save All skips it once edited") {
    val f = new Fixture
    f.files.writeText("scenes/old.scene.json",
      """{"format": 1, "nodes": [{"name": "Old", "type": "Node2D"}, {"name": "Hero", "type": "sgl.editor.testgame.Hero", "parent": ".", "props": {"speed": 5, "jump": 9}}]}""")
    val doc = f.open("scenes/old.scene.json")
    assert(!doc.isDirty)
    assert(doc.dropsOnSave.exists(_.contains("jump")))
    f.reload()
    val same = f.model.current.get
    assert(!same.isDirty, "a reload with the same code made it dirty")
    val hero = same.nodeAt("Hero").get
    Inspection.set(same, Seq(hero), f.property(hero, "speed"), 6f)
    assert(f.model.saveAll().exists(_.contains("old.scene.json")))
    assert(f.files.readText("scenes/old.scene.json").get.contains("\"jump\": 9"))
    // With code that has it: back, and the edit kept.
    f.version = "v2"
    f.reload()
    val back = f.model.current.get
    val h = back.nodeAt("Hero").get
    assert(f.property(h, "jump").get(h) === 9f)
    assert(f.property(h, "speed").get(h) === 6f)
    assert(back.dropsOnSave.isEmpty)
  }

  test("a game jar with classes the editor has too is said: the editor's classes are used") {
    val v1 = CodeManifest.read(manifest("v1")).fold(e => fail(e), identity)
    // The jar of the editor itself, as a game dependency at another version would be.
    val editorJar = java.nio.file.Paths.get(classOf[GameCode].getProtectionDomain.getCodeSource.getLocation.toURI)
    val source = new JarCodeSource(() => Right(v1.copy(jars = v1.jars :+ editorJar)), getClass.getClassLoader,
      Files.createTempDirectory("sgl-reload-dup"))
    val loaded = source.load(1).fold(e => fail(e), identity)
    assert(loaded.warnings.exists(w => w.contains(editorJar.getFileName.toString) && w.contains("sgl.editor.")), loaded.warnings)
    loaded.close()
    val clean = new JarCodeSource(() => Right(v1), getClass.getClassLoader, Files.createTempDirectory("sgl-reload-dup"))
      .load(1).fold(e => fail(e), identity)
    assert(clean.warnings.isEmpty)
    clean.close()
  }

  test("the old class loader can be collected after an exception in game code, the Connect dialog's slots, copy and paste") {
    val f = withExtra(new Fixture)
    val old = afterUse(f)
    assert(collected(old), "the loader of the old code is still reachable")
  }

  private def afterUse(f: Fixture): WeakReference[ClassLoader] = {
    val doc = f.open("scenes/level.scene.json")
    val clock = doc.nodeAt("Clock").get
    val hero = doc.nodeAt("Part/Hero").get
    val _ = Connections.compatibleSlots(doc, clock, "timeout", hero)
    val copies = NodeCopier.copy(doc.nodeAt("Shape").get, doc.root.get, doc.loader)
    copies.free()
    Inspection.sections(f.model.registry, Seq(doc.nodeAt("Shape").get))
    f.files.writeText("scenes/fragile.scene.json", Fragile)
    // A run whose game code throws.
    f.files.writeText("scenes/boom.scene.json",
      """{"format": 1, "nodes": [{"name": "Boom", "type": "Node2D"}, {"name": "H", "type": "sgl.editor.testgame.Hero", "parent": ".", "props": {"speed": 1}}]}""")
    val session = f.model.play.start("scenes/boom.scene.json",
      loader => new SceneTree(TreeHost.headless(f.model.viewportSize, loader), TreeMode.Run)).fold(e => fail(e), identity)
    session.guarded("test")(throw new IllegalStateException("from the game"))
    f.model.play.frame(1f / 60f)
    val ref = new WeakReference(f.code.current.classLoader.get)
    f.version = "v2"
    f.reload()
    ref
  }
}

object ReloadQaSuite {
  /** Scenes with an instance, an inherited scene, unique names, groups, a
    * connection into an instance, textures whose ids are not in the order
    * they are used, an enum.
    */
  val Part: String =
    """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Texture", "path": "sprites/b.png"},
      |    {"id": 2, "type": "Texture", "path": "sprites/a.png"}
      |  ],
      |  "nodes": [
      |    {"name": "Part", "type": "Node2D", "groups": ["parts"]},
      |    {"name": "Hero", "type": "sgl.editor.testgame.Hero", "parent": ".", "unique": true, "groups": ["heroes"], "props": {"speed": 7}},
      |    {"name": "Look", "type": "Sprite2D", "parent": "Hero", "props": {"texture": {"res": 2}}},
      |    {"name": "Back", "type": "Sprite2D", "parent": ".", "props": {"texture": {"res": 1}}}
      |  ]
      |}""".stripMargin

  val Level: String =
    """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Scene", "path": "scenes/part.scene.json"}
      |  ],
      |  "nodes": [
      |    {"name": "Level", "type": "Node2D"},
      |    {"name": "Part", "instance": {"res": 1}, "parent": ".", "groups": ["extra"], "props": {"position": [5, 6]}},
      |    {"name": "Hero", "parent": "Part", "props": {"speed": 9}},
      |    {"name": "Clock", "type": "Timer", "parent": "."},
      |    {"name": "Shape", "type": "sgl.editor.testgame.Shape", "parent": ".", "props": {"size": 2.5, "mood": "Angry"}}
      |  ],
      |  "connections": [
      |    {"from": "Clock", "signal": "timeout", "to": "Part/Hero", "slot": "onHit", "deferred": true}
      |  ]
      |}""".stripMargin

  val Inherited: String =
    """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Scene", "path": "scenes/part.scene.json"}
      |  ],
      |  "nodes": [
      |    {"name": "Inherited", "instance": {"res": 1}, "props": {"position": [1, 1]}},
      |    {"name": "Extra", "type": "Node2D", "parent": "Hero", "index": 0}
      |  ]
      |}""".stripMargin

  val Shapes: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Shapes", "type": "Node2D"},
      |    {"name": "Shape", "type": "sgl.editor.testgame.Shape", "parent": ".", "props": {"size": 3, "mood": "Angry"}},
      |    {"name": "Other", "type": "Node2D", "parent": ".", "props": {"position": [1, 2]}}
      |  ]
      |}""".stripMargin

  /** A connection to a slot that only the second version has. */
  val Landing: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Landing", "type": "Node2D"},
      |    {"name": "Hero", "type": "sgl.editor.testgame.Hero", "parent": "."},
      |    {"name": "Clock", "type": "Timer", "parent": "."}
      |  ],
      |  "connections": [
      |    {"from": "Clock", "signal": "timeout", "to": "Hero", "slot": "onLanded"}
      |  ]
      |}""".stripMargin

  val Fragile: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Box", "type": "Node2D"},
      |    {"name": "Fragile", "type": "sgl.editor.testgame.Fragile", "parent": ".", "props": {"weight": 4}}
      |  ]
      |}""".stripMargin

  /** A scene whose root is of a type only the first version has, and one
    * that instances it.
    */
  val GemRoot: String =
    """{
      |  "format": 1,
      |  "nodes": [
      |    {"name": "Gem", "type": "sgl.editor.testgame.Gem", "props": {"value": 5}}
      |  ]
      |}""".stripMargin

  val Vault: String =
    """{
      |  "format": 1,
      |  "resources": [
      |    {"id": 1, "type": "Scene", "path": "scenes/gemroot.scene.json"}
      |  ],
      |  "nodes": [
      |    {"name": "Vault", "type": "Node2D"},
      |    {"name": "Box", "type": "Node2D", "parent": "."},
      |    {"name": "Gem", "instance": {"res": 1}, "parent": "Box", "props": {"value": 6}}
      |  ]
      |}""".stripMargin

  val Extra: Vector[(String, String)] = Vector(
    "scenes/part.scene.json" -> Part,
    "scenes/level.scene.json" -> Level,
    "scenes/inherited.scene.json" -> Inherited,
    "scenes/shapes.scene.json" -> Shapes,
    "sprites/a.png" -> "png",
    "sprites/b.png" -> "png"
  )
}
