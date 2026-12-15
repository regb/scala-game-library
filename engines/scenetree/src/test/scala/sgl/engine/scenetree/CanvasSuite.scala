package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.geometry.Vec2
import sgl.render.Color

/** Drawing: order, transforms, colors, visibility, the drawing nodes and
  * the camera, with a painter that records.
  */
class CanvasSuite extends AnyFunSuite {
  import RecordingPainter._

  private val Red = Color(1, 0, 0)
  private val Green = Color(0, 1, 0)
  private val Blue = Color(0, 0, 1)

  /** Draws a filled square of `size` at its origin. */
  private class Square(color: Color, size: Float = 10f) extends Node2D {
    override def draw(): Unit = drawRect(Rect2(0, 0, size, size), color)
  }

  private def tree(size: Vec2 = Vec2(100, 100)) = new SceneTree(TreeHost.headless(size))

  private def paint(t: SceneTree, view: Transform2D = Transform2D.Identity): RecordingPainter = {
    val painter = new RecordingPainter
    CanvasDrawer.draw(t, painter, view)
    painter
  }

  test("tree order, children over parents, then z index, then canvas layers") {
    val t = tree()
    val a = new Square(Red)
    val b = new Square(Green)
    val child = new Square(Blue)
    a.addChild(child)
    t.root.addChild(a)
    t.root.addChild(b)
    assert(paint(t).rects.map(_.color) === Vector(Red, Blue, Green))

    // A higher z goes on top; relative z adds the parent's.
    a.zIndex = 1
    assert(paint(t).rects.map(_.color) === Vector(Green, Red, Blue))
    child.zIndex = -2
    assert(paint(t).rects.map(_.color) === Vector(Blue, Green, Red))
    child.zAsRelative = false
    child.zIndex = 0
    // Same z as b, and before it in tree order.
    assert(paint(t).rects.map(_.color) === Vector(Blue, Green, Red))

    // A canvas layer above everything, one below.
    val hud = new CanvasLayer
    hud.addChild(new Square(Color.White))
    t.root.addChild(hud)
    val below = new CanvasLayer
    below.layer = -1
    below.addChild(new Square(Color.Black))
    t.root.addChild(below)
    assert(paint(t).rects.map(_.color) === Vector(Color.Black, Blue, Green, Red, Color.White))
  }

  test("hidden items hide their children; modulate passes down, self modulate does not") {
    val t = tree()
    val parent = new Square(Color.White)
    val child = new Square(Color.White)
    parent.addChild(child)
    t.root.addChild(parent)
    parent.modulate = Color(1, 0.5f, 1)
    parent.selfModulate = Color(1, 1, 0.5f)
    child.modulate = Color(0.5f, 1, 1)
    assert(paint(t).rects.map(_.color) === Vector(Color(1, 0.5f, 0.5f), Color(0.5f, 0.5f, 1)))

    child.hide()
    assert(paint(t).rects.size === 1)
    child.show()
    parent.hide()
    assert(paint(t).rects.isEmpty)
    assert(!child.isVisibleInTree)

    // A plain node in between starts afresh, as a canvas layer hidden hides.
    parent.show()
    val layer = new CanvasLayer
    layer.addChild(new Square(Color.White))
    t.root.addChild(layer)
    layer.hide()
    assert(paint(t).rects.size === 2)
  }

  test("transforms: position, rotation and scale of the parents, then the view") {
    val t = tree()
    val parent = new Node2D
    parent.position = Vec2(10, 20)
    parent.scale = Vec2(2, 2)
    val square = new Square(Red)
    square.position = Vec2(5, 0)
    parent.addChild(square)
    t.root.addChild(parent)
    assert(paint(t).rects === Vector(Rect(Rect2(20, 20, 20, 20), Red)))
    assert(paint(t, Transform2D.scaling(Vec2(0.5f, 0.5f))).rects === Vector(Rect(Rect2(10, 10, 10, 10), Red)))

    // Rotated by a quarter turn: a quad, turned clockwise on screen.
    parent.scale = Vec2(1, 1)
    square.rotation = (math.Pi / 2).toFloat
    val quad = paint(t).calls.collect { case q: Quad => q }.head
    val expected = Vector(Vec2(15, 20), Vec2(15, 30), Vec2(5, 30), Vec2(5, 20))
    assert(quad.points.zip(expected).forall(close(_, _)), quad.points)

    // A plain node between two Node2D starts a new chain of transforms.
    val holder = new Node
    val inner = new Square(Green)
    inner.position = Vec2(1, 1)
    holder.addChild(inner)
    parent.addChild(holder)
    assert(paint(t).rects.last === Rect(Rect2(1, 1, 10, 10), Green))
  }

  test("drawing helpers draw in the item's space, and only from draw") {
    val t = tree()
    var drawn = false
    val item = new Node2D {
      override def draw(): Unit = {
        drawLine(Vec2(0, 0), Vec2(10, 0), Red, 2f)
        drawCircle(Vec2(0, 0), 5f, Green)
        drawString(Vec2(1, 2), "hi", 10f, Blue)
        drawSetTransform(Vec2(100, 0))
        drawRect(Rect2(0, 0, 1, 1), Color.White, filled = false)
        drawn = true
      }
    }
    item.position = Vec2(10, 10)
    item.scale = Vec2(2, 2)
    t.root.addChild(item)
    val painter = paint(t)
    assert(drawn)
    assert(painter.calls.head === Line(Vec2(10, 10), Vec2(30, 10), 4f, Red))
    assert(painter.calls.collect { case tr: Triangle => tr }.forall(tr => close(tr.a, Vec2(10, 10)) && tr.color == Green))
    assert(painter.texts === Vector(Text("hi", Vec2(12, 14), 20f, Blue)))
    // The outline after the transform: 4 lines from (210, 10).
    val lines = painter.calls.collect { case l: Line => l }.drop(1)
    assert(lines.size === 4)
    assert(lines.head.from === Vec2(210, 10))
    assert(lines.head.thickness === 1f)
    assertThrows[IllegalStateException](item.drawLine(Vec2(0, 0), Vec2(1, 1), Red))
  }

  test("the draw of a game class runs in the editor only for a tool; built-in nodes always draw") {
    val t = new SceneTree(TreeHost.headless(), TreeMode.Edit)
    t.root.addChild(new Square(Red))
    t.root.addChild(new Square(Blue) with Tool)
    val rect = new ColorRect
    rect.size = Vec2(3, 3)
    t.root.addChild(rect)
    assert(paint(t).rects.map(_.color) === Vector(Blue, Color.White))
  }

  test("a sprite draws its frame of its texture, centered, flipped, from a region") {
    val t = tree()
    val gpu = new sgl.render.Texture2D(7)
    val sprite = new Sprite2D
    sprite.texture = Some(Texture2D.fromHandle(gpu, Some(Vec2(40, 20))))
    sprite.position = Vec2(50, 50)
    t.root.addChild(sprite)
    var image = paint(t).images.head
    assert(image.texture eq gpu)
    assert(image.points === Vector(Vec2(30, 40), Vec2(70, 40), Vec2(70, 60), Vec2(30, 60)))
    assert(image.uv === ((0f, 0f, 1f, 1f)))
    assert(sprite.getRect === Rect2(-20, -10, 40, 20))

    sprite.hframes = 2
    sprite.frame = 1
    sprite.flipH = true
    sprite.centered = false
    image = paint(t).images.head
    assert(image.points.head === Vec2(50, 50))
    assert(image.points(2) === Vec2(70, 70))
    assert(image.uv === ((1f, 0f, 0.5f, 1f)))

    sprite.hframes = 1
    sprite.frame = 0
    sprite.flipH = false
    sprite.regionEnabled = true
    sprite.regionRect = Rect2(10, 0, 10, 10)
    image = paint(t).images.head
    assert(image.uv === ((0.25f, 0f, 0.5f, 0.5f)))

    // Nothing until the texture has loaded.
    sprite.texture = Some(Texture2D.fromHandle(gpu, None))
    assert(paint(t).images.isEmpty)
  }

  test("an animated sprite plays, loops, and finishes") {
    val t = tree()
    val textures = Vector.tabulate(3)(i => Texture2D.placeholder(s"f$i.png", Vec2(8, 8)))
    val sprite = new AnimatedSprite2D
    sprite.spriteFrames = Some(SpriteFrames(Vector(
      SpriteAnimation("run", fps = 10, loop = true, frames = textures.map(SpriteFrame(_))),
      SpriteAnimation("die", fps = 10, loop = false, frames = textures.take(2).map(SpriteFrame(_)))
    )))
    sprite.autoplay = "run"
    var finished = 0
    var looped = 0
    sprite.animationFinished.connect(() => finished += 1)
    sprite.animationLooped.connect(() => looped += 1)
    t.root.addChild(sprite)
    assert(sprite.isPlaying && sprite.animation === "run")
    t.frame(0.15f)
    assert(sprite.frame === 1)
    t.frame(0.2f)
    assert(sprite.frame === 0)
    assert(looped === 1)
    sprite.play("die")
    t.frame(0.5f)
    assert(sprite.frame === 1)
    assert(!sprite.isPlaying)
    assert(finished === 1)
    assert(sprite.editorBounds === Some(Rect2(-4, -4, 8, 8)))
  }

  test("the camera: current one, zoom, offset, limits, smoothing") {
    val t = tree(Vec2(100, 50))
    assert(t.canvasTransform === Transform2D.Identity)
    val first = new Camera2D
    first.position = Vec2(200, 100)
    val second = new Camera2D
    t.root.addChild(first)
    t.root.addChild(second)
    assert(t.camera2D.contains(first))
    assert(t.canvasTransform(Vec2(200, 100)) === Vec2(50, 25))
    second.makeCurrent()
    assert(second.isCurrent && !first.isCurrent)
    second.enabled = false
    assert(t.camera2D.contains(first))

    first.zoom = Vec2(2, 2)
    first.offset = Vec2(10, 0)
    // The center is (210, 100); a point 5 to its right is 10 pixels right.
    assert(t.canvasTransform(Vec2(215, 100)) === Vec2(60, 25))

    first.zoom = Vec2(1, 1)
    first.offset = Vec2(0, 0)
    first.limitRight = 220
    assert(first.getScreenCenterPosition === Vec2(170, 100))
    first.limitRight = 10000000

    first.anchorMode = AnchorMode.FixedTopLeft
    assert(t.canvasTransform(Vec2(200, 100)) === Vec2(0, 0))
    first.anchorMode = AnchorMode.DragCenter

    first.positionSmoothingEnabled = true
    first.positionSmoothingSpeed = 5f
    t.frame(0.01f)
    first.position = Vec2(300, 100)
    t.frame(0.1f)
    // Half way in one step of 0.1 s at speed 5.
    assert(math.abs(first.getScreenCenterPosition.x - 250f) < 0.01f)

    // The world is drawn through it; a canvas layer is not.
    first.positionSmoothingEnabled = false
    first.position = Vec2(0, 0)
    t.frame(0.01f)
    val square = new Square(Red, 2)
    t.root.addChild(square)
    val layer = new CanvasLayer
    layer.addChild(new Square(Blue, 2))
    t.root.addChild(layer)
    assert(paint(t).rects === Vector(Rect(Rect2(50, 25, 2, 2), Red), Rect(Rect2(0, 0, 2, 2), Blue)))
    // The mouse in the canvas.
    t.dispatchInput(InputEvent.MouseMotion(Vec2(60, 25), Vec2(0, 0)))
    assert(square.getGlobalMousePosition === Vec2(10, 0))
    assert(layer.getChild(0).asInstanceOf[CanvasItem].getGlobalMousePosition === Vec2(60, 25))

    // A host's view replaces the camera, as the editor's viewport does.
    t.canvasTransformOverride = Some(Transform2D.translation(Vec2(5, 5)))
    assert(paint(t).rects.head === Rect(Rect2(5, 5, 2, 2), Red))
  }

  test("polygons are triangulated, convex or not; lines follow their points") {
    val t = tree()
    val polygon = new Polygon2D
    polygon.polygon = Vector(Vec2(0, 0), Vec2(10, 0), Vec2(10, 10), Vec2(5, 5), Vec2(0, 10))
    polygon.color = Green
    t.root.addChild(polygon)
    val line = new Line2D
    line.points = Vector(Vec2(0, 0), Vec2(1, 0), Vec2(1, 1))
    line.width = 3
    t.root.addChild(line)
    val painter = paint(t)
    assert(painter.calls.collect { case tr: Triangle => tr }.size === 3)
    // Two segments of width 3, and the sharp joint between them.
    val quads = painter.calls.collect { case q: Quad => q }
    assert(quads.size === 3)
    assert(quads.take(2).map(q => (q.points(0) - q.points(3)).norm) === Vector(3f, 3f))
    assert(Geometry2D.triangulatePolygon(Vector(Vec2(0, 0), Vec2(1, 1))).isEmpty)
  }

  test("a stretched view maps the viewport to its target, and events back") {
    val loader = SceneLoader.inMemory(NodeTypes.builtin, Map.empty)
    val view = new SceneView(null, loader, sgl.render.RenderTarget.Screen, Vec2(200, 100))
    view.stretch = Some(Stretch(Vec2(100, 100), StretchAspect.Keep))
    assert(view.viewportSize === Vec2(100, 100))
    assert(view.viewTransform(Vec2(0, 0)) === Vec2(50, 0))
    assert(view.viewTransform(Vec2(100, 100)) === Vec2(150, 100))
    view.stretch = Some(Stretch(Vec2(100, 100), StretchAspect.Expand))
    assert(view.viewportSize === Vec2(200, 100))
    view.resize(400, 400)
    assert(view.viewportSize === Vec2(100, 100))
    assert(view.viewTransform(Vec2(10, 10)) === Vec2(40, 40))
    view.dispatchInput(InputEvent.MouseMotion(Vec2(40, 80), Vec2(4, 4)))
    assert(view.tree.input.mousePosition === Vec2(10, 20))
    view.stretch = None
    assert(view.viewportSize === Vec2(400, 400))
  }
}
