package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.MouseButtons
import sgl.geometry.Vec2
import sgl.render.Color

/** QA of the drawing nodes, controls, areas and views (commit 87589b7d),
  * checked against Godot 4's behaviour.
  */
class QaVisualSuite extends AnyFunSuite {
  import RecordingPainter._

  private val Red = Color(1, 0, 0)
  private val Green = Color(0, 1, 0)
  private val Blue = Color(0, 0, 1)

  private def tree(size: Vec2 = Vec2(200, 100), mode: TreeMode = TreeMode.Run) = new SceneTree(TreeHost.headless(size), mode)

  private def paint(t: SceneTree, view: Transform2D = Transform2D.Identity): RecordingPainter = {
    val painter = new RecordingPainter
    CanvasDrawer.draw(t, painter, view)
    painter
  }

  private def near(a: Vec2, b: Vec2, eps: Float = 1e-3f): Boolean = math.abs(a.x - b.x) < eps && math.abs(a.y - b.y) < eps
  private def nearF(a: Float, b: Float, eps: Float = 1e-3f): Boolean = math.abs(a - b) < eps

  private def click(t: SceneTree, at: Vec2): Unit = {
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, at))
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, at))
  }

  private class Square(color: Color, size: Float = 10f) extends Node2D {
    override def draw(): Unit = drawRect(Rect2(0, 0, size, size), color)
  }

  private def gpu(id: Int = 1) = new sgl.render.Texture2D(id)

  // ---------------------------------------------------------------------------
  // Transforms.

  test("global setters under a rotated, mirrored parent round-trip, and lookAt points the x axis") {
    val t = tree()
    val parent = new Node2D
    parent.position = Vec2(10, 20)
    parent.rotation = 0.7f
    parent.scale = Vec2(-2, 2)
    t.root.addChild(parent)
    val child = new Node2D
    child.position = Vec2(3, 4)
    child.rotation = 0.2f
    parent.addChild(child)

    // The child is where the parent's matrix puts it.
    assert(near(child.globalPosition, parent.globalTransform(Vec2(3, 4))))

    child.globalPosition = Vec2(50, 60)
    assert(near(child.globalPosition, Vec2(50, 60)))
    child.globalRotation = 0.3f
    assert(nearF(child.globalRotation, 0.3f), s"${child.globalRotation}")
    assert(near(child.globalPosition, Vec2(50, 60)))
    child.globalScale = Vec2(3, 3)
    assert(near(Vec2(math.abs(child.globalScale.x), math.abs(child.globalScale.y)), Vec2(3, 3)))
    assert(near(child.globalPosition, Vec2(50, 60)))

    child.lookAt(Vec2(150, 60))
    val axis = child.globalTransform.x
    assert(axis.x > 0f && math.abs(axis.y / axis.x) < 1e-3f, s"x axis $axis should point right")

    // toLocal and toGlobal are inverse.
    val p = Vec2(-7, 13)
    assert(near(child.toGlobal(child.toLocal(p)), p, 1e-2f))

    // Reparenting keeps the canvas transform.
    val before = child.globalTransform
    child.reparent(t.root, keepGlobalTransform = true)
    assert(near(child.globalTransform.origin, before.origin))
    assert(near(child.globalTransform.x, before.x) && near(child.globalTransform.y, before.y))
  }

  test("Node2D.transform_= keeps a mirrored matrix (negative scale x)") {
    val n = new Node2D
    val m = Transform2D(Vec2(5, 5), 0.4f, Vec2(-2, 3))
    n.transform = m
    assert(near(n.transform.x, m.x) && near(n.transform.y, m.y) && near(n.transform.origin, m.origin))
  }

  // ---------------------------------------------------------------------------
  // Draw order and visibility.

  test("z index: relative chains, absolute children, clamping, and canvas layers ordered by layer") {
    val t = tree()
    val a = new Square(Red)
    a.zIndex = 3
    val aChild = new Square(Green)
    aChild.zIndex = -5 // 3 - 5 = -2: below b
    a.addChild(aChild)
    val b = new Square(Blue)
    t.root.addChild(a)
    t.root.addChild(b)
    assert(paint(t).rects.map(_.color) === Vector(Green, Blue, Red))
    aChild.zAsRelative = false
    aChild.zIndex = 99999 // clamped to 4096, still on top
    assert(paint(t).rects.map(_.color) === Vector(Blue, Red, Green))

    // A layer of number 0 draws with the main canvas, after it in tree order.
    val zero = new CanvasLayer
    zero.layer = 0
    zero.addChild(new Square(Color.Black))
    t.root.addChild(zero)
    val colors = paint(t).rects.map(_.color)
    assert(colors.contains(Color.Black))

    // A hidden item hides its children whatever their z.
    a.hide()
    assert(paint(t).rects.map(_.color).toSet === Set(Blue, Color.Black))
  }

  test("clipContents clips the drawing of a control and of its children") {
    val t = tree()
    val box = new ColorRect
    box.color = Red
    box.size = Vec2(20, 20)
    box.clipContents = true
    val child = new ColorRect
    child.color = Blue
    child.position = Vec2(10, 10)
    child.size = Vec2(50, 50)
    box.addChild(child)
    t.root.addChild(box)
    val calls = paint(t).calls
    // Godot shows only the part of the child inside the 20x20 box.
    assert(calls.exists(_.isInstanceOf[Clip]), s"no clip in $calls")
  }

  // ---------------------------------------------------------------------------
  // Sprites.

  test("sprites: flips keep the rectangle; editor bounds cover what is drawn under rotated, mirrored parents") {
    val t = tree()
    val parent = new Node2D
    parent.position = Vec2(40, 30)
    parent.rotation = 0.9f
    parent.scale = Vec2(-1.5f, 2f)
    t.root.addChild(parent)
    val sprite = new Sprite2D
    sprite.texture = Some(Texture2D.fromHandle(gpu(), Some(Vec2(40, 20))))
    sprite.centered = false
    sprite.offset = Vec2(5, -3)
    sprite.rotation = -0.4f
    sprite.scale = Vec2(1, -1)
    parent.addChild(sprite)

    val plain = paint(t).images.head
    sprite.flipH = true
    sprite.flipV = true
    val flipped = paint(t).images.head
    assert(plain.points === flipped.points)
    assert(flipped.uv === ((1f, 1f, 0f, 0f)))

    // The editor picks with editorBounds in the item's space.
    val bounds = sprite.editorBounds.get
    val toView = sprite.getGlobalTransformWithCanvas
    val corners = Vector(bounds.position, Vec2(bounds.end.x, bounds.y), bounds.end, Vec2(bounds.x, bounds.end.y)).map(toView(_))
    assert(corners.toSet.forall(c => plain.points.exists(near(_, c, 1e-2f))), s"$corners vs ${plain.points}")
  }

  test("a sprite never samples outside its texture for an out of range frame") {
    val t = tree()
    val sprite = new Sprite2D
    sprite.texture = Some(Texture2D.fromHandle(gpu(), Some(Vec2(40, 40))))
    sprite.hframes = 2
    sprite.vframes = 2
    sprite.frame = 7 // Godot refuses frames outside 0..3
    t.root.addChild(sprite)
    val uv = paint(t).images.headOption.map(_.uv)
    uv.foreach { case (u0, v0, u1, v1) =>
      assert(Seq(u0, v0, u1, v1).forall(v => v >= 0f && v <= 1f), s"uv $uv outside the texture")
    }
  }

  // ---------------------------------------------------------------------------
  // Animated sprites.

  private def frames(n: Int): Vector[SpriteFrame] = Vector.tabulate(n)(i => SpriteFrame(Texture2D.placeholder(s"f$i.png", Vec2(8, 8))))

  private def animated(t: SceneTree): AnimatedSprite2D = {
    val s = new AnimatedSprite2D
    s.spriteFrames = Some(SpriteFrames(Vector(
      SpriteAnimation("run", fps = 10, loop = true, frames = frames(3)),
      SpriteAnimation("attack", fps = 10, loop = false, frames = frames(2)),
      SpriteAnimation("walk", fps = 10, loop = true, frames = frames(4))
    )))
    t.root.addChild(s)
    s
  }

  test("animated sprite timing: frames, loops and frameChanged over many small frames") {
    val t = tree()
    val s = animated(t)
    var changed = 0
    var looped = 0
    s.frameChanged.connect(() => changed += 1)
    s.animationLooped.connect(() => looped += 1)
    s.play("run")
    (0 until 100).foreach(_ => t.frame(1f / 60f))
    // 100/60 s at 10 fps: 16.67 frames.
    assert(changed === 16)
    assert(looped === 5)
    assert(s.frame === 1)
    // Speed scale doubles it.
    s.stop()
    changed = 0
    s.speedScale = 2f
    s.play("run")
    (0 until 31).foreach(_ => t.frame(1f / 60f))
    assert(changed === 10)
  }

  test("play() again after a one-shot animation finished restarts it (Godot 4)") {
    val t = tree()
    val s = animated(t)
    var finished = 0
    s.animationFinished.connect(() => finished += 1)
    s.play("attack")
    (0 until 30).foreach(_ => t.frame(1f / 60f))
    assert(finished === 1 && !s.isPlaying && s.frame === 1)
    // The usual Godot pattern: play the attack again on the next key press.
    s.play("attack")
    t.frame(1f / 60f)
    assert(s.isPlaying, "the attack should play again from its first frame")
    assert(s.frame === 0)
    assert(finished === 1)
  }

  test("setting `animation` goes to the first frame of the new one and emits animationChanged") {
    val t = tree()
    val s = animated(t)
    var changes = 0
    s.animationChanged.connect(() => changes += 1)
    s.play("walk")
    t.frame(0.25f) // frame 2 of walk
    assert(s.frame === 2)
    changes = 0
    s.animation = "run" // what `$AnimatedSprite2D.animation = "run"` does in Godot
    assert(s.frame === 0, "Godot's set_animation resets the frame")
    assert(changes === 1)
  }

  test("a negative speedScale plays backwards (Godot 4)") {
    val t = tree()
    val s = animated(t)
    s.play("walk")
    t.frame(0.25f)
    assert(s.frame === 2)
    s.speedScale = -1f
    t.frame(0.1f)
    assert(s.frame === 1)
  }

  // ---------------------------------------------------------------------------
  // Cameras.

  test("the current camera freed or disabled: the next enabled one takes over") {
    val t = tree(Vec2(100, 100))
    val a = new Camera2D
    a.position = Vec2(1000, 0)
    val b = new Camera2D
    b.position = Vec2(0, 1000)
    t.root.addChild(a)
    t.root.addChild(b)
    b.makeCurrent()
    assert(near(t.canvasTransform(Vec2(0, 1000)), Vec2(50, 50)))
    b.free()
    assert(t.camera2D.contains(a))
    assert(near(t.canvasTransform(Vec2(1000, 0)), Vec2(50, 50)))
    a.enabled = false
    assert(t.canvasTransform === Transform2D.Identity)
  }

  test("camera limits: the view stays inside, and a view larger than the limits is centered on them") {
    val t = tree(Vec2(100, 100))
    val c = new Camera2D
    c.limitLeft = 0; c.limitTop = 0; c.limitRight = 500; c.limitBottom = 300
    t.root.addChild(c)
    c.position = Vec2(-100, -100)
    assert(c.getScreenCenterPosition === Vec2(50, 50))
    c.position = Vec2(1000, 1000)
    assert(c.getScreenCenterPosition === Vec2(450, 250))
    // Zoomed in twice: the view is 50 wide.
    c.zoom = Vec2(2, 2)
    assert(c.getScreenCenterPosition === Vec2(475, 275))
  }

  // ---------------------------------------------------------------------------
  // Views: stretch, camera and canvas layers together.

  test("screen to world with a letterboxed stretch, a zoomed camera and a canvas layer") {
    val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty)
    val view = new SceneView(null, loader, sgl.render.RenderTarget.Screen, Vec2(1000, 500))
    view.stretch = Some(Stretch(Vec2(400, 400), StretchAspect.Keep))
    assert(view.viewportRectOnTarget === Rect2(250, 0, 500, 500))
    val t = view.tree
    val camera = new Camera2D
    camera.position = Vec2(100, 100)
    camera.zoom = Vec2(2, 2)
    t.root.addChild(camera)
    val world = new Node2D
    t.root.addChild(world)

    // Target (525, 250) -> viewport (220, 200) -> world (110, 100).
    view.dispatchInput(InputEvent.MouseMotion(Vec2(525, 250), Vec2(0, 0)))
    assert(near(world.getGlobalMousePosition, Vec2(110, 100)))

    // A button in the world, 10 by 10 at (120, 120): 20 by 20 on the viewport at (240, 240).
    val inWorld = new Button
    inWorld.position = Vec2(120, 120)
    inWorld.size = Vec2(10, 10)
    t.root.addChild(inWorld)
    var worldPresses = 0
    inWorld.pressed.connect(() => worldPresses += 1)
    // Viewport (250, 250) -> target (250 + 312.5, 312.5).
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(562.5f, 312.5f)))
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(562.5f, 312.5f)))
    assert(worldPresses === 1)

    // A button in a canvas layer moved by (10, 10), at (300, 300) in the layer.
    val layer = new CanvasLayer
    layer.offset = Vec2(10, 10)
    t.root.addChild(layer)
    val hud = new Button
    hud.position = Vec2(300, 300)
    hud.size = Vec2(40, 40)
    layer.addChild(hud)
    var hudPresses = 0
    hud.pressed.connect(() => hudPresses += 1)
    // Viewport (320, 320) -> target (650, 400).
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(650, 400)))
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(650, 400)))
    assert(hudPresses === 1)
    assert(near(hud.getLocalMousePosition, Vec2(10, 10)))

    // A click in the bars hits nothing.
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(100, 400)))
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(100, 400)))
    assert(hudPresses === 1 && worldPresses === 1)

    // Resizing to nothing (a minimized window) neither throws nor divides by zero.
    view.resize(0, 0)
    view.dispatchInput(InputEvent.MouseMotion(Vec2(1, 1), Vec2(0, 0)))
    CanvasDrawer.draw(t, new RecordingPainter, view.viewTransform)
  }

  test("a rotated, scaled control is hit where it is drawn") {
    val t = tree(Vec2(400, 400))
    val b = new Button
    b.position = Vec2(100, 100)
    b.size = Vec2(100, 20)
    b.rotation = (math.Pi / 2).toFloat
    b.scale = Vec2(2, 1)
    t.root.addChild(b)
    var presses = 0
    b.pressed.connect(() => presses += 1)
    // Its x axis points down, 2 per unit: the bar goes from (100, 100) to (100, 300), 20 wide to the left.
    click(t, Vec2(95, 250))
    assert(presses === 1)
    click(t, Vec2(150, 110)) // where it would be unrotated
    assert(presses === 1)
  }

  test("a suspended view runs nothing, input callbacks included") {
    val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty)
    val view = new SceneView(null, loader, sgl.render.RenderTarget.Screen, Vec2(100, 100))
    var inputs = 0
    view.tree.root.addChild(new Node { override def input(event: InputEvent): Unit = inputs += 1 })
    val b = new Button
    b.size = Vec2(50, 50)
    view.tree.root.addChild(b)
    var presses = 0
    b.pressed.connect(() => presses += 1)
    view.suspended = true
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(10, 10)))
    view.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(10, 10)))
    // SceneView.suspended says "nothing runs at all": the game reacts to clicks anyway.
    assert(inputs === 0 && presses === 0, s"inputs $inputs presses $presses")
  }

  // ---------------------------------------------------------------------------
  // Controls: layout.

  test("expanding children of a box share all of its length by ratio, as in Godot") {
    val t = tree(Vec2(300, 100))
    val box = new HBoxContainer
    box.separation = 0
    box.size = Vec2(300, 40)
    t.root.addChild(box)
    val a = new Control
    a.customMinimumSize = Vec2(100, 0)
    a.sizeFlagsHorizontal = Control.SizeExpandFill
    val b = new Control
    b.sizeFlagsHorizontal = Control.SizeExpandFill
    box.addChild(a)
    box.addChild(b)
    t.gui.layout()
    // Godot: two expanding buttons with different texts are equally wide.
    assert(a.size.x === 150f && b.size.x === 150f, s"widths ${a.size.x}, ${b.size.x}")
    // A minimum larger than its share is kept, the others share the rest.
    a.customMinimumSize = Vec2(200, 0)
    t.gui.layout()
    assert(a.size.x === 200f && b.size.x === 100f, s"widths ${a.size.x}, ${b.size.x}")
  }

  test("nested containers follow a resize of the viewport in one layout pass") {
    val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty)
    val view = new SceneView(null, loader, sgl.render.RenderTarget.Screen, Vec2(200, 100))
    val t = view.tree
    val margin = new MarginContainer
    margin.setAnchorsPreset(LayoutPreset.FullRect)
    margin.marginLeft = 10; margin.marginRight = 10; margin.marginTop = 5; margin.marginBottom = 5
    t.root.addChild(margin)
    val vbox = new VBoxContainer
    margin.addChild(vbox)
    val row = new HBoxContainer
    row.sizeFlagsVertical = Control.SizeExpandFill
    vbox.addChild(row)
    val left = new Button
    left.text = "L"
    left.sizeFlagsHorizontal = Control.SizeExpandFill
    val right = new Button
    right.text = "R"
    right.sizeFlagsHorizontal = Control.SizeExpandFill
    row.addChild(left)
    row.addChild(right)
    var resized = 0
    row.resized.connect(() => resized += 1)
    t.gui.layout()
    assert(row.size === Vec2(180, 90))
    view.resize(400, 300)
    t.gui.layout()
    assert(row.size === Vec2(380, 290))
    assert(right.getGlobalRect.end.x === 390f)
    assert(resized === 1)
  }

  test("presets with margins place a control at its minimum size against the right edges") {
    val t = tree(Vec2(300, 200))
    val c = new Control
    c.customMinimumSize = Vec2(40, 30)
    t.root.addChild(c)
    c.setAnchorsAndOffsetsPreset(LayoutPreset.BottomRight, margin = 10)
    assert(c.getRect === Rect2(250, 160, 40, 30))
    c.setAnchorsAndOffsetsPreset(LayoutPreset.Center)
    assert(c.getRect === Rect2(130, 85, 40, 30))
    // Growing the minimum keeps it centered (grow both).
    c.customMinimumSize = Vec2(60, 30)
    assert(c.getRect.center === Vec2(150, 100))
  }

  // ---------------------------------------------------------------------------
  // Controls: input.

  test("after the app pauses mid-click (releaseAll), a click on another control reaches it") {
    val t = tree()
    val a = new Button
    a.size = Vec2(50, 50)
    val b = new Button
    b.position = Vec2(100, 0)
    b.size = Vec2(50, 50)
    t.root.addChild(a)
    t.root.addChild(b)
    var bPresses = 0
    b.pressed.connect(() => bPresses += 1)
    // Pressed on A, then the window loses focus: the release never comes.
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(10, 10)))
    t.input.releaseAll() // what SceneTreeApp.pause does
    click(t, Vec2(110, 10))
    assert(bPresses === 1, "the click went to the control pressed before the pause")
  }

  test("a button hidden while held down is not stuck pressed") {
    val t = tree()
    val a = new Button
    a.size = Vec2(50, 50)
    t.root.addChild(a)
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(10, 10)))
    a.hide()
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(10, 10)))
    a.show()
    assert(!a.isPressing, "Godot drops the mouse focus of a control that is hidden")
  }

  test("while the tree is paused, a pausable button does not react; one that always processes does") {
    val t = tree()
    val game = new Button
    game.size = Vec2(50, 50)
    t.root.addChild(game)
    val menu = new CanvasLayer
    menu.processMode = ProcessMode.Always
    t.root.addChild(menu)
    val resume = new Button
    resume.position = Vec2(100, 0)
    resume.size = Vec2(50, 50)
    menu.addChild(resume)
    var gamePresses = 0
    var resumePresses = 0
    game.pressed.connect(() => gamePresses += 1)
    resume.pressed.connect(() => resumePresses += 1)
    t.paused = true
    click(t, Vec2(110, 10))
    assert(resumePresses === 1)
    click(t, Vec2(10, 10))
    assert(gamePresses === 0, "Godot does not call gui_input on a control that cannot process")
  }

  test("press on one button, release on another: neither is pressed, the first gets its button up") {
    val t = tree()
    val a = new Button
    a.size = Vec2(50, 50)
    val b = new Button
    b.position = Vec2(100, 0)
    b.size = Vec2(50, 50)
    t.root.addChild(a)
    t.root.addChild(b)
    var log = Vector.empty[String]
    a.pressed.connect(() => log :+= "a pressed")
    a.buttonUp.connect(() => log :+= "a up")
    b.pressed.connect(() => log :+= "b pressed")
    b.buttonDown.connect(() => log :+= "b down")
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(10, 10)))
    t.dispatchInput(InputEvent.MouseMotion(Vec2(110, 10), Vec2(100, 0)))
    assert(a.drawMode === Button.DrawMode.Normal, "pressed look only while hovered")
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(110, 10)))
    assert(log === Vector("a up"))
    // Two fingers on two buttons: as Godot emulates the mouse with the first
    // finger only, the second one presses nothing.
    t.dispatchInput(InputEvent.Touch(0, pressed = true, Vec2(10, 10)))
    t.dispatchInput(InputEvent.Touch(1, pressed = true, Vec2(110, 10)))
    t.dispatchInput(InputEvent.Touch(1, pressed = false, Vec2(110, 10)))
    t.dispatchInput(InputEvent.Touch(0, pressed = false, Vec2(10, 10)))
    assert(log === Vector("a up", "a up", "a pressed"))
  }

  test("a button freed by its own pressed signal, and a parent chain through an ignoring control") {
    val t = tree()
    val outer = new QaCountingControl
    outer.size = Vec2(100, 100)
    val middle = new Control
    middle.size = Vec2(100, 100)
    middle.mouseFilter = MouseFilter.Ignore
    val inner = new Control
    inner.size = Vec2(100, 100)
    inner.mouseFilter = MouseFilter.Pass
    outer.addChild(middle)
    middle.addChild(inner)
    t.root.addChild(outer)
    click(t, Vec2(5, 5))
    assert(outer.got === 2, "Pass goes on through an Ignore parent to the next control")

    val b = new Button
    b.size = Vec2(20, 20)
    inner.addChild(b)
    b.pressed.connect(() => b.free())
    click(t, Vec2(5, 5))
    assert(b.isFreed)
    click(t, Vec2(5, 5))
    assert(outer.got === 4)
  }

  // ---------------------------------------------------------------------------
  // Areas.

  private def area(shape: Shape2D, at: Vec2): Area2D = {
    val a = new Area2D
    a.position = at
    val s = new CollisionShape2D
    s.shape = Some(shape)
    a.addChild(s)
    a
  }

  private val Step = 1f / 60f

  test("areas: random moves, toggles, removals and frees keep entered and exited paired and exact") {
    val t = tree(Vec2(500, 500))
    val random = new scala.util.Random(42)
    val holder = new Node
    t.root.addChild(holder)
    var all = Vector.tabulate(60) { i =>
      val shape = if(i % 2 == 0) CircleShape2D(5 + random.nextInt(20).toFloat) else RectangleShape2D(Vec2(5 + random.nextInt(30).toFloat, 5 + random.nextInt(30).toFloat))
      val a = area(shape, Vec2(random.nextFloat() * 300, random.nextFloat() * 300))
      a.collisionLayer = 1 << random.nextInt(3)
      a.collisionMask = 1 + random.nextInt(7)
      a
    }
    all.foreach(holder.addChild)
    val balance = scala.collection.mutable.HashMap.empty[(Area2D, Area2D), Int].withDefaultValue(0)
    var problems = Vector.empty[String]
    all.foreach { a =>
      a.areaEntered.connect { b =>
        balance((a, b)) += 1
        if(balance((a, b)) != 1) problems :+= s"entered twice ${a.name} ${b.name}"
        // Sometimes free what was touched, from the signal.
        if(random.nextInt(200) == 0 && !b.isFreed) b.queueFree()
      }
      a.areaExited.connect { b =>
        balance((a, b)) -= 1
        if(balance((a, b)) != 0) problems :+= s"exited without entering ${a.name} ${b.name}"
      }
    }
    def shapeOf(a: Area2D): Option[Shape2D] = a.children.collectFirst { case s: CollisionShape2D if !s.disabled => s.shape }.flatten
    def expected(a: Area2D, b: Area2D): Boolean = (shapeOf(a), shapeOf(b)) match {
      case (Some(sa), Some(sb)) =>
        val pa = a.globalPosition
        val pb = b.globalPosition
        (sa, sb) match {
          case (CircleShape2D(ra), CircleShape2D(rb)) => (pa - pb).norm <= ra + rb
          case (RectangleShape2D(s1), RectangleShape2D(s2)) =>
            math.abs(pa.x - pb.x) <= (s1.x + s2.x) / 2 && math.abs(pa.y - pb.y) <= (s1.y + s2.y) / 2
          case (CircleShape2D(r), RectangleShape2D(s)) => circleRect(pa, r, pb, s)
          case (RectangleShape2D(s), CircleShape2D(r)) => circleRect(pb, r, pa, s)
        }
      case _ => false
    }
    def circleRect(c: Vec2, r: Float, center: Vec2, size: Vec2): Boolean = {
      val dx = (math.abs(c.x - center.x) - size.x / 2).max(0f)
      val dy = (math.abs(c.y - center.y) - size.y / 2).max(0f)
      dx * dx + dy * dy <= r * r
    }
    var mismatches = 0
    (0 until 600).foreach { frame =>
      all.foreach { a =>
        if(!a.isFreed) {
          a.position = a.position + Vec2(random.nextFloat() * 8 - 4, random.nextFloat() * 8 - 4)
          random.nextInt(50) match {
            case 0 => a.monitoring = !a.monitoring
            case 1 => a.monitorable = !a.monitorable
            case 2 => a.children.foreach { case s: CollisionShape2D => s.disabled = !s.disabled; case _ => () }
            case 3 => if(a.getParent != null) holder.removeChild(a) else holder.addChild(a)
            case _ => ()
          }
        }
      }
      t.frame(Step)
      val live = all.filter(a => !a.isFreed && a.isInsideTree)
      live.foreach { a =>
        live.foreach { b =>
          if(a ne b) {
            val want = a.monitoring && b.monitorable && (a.collisionMask & b.collisionLayer) != 0 && expected(a, b)
            if(want != a.overlapsArea(b)) mismatches += 1
            if(balance((a, b)) != (if(a.overlapsArea(b)) 1 else 0)) problems :+= s"frame $frame: balance ${balance((a, b))} for ${a.name} ${b.name}"
          }
        }
      }
      all = all.filterNot(_.isFreed)
    }
    assert(problems.take(5).isEmpty, problems.take(5).mkString("\n"))
    // Toggles made between two steps are seen at the next one: compare after a quiet step.
    assert(mismatches === 0, s"$mismatches overlaps differ from an exact check (toggles land at the next step)")
  }

  test("two zero-size rectangles far apart do not overlap") {
    val t = tree()
    val a = area(RectangleShape2D(Vec2(0, 0)), Vec2(0, 0))
    val b = area(RectangleShape2D(Vec2(0, 0)), Vec2(1000, 1000))
    t.root.addChild(a)
    t.root.addChild(b)
    t.frame(Step)
    assert(!a.overlapsArea(b), "with no separating axis, World2D.separated says they touch")
  }

  test("areas do not report overlaps while the tree is paused (Godot pauses physics)") {
    val t = tree()
    val a = area(CircleShape2D(10), Vec2(0, 0))
    t.root.addChild(a)
    var entered = 0
    a.areaEntered.connect(_ => entered += 1)
    t.paused = true
    t.root.addChild(area(CircleShape2D(10), Vec2(5, 0)))
    (0 until 5).foreach(_ => t.frame(Step))
    assert(entered === 0, "a pausable area got a signal while paused")
    t.paused = false
    t.frame(Step)
    assert(entered === 1)
  }

  test("a freed area is not listed as overlapping after the step it was freed in") {
    val t = tree()
    val a = area(CircleShape2D(10), Vec2(0, 0))
    val b = area(CircleShape2D(10), Vec2(5, 0))
    t.root.addChild(a)
    t.root.addChild(b)
    b.areaEntered.connect(_ => b.free())
    t.frame(Step)
    assert(!a.getOverlappingAreas.exists(_.isFreed), s"${a.getOverlappingAreas} holds a freed area")
  }

  test("perf: 2,000 areas, one physics step in under 50 ms") {
    val t = tree(Vec2(2000, 2000))
    val random = new scala.util.Random(1)
    val areas = Vector.tabulate(2000) { i =>
      area(if(i % 2 == 0) CircleShape2D(8) else RectangleShape2D(Vec2(12, 12)), Vec2(random.nextFloat() * 2000, random.nextFloat() * 2000))
    }
    areas.foreach(t.root.addChild)
    t.frame(Step) // warm up
    val n = 2
    val start = System.nanoTime()
    (0 until n).foreach { _ =>
      areas.foreach(a => a.position = a.position + Vec2(1, 0))
      t.frame(Step)
    }
    val ms = (System.nanoTime() - start) / 1e6 / n
    info(f"2,000 areas: $ms%.1f ms per frame with one physics step")
    // A frame at 60 Hz has 16 ms. Every pair is tested, with allocations per pair.
    assert(ms < 50)
  }

  // ---------------------------------------------------------------------------
  // Controls: performance of layout.

  private def labelColumn(n: Int): SceneTree = {
    val t = tree(Vec2(800, 20000))
    val box = new VBoxContainer
    box.setAnchorsPreset(LayoutPreset.FullRect)
    t.root.addChild(box)
    (0 until n).foreach { i =>
      val l = new Label
      l.text = s"Item number $i of the inventory"
      box.addChild(l)
    }
    t
  }

  private def timeDraw(t: SceneTree): Double = {
    (0 until 2).foreach(_ => CanvasDrawer.draw(t, new RecordingPainter))
    val start = System.nanoTime()
    CanvasDrawer.draw(t, new RecordingPainter)
    (System.nanoTime() - start) / 1e6
  }

  test("perf: a column of 1,000 labels lays out and draws in under 50 ms") {
    val small = timeDraw(labelColumn(100))
    val t = labelColumn(1000)
    (0 until 2).foreach(_ => CanvasDrawer.draw(t, new RecordingPainter))
    val start = System.nanoTime()
    CanvasDrawer.draw(t, new RecordingPainter)
    val drawMs = (System.nanoTime() - start) / 1e6
    val moveStart = System.nanoTime()
    t.dispatchInput(InputEvent.MouseMotion(Vec2(10, 10), Vec2(1, 1)))
    val moveMs = (System.nanoTime() - moveStart) / 1e6
    info(f"100 labels in a VBox: draw $small%.1f ms; 1,000 labels: draw $drawMs%.1f ms, one mouse move $moveMs%.1f ms")
    // Control.getRect recomputes the parent's size and minimum size, which
    // sums every sibling's minimum size (Text2D.width for labels): quadratic.
    assert(drawMs < 50)
  }

  // ---------------------------------------------------------------------------
  // Edit mode.

  test("edit mode: nothing animates, plays, smooths, overlaps or presses") {
    var played = 0
    val fakeAudio = new TreeAudio {
      def play(stream: AudioStream, volume: Float, loop: Boolean): AudioPlayback = { played += 1; AudioPlayback.none }
    }
    val host = new TreeHost {
      def viewportSize: Vec2 = Vec2(100, 100)
      def resources: ResourceLoader = ResourceLoader.none
      override def audio: TreeAudio = fakeAudio
    }
    val t = new SceneTree(host, TreeMode.Edit)
    val s = new AnimatedSprite2D
    s.spriteFrames = Some(SpriteFrames(Vector(SpriteAnimation("run", fps = 10, loop = true, frames = frames(3)))))
    s.animation = "run"
    s.autoplay = "run"
    t.root.addChild(s)
    val explicit = animated(t)
    explicit.play("run")
    val player = new AudioStreamPlayer
    player.stream = Some(new AudioStream("a.wav"))
    player.autoplay = true
    t.root.addChild(player)
    val camera = new Camera2D
    camera.positionSmoothingEnabled = true
    t.root.addChild(camera)
    val a = area(CircleShape2D(10), Vec2(0, 0))
    val b = area(CircleShape2D(10), Vec2(1, 0))
    var entered = 0
    a.areaEntered.connect(_ => entered += 1)
    t.root.addChild(a)
    t.root.addChild(b)
    val timer = new Timer
    timer.autostart = true
    timer.waitTime = 0.01f
    var timeouts = 0
    timer.timeout.connect(() => timeouts += 1)
    t.root.addChild(timer)
    (0 until 30).foreach(_ => t.frame(Step))
    camera.position = Vec2(500, 0)
    t.frame(Step)
    assert(!s.isPlaying, "autoplay starts in the editor")
    assert(s.frame === 0 && s.frameProgress === 0f)
    assert(explicit.frame === 0 && explicit.frameProgress === 0f)
    assert(played === 0)
    assert(entered === 0)
    assert(timeouts === 0)
    // The camera is not followed in the editor, and is not smoothed.
    assert(camera.getScreenCenterPosition === Vec2(500, 0))
  }

  test("editor bounds: every built-in item that draws can be picked where it draws") {
    val t = tree(Vec2(400, 400), TreeMode.Edit)
    val parent = new Node2D
    parent.position = Vec2(100, 100)
    parent.rotation = 0.5f
    parent.scale = Vec2(-1, 1.5f)
    t.root.addChild(parent)
    val polygon = new Polygon2D
    polygon.polygon = Vector(Vec2(0, 0), Vec2(30, 0), Vec2(15, 20))
    polygon.offset = Vec2(4, 4)
    val shape = new CollisionShape2D
    shape.shape = Some(RectangleShape2D(Vec2(10, 30)))
    val sprite = new Sprite2D
    sprite.texture = Some(Texture2D.fromHandle(gpu(), Some(Vec2(16, 8))))
    sprite.offset = Vec2(3, 3)
    sprite.rotation = 0.3f
    val label = new ColorRect
    label.size = Vec2(30, 12)
    label.rotation = -0.4f
    label.pivotOffset = Vec2(15, 6)
    val items = Vector[CanvasItem](polygon, shape, sprite, label)
    items.foreach(parent.addChild)
    items.foreach { item =>
      val painter = new RecordingPainter
      parent.children.foreach { case c: CanvasItem => c.hide(); case _ => () }
      item.show()
      CanvasDrawer.draw(t, painter)
      val points = painter.calls.toVector.flatMap {
        case Triangle(a, b, c, _) => Vector(a, b, c)
        case Quad(ps, _) => ps
        case Line(a, b, _, _) => Vector(a, b)
        case Rect(r, _) => Vector(r.position, r.end)
        case Image(_, ps, _, _) => ps
        case _ => Vector.empty
      }
      assert(points.nonEmpty, s"$item draws nothing")
      val bounds = item.editorBounds
      assert(bounds.isDefined, s"${item.getClass.getSimpleName} has no editor bounds: it cannot be picked")
      val inverse = item.getGlobalTransformWithCanvas.inverse
      points.foreach { p =>
        val local = inverse(p)
        assert(bounds.get.grow(0.01f).hasPoint(local), s"${item.getClass.getSimpleName}: $local outside ${bounds.get}")
      }
    }
  }

  test("a Line2D can be picked in the editor (Godot's Line2D has an edit rect)") {
    val t = tree(Vec2(400, 400), TreeMode.Edit)
    val line = new Line2D
    line.points = Vector(Vec2(0, 0), Vec2(50, 10), Vec2(20, 40))
    line.width = 4
    t.root.addChild(line)
    assert(line.editorBounds.exists(b => b.hasPoint(Vec2(25, 5)) && b.hasPoint(Vec2(20, 39))), s"${line.editorBounds}")
  }
}

/** Counts the pointer events it gets. */
class QaCountingControl extends Control {
  var got = 0
  override def guiInput(event: InputEvent): Unit = got += 1
}
