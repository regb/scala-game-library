package sgl.engine.scenetree

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.engine.scenetree.testnodes._
import sgl.geometry.Vec2

class PackedSceneSuite extends AnyFunSuite {

  val PlayerType = "sgl.engine.scenetree.testnodes.Player"
  val CoinType = "sgl.engine.scenetree.testnodes.Coin"

  val coinScene: String =
    s"""{
       |  "format": 1,
       |  "resources": [],
       |  "nodes": [
       |    {"name": "Coin", "type": "$CoinType", "groups": ["coins"]},
       |    {"name": "Sprite", "type": "Node2D", "parent": ".", "props": {
       |      "position": [0, -4]
       |    }},
       |    {"name": "Life", "type": "Timer", "parent": ".", "props": {
       |      "waitTime": 30,
       |      "oneShot": true
       |    }}
       |  ],
       |  "connections": [
       |    {"from": "Life", "signal": "timeout", "to": ".", "slot": "queueFree"}
       |  ]
       |}
       |""".stripMargin

  // Written exactly as the engine writes it, so that packing it again must
  // give the same text.
  val levelScene: String =
    s"""{
       |  "format": 1,
       |  "resources": [
       |    {"id": 1, "type": "Scene", "path": "coin.scene.json"}
       |  ],
       |  "nodes": [
       |    {"name": "Level", "type": "Node2D"},
       |    {"name": "Player", "type": "$PlayerType", "parent": ".", "groups": ["players"], "props": {
       |      "position": [120, 80],
       |      "speed": 140,
       |      "team": "Blue",
       |      "bullet": {"res": 1}
       |    }},
       |    {"name": "Coin1", "instance": {"res": 1}, "parent": ".", "props": {
       |      "position": [300, 80],
       |      "value": 5
       |    }},
       |    {"name": "Sprite", "parent": "Coin1", "props": {
       |      "visible": false
       |    }},
       |    {"name": "Glow", "type": "Node2D", "parent": "Coin1/Sprite"},
       |    {"name": "Coin2", "instance": {"res": 1}, "parent": "."}
       |  ],
       |  "connections": [
       |    {"from": "Coin1", "signal": "picked", "to": "Player", "slot": "onCoinPicked"},
       |    {"from": "Coin2", "signal": "picked", "to": "Player", "slot": "onCoinPicked", "oneShot": true}
       |  ]
       |}
       |""".stripMargin

  def loaderWith(files: (String, String)*): SceneLoader =
    SceneLoader.inMemory(TestRegistry.registry, Map(files*))

  def gameLoader: SceneLoader = loaderWith("coin.scene.json" -> coinScene, "level.scene.json" -> levelScene)

  test("a scene file is instantiated through the registry") {
    val loader = gameLoader
    val level = loader.loadScene("level.scene.json").instantiate()
    assert(level.name === "Level")
    assert(level.sceneFilePath === "level.scene.json")
    assert(level.children.map(_.name) === Vector("Player", "Coin1", "Coin2"))

    val player = level.getNode[Player]("Player")
    assert(player.position === Vec2(120, 80))
    assert(player.speed === 140f)
    assert(player.team === Team.Blue)
    assert(player.bullet.map(_.path).contains("coin.scene.json"))
    assert(player.bullet.exists(_ eq loader.loadScene("coin.scene.json")), "a resource is loaded once")
    assert(player.persistentGroups === Vector("players"))
    assert(player.owner.contains(level))

    val coin = level.getNode[Coin]("Coin1")
    assert(coin.sceneFilePath === "coin.scene.json")
    assert(coin.position === Vec2(300, 80) && coin.value === 5)
    assert(coin.owner.contains(level))
    assert(coin.isInGroup("coins"))
    val sprite = coin.getNode[Node2D]("Sprite")
    assert(sprite.owner.contains(coin), "nodes of an instance belong to the instance")
    assert(sprite.position === Vec2(0, -4) && !sprite.visible)
    assert(sprite.getNode[Node2D]("Glow").owner.contains(level), "a node added under an instance belongs to the scene")
    assert(level.getNode[Timer]("Coin2/Life").waitTime === 30f)
    assert(level.getNode[Node2D]("Coin2/Sprite").visible, "overrides apply to one instance")
  }

  test("connections are wired to slots, those of instanced scenes too") {
    val tree = new SceneTree
    val level = gameLoader.loadScene("level.scene.json").instantiate()
    tree.root.addChild(level)
    val player = level.getNode[Player]("Player")
    val coin1 = level.getNode[Coin]("Coin1")
    val coin2 = level.getNode[Coin]("Coin2")
    coin1.picked.emit(player)
    coin1.picked.emit(player)
    coin2.picked.emit(player)
    coin2.picked.emit(player)
    assert(player.coins === 3, "the second connection is one-shot")

    val life = coin1.getNode[Timer]("Life")
    life.start(0.1f)
    tree.frame(0.2f)
    assert(coin1.isFreed, "the coin scene's own connection frees it")
  }

  test("packing gives back the same text: only what differs is written, in a stable order") {
    val loader = gameLoader
    val level = loader.loadScene("level.scene.json").instantiate()
    val packed = loader.pack(level, "level.scene.json")
    assert(packed.write === levelScene)
    assert(loader.pack(level).write === packed.write, "the same tree gives the same text")
  }

  test("round trip from a tree made in code: tree, scene, text, scene, tree") {
    val loader = gameLoader
    val root = new Node2D
    root.name = "World"
    val player = new Player
    player.name = "Hero"
    player.position = Vec2(1.5f, -2.25f)
    player.rotation = 0.1f
    player.speed = 250f
    player.health = 42
    player.team = Team.Green
    player.bio = "line one\nline \"two\""
    player.target = NodePath("../Spawner")
    player.tags = Vector("a", "b")
    player.addToGroup("heroes", persistent = true)
    player.addToGroup("runtime-only")
    val spawner = new Timer
    spawner.name = "Spawner"
    spawner.waitTime = 2.5f
    spawner.processCallback = TimerProcessCallback.Physics
    val goblin = new Goblin
    goblin.loud = true
    val coin = loader.loadScene("coin.scene.json").instantiate()
    coin.name = "Treasure"
    coin.asInstanceOf[Coin].value = 9
    val runtimeOnly = new Node
    runtimeOnly.name = "NotSaved"
    Seq(player, spawner, goblin, coin, runtimeOnly).foreach(root.addChild)
    Seq(player, spawner, goblin, coin).foreach(_.owner = Some(root))
    TestRegistry.registry.connect(spawner, "timeout", player, "onAlarm")

    val first = loader.pack(root)
    val text = first.write
    assert(!text.contains("NotSaved"), "a node without owner is not saved")
    assert(!text.contains("runtime-only"), "a group that is not persistent is not saved")
    assert(!text.contains("\"scale\""), "default values are not written")
    assert(text.contains("\"position\": [1.5, -2.25]"))
    assert(text.contains("\"rotation\": 0.1,"))

    val parsed = loader.parse(text, "world.scene.json")
    assert(parsed.data === first.data)
    val rebuilt = parsed.instantiate()
    val again = loader.pack(rebuilt)
    assert(again.data === first.data)
    assert(again.write === text)

    val hero = rebuilt.getNode[Player]("Hero")
    assert(hero.position === player.position)
    assert(hero.rotation === 0.1f)
    assert(hero.bio === player.bio)
    assert(hero.target === player.target)
    assert(hero.tags === player.tags)
    assert(hero.team === Team.Green)
    assert(hero.isInGroup("heroes") && !hero.isInGroup("runtime-only"))
    assert(rebuilt.getNode[Goblin]("Goblin").loud)
    assert(rebuilt.getNode[Goblin]("Goblin").position === Vec2(5, 5))
    assert(rebuilt.getNode[Coin]("Treasure").value === 9)
    assert(rebuilt.getNode[Node]("Treasure").sceneFilePath === "coin.scene.json")
    rebuilt.getNode[Timer]("Spawner").timeout.emit()
    assert(hero.alarms === 1)
  }

  test("a Goblin that stays where Goblins start is saved without a position") {
    val loader = gameLoader
    val root = new Node
    root.name = "R"
    val goblin = new Goblin
    root.addChild(goblin)
    goblin.owner = Some(root)
    assert(!loader.pack(root).write.contains("position"))
    goblin.position = Vec2(0, 0)
    assert(loader.pack(root).write.contains("\"position\": [0, 0]"))
  }

  test("edit mode: the connections are made, but slots of game nodes do not run") {
    val tree = new SceneTree(mode = TreeMode.Edit)
    val level = gameLoader.loadScene("level.scene.json").instantiate()
    tree.root.addChild(level)
    level.getNode[Coin]("Coin1").picked.emit(level)
    assert(level.getNode[Player]("Player").coins === 0)
    assert(gameLoader.pack(level).write === levelScene)
  }

  test("changeSceneToFile loads through the host's resources") {
    val loader = gameLoader
    val tree = new SceneTree(TreeHost.headless(resources = loader))
    tree.changeSceneToFile("level.scene.json")
    tree.frame(0)
    val first = tree.currentScene.get
    assert(first.path === "/root/Level")
    first.getNode[Player]("Player").speed = 1f
    tree.reloadCurrentScene()
    tree.frame(0)
    val second = tree.currentScene.get
    assert(second ne first)
    assert(first.isFreed)
    assert(second.getNode[Player]("Player").speed === 140f)
    val error = intercept[SceneError](tree.changeSceneToFile("missing.scene.json"))
    assert(error.getMessage.contains("missing.scene.json"))
  }

  test("nested instances: a scene's own instances keep their overrides out of the outer scene") {
    val loader = loaderWith(
      "coin.scene.json" -> coinScene,
      "pile.scene.json" ->
        s"""{"format": 1, "resources": [{"id": 1, "type": "Scene", "path": "coin.scene.json"}],
           | "nodes": [
           |  {"name": "Pile", "type": "Node2D"},
           |  {"name": "Top", "instance": {"res": 1}, "parent": ".", "props": {"value": 3}}
           | ]}""".stripMargin
    )
    val root = new Node2D
    root.name = "Room"
    val pile = loader.loadScene("pile.scene.json").instantiate()
    root.addChild(pile)
    pile.owner = Some(root)
    val data = loader.pack(root).data
    assert(data.nodes.map(_.name) === Vector("Room", "Pile"), "the pile's coin is the pile's business")
    pile.getNode[Coin]("Top").value = 4
    val changed = loader.pack(root)
    assert(changed.data.nodes.map(_.path) === Vector(".", "Pile", "Pile/Top"))
    assert(changed.data.nodes.last.props === Vector("value" -> Json.Num(4)))
    assert(changed.data.connections.isEmpty)
    val rebuilt = loader.parse(changed.write).instantiate()
    assert(rebuilt.getNode[Coin]("Pile/Top").value === 4)
  }

  def errorOf(files: (String, String)*)(main: String): SceneError = {
    val loader = loaderWith(files*)
    intercept[SceneError](loader.loadScene(main).instantiate())
  }

  def scene(nodes: String, connections: String = "", resources: String = ""): String =
    s"""{"format": 1, "resources": [$resources], "nodes": [$nodes], "connections": [$connections]}"""

  test("errors name the file, the node and the property") {
    val unknownType = errorOf("a.json" -> scene("""{"name": "R", "type": "Node2D"}, {"name": "X", "type": "game.Nope", "parent": "."}"""))("a.json")
    assert(unknownType.getMessage === "a.json, node 'X': unknown node type 'game.Nope'")

    // An unknown property is skipped with a warning, as Godot does.
    val (loaded, warnings) = loaderWith("a.json" -> scene(s"""{"name": "R", "type": "Node2D"},
      {"name": "P", "type": "$PlayerType", "parent": ".", "props": {"sped": 1, "speed": 3}}""")).loadScene("a.json").instantiateWithWarnings()
    val unknownProperty = warnings.head
    assert(warnings.size === 1)
    assert(unknownProperty.getMessage === s"a.json, node 'P', property 'sped': $PlayerType has no property 'sped'")
    assert(unknownProperty.nodePath.contains("P") && unknownProperty.property.contains("sped"))
    assert(loaded.getNode[Player]("P").speed === 3f, "the other properties are read")

    val badValue = errorOf("a.json" -> scene("""{"name": "R", "type": "Node2D", "props": {"position": [1]}}"""))("a.json")
    assert(badValue.getMessage === "a.json, node '.', property 'position': expected an array of two numbers [x, y], got an array")

    val badEnum = errorOf("a.json" -> scene(s"""{"name": "R", "type": "$PlayerType", "props": {"team": "Pink"}}"""))("a.json")
    assert(badEnum.getMessage.contains("expected one of Red, Blue, Green, got \"Pink\""))

    val missingParent = errorOf("a.json" -> scene("""{"name": "R", "type": "Node"}, {"name": "X", "type": "Node", "parent": "Ghost"}"""))("a.json")
    assert(missingParent.getMessage.contains("node 'Ghost/X': the parent 'Ghost' is not in the scene"))

    val duplicate = errorOf("a.json" -> scene("""{"name": "R", "type": "Node"}, {"name": "X", "type": "Node", "parent": "."},
      {"name": "X", "type": "Node", "parent": "."}"""))("a.json")
    assert(duplicate.getMessage.contains("two nodes are named 'X'"))

    val noOverride = errorOf("a.json" -> scene("""{"name": "R", "type": "Node"}, {"name": "X", "parent": "."}"""))("a.json")
    assert(noOverride.getMessage.contains("no node of an instanced scene to override"))

    val abstractType = errorOf("a.json" -> scene("""{"name": "R", "type": "sgl.engine.scenetree.testnodes.Enemy"}"""))("a.json")
    assert(abstractType.getMessage.contains("is abstract"))

    val badSlot = errorOf("a.json" -> scene(
      s"""{"name": "R", "type": "Node"}, {"name": "P", "type": "$PlayerType", "parent": "."}""",
      """{"from": "P", "signal": "died", "to": ".", "slot": "explode"}"""))("a.json")
    assert(badSlot.getMessage === "a.json: connection P.died -> ..explode: Node has no slot 'explode'")

    val missingInstance = errorOf("a.json" -> scene(
      """{"name": "R", "type": "Node"}, {"name": "C", "instance": {"res": 1}, "parent": "."}""",
      resources = """{"id": 1, "type": "Scene", "path": "gone.json"}"""))("a.json")
    assert(missingInstance.getMessage.contains("a.json, node 'C': cannot load the instanced scene: gone.json: no such scene file"))
  }

  test("errors in the file format") {
    def parseError(text: String): String = intercept[SceneError](SceneData.parse(text, "f.json")).getMessage
    assert(parseError("{").startsWith("f.json: invalid JSON"))
    assert(parseError("""{"format": 2, "nodes": []}""") === "f.json: unsupported format 2, this engine reads format 1")
    assert(parseError("""{"format": 1, "nodes": []}""") === "f.json: a scene needs at least one node")
    assert(parseError("""{"format": 1, "nodes": [{"name": "A", "type": "Node", "parent": "."}]}""").contains("first node is the root"))
    assert(parseError("""{"format": 1, "nodes": [{"name": "A", "type": "Node", "instance": {"res": 1}}]}""").contains("not listed"))
    assert(parseError("""{"format": 1, "nodes": [{"name": "A"}]}""").contains("the root needs a \"type\""))
    assert(parseError("""{"format": 1, "nodes": [{"name": "A", "type": "Node", "props": []}]}""").contains("\"props\" must be an object"))
  }

  test("a scene that instances itself is reported") {
    val error = errorOf(
      "a.json" -> scene("""{"name": "A", "type": "Node"}, {"name": "B", "instance": {"res": 1}, "parent": "."}""",
        resources = """{"id": 1, "type": "Scene", "path": "b.json"}"""),
      "b.json" -> scene("""{"name": "B", "type": "Node"}, {"name": "A", "instance": {"res": 1}, "parent": "."}""",
        resources = """{"id": 1, "type": "Scene", "path": "a.json"}""")
    )("a.json")
    assert(error.getMessage.contains("the scene instances itself: a.json -> b.json -> a.json"))
  }

  test("resources of other kinds go through a pluggable loader") {
    final class Sound(val resourcePath: String) extends Resource {
      def resourceKind: String = "Sound"
    }
    val loaded = mutable.ArrayBuffer.empty[String]
    val sounds = ResourceLoader.byKind("Sound" -> { path => loaded += path; Right(new Sound(path)) })
    val codec = PropertyCodec.resource[Sound]("Sound")
    val loader = new SceneLoader(TestRegistry.registry, Map.empty[String, String].get, new ResourceLoader.Cached(sounds))
    val scene = loader.scene(SceneData(
      Vector(SceneResource(1, "Sound", "boom.ogg")),
      Vector(SceneNode("R", None, Some("Node"))),
      Vector.empty
    ))
    // A property codec reads a reference through the scene's table.
    val decode = new DecodeContext {
      def resolveResource(ref: Json, kind: String): Either[String, Any] =
        ref.field("res").collect { case Json.Num(1) => scene.loader.load(kind, "boom.ogg") }.getOrElse(Left("?"))
    }
    val sound = codec.decode(Json.obj("res" -> Json.Num(1)), decode).toOption.get
    assert(sound.resourcePath === "boom.ogg")
    assert(codec.kind === PropertyKind.Resource("Sound"))
    assert(codec.encode(sound, EncodeContext.standalone) === Json.obj("type" -> Json.Str("Sound"), "path" -> Json.Str("boom.ogg")))
    loader.load("Sound", "boom.ogg")
    assert(loaded.toVector === Vector("boom.ogg"), "the cached loader loads once")
    assert(loader.load("Texture", "x.png").isLeft)
  }

  test("a node added among the children of an instance is saved with its index, and comes back there") {
    val loader = gameLoader
    val level = loader.loadScene("level.scene.json").instantiate()
    val coin = level.getNode[Coin]("Coin2")
    // Before the coin's own Life: saved with its index.
    val halo = new Node2D
    halo.name = "Halo"
    coin.addChild(halo)
    coin.moveChild(halo, 1)
    halo.owner = Some(level)
    // After every node of the coin: appended, no index needed.
    val tail = new Node2D
    tail.name = "Tail"
    coin.addChild(tail)
    tail.owner = Some(level)
    assert(coin.children.map(_.name) === Vector("Sprite", "Halo", "Life", "Tail"))
    val packed = loader.pack(level, "level.scene.json")
    val nodes = packed.data.nodes
    assert(nodes.find(_.name == "Halo").flatMap(_.index).contains(1))
    assert(nodes.find(_.name == "Tail").flatMap(_.index).isEmpty)
    assert(nodes.find(_.name == "Glow").flatMap(_.index).isEmpty, "the only child of a node of the instance needs none")
    assert(packed.write.contains("\"parent\": \"Coin2\", \"index\": 1"))
    val again = loaderWith("coin.scene.json" -> coinScene, "level.scene.json" -> packed.write)
      .loadScene("level.scene.json").instantiate()
    assert(again.getNode[Coin]("Coin2").children.map(_.name) === Vector("Sprite", "Halo", "Life", "Tail"))
    assert(loader.pack(level, "level.scene.json").write === packed.write)
    // The scene of the engine's test, which has none, is written as before.
    assert(gameLoader.loadScene("level.scene.json").write === levelScene)
  }

  test("packing with the resources of the file keeps their ids; a new one takes the next free id") {
    val loader = gameLoader
    val level = loader.loadScene("level.scene.json")
    val root = level.instantiate()
    // The file numbers the coin 7: packed again, it stays 7, listed by id.
    val keep = Vector(SceneResource(3, "Texture", "unused.png"), SceneResource(7, "Scene", "coin.scene.json"))
    val packed = loader.pack(root, "level.scene.json", keep).data
    assert(packed.resources === Vector(SceneResource(7, "Scene", "coin.scene.json")))
    assert(packed.nodes.find(_.name == "Coin1").get.instance === Some(7))
    assert(packed.nodes.find(_.name == "Player").get.props.toMap.apply("bullet") === Json.obj("res" -> Json.Num(7)))
    // Without them, numbered in the order met, as before.
    assert(loader.pack(root, "level.scene.json").data.resources === Vector(SceneResource(1, "Scene", "coin.scene.json")))
    // A resource that the file does not list comes after the ids it has.
    val other = loader.pack(root, "level.scene.json", Vector(SceneResource(4, "Texture", "a.png"))).data
    assert(other.resources === Vector(SceneResource(5, "Scene", "coin.scene.json")))
  }

  test("a value its property cannot read fails the scene, or is a warning for a lenient loader") {
    val text = scene(s"""{"name": "R", "type": "Node2D"},
      {"name": "P", "type": "$PlayerType", "parent": ".", "props": {"speed": [1, 2], "team": "Purple", "position": [3, 4]}}""")
    assert(errorOf("a.json" -> text)("a.json").getMessage.contains("property 'speed'"))
    val lenient = loaderWith("a.json" -> text)
    lenient.lenientValues = true
    val (loaded, warnings) = lenient.loadScene("a.json").instantiateWithWarnings()
    assert(warnings.flatMap(_.property).toSet === Set("speed", "team"))
    assert(loaded.getNode[Player]("P").position === Vec2(3, 4), "the other values are read")
  }

  test("an index that is not a whole number, negative, or on the root is refused") {
    def nodes(extra: String) = s"""{"format": 1, "nodes": [{"name": "R", "type": "Node"}, $extra]}"""
    def error(text: String): String = intercept[SceneError](SceneData.parse(text)).getMessage
    assert(error(nodes("""{"name": "A", "type": "Node", "parent": ".", "index": -1}""")).contains("index"))
    assert(error(nodes("""{"name": "A", "type": "Node", "parent": ".", "index": 0.5}""")).contains("index"))
    assert(error("""{"format": 1, "nodes": [{"name": "R", "type": "Node", "index": 0}]}""").contains("index"))
    assert(SceneData.parse(nodes("""{"name": "A", "type": "Node", "parent": ".", "index": 3}""")).nodes(1).index.contains(3))
  }
}
