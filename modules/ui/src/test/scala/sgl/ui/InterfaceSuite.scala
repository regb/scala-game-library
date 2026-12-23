package sgl.ui

import org.scalatest.funsuite.AnyFunSuite
import sgl.Input.Keys

class InterfaceSuite extends AnyFunSuite {
  // Characters are as wide as they are tall, which makes for easy sums.
  private val Shade = Ink.argb(0x77000000)
  private final class Recorder extends Surface {
    var texts = Vector.empty[String]
    override def rect(x: Float, y: Float, width: Float, height: Float, color: Ink): Unit = if(color == Shade) texts :+= "#shade"
    override def gradient(x: Float, y: Float, width: Float, height: Float, top: Ink, bottom: Ink): Unit = ()
    override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Ink): Unit = ()
    override def image(name: String, x: Float, y: Float, width: Float, height: Float, tint: Ink): Unit = texts :+= s"<$name>"
    override def nine(name: String, x: Float, y: Float, width: Float, height: Float, border: Float, size: Float, tint: Ink): Unit = ()
    override def hasImage(name: String): Boolean = name == "coin"
    override def text(value: String, x: Float, y: Float, size: Float, color: Ink, typeface: Typeface): Unit = texts :+= value
    override def clipped(x: Float, y: Float, width: Float, height: Float)(draw: => Unit): Unit = draw
    override def textWidth(value: String, size: Float, typeface: Typeface): Float = value.length * size
    override def lineHeight(size: Float, typeface: Typeface): Float = size
  }
  private final class Fixture(make: => Widget, modal: => Option[Widget] = None) {
    val surface = new Recorder
    val ui: Interface = new Interface(Theme(textSize = 10f), surface)(Vector(Layer("base", make)) ++ modal.map(Layer("modal", _, modal = true)))
    def step(dt: Float = 0.1f): Unit = ui.update(dt, 400f, 300f)
    def click(w: Widget): Unit = {
      clickAt(w.bounds.centerX, w.bounds.centerY)
    }
    def clickAt(x: Float, y: Float): Unit = {
      val _ = ui.pointerMoved(x, y)
      val _ = ui.pointerDown(x, y)
      val _ = ui.pointerUp(x, y)
      step()
    }
    def drawn(): Vector[String] = {
      surface.texts = Vector.empty
      ui.draw()
      surface.texts
    }
    step()
  }

  test("a row gives what is left to what grows") {
    val a = Gap(50f)
    val b = new Gap().grow(1f)
    val c = new Gap().grow(3f)
    new Fixture(Row.of(Seq(a, b, c), gap = 10f, cross = None))
    assert(a.x == 0f && a.w == 50f)
    assert(b.x == 60f && b.w == 82.5f)
    assert(c.x == 152.5f && c.w == 247.5f && c.h == 300f)
  }
  test("a column is as large as what is in it, and can be centered") {
    val a = Gap(50f)
    val b = Gap(20f)
    new Fixture(Anchor(Column.of(Seq(a, b), gap = 10f, cross = Some(0.5f))))
    assert(a.bounds == Bounds(175f, 110f, 50f, 50f))
    assert(b.bounds == Bounds(190f, 170f, 20f, 20f))
  }
  test("columns of a grid are as wide as their widest cell") {
    val cells = Vector(Gap(10f), Gap(30f), Gap(40f), Gap(20f))
    new Fixture(Anchor(Grid(2, cells, gapX = 5f, gapY = 5f), 0f, 0f))
    assert(cells(1).x == 45f)
    assert(cells(2).y == 35f)
  }
  test("labels wrap, and have pictures and colors within") {
    val label = Label.rich("aaa bbb {+ccc} [coin]5 [no]")
    val f = new Fixture(Anchor(label.width(80f), 0f, 0f))
    assert(label.h == 30f)
    assert(f.drawn() == Vector("aaa bbb", "ccc", " ", "<coin>", "5", "[no]"))
  }
  test("a word longer than the line is cut") {
    val label = Label("abcdefgh")
    val f = new Fixture(Anchor(label.width(30f), 0f, 0f))
    assert(f.drawn() == Vector("abc", "def", "gh"))
  }
  test("a button is pressed when released over it, and what it shows follows") {
    var count = 0
    var button: Button = null
    val f = new Fixture(Anchor({ button = Button(s"n$count")(count += 1); button }))
    f.click(button)
    assert(count == 1 && f.drawn() == Vector("n1"))
    val (x, y) = (button.x, button.y)
    val _ = f.ui.pointerDown(x + 2f, y + 2f)
    f.ui.changed()
    f.step()
    val _ = f.ui.pointerUp(x + 2f, y + 2f)
    assert(count == 2, "rebuilding in between changes nothing")
    val _ = f.ui.pointerDown(x + 2f, y + 2f)
    val _ = f.ui.pointerUp(0f, 0f)
    assert(count == 2, "letting go elsewhere takes it back")
  }
  test("disabled buttons do nothing, but keep the pointer") {
    var count = 0
    val button = Button("x", enabled = false)(count += 1)
    val f = new Fixture(Anchor(button))
    f.click(button)
    assert(count == 0 && f.ui.catches(200f, 150f) && !f.ui.catches(2f, 2f))
  }
  test("a modal layer keeps the ones below out of reach") {
    var count = 0
    val button = Button("x")(count += 1)
    val f = new Fixture(Anchor(button, 0f, 0f), Some(Anchor(Gap(10f))))
    f.click(button)
    assert(count == 0 && f.ui.catches(390f, 290f))
  }
  test("text fields") {
    var value = "héllo"
    var entered = 0
    val f = new Fixture(Anchor(TextField("name", value, onEnter = Some(() => entered += 1))(value = _), 0f, 0f))
    f.clickAt(6f, 10f)
    assert(f.ui.isEditing)
    f.ui.textInput("A")
    f.step()
    assert(value == "Ahéllo")
    f.ui.keyDown(Keys.End); f.ui.textInput("🌙"); f.step()
    f.ui.keyDown(Keys.Backspace); f.step()
    f.ui.keyDown(Keys.Backspace); f.step()
    f.ui.keyRepeated(Keys.Backspace); f.step()
    assert(value == "Ahél")
    f.ui.keyDown(Keys.Home); f.ui.keyDown(Keys.Delete); f.step()
    f.ui.keyDown(Keys.Enter); f.step()
    assert(value == "hél" && entered == 1)
    assert(f.ui.keyDown(Keys.Escape) && !f.ui.isEditing)
    assert(!f.ui.textInput("z") && value == "hél")
  }
  test("the wheel scrolls, within its content") {
    var pressed = -1
    def content = Column.of((0 until 20).map(i => Button.of(Gap(34f)){ pressed = i }), gap = 0f)
    val f = new Fixture(Scroll("list")(content))
    f.clickAt(20f, 25f)
    assert(pressed == 0)
    assert(f.ui.wheel(1f, 20f, 25f))
    f.clickAt(20f, 25f)
    assert(pressed == 1)
    val _ = f.ui.wheel(1000f, 20f, 25f)
    f.clickAt(20f, 295f)
    assert(pressed == 19)
  }
  test("dragging within something that scrolls presses nothing") {
    var pressed = 0
    val f = new Fixture(Scroll("list")(Column.of((0 until 20).map(_ => Button.of(Gap(34f))(pressed += 1)), gap = 0f)))
    val _ = f.ui.pointerDown(20f, 200f)
    val _ = f.ui.pointerMoved(20f, 180f)
    val _ = f.ui.pointerMoved(20f, 100f)
    val _ = f.ui.pointerUp(20f, 100f)
    assert(pressed == 0)
    f.clickAt(20f, 5f)
    assert(pressed == 1)
  }
  test("a slider is dragged, by steps") {
    var value = 0f
    val f = new Fixture(Anchor(Slider(value, 0f, 10f, 1f)(value = _).key("s").width(116f), 0f, 0f))
    val _ = f.ui.pointerDown(8f, 10f)
    val _ = f.ui.pointerMoved(57f, 10f)
    f.step()
    assert(value == 5f)
    val _ = f.ui.pointerMoved(500f, 10f)
    f.step()
    val _ = f.ui.pointerUp(500f, 10f)
    assert(value == 10f)
  }
  test("tab goes through controls, and enter presses them") {
    var pressed = ""
    val f = new Fixture(Gap(1f), Some(Row(Button("a")(pressed += "a"), Button("b", enabled = false)(pressed += "b"), Button("c")(pressed += "c"))))
    f.ui.keyDown(Keys.Tab); f.ui.keyDown(Keys.Enter); f.step()
    f.ui.keyDown(Keys.Tab); f.ui.keyDown(Keys.Enter); f.step()
    f.ui.keyDown(Keys.Tab, shift = true); f.ui.keyDown(Keys.Enter); f.step()
    assert(pressed == "aca")
  }
  test("a tooltip shows after a while") {
    val f = new Fixture(Anchor(Column(Button("x")(()).tooltip("a {+tip}"), Button.rich("{+y}")(()).tooltipRich("{+rich}")), 0f, 0f))
    val _ = f.ui.pointerMoved(5f, 5f)
    assert(!f.drawn().exists(_.contains("tip")))
    f.step(1f)
    assert(f.drawn() == Vector("x", "y", "a {+tip}"))
    val _ = f.ui.pointerMoved(5f, f.ui.boundsOfText("{+y}").get.centerY)
    f.step(1f)
    assert(f.drawn() == Vector("x", "y", "rich"))
    val _ = f.ui.pointerMoved(300f, 200f)
    assert(!f.drawn().contains("a tip"))
  }
  test("what is larger than the screen makes do with it") {
    val inner = Gap.grow
    val box = Box(Column.of(Seq(Gap(20f), inner)), Skin(Ink.Black), 5f).size(900f, 900f)
    new Fixture(Anchor(box, margin = 10f))
    assert(box.bounds == Bounds(10f, 10f, 380f, 280f))
    assert(inner.y + inner.h <= 285f)
  }
  test("a text is found where it is shown") {
    val f = new Fixture(Anchor(Button("press")(()), 0f, 0f))
    assert(f.ui.boundsOfText("press").exists(_.x == 14f) && f.ui.boundsOfText("other").isEmpty)
    val g = new Fixture(Anchor(Button("press")(()).key("b"), 0f, 0f))
    assert(g.ui.boundsOfKey("b").exists(_.x == 0f) && g.ui.boundsOfKey("c").isEmpty)
  }

  // Layers that a test opens and closes.
  private final class Layered {
    val surface = new Recorder
    var layers = Vector.empty[Layer]
    val ui: Interface = new Interface(Theme(textSize = 10f, shade = Shade), surface)(layers)
    def set(all: Layer*): Unit = { layers = all.toVector; ui.changed(); ui.update(0.1f, 400f, 300f) }
    def drawn(): Vector[String] = { surface.texts = Vector.empty; ui.draw(); surface.texts }
  }
  test("layers are drawn by their level, with one shade below the topmost modal one") {
    val f = new Layered
    f.set(
      Layer("popup", Label("popup"), modal = true, level = Level.Popup), Layer("notice", Label("notice"), level = Level.Notice),
      Layer("screen", Label("screen"), modal = true, level = Level.Screen), Layer("hud", Label("hud"))
    )
    assert(f.drawn() == Vector("hud", "notice", "screen", "#shade", "popup"))
    assert(f.ui.layerNames == Vector("hud", "notice", "screen", "popup") && f.ui.blocked)
    f.set(Layer("hold", Label("hold"), modal = true, level = Level.Screen, shade = false), Layer("hud", Label("hud")))
    assert(f.drawn() == Vector("hud", "hold") && f.ui.blocked)
    f.set(Layer("hud", Label("hud")))
    assert(!f.ui.blocked)
    assertThrows[IllegalArgumentException](f.set(Layer("a", Label("1")), Layer("a", Label("2"))))
  }
  test("what a control paints is covered by the layers above it") {
    val f = new Layered
    f.set(Layer("popup", Label("popup"), modal = true, level = Level.Popup), Layer("hud", Drawing(50f, 50f)((s, _) => s.text("map", 0f, 0f, 10f, Ink.White, Typeface.Regular))))
    assert(f.drawn() == Vector("map", "#shade", "popup"))
  }
  test("a modal layer keeps pointers and keys from all below it") {
    val f = new Layered
    var pressed = 0
    var keys = Vector.empty[String]
    def hud = Layer("hud", Anchor(Button("under")(pressed += 1), 0f, 0f), keys = k => { keys :+= "hud"; k == Keys.N })
    f.set(hud)
    assert(f.ui.keyDown(Keys.N) && !f.ui.keyDown(Keys.M) && keys == Vector("hud", "hud"))
    f.set(hud, Layer("popup", Anchor(Gap(50f)), modal = true, level = Level.Popup))
    keys = Vector.empty
    assert(f.ui.keyDown(Keys.N) && f.ui.keyDown(Keys.Enter) && f.ui.keyDown(Keys.Escape) && f.ui.textInput("n") && keys.isEmpty)
    assert(f.ui.pointerMoved(5f, 5f) && f.ui.pointerDown(5f, 5f) && f.ui.wheel(1f, 5f, 5f) && f.ui.pointerSecondary(5f, 5f))
    assert(f.ui.pointerUp(5f, 5f), "the end of a press goes where its start went")
    assert(pressed == 0)
  }
  test("escape closes the topmost layer that can be closed") {
    val f = new Layered
    var open = Vector("screen", "popup")
    def show(): Unit = f.set((Layer("hud", Gap(1f)) +: open.map(n => Layer(n, Gap(1f), modal = true, level = if(n == "popup") Level.Popup else Level.Screen, close = Some(() => open = open.filterNot(_ == n)))))*)
    show()
    assert(f.ui.keyDown(Keys.Escape) && open == Vector("screen"))
    show()
    assert(f.ui.keyDown(Keys.Escape) && open.isEmpty)
    show()
    assert(!f.ui.keyDown(Keys.Escape))
  }
  test("what has come to be below a modal layer is let go of") {
    val f = new Layered
    var value = ""
    var pressed = 0
    def field = Layer("field", Anchor(TextField("f", value, "", 9)(value = _), 0f, 0f), level = Level.Screen)
    def popup = Layer("popup", Anchor(Gap(20f)), modal = true, level = Level.Popup)
    f.set(field)
    f.ui.focus("f")
    f.set(field)
    assert(f.ui.textInput("a") && value == "a")
    f.set(field, popup)
    assert(f.ui.textInput("b") && value == "a" && !f.ui.isEditing)
    def button = Layer("button", Anchor(Button("x")(pressed += 1), 0f, 0f))
    f.set(button)
    val _ = f.ui.pointerDown(5f, 5f)
    f.set(button, popup)
    val _ = f.ui.pointerUp(5f, 5f)
    assert(pressed == 0)
  }
  test("a key that comes in the same frame as a change is for what there is now") {
    val f = new Layered
    var game = 0
    f.set(Layer("hud", Gap(1f)))
    f.layers = f.layers :+ Layer("popup", Gap(1f), modal = true, level = Level.Popup)
    f.ui.changed()
    if(!f.ui.keyDown(Keys.Enter)) game += 1
    assert(game == 0)
  }
  test("a label shows what it is given as it is, unless it is rich") {
    val typed = "[coin] {+rich}"
    assert(new Fixture(Anchor(Label(typed), 0f, 0f)).drawn() == Vector(typed))
    assert(new Fixture(Anchor(Button(typed)(()), 0f, 0f)).drawn() == Vector(typed))
    val f = new Fixture(Anchor(Label.rich(s"{+${RichText.escape(typed)}} [coin]"), 0f, 0f))
    assert(f.drawn() == Vector(typed, " ", "<coin>"))
    assert(new Fixture(Anchor(Label.rich("a\\\\b \\{+c}"), 0f, 0f)).drawn() == Vector("a\\b {+c}"))
  }
  test("colors") {
    val orange = Ink.rgb(0xff8800)
    assert(orange.toArgb == 0xffff8800 && orange.alpha == 255 && orange.red == 255 && orange.green == 0x88 && orange.blue == 0)
    assert(Ink.rgb(0x12ff8800, 0.5f) == Ink.argb(0x80ff8800))
    assert(orange.fade(0.5f) == Ink.argb(0x80ff8800) && Ink.Clear.isClear && !Ink.Black.isClear)
    assert(Ink.Black.mix(Ink.White, 0.5f) == Ink.argb(0xff808080))
  }
  test("tab goes through the controls of every layer within reach") {
    val f = new Layered
    var pressed = ""
    def hud = Layer("hud", Anchor(Button("under")(pressed += "h"), 0f, 0f))
    def screen = Layer("screen", Anchor(Button("over")(pressed += "s"), 1f, 1f), modal = true, level = Level.Screen)
    f.set(hud, screen, Layer("toast", Anchor(Button("more")(pressed += "t"), 0f, 1f), level = Level.Popup))
    assert(f.ui.keyDown(Keys.Tab) && f.ui.keyDown(Keys.Enter) && pressed == "s")
    assert(f.ui.keyDown(Keys.Tab) && f.ui.keyDown(Keys.Enter) && pressed == "st", "not below a modal layer")
    assert(f.ui.keyDown(Keys.Tab) && f.ui.keyDown(Keys.Enter) && pressed == "sts")
  }
  test("tab is a key of the game while the interface does not have the keyboard") {
    val f = new Layered
    var pressed = ""
    var value = ""
    f.set(Layer("hud", Anchor(Row(Button("science")(pressed += "s").key("science"), TextField("name", value)(value = _)), 0f, 0f)))
    assert(!f.ui.keyDown(Keys.Tab) && !f.ui.keyDown(Keys.Enter) && pressed == "", "buttons around the game do not take it")
    f.ui.focus("name")
    assert(f.ui.keyDown(Keys.Tab) && f.ui.keyDown(Keys.Enter) && pressed == "s", "out of a field that has the focus")
    f.ui.clearFocus()
    assert(!f.ui.keyDown(Keys.Tab))
    f.ui.focus("science")
    assert(f.ui.keyDown(Keys.Tab) && f.ui.isEditing, "a game can start it")
  }
  test("forgetting what a widget kept leaves the others theirs") {
    final class Counter extends Widget {
      override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(10f, 10f)
      override def draw(ui: Interface, s: Surface): Unit = {
        val count = kept(ui, "count")(Array(0))
        count(0) += 1
        s.text(count(0).toString, x, y, 10f, Ink.White, Typeface.Regular)
      }
    }
    val f = new Fixture(Column(new Counter().key("goto"), new Counter().key("do:goto"), new Counter().key("goto:do")))
    assert(f.drawn() == Vector("1", "1", "1") && f.drawn() == Vector("2", "2", "2"))
    f.ui.forget("goto")
    assert(f.drawn() == Vector("1", "3", "3"))
  }
  test("a press on nothing is the game's, to its end") {
    val f = new Fixture(Anchor(Button("x")(()), 0f, 0f))
    assert(!f.ui.pointerDown(300f, 200f) && !f.ui.pointerUp(5f, 5f))
    assert(f.ui.pointerDown(5f, 5f) && f.ui.pointerUp(300f, 200f))
  }
  test("what keeps something needs a key") {
    final class Counter extends Widget {
      override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = Size(10f, 10f)
      override def draw(ui: Interface, s: Surface): Unit = s.text(kept(ui, "count")(Array(0)).mkString, x, y, 10f, Ink.White, Typeface.Regular)
    }
    assert(new Fixture(Anchor(new Counter().key("a"))).drawn() == Vector("0"))
    val error = intercept[IllegalStateException](new Fixture(Anchor(new Counter)).drawn())
    assert(error.getMessage.contains("Counter") && error.getMessage.contains("key"))
  }
  test("rows within rows are measured once for the room they get") {
    var measures = 0
    final class Leaf extends Widget {
      override protected def measureContent(ui: Interface, maxWidth: Float, maxHeight: Float): Size = { measures += 1; Size(10f, 10f) }
      override def draw(ui: Interface, s: Surface): Unit = ()
    }
    def nest(depth: Int): Widget = if(depth == 0) new Leaf else Row(Column(nest(depth - 1)))
    new Fixture(Anchor(nest(8), 0f, 0f))
    assert(measures <= 4, s"$measures")
  }
  test("the input of SGL goes to the interface first") {
    import sgl.Input.MouseButtons
    var pressed = 0
    var value = ""
    val f = new Fixture(Anchor(Column(Button("x")(pressed += 1), TextField("f", value)(value = _)), 0f, 0f))
    // Two pixels to a unit.
    val input = new InterfaceInput(f.ui, () => 2f)
    assert(input.mouseMoved(10, 10) && input.mouseDown(10, 10, MouseButtons.Left) && input.mouseUp(10, 10, MouseButtons.Left))
    assert(pressed == 1)
    assert(!input.mouseDown(700, 500, MouseButtons.Left) && !input.mouseUp(700, 500, MouseButtons.Left), "the game's")
    assert(!input.keyDown(Keys.Tab), "the game's as well")
    val field = f.ui.boundsOfKey("f").get
    assert(input.mouseDown((field.centerX * 2f).toInt, (field.centerY * 2f).toInt, MouseButtons.Left) && f.ui.isEditing)
    val _ = input.mouseUp((field.centerX * 2f).toInt, (field.centerY * 2f).toInt, MouseButtons.Left)
    // A field that is edited keeps the keys from the game, Shift included.
    assert(input.keyDown(Keys.LeftShift) && input.keyDown(Keys.Tab) && !input.keyUp(Keys.LeftShift))
    assert(!f.ui.isEditing, "back from the field to the button")
    assert(input.keyDown(Keys.Tab) && f.ui.isEditing)
    assert(input.textInput("a") && value == "a")
    assert(input.touchDown(10, 10, 0) && input.touchUp(10, 10, 0) && pressed == 2)
    // A touch that the system takes is the interface's, and presses nothing.
    assert(input.touchDown(10, 10, 0) && input.touchCancel(10, 10, 0) && pressed == 2)
    assert(!input.touchCancel(10, 10, 0), "it is over")
    assert(input.touchDown(10, 10, 0) && input.touchUp(10, 10, 0) && pressed == 3)
  }
}
