package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2
import sgl.render.Text2D

/** Controls: anchors and offsets, minimum sizes, containers, and the GUI
  * phase of input.
  */
class ControlSuite extends AnyFunSuite {

  private def tree(size: Vec2 = Vec2(200, 100)) = new SceneTree(TreeHost.headless(size))

  private def control(min: Vec2 = Vec2(0, 0)): Control = {
    val c = new Control
    c.customMinimumSize = min
    c
  }

  test("anchors and offsets place a control in its parent's rectangle") {
    val t = tree()
    val panel = new Panel
    panel.setAnchorsPreset(LayoutPreset.FullRect)
    t.root.addChild(panel)
    panel.offsetLeft = 10
    panel.offsetRight = -10
    assert(panel.getRect === Rect2(10, 0, 180, 100))

    val child = control()
    child.anchorLeft = 0.5f; child.anchorRight = 0.5f; child.anchorTop = 1f; child.anchorBottom = 1f
    child.offsetLeft = -20; child.offsetRight = 20; child.offsetTop = -30; child.offsetBottom = -10
    panel.addChild(child)
    assert(child.getRect === Rect2(70, 70, 40, 20))
    assert(child.globalTransform.origin === Vec2(80, 70))

    // Moving and resizing go through the offsets.
    child.position = Vec2(0, 0)
    assert(child.getRect === Rect2(0, 0, 40, 20))
    assert(child.offsetLeft === -90f)
    child.size = Vec2(50, 25)
    assert(child.getRect === Rect2(0, 0, 50, 25))

    // The minimum size wins, growing as the grow direction says.
    child.customMinimumSize = Vec2(60, 0)
    assert(child.size === Vec2(60, 25))
    child.growHorizontal = GrowDirection.Begin
    assert(child.getRect === Rect2(-10, 0, 60, 25))
    child.growHorizontal = GrowDirection.Both
    assert(child.getRect === Rect2(-5, 0, 60, 25))

    // Under a Node2D, there is no rectangle to anchor to: offsets are positions.
    val holder = new Node2D
    t.root.addChild(holder)
    val label = new Label
    label.setAnchorsPreset(LayoutPreset.FullRect)
    label.offsetRight = 30
    holder.addChild(label)
    assert(label.getRect.width === 30f.max(label.getCombinedMinimumSize.x))
  }

  test("presets put a control at its minimum size where they say") {
    val t = tree()
    val c = control(Vec2(40, 20))
    t.root.addChild(c)
    c.setAnchorsAndOffsetsPreset(LayoutPreset.Center)
    assert(c.getRect === Rect2(80, 40, 40, 20))
    c.setAnchorsAndOffsetsPreset(LayoutPreset.BottomRight, margin = 5)
    assert(c.getRect === Rect2(155, 75, 40, 20))
    c.setAnchorsAndOffsetsPreset(LayoutPreset.TopWide)
    assert(c.getRect === Rect2(0, 0, 200, 20))
  }

  test("boxes, center and margin containers place their children") {
    val t = tree()
    val box = new VBoxContainer
    box.separation = 5
    box.setAnchorsPreset(LayoutPreset.FullRect)
    t.root.addChild(box)
    val a = control(Vec2(30, 10))
    val b = control(Vec2(20, 20))
    b.sizeFlagsVertical = Control.SizeExpandFill
    b.sizeFlagsHorizontal = Control.SizeShrinkCenter
    val c = control(Vec2(10, 10))
    Seq(a, b, c).foreach(box.addChild)
    assert(box.getCombinedMinimumSize === Vec2(30, 50))
    t.frame(0.01f)
    assert(a.getRect === Rect2(0, 0, 200, 10))
    assert(b.getRect === Rect2(90, 15, 20, 70))
    assert(c.getRect === Rect2(0, 90, 200, 10))
    // A hidden child takes no room.
    b.hide()
    t.frame(0.01f)
    assert(c.getRect === Rect2(0, 15, 200, 10))

    val row = new HBoxContainer
    row.alignment = AlignmentMode.End
    row.separation = 0
    row.size = Vec2(100, 30)
    t.root.addChild(row)
    val d = control(Vec2(10, 5))
    d.sizeFlagsVertical = Control.SizeShrinkEnd
    row.addChild(d)
    t.frame(0.01f)
    assert(d.getRect === Rect2(90, 25, 10, 5))

    val center = new CenterContainer
    center.size = Vec2(100, 100)
    t.root.addChild(center)
    val e = control(Vec2(20, 10))
    center.addChild(e)
    val margin = new MarginContainer
    margin.marginLeft = 4; margin.marginTop = 2; margin.marginRight = 4; margin.marginBottom = 2
    margin.size = Vec2(50, 50)
    t.root.addChild(margin)
    val f = control()
    margin.addChild(f)
    t.gui.layout()
    assert(e.getRect === Rect2(40, 45, 20, 10))
    assert(f.getRect === Rect2(4, 2, 42, 46))
    assert(margin.getCombinedMinimumSize === Vec2(8, 4))
  }

  test("labels measure, wrap and align their text") {
    val t = tree()
    val label = new Label
    label.text = "one two three four"
    label.fontSize = 10
    t.root.addChild(label)
    val width = Text2D.width("one two three four", 10)
    assert(label.getMinimumSize === Vec2(width, Text2D.lineHeight(10)))
    label.autowrapMode = AutowrapMode.Word
    label.size = Vec2(width / 2, 0)
    val painter = new RecordingPainter
    CanvasDrawer.draw(t, painter)
    assert(painter.texts.size >= 2)
    label.autowrapMode = AutowrapMode.Off
    label.horizontalAlignment = HorizontalAlignment.Right
    label.size = Vec2(width + 20, 30)
    val right = new RecordingPainter
    CanvasDrawer.draw(t, right)
    assert(math.abs(right.texts.head.position.x - 20f) < 0.01f)
  }

  test("a button is pressed by a click or a touch, on release over it") {
    val t = tree()
    val button = new Button
    button.text = "Go"
    button.size = Vec2(40, 20)
    button.position = Vec2(10, 10)
    t.root.addChild(button)
    var pressed = 0
    var downs = 0
    button.pressed.connect(() => pressed += 1)
    button.buttonDown.connect(() => downs += 1)

    def mouse(down: Boolean, at: Vec2) = t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, down, at))
    mouse(true, Vec2(20, 15))
    assert(t.isInputHandled)
    assert(button.isPressing && downs === 1 && pressed === 0)
    mouse(false, Vec2(20, 15))
    assert(pressed === 1)
    // Released away from it: not pressed, but the release still goes to it.
    mouse(true, Vec2(20, 15))
    mouse(false, Vec2(150, 80))
    assert(pressed === 1 && !button.isPressing)
    // Touch.
    t.dispatchInput(InputEvent.Touch(0, pressed = true, Vec2(45, 25)))
    t.dispatchInput(InputEvent.Touch(0, pressed = false, Vec2(45, 25)))
    assert(pressed === 2)
    // Disabled.
    button.disabled = true
    mouse(true, Vec2(20, 15))
    mouse(false, Vec2(20, 15))
    assert(pressed === 2)
    button.disabled = false
    // Toggle.
    var toggles = Vector.empty[Boolean]
    button.toggleMode = true
    button.toggled.connect(v => toggles :+= v)
    mouse(true, Vec2(20, 15)); mouse(false, Vec2(20, 15))
    mouse(true, Vec2(20, 15)); mouse(false, Vec2(20, 15))
    assert(toggles === Vector(true, false))
    assert(button.drawMode === Button.DrawMode.Normal)
  }

  test("input goes to input(), then to the control under the pointer, then to unhandledInput") {
    val t = tree()
    var seen = Vector.empty[String]
    val listener = new Node {
      override def input(event: InputEvent): Unit = seen :+= "input"
      override def unhandledInput(event: InputEvent): Unit = seen :+= "unhandled"
    }
    t.root.addChild(listener)
    val parent = new Control {
      override def guiInput(event: InputEvent): Unit = seen :+= "parent"
    }
    parent.size = Vec2(100, 100)
    val child = new Control {
      override def guiInput(event: InputEvent): Unit = event match {
        case InputEvent.MouseButton(_, _, at) => seen :+= s"child at $at"
        case _ => seen :+= "child"
      }
    }
    child.position = Vec2(10, 10)
    child.size = Vec2(20, 20)
    parent.addChild(child)
    t.root.addChild(parent)
    val click = InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(15, 15))
    val release = click.copy(pressed = false)

    // Stop: the child's, in its coordinates, and nothing after.
    t.dispatchInput(click)
    t.dispatchInput(release)
    assert(seen === Vector("input", "child at Vec2(5.0,5.0)", "input", "child at Vec2(5.0,5.0)"))

    // Pass: on to the parent, which stops.
    seen = Vector.empty
    child.mouseFilter = MouseFilter.Pass
    t.dispatchInput(click)
    assert(seen === Vector("input", "child at Vec2(5.0,5.0)", "parent"))

    // Ignore everywhere: unhandled.
    seen = Vector.empty
    child.mouseFilter = MouseFilter.Ignore
    parent.mouseFilter = MouseFilter.Ignore
    t.dispatchInput(click)
    t.dispatchInput(release)
    assert(seen === Vector("input", "unhandled", "input", "unhandled"))

    // Keys go to no control.
    seen = Vector.empty
    parent.mouseFilter = MouseFilter.Stop
    t.dispatchInput(InputEvent.Key(Keys.A, pressed = true))
    assert(seen === Vector("input", "unhandled"))

    // A hidden control is not under the pointer; the topmost is.
    seen = Vector.empty
    val cover = new Control {
      override def guiInput(event: InputEvent): Unit = seen :+= "cover"
    }
    cover.size = Vec2(200, 200)
    t.root.addChild(cover)
    t.dispatchInput(click)
    t.dispatchInput(release)
    assert(seen === Vector("input", "cover", "input", "cover"))
    seen = Vector.empty
    cover.hide()
    t.dispatchInput(click)
    assert(seen === Vector("input", "parent"))
  }

  test("hover: entered and exited signals as the mouse moves") {
    val t = tree()
    val a = control()
    a.size = Vec2(10, 10)
    val b = control()
    b.position = Vec2(20, 0)
    b.size = Vec2(10, 10)
    t.root.addChild(a)
    t.root.addChild(b)
    var events = Vector.empty[String]
    a.mouseEntered.connect(() => events :+= "a in")
    a.mouseExited.connect(() => events :+= "a out")
    b.mouseEntered.connect(() => events :+= "b in")
    def move(x: Float) = t.dispatchInput(InputEvent.MouseMotion(Vec2(x, 5), Vec2(0, 0)))
    move(5); move(6); move(25); move(50)
    assert(events === Vector("a in", "a out", "b in"))
    assert(t.gui.hovered.isEmpty)
  }

  test("controls in a canvas layer are hit where they are drawn, not through the camera") {
    val t = tree()
    val camera = new Camera2D
    camera.position = Vec2(1000, 1000)
    t.root.addChild(camera)
    val layer = new CanvasLayer
    t.root.addChild(layer)
    val button = new Button
    button.size = Vec2(30, 30)
    layer.addChild(button)
    var pressed = 0
    button.pressed.connect(() => pressed += 1)
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(5, 5)))
    t.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(5, 5)))
    assert(pressed === 1)
    // In edit mode, controls get nothing.
    val edit = new SceneTree(TreeHost.headless(), TreeMode.Edit)
    val other = new Button
    other.size = Vec2(30, 30)
    edit.root.addChild(other)
    other.pressed.connect(() => pressed += 1)
    edit.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = true, Vec2(5, 5)))
    edit.dispatchInput(InputEvent.MouseButton(MouseButtons.Left, pressed = false, Vec2(5, 5)))
    assert(pressed === 1)
  }
}
