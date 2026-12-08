package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.geometry.Vec2
import sgl.render.Color

/** Every property of the drawing, interface, area and sound nodes goes
  * through a scene file and comes back the same.
  */
class Nodes2DCodecSuite extends AnyFunSuite {

  private val textures = ResourceLoader.byKind(
    ResourceKinds.Texture -> ((path: String) => Right(Texture2D.placeholder(path, Vec2(16, 16)))),
    ResourceKinds.Audio -> ((path: String) => Right(new AudioStream(path)))
  )
  private val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty, textures)
  private def texture(path: String): Texture2D = textures.load(ResourceKinds.Texture, path).toOption.get.asInstanceOf[Texture2D]

  private val Pink = Color(1f, 0.5f, 0.25f, 0.75f)

  // One node of each type, with every property of its own class away from
  // its default.
  private def nodes: Vector[Node] = {
    val layer = new CanvasLayer
    layer.layer = 3; layer.visible = false; layer.offset = Vec2(1, 2); layer.rotation = 0.5f; layer.scale = Vec2(2, 3)
    layer.followViewportEnabled = true

    val sprite = new Sprite2D
    sprite.texture = Some(texture("a.png")); sprite.centered = false; sprite.offset = Vec2(3, 4); sprite.flipH = true
    sprite.flipV = true; sprite.hframes = 2; sprite.vframes = 3; sprite.frame = 4; sprite.regionEnabled = true
    sprite.regionRect = Rect2(1, 2, 3, 4)
    sprite.modulate = Pink; sprite.selfModulate = Color(0.5f, 0.5f, 0.5f); sprite.zIndex = 2; sprite.visible = false

    val animated = new AnimatedSprite2D
    animated.spriteFrames = Some(SpriteFrames(Vector(
      SpriteAnimation("walk", 8f, loop = true, Vector(SpriteFrame(texture("a.png")), SpriteFrame(texture("b.png"), Some(Rect2(0, 0, 8, 8)), 2f))),
      SpriteAnimation("die", 3.5f, loop = false, Vector.empty)
    )))
    animated.animation = "walk"; animated.autoplay = "walk"; animated.frame = 1; animated.frameProgress = 0.5f
    animated.speedScale = 2f; animated.centered = false; animated.offset = Vec2(1, 1); animated.flipH = true; animated.flipV = true

    val camera = new Camera2D
    camera.offset = Vec2(5, 6); camera.anchorMode = AnchorMode.FixedTopLeft; camera.enabled = false; camera.zoom = Vec2(2, 2)
    camera.limitLeft = -10; camera.limitTop = -20; camera.limitRight = 30; camera.limitBottom = 40
    camera.positionSmoothingEnabled = true; camera.positionSmoothingSpeed = 9f

    val polygon = new Polygon2D
    polygon.polygon = Vector(Vec2(0, 0), Vec2(1, 0), Vec2(0, 1)); polygon.color = Pink; polygon.offset = Vec2(2, 2)

    val line = new Line2D
    line.points = Vector(Vec2(0, 0), Vec2(5, 5)); line.closed = true; line.width = 2.5f; line.defaultColor = Pink
    line.jointMode = LineJointMode.Round; line.beginCapMode = LineCapMode.Box; line.endCapMode = LineCapMode.Round
    line.sharpLimit = 3f; line.roundPrecision = 4

    val control = new Control
    control.anchorLeft = 0.1f; control.anchorTop = 0.2f; control.anchorRight = 0.3f; control.anchorBottom = 0.4f
    control.offsetLeft = 1; control.offsetTop = 2; control.offsetRight = 300; control.offsetBottom = 400
    control.growHorizontal = GrowDirection.Both; control.growVertical = GrowDirection.Begin
    control.rotation = 0.25f; control.scale = Vec2(2, 2); control.pivotOffset = Vec2(3, 3)
    control.customMinimumSize = Vec2(7, 8); control.clipContents = true; control.mouseFilter = MouseFilter.Ignore
    control.focusMode = FocusMode.All
    control.sizeFlagsHorizontal = Control.SizeExpandFill; control.sizeFlagsVertical = Control.SizeShrinkEnd
    control.sizeFlagsStretchRatio = 2f; control.modulate = Pink; control.selfModulate = Color.Black

    val colorRect = new ColorRect
    colorRect.color = Pink

    val panel = new Panel
    panel.bgColor = Pink; panel.borderColor = Color.Black; panel.borderWidth = 2

    val label = new Label
    label.text = "two\nlines"; label.fontSize = 30; label.fontColor = Pink
    label.horizontalAlignment = HorizontalAlignment.Right; label.verticalAlignment = VerticalAlignment.Bottom
    label.autowrapMode = AutowrapMode.Word; label.uppercase = true; label.clipText = true
    label.visibleCharacters = 3

    val textureRect = new TextureRect
    textureRect.texture = Some(texture("c.png")); textureRect.stretchMode = StretchMode.KeepAspectCovered
    textureRect.ignoreTextureSize = true; textureRect.flipH = true; textureRect.flipV = true

    val button = new Button
    button.text = "Go"; button.icon = Some(texture("icon.png")); button.fontSize = 20; button.disabled = true
    button.toggleMode = true; button.buttonPressed = true; button.actionMode = ActionMode.ButtonPress; button.flat = true
    button.alignment = HorizontalAlignment.Left; button.fontColor = Pink; button.normalColor = Pink
    button.hoverColor = Color.Black; button.pressedColor = Color.White; button.disabledColor = Color.Transparent

    val vbox = new VBoxContainer
    vbox.separation = 9; vbox.alignment = AlignmentMode.Center
    val hbox = new HBoxContainer
    hbox.separation = 1; hbox.alignment = AlignmentMode.End
    val center = new CenterContainer
    center.mouseFilter = MouseFilter.Stop
    val margin = new MarginContainer
    margin.marginLeft = 1; margin.marginTop = 2; margin.marginRight = 3; margin.marginBottom = 4

    val area = new Area2D
    area.monitoring = false; area.monitorable = false; area.collisionLayer = 5; area.collisionMask = 6
    val circle = new CollisionShape2D
    circle.shape = Some(CircleShape2D(12.5f)); circle.disabled = true; circle.debugColor = Pink
    val rect = new CollisionShape2D
    rect.shape = Some(RectangleShape2D(Vec2(3, 4))); rect.disabled = true; rect.debugColor = Color.Black

    val player = new AudioStreamPlayer
    player.stream = Some(new AudioStream("sounds/hit.wav")); player.volumeDb = -6; player.autoplay = true; player.loop = true

    Vector(layer, sprite, animated, camera, polygon, line, control, colorRect, panel, label, textureRect, button,
      vbox, hbox, center, margin, area, circle, rect, player)
  }

  test("every property of every new node type goes through a scene file") {
    val root = new Node
    root.name = "Root"
    val originals = nodes
    originals.foreach { n =>
      root.addChild(n)
      n.owner = Some(root)
    }
    val text = loader.pack(root).write
    val copy = loader.parse(text).instantiate()
    originals.foreach { original =>
      val nodeType = loader.registry.nodeTypeOf(original).get
      val back = copy.getNode[Node](original.name)
      assert(loader.registry.nodeTypeOf(back).get eq nodeType)
      nodeType.properties.foreach { property =>
        assert(property.sameValue(original, back), s"${nodeType.name}.${property.name}: ${property.encode(original, EncodeContext.standalone)} became ${property.encode(back, EncodeContext.standalone)}")
      }
      // Every property of the node's own class was written.
      nodeType.ownProperties.foreach { property =>
        assert(!nodeType.isDefault(original, property), s"${nodeType.name}.${property.name} is at its default in the test")
      }
    }
    // Written again, the same text.
    assert(loader.pack(copy).write === text)
    // Textures are references to the resources of the file.
    assert(text.contains("\"type\": \"Texture\", \"path\": \"a.png\""))
    assert(text.contains("\"spriteFrames\": {\"animations\": [{\"name\": \"walk\", \"fps\": 8, \"loop\": true, \"frames\": [{\"res\": "))
  }

  test("every concrete built-in node type is registered and can be created") {
    val names = NodeTypes.builtin.names
    Seq("CanvasLayer", "Sprite2D", "AnimatedSprite2D", "Camera2D", "Polygon2D", "Line2D", "Control", "ColorRect", "Panel",
      "Label", "TextureRect", "Button", "VBoxContainer", "HBoxContainer", "CenterContainer", "MarginContainer", "Area2D",
      "CollisionShape2D", "AudioStreamPlayer").foreach { name =>
      assert(names.contains(name), name)
      assert(NodeTypes.builtin(name).create().getClass.getSimpleName === name)
    }
    assert(NodeTypes.builtin("Container").isAbstract)
  }

  test("colors are written as four numbers and read from hex too") {
    val codec = PropertyCodec[Color]
    assert(codec.kind === PropertyKind.Color)
    assert(codec.encode(Color(1f, 0.5f, 0.25f, 1f), EncodeContext.standalone).write === "[1, 0.5, 0.25, 1]")
    val decode = DecodeContext.standalone(ResourceLoader.none)
    assert(codec.decode(Json.parse("[0.1, 0.2, 0.3]"), decode) === Right(Color(0.1f, 0.2f, 0.3f, 1f)))
    assert(codec.decode(Json.Str("#ff0000"), decode) === Right(Color(1f, 0f, 0f, 1f)))
    assert(codec.decode(Json.Str("#00ff0080"), decode).map(_.alpha) === Right(128 / 255f))
    assert(codec.decode(Json.Str("red"), decode).isLeft)
    assert(ColorNames.toHex(Color(1f, 0f, 0f, 1f)) === "#ff0000ff")
  }

  test("shapes and sprite frames say what is wrong with them") {
    val decode = DecodeContext.standalone(textures)
    assert(PropertyCodec[Shape2D].decode(Json.parse("""{"type": "Triangle"}"""), decode).isLeft)
    assert(PropertyCodec[Shape2D].decode(Json.parse("""{"type": "CircleShape2D"}"""), decode) === Right(CircleShape2D()))
    assert(PropertyCodec[SpriteFrames].decode(Json.parse("""{"animations": [{"fps": 3}]}"""), decode).isLeft)
    val frames = PropertyCodec[SpriteFrames].decode(Json.parse(
      """{"animations": [{"name": "a", "frames": [{"type": "Texture", "path": "x.png"}]}]}"""), decode)
    assert(frames.map(_.animations.head) === Right(SpriteAnimation("a", 5f, loop = true, Vector(SpriteFrame(texture("x.png"))))))
  }

  test("a scene with an unknown resource kind for a texture fails with the file and the property") {
    val bad = SceneLoader.inMemory(NodeTypes.builtin, Map(
      "s.json" -> """{"format": 1, "resources": [{"id": 1, "type": "Scene", "path": "x"}], "nodes": [
                    |{"name": "S", "type": "Sprite2D", "props": {"texture": {"res": 1}}}]}""".stripMargin
    ), textures)
    val error = intercept[SceneError](bad.loadScene("s.json").instantiate())
    assert(error.property.contains("texture"))
  }

  test("an audio player plays through the host, and stops when it leaves") {
    var log = Vector.empty[String]
    val fakeAudio = new TreeAudio {
      def play(stream: AudioStream, volume: Float, loop: Boolean): AudioPlayback = {
        log :+= s"play ${stream.resourcePath} ${math.round(volume * 100)} $loop"
        new AudioPlayback { def stop(): Unit = log :+= "stop" }
      }
    }
    val host = new TreeHost {
      def viewportSize: Vec2 = Vec2(10, 10)
      def resources: ResourceLoader = ResourceLoader.none
      override def audio: TreeAudio = fakeAudio
    }
    val t = new SceneTree(host)
    val player = new AudioStreamPlayer
    player.stream = Some(new AudioStream("s.wav"))
    player.volumeDb = -6
    player.autoplay = true
    t.root.addChild(player)
    assert(player.playing)
    player.play()
    t.root.removeChild(player)
    assert(!player.playing)
    assert(log === Vector("play s.wav 50 false", "stop", "play s.wav 50 false", "stop"))
  }
}
