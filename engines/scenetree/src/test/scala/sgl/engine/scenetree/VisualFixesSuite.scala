package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.geometry.Vec2
import sgl.render.Color

/** The fixes of the visual layer after its QA, and what it adds for Godot
  * users: keyboard focus, the other controls, skew, Line2D joints and caps,
  * kinematic bodies.
  */
class VisualFixesSuite extends AnyFunSuite {
  import RecordingPainter._

  private def tree(size: Vec2 = Vec2(400, 300), mode: TreeMode = TreeMode.Run) = new SceneTree(TreeHost.headless(size), mode)

  private def paint(t: SceneTree): RecordingPainter = {
    val painter = new RecordingPainter
    CanvasDrawer.draw(t, painter)
    painter
  }

  private def near(a: Vec2, b: Vec2, eps: Float = 1e-3f): Boolean = math.abs(a.x - b.x) < eps && math.abs(a.y - b.y) < eps

  private def key(t: SceneTree, k: Keys.Key): Unit = {
    t.dispatchInput(InputEvent.Key(k, pressed = true))
    t.dispatchInput(InputEvent.Key(k, pressed = false))
  }

  private def click(t: SceneTree, at: Vec2): Unit = {
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, at))
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, at))
  }

  private def button(at: Vec2, size: Vec2 = Vec2(50, 30)): Button = {
    val b = new Button
    b.position = at
    b.size = size
    b
  }

  private val textures = ResourceLoader.byKind(
    ResourceKinds.Texture -> ((path: String) => Right(Texture2D.placeholder(path, Vec2(16, 16)))),
    ResourceKinds.Audio -> ((path: String) => Right(new AudioStream(path)))
  )
  private val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty, textures)
  private def texture(path: String): Texture2D = textures.load(ResourceKinds.Texture, path).toOption.get.asInstanceOf[Texture2D]

  // ---------------------------------------------------------------------------
  // Layout.

  test("layout runs only when something changed: not per frame, draw or mouse move") {
    val t = tree()
    val box = new VBoxContainer
    box.setAnchorsPreset(LayoutPreset.FullRect)
    t.root.addChild(box)
    val labels = Vector.tabulate(20) { i => val l = new Label; l.text = s"line $i"; box.addChild(l); l }
    t.frame(0.016f)
    CanvasDrawer.draw(t, new RecordingPainter)
    val settled = t.gui.layoutPassCount
    (0 until 10).foreach(_ => t.frame(0.016f))
    CanvasDrawer.draw(t, new RecordingPainter)
    t.dispatchInput(InputEvent.MouseMotion(Vec2(5, 5), Vec2(1, 1)))
    labels(3).text = labels(3).text // the same text changes nothing
    t.frame(0.016f)
    assert(t.gui.layoutPassCount === settled)
    // A longer text: one layout, and the label is as wide as its text.
    labels(3).text = "a much longer line than the others"
    t.frame(0.016f)
    assert(t.gui.layoutPassCount > settled)
    assert(box.getCombinedMinimumSize.x === labels(3).getCombinedMinimumSize.x)
    // A resized viewport lays out again.
    val before = t.gui.layoutPassCount
    val view = new SceneView(null, SceneLoader.inMemory(NodeTypes.builtin, Map.empty), sgl.render.RenderTarget.Screen, Vec2(100, 100))
    val m = new MarginContainer
    m.setAnchorsPreset(LayoutPreset.FullRect)
    view.tree.root.addChild(m)
    view.tree.gui.layout()
    val passes = view.tree.gui.layoutPassCount
    view.resize(200, 200)
    view.tree.gui.layout()
    assert(view.tree.gui.layoutPassCount > passes && m.size === Vec2(200, 200))
    assert(t.gui.layoutPassCount === before)
  }

  test("a wrapping label is as high as its lines in the same layout, without a frame of lag") {
    val t = tree(Vec2(100, 400))
    val box = new VBoxContainer
    box.setAnchorsPreset(LayoutPreset.FullRect)
    box.separation = 0
    t.root.addChild(box)
    val wrapping = new Label
    wrapping.autowrapMode = AutowrapMode.Word
    wrapping.text = "many words that cannot fit on a single line of a hundred pixels"
    val below = new Label
    below.text = "below"
    box.addChild(wrapping)
    box.addChild(below)
    t.gui.layout()
    val lines = wrapping.getLineCount
    assert(lines > 1)
    val lineHeight = sgl.render.Text2D.lineHeight(wrapping.fontSize)
    assert(wrapping.size.y === lines * lineHeight)
    assert(below.position.y === lines * lineHeight)
  }

  test("a label shows its first visible characters, as a typewriter") {
    val t = tree()
    val l = new Label
    l.text = "Hello world"
    t.root.addChild(l)
    l.visibleCharacters = 5
    assert(paint(t).texts.map(_.value) === Vector("Hello"))
    l.visibleRatio = 1f
    assert(paint(t).texts.map(_.value) === Vector("Hello world"))
    assert(l.visibleCharacters === -1)
    l.visibleRatio = 0f
    assert(paint(t).texts.isEmpty)
  }

  // ---------------------------------------------------------------------------
  // Drawing.

  test("clips nest: a child of two clipping controls is drawn in their intersection") {
    val t = tree()
    val outer = new Control
    outer.size = Vec2(100, 100)
    outer.clipContents = true
    val inner = new Control
    inner.position = Vec2(50, 50)
    inner.size = Vec2(100, 100)
    inner.clipContents = true
    val rect = new ColorRect
    rect.size = Vec2(200, 200)
    outer.addChild(inner)
    inner.addChild(rect)
    t.root.addChild(outer)
    val clips = paint(t).calls.collect { case c: Clip => c }
    assert(clips.last === Clip(Vec2(50, 50), Vec2(50, 50)))
  }

  test("a canvas layer under a hidden canvas item still draws; its own visibility hides it") {
    val t = tree()
    val hidden = new Node2D
    hidden.hide()
    t.root.addChild(hidden)
    val layer = new CanvasLayer
    hidden.addChild(layer)
    val rect = new ColorRect
    rect.size = Vec2(10, 10)
    rect.color = Color(0, 1, 0)
    layer.addChild(rect)
    assert(paint(t).rects.exists(_.color == Color(0, 1, 0)))
    layer.hide()
    assert(!paint(t).rects.exists(_.color == Color(0, 1, 0)))
  }

  test("a texture that failed to load is drawn as a magenta checker of the default size") {
    val t = tree()
    val missing = Texture2D.fromHandle(new sgl.render.Texture2D(3), None)
    missing.markMissing()
    val sprite = new Sprite2D
    sprite.texture = Some(missing)
    sprite.centered = false
    t.root.addChild(sprite)
    val quads = paint(t).calls.collect { case q: Quad => q }
    assert(quads.size === 16)
    assert(quads.exists(_.color == CanvasContext.MissingColor))
    assert(sprite.getRect.size === Texture2D.MissingSize)
  }

  test("drawStringBaseline puts the baseline where Godot's draw_string does") {
    val t = tree()
    val item = new Node2D {
      override def draw(): Unit = drawStringBaseline(Vec2(10, 50), "Hi", fontSize = 20f)
    }
    t.root.addChild(item)
    val text = paint(t).texts.head
    assert(math.abs(text.position.y - (50f - CanvasContext.ascent(20f))) < 1e-4f)
    assert(CanvasContext.ascent(20f) > 0f && CanvasContext.ascent(20f) < sgl.render.Text2D.lineHeight(20f))
  }

  test("Line2D: sharp, bevel and round joints, box and round caps, closed, editor bounds") {
    val t = tree()
    val line = new Line2D
    line.points = Vector(Vec2(0, 0), Vec2(40, 0), Vec2(40, 40))
    line.width = 4
    t.root.addChild(line)
    def counts(): (Int, Int) = {
      val calls = paint(t).calls
      (calls.count(_.isInstanceOf[Quad]), calls.count(_.isInstanceOf[Triangle]))
    }
    assert(counts() === ((3, 0)))
    line.jointMode = LineJointMode.Bevel
    assert(counts() === ((2, 1)))
    line.jointMode = LineJointMode.Round
    line.beginCapMode = LineCapMode.Round
    line.endCapMode = LineCapMode.Box
    val (quads, triangles) = counts()
    assert(quads === 2 && triangles > 8)
    // The box cap lengthens the last segment by half the width.
    val last = paint(t).calls.collect { case q: Quad => q }.last
    assert(last.points.exists(p => near(p, Vec2(42, 42)) || near(p, Vec2(38, 42))))
    line.closed = true
    line.jointMode = LineJointMode.Sharp
    // Three segments; the square corner is sharp, the two of 45 degrees go
    // past the sharp limit and are cut.
    assert(counts() === ((4, 2)))
    val bounds = line.editorBounds.get
    assert(bounds.hasPoint(Vec2(-1, -1)) && bounds.hasPoint(Vec2(41, 41)))
  }

  // ---------------------------------------------------------------------------
  // Transforms.

  test("Node2D.skew shears the y axis, round-trips through its transform and is saved") {
    val n = new Node2D
    n.position = Vec2(3, 4)
    n.rotation = 0.3f
    n.scale = Vec2(2, -1.5f)
    n.skew = 0.4f
    val t = n.transform
    val y = t.basis(Vec2(0, 1))
    // The y axis is turned 0.3 + 0.4 from the vertical, and mirrored.
    assert(near(y, Vec2(math.sin(0.7).toFloat * 1.5f, -math.cos(0.7).toFloat * 1.5f)))
    val copy = new Node2D
    copy.transform = t
    assert(math.abs(copy.skew - 0.4f) < 1e-4f && math.abs(copy.rotation - 0.3f) < 1e-4f)
    assert(near(copy.transform.x, t.x) && near(copy.transform.y, t.y))
    val root = new Node
    root.name = "Root"
    root.addChild(n)
    n.owner = Some(root)
    val back = loader.parse(loader.pack(root).write).instantiate().getChild(0).asInstanceOf[Node2D]
    assert(back.skew === 0.4f)
  }

  // ---------------------------------------------------------------------------
  // Cameras and sprites.

  test("camera limits smaller than the view pin it as Godot does: right and top edges") {
    val t = tree(Vec2(100, 100))
    val c = new Camera2D
    c.limitLeft = 0; c.limitTop = 0; c.limitRight = 60; c.limitBottom = 40
    t.root.addChild(c)
    c.position = Vec2(500, 500)
    // The right edge on the right limit, the top edge on the top limit.
    assert(c.getScreenCenterPosition === Vec2(10, 50))
    c.position = Vec2(-500, -500)
    assert(c.getScreenCenterPosition === Vec2(10, 50))
  }

  test("an animated sprite whose animation is set to the one it plays goes on") {
    val t = tree()
    val s = new AnimatedSprite2D
    val frames = Vector.tabulate(4)(i => SpriteFrame(Texture2D.placeholder(s"f$i.png", Vec2(8, 8))))
    s.spriteFrames = Some(SpriteFrames(Vector(SpriteAnimation("walk", fps = 10, frames = frames))))
    t.root.addChild(s)
    s.play("walk")
    var changes = 0
    s.animationChanged.connect(() => changes += 1)
    (0 until 15).foreach { _ =>
      s.play()
      s.animation = "walk" // what the dodge example does every frame
      t.frame(1f / 60f)
    }
    assert(s.frame === 2 && changes === 0)
  }

  // ---------------------------------------------------------------------------
  // Input.

  test("two fingers on one button: only the first one presses it (Godot emulates the mouse with it)") {
    val t = tree()
    val b = button(Vec2(0, 0), Vec2(100, 100))
    t.root.addChild(b)
    var presses = 0
    b.pressed.connect(() => presses += 1)
    t.dispatchInput(InputEvent.Touch(4, pressed = true, Vec2(10, 10)))
    t.dispatchInput(InputEvent.Touch(5, pressed = true, Vec2(20, 20)))
    t.dispatchInput(InputEvent.Touch(5, pressed = false, Vec2(20, 20)))
    assert(presses === 0 && b.isPressing)
    t.dispatchInput(InputEvent.Touch(4, pressed = false, Vec2(10, 10)))
    assert(presses === 1 && !b.isPressing)
  }

  test("releaseAll lets go of what controls hold, without pressing them") {
    val t = tree()
    val b = button(Vec2(0, 0))
    t.root.addChild(b)
    var log = Vector.empty[String]
    b.pressed.connect(() => log :+= "pressed")
    b.buttonUp.connect(() => log :+= "up")
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(10, 10)))
    t.input.releaseAll()
    assert(log === Vector("up") && !b.isPressing)
  }

  test("a suspended view drops input and lets go of what was pressed") {
    val view = new SceneView(null, SceneLoader.inMemory(NodeTypes.builtin, Map.empty), sgl.render.RenderTarget.Screen, Vec2(100, 100))
    view.tree.input.addAction("jump", InputTrigger.Key(Keys.Space))
    view.dispatchInput(InputEvent.Key(Keys.Space, pressed = true))
    assert(view.tree.input.isActionPressed("jump"))
    view.suspended = true
    assert(!view.tree.input.isActionPressed("jump"))
    assert(!view.dispatchInput(InputEvent.Key(Keys.Space, pressed = true)))
    assert(!view.tree.input.isActionPressed("jump"))
  }

  // ---------------------------------------------------------------------------
  // Keyboard focus.

  test("the built-in ui actions are in every input map") {
    val t = tree()
    Seq("ui_accept", "ui_select", "ui_cancel", "ui_focus_next", "ui_focus_prev", "ui_left", "ui_right", "ui_up", "ui_down")
      .foreach(a => assert(t.input.hasAction(a), a))
    assert(t.input.bindings("ui_accept").contains(InputTrigger.Key(Keys.Enter)))
  }

  test("focus: grab, release, signals, Tab and Shift+Tab, arrows, ui_accept, outline, lost when hidden") {
    val t = tree()
    val a = button(Vec2(0, 0))
    val b = button(Vec2(100, 0))
    val c = button(Vec2(0, 100))
    val label = new Label
    Seq(a, b, label, c).foreach(t.root.addChild)
    var log = Vector.empty[String]
    a.focusEntered.connect(() => log :+= "a in")
    a.focusExited.connect(() => log :+= "a out")
    b.focusEntered.connect(() => log :+= "b in")
    a.grabFocus()
    assert(a.hasFocus && t.gui.keyFocused.contains(a))
    label.grabFocus() // a label does not take the focus
    assert(a.hasFocus)
    key(t, Keys.Tab)
    assert(b.hasFocus && log === Vector("a in", "a out", "b in"))
    key(t, Keys.Tab)
    assert(c.hasFocus)
    key(t, Keys.Tab)
    assert(a.hasFocus, "wraps around")
    t.dispatchInput(InputEvent.Key(Keys.LeftShift, pressed = true))
    key(t, Keys.Tab)
    t.dispatchInput(InputEvent.Key(Keys.LeftShift, pressed = false))
    assert(c.hasFocus, "Shift+Tab goes back")
    key(t, Keys.Up)
    assert(a.hasFocus)
    key(t, Keys.Right)
    assert(b.hasFocus)
    var presses = 0
    b.pressed.connect(() => presses += 1)
    key(t, Keys.Enter)
    assert(presses === 1)
    // The outline of the focused button.
    val outline = paint(t).calls.collect { case l: Line if l.color == CanvasDrawer.FocusColor => l }
    assert(outline.size === 4)
    b.hide()
    assert(!b.hasFocus && t.gui.keyFocused.isEmpty)
    b.show()
    b.grabFocus()
    b.releaseFocus()
    assert(!b.hasFocus)
    // A click gives the focus.
    click(t, Vec2(10, 110))
    assert(c.hasFocus)
  }

  test("keys go to the focused control before unhandledInput, and stop there when accepted") {
    val t = tree()
    var unhandled = 0
    t.root.addChild(new Node { override def unhandledInput(event: InputEvent): Unit = unhandled += 1 })
    val b = button(Vec2(0, 0))
    t.root.addChild(b)
    key(t, Keys.Enter)
    assert(unhandled === 2, "nothing has the focus")
    b.grabFocus()
    key(t, Keys.Enter)
    assert(unhandled === 2)
    key(t, Keys.Q)
    assert(unhandled === 4)
  }

  // ---------------------------------------------------------------------------
  // Controls.

  test("LineEdit: typing, caret, selection, Backspace, Delete, Enter, max length, placeholder") {
    val t = tree()
    val e = new LineEdit
    e.size = Vec2(200, 30)
    e.placeholderText = "Your name"
    t.root.addChild(e)
    assert(paint(t).texts.map(_.value) === Vector("Your name"))
    var changes = Vector.empty[String]
    var submitted = Vector.empty[String]
    e.textChanged.connect(changes :+= _)
    e.textSubmitted.connect(submitted :+= _)
    click(t, Vec2(10, 10))
    assert(e.hasFocus)
    t.dispatchInput(InputEvent.Text("abc"))
    assert(e.text === "abc" && e.caretColumn === 3)
    key(t, Keys.Backspace)
    assert(e.text === "ab")
    key(t, Keys.Left)
    t.dispatchInput(InputEvent.Key(Keys.LeftShift, pressed = true))
    key(t, Keys.Left)
    t.dispatchInput(InputEvent.Key(Keys.LeftShift, pressed = false))
    assert(e.getSelectedText === "a")
    t.dispatchInput(InputEvent.Text("X"))
    assert(e.text === "Xb" && e.caretColumn === 1)
    key(t, Keys.Delete)
    assert(e.text === "X")
    // Space types a space and does not press anything.
    key(t, Keys.Space)
    t.dispatchInput(InputEvent.Text(" Y"))
    key(t, Keys.Enter)
    assert(submitted === Vector("X Y"))
    assert(changes === Vector("abc", "ab", "Xb", "X", "X Y"))
    t.dispatchInput(InputEvent.Key(Keys.LeftControl, pressed = true))
    key(t, Keys.A)
    t.dispatchInput(InputEvent.Key(Keys.LeftControl, pressed = false))
    assert(e.getSelectedText === "X Y")
    e.maxLength = 4
    t.dispatchInput(InputEvent.Text("123456"))
    assert(e.text === "1234")
    e.text = "set by code"
    assert(changes.last === "1234", "set_text emits nothing")
    // Clicking near the end puts the caret there.
    click(t, Vec2(199, 10))
    assert(e.caretColumn === e.text.length)
  }

  test("ProgressBar and sliders: bounds, steps, a press, a drag, keys and the wheel") {
    val t = tree()
    val bar = new ProgressBar
    bar.size = Vec2(100, 20)
    t.root.addChild(bar)
    bar.value = 150f
    assert(bar.value === 100f && bar.ratio === 1f)
    bar.value = 33.333f
    assert(paint(t).texts.map(_.value) === Vector("33%"))
    val slider = new HSlider
    slider.position = Vec2(0, 50)
    slider.size = Vec2(116, 16)
    slider.step = 10f
    t.root.addChild(slider)
    var values = Vector.empty[Float]
    slider.valueChanged.connect(values :+= _)
    // Grabber of 16: the track goes from 8 to 108.
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(58, 58)))
    assert(slider.value === 50f)
    t.dispatchInput(InputEvent.MouseMotion(Vec2(200, 58), Vec2(142, 0)))
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(200, 58)))
    assert(slider.value === 100f && slider.hasFocus)
    key(t, Keys.Left)
    assert(slider.value === 90f)
    t.dispatchInput(InputEvent.Scroll(Vec2(0, 1), ScrollUnits.Notches, Vec2(50, 58)))
    assert(slider.value === 80f)
    assert(values === Vector(50f, 100f, 90f, 80f))
  }

  test("CheckBox toggles; TextureButton shows its textures and is pressed") {
    val t = tree()
    val check = new CheckBox
    check.text = "Sound"
    check.position = Vec2(0, 0)
    t.root.addChild(check)
    t.gui.layout()
    var toggles = Vector.empty[Boolean]
    check.toggled.connect(toggles :+= _)
    click(t, Vec2(5, 5))
    click(t, Vec2(5, 5))
    assert(toggles === Vector(true, false))
    val tb = new TextureButton
    tb.textureNormal = Some(texture("n.png"))
    tb.textureHover = Some(texture("h.png"))
    tb.position = Vec2(200, 0)
    t.root.addChild(tb)
    t.gui.layout()
    assert(tb.size === Vec2(16, 16))
    var presses = 0
    tb.pressed.connect(() => presses += 1)
    click(t, Vec2(205, 5))
    assert(presses === 1)
  }

  test("PanelContainer, GridContainer and ScrollContainer place their children") {
    val t = tree()
    val panel = new PanelContainer
    panel.borderWidth = 2
    val inside = new Control
    inside.customMinimumSize = Vec2(20, 10)
    panel.addChild(inside)
    t.root.addChild(panel)
    t.gui.layout()
    assert(panel.size === Vec2(24, 14) && inside.getRect === Rect2(2, 2, 20, 10))

    val grid = new GridContainer
    grid.columns = 2
    grid.position = Vec2(0, 50)
    grid.size = Vec2(100, 60)
    val cells = Vector.fill(4) { val c = new Control; c.customMinimumSize = Vec2(10, 10); c }
    cells(0).sizeFlagsHorizontal = Control.SizeExpandFill
    cells.foreach(grid.addChild)
    t.root.addChild(grid)
    t.gui.layout()
    assert(cells(0).getRect === Rect2(0, 0, 86, 10))
    assert(cells(1).getRect === Rect2(90, 0, 10, 10))
    assert(cells(3).getRect === Rect2(90, 14, 10, 10))
    assert(grid.getCombinedMinimumSize === Vec2(24, 24))

    val scroll = new ScrollContainer
    scroll.position = Vec2(200, 0)
    scroll.size = Vec2(100, 100)
    val column = new VBoxContainer
    column.separation = 0
    Vector.fill(10) { val c = new ColorRect; c.customMinimumSize = Vec2(50, 50); c }.foreach(column.addChild)
    scroll.addChild(column)
    t.root.addChild(scroll)
    t.gui.layout()
    assert(column.size === Vec2(50, 500))
    t.dispatchInput(InputEvent.Scroll(Vec2(0, 1), ScrollUnits.Notches, Vec2(210, 10)))
    t.gui.layout()
    assert(scroll.scrollVertical === 40f && column.position === Vec2(0, -40))
    scroll.scrollVertical = 10000f
    t.gui.layout()
    assert(scroll.scrollVertical === 400f)
    assert(paint(t).calls.contains(Clip(Vec2(200, 0), Vec2(100, 100))))
  }

  test("the new node types go through a scene file and can be picked in the editor") {
    val root = new Node
    root.name = "Root"
    val check = new CheckBox; check.text = "On"; check.checkColor = Color.Black
    val tb = new TextureButton; tb.textureNormal = Some(texture("n.png")); tb.texturePressed = Some(texture("p.png"))
    tb.textureHover = Some(texture("h.png")); tb.textureDisabled = Some(texture("d.png")); tb.textureFocused = Some(texture("f.png"))
    tb.ignoreTextureSize = true; tb.flipH = true; tb.flipV = true
    val edit = new LineEdit; edit.text = "name"; edit.placeholderText = "?"; edit.fontSize = 20; edit.editable = false
    edit.maxLength = 8; edit.secret = true; edit.secretCharacter = "#"; edit.fontColor = Color.Black
    edit.placeholderColor = Color.Black; edit.bgColor = Color.Black; edit.selectionColor = Color.Black; edit.caretColor = Color.Black
    val bar = new ProgressBar; bar.maxValue = 50; bar.value = 20; bar.showPercentage = false; bar.fontSize = 10
    bar.bgColor = Color.Black; bar.fillColor = Color.Black; bar.fontColor = Color.Black
    val slider = new VSlider; slider.minValue = -5; slider.step = 0.5f; slider.value = 2.5f; slider.editable = false
    slider.scrollable = false; slider.trackColor = Color.Black; slider.fillColor = Color.Black; slider.grabberColor = Color.Black
    val hslider = new HSlider; hslider.value = 3
    val panel = new PanelContainer; panel.bgColor = Color.Black; panel.borderColor = Color.White; panel.borderWidth = 3
    val grid = new GridContainer; grid.columns = 3; grid.hSeparation = 1; grid.vSeparation = 2
    val scroll = new ScrollContainer; scroll.horizontalScrollMode = ScrollMode.Disabled; scroll.verticalScrollMode = ScrollMode.AlwaysShow
    scroll.scrollHorizontal = 0; scroll.scrollVertical = 30; scroll.scrollStep = 10
    val wall = new StaticBody2D; wall.collisionLayer = 4
    val player = new CharacterBody2D; player.motionMode = MotionMode.Floating; player.upDirection = Vec2(1, 0)
    player.velocity = Vec2(3, 4); player.floorMaxAngle = 0.5f; player.floorSnapLength = 4; player.maxSlides = 6; player.safeMargin = 0.5f
    val nodes = Vector[Node](check, tb, edit, bar, slider, hslider, panel, grid, scroll, wall, player)
    nodes.foreach { n => root.addChild(n); n.owner = Some(root) }
    val text = loader.pack(root).write
    val copy = loader.parse(text).instantiate()
    nodes.foreach { original =>
      val nodeType = loader.registry.nodeTypeOf(original).get
      assert(nodeType.nodeClass.contains(original.getClass), nodeType.name)
      val back = copy.getNode[Node](original.name)
      nodeType.properties.foreach { p =>
        assert(p.sameValue(original, back), s"${nodeType.name}.${p.name}")
      }
    }
    assert(loader.pack(copy).write === text)
    Seq("CheckBox", "TextureButton", "LineEdit", "ProgressBar", "HSlider", "VSlider", "PanelContainer", "GridContainer",
      "ScrollContainer", "StaticBody2D", "CharacterBody2D").foreach { name =>
      assert(NodeTypes.builtin(name).create().getClass.getSimpleName === name)
    }
    Seq("BaseButton", "Range", "Slider", "PhysicsBody2D").foreach(name => assert(NodeTypes.builtin(name).isAbstract, name))
    // Controls are picked by their rectangle.
    val t = tree(mode = TreeMode.Edit)
    val e = new LineEdit
    t.root.addChild(e)
    t.gui.layout()
    assert(e.editorBounds.exists(_.size === e.size))
  }

  // ---------------------------------------------------------------------------
  // Bodies.

  private def shaped[A <: CollisionObject2D](body: A, shape: Shape2D, at: Vec2): A = {
    body.position = at
    val s = new CollisionShape2D
    s.shape = Some(shape)
    body.addChild(s)
    body
  }

  private class Platformer extends CharacterBody2D {
    var walk = 0f
    var jump = false
    override def physicsProcess(delta: Float): Unit = {
      velocity = Vec2(walk, velocity.y + 980f * delta)
      if(jump && isOnFloor) velocity = Vec2(velocity.x, -400f)
      jump = false
      moveAndSlide()
    }
  }

  test("a character falls on a floor, walks into a wall, slides up along it when jumping, lands again") {
    val t = tree()
    t.root.addChild(shaped(new StaticBody2D, RectangleShape2D(Vec2(2000, 20)), Vec2(0, 300)))
    t.root.addChild(shaped(new StaticBody2D, RectangleShape2D(Vec2(20, 1000)), Vec2(200, 0)))
    val p = shaped(new Platformer, RectangleShape2D(Vec2(20, 20)), Vec2(0, 0))
    t.root.addChild(p)
    (0 until 90).foreach(_ => t.frame(1f / 60f))
    assert(p.isOnFloor && !p.isOnWall, s"${p.position}")
    assert(math.abs(p.position.y - (290f - 10f)) < 0.2f, s"${p.position}")
    assert(p.velocity.y === 0f)
    assert(p.getFloorNormal === Vec2(0, -1))
    p.walk = 200f
    (0 until 90).foreach(_ => t.frame(1f / 60f))
    assert(p.isOnWall && p.isOnFloor, s"${p.position}")
    assert(math.abs(p.position.x - (190f - 10f)) < 0.2f, s"${p.position}")
    assert(p.getWallNormal === Vec2(-1, 0))
    p.jump = true
    (0 until 10).foreach(_ => t.frame(1f / 60f))
    assert(!p.isOnFloor && p.isOnWall && p.position.y < 250f, s"${p.position}")
    assert(math.abs(p.position.x - 180f) < 0.2f, "it slides along the wall")
    (0 until 120).foreach(_ => t.frame(1f / 60f))
    assert(p.isOnFloor && math.abs(p.position.y - 280f) < 0.2f)
    // A ceiling stops a jump.
    t.root.addChild(shaped(new StaticBody2D, RectangleShape2D(Vec2(400, 20)), Vec2(0, 230)))
    p.walk = 0f
    p.jump = true
    (0 until 5).foreach(_ => t.frame(1f / 60f))
    assert(p.isOnCeiling || p.velocity.y >= 0f)
    assert(p.position.y > 240f + 10f - 0.2f, s"${p.position}")
  }

  test("moveAndCollide stops at what is in the mask and says what it hit; layers it ignores") {
    val t = tree()
    val rock = shaped(new StaticBody2D, CircleShape2D(10), Vec2(100, 0))
    t.root.addChild(rock)
    val ghost = shaped(new StaticBody2D, CircleShape2D(10), Vec2(50, 0))
    ghost.collisionLayer = 2
    t.root.addChild(ghost)
    val ball = shaped(new CharacterBody2D, CircleShape2D(10), Vec2(0, 0))
    t.root.addChild(ball)
    val hit = ball.moveAndCollide(Vec2(200, 0))
    assert(hit.exists(_.collider eq rock))
    assert(near(hit.get.normal, Vec2(-1, 0), 1e-2f))
    assert(math.abs(ball.position.x - 80f) < 0.2f, s"${ball.position}")
    assert(hit.get.remainder.x > 100f)
    // Only a test: nothing moves.
    assert(ball.testMove(Vec2(10, 0)))
    assert(math.abs(ball.position.x - 80f) < 0.2f)
    assert(ball.moveAndCollide(Vec2(0, 50)).isEmpty && near(ball.position, Vec2(ball.position.x, 50)))
    // A rotated wall.
    val slope = shaped(new StaticBody2D, RectangleShape2D(Vec2(100, 10)), Vec2(300, 300))
    slope.rotation = (math.Pi / 4).toFloat
    t.root.addChild(slope)
    val falling = shaped(new CharacterBody2D, CircleShape2D(5), Vec2(300, 200))
    t.root.addChild(falling)
    val onSlope = falling.moveAndCollide(Vec2(0, 200))
    assert(onSlope.isDefined)
    val n = onSlope.get.normal
    assert(math.abs(n.x - (-n.y)) < 0.05f || math.abs(n.x + n.y) < 0.05f, s"$n")
  }

  test("areas see bodies: bodyEntered, getOverlappingBodies, bodyExited when the body leaves") {
    val t = tree()
    val zone = shaped(new Area2D, RectangleShape2D(Vec2(100, 100)), Vec2(0, 0))
    t.root.addChild(zone)
    var log = Vector.empty[String]
    zone.bodyEntered.connect(b => log :+= s"in ${b.name}")
    zone.bodyExited.connect(b => log :+= s"out ${b.name}")
    val body = shaped(new CharacterBody2D, CircleShape2D(5), Vec2(500, 0))
    body.name = "Body"
    t.root.addChild(body)
    t.frame(1f / 60f)
    assert(zone.getOverlappingBodies.isEmpty)
    body.position = Vec2(10, 10)
    t.frame(1f / 60f)
    assert(zone.getOverlappingBodies === Vector(body) && zone.overlapsBody(body))
    t.root.removeChild(body)
    assert(log === Vector("in Body", "out Body") && zone.getOverlappingBodies.isEmpty)
    // A body on a layer outside the mask is not seen.
    body.collisionLayer = 2
    t.root.addChild(body)
    t.frame(1f / 60f)
    assert(zone.getOverlappingBodies.isEmpty)
  }

  test("an area that is removed says what it no longer sees, and leaves the others' lists") {
    val t = tree()
    val a = shaped(new Area2D, CircleShape2D(10), Vec2(0, 0))
    val b = shaped(new Area2D, CircleShape2D(10), Vec2(5, 0))
    t.root.addChild(a)
    t.root.addChild(b)
    t.frame(1f / 60f)
    var log = Vector.empty[String]
    a.areaExited.connect(_ => log :+= "a exited")
    b.areaExited.connect(_ => log :+= "b exited")
    t.root.removeChild(b)
    assert(log.sorted === Vector("a exited", "b exited"))
    assert(a.getOverlappingAreas.isEmpty && b.getOverlappingAreas.isEmpty)
  }
}
