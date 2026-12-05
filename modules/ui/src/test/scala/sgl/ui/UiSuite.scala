package sgl.ui

import org.scalatest.funsuite.AnyFunSuite
import sgl.Input.Keys

class UiSuite extends AnyFunSuite {
  // Characters are as wide as they are tall, which makes for easy sums.
  private final class Recorder extends Surface {
    var texts = Vector.empty[String]
    override def rect(x: Float, y: Float, width: Float, height: Float, color: Int): Unit = if(color == 0x77000000) texts :+= "#shade"
    override def gradient(x: Float, y: Float, width: Float, height: Float, top: Int, bottom: Int): Unit = ()
    override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Int): Unit = ()
    override def image(name: String, x: Float, y: Float, width: Float, height: Float, tint: Int): Unit = texts :+= s"<$name>"
    override def nine(name: String, x: Float, y: Float, width: Float, height: Float, border: Float, size: Float, tint: Int): Unit = ()
    override def hasImage(name: String): Boolean = name == "coin"
    override def text(value: String, x: Float, y: Float, size: Float, color: Int, font: Font): Unit = texts :+= value
    override def clipped(x: Float, y: Float, width: Float, height: Float)(draw: => Unit): Unit = draw
    override def textWidth(value: String, size: Float, font: Font): Float = value.length * size
    override def lineHeight(size: Float, font: Font): Float = size
    override def ascent(size: Float, font: Font): Float = size
  }
  private final class Fixture(make: => Widget, modal: => Option[Widget] = None) {
    val surface = new Recorder
    val ui: Ui = new Ui(Theme(textSize = 10f), surface)(Vector(Ui.Layer("base", make)) ++ modal.map(Ui.Layer("modal", _, modal = true)))
    def step(dt: Float = 0.1f): Unit = ui.update(dt, 400f, 300f)
    def click(w: Widget): Unit = {
      val (x, y, width, height) = w.bounds
      clickAt(x + width / 2f, y + height / 2f)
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
    new Fixture(Row.of(Seq(a, b, c), gap = 10f, cross = -1f))
    assert(a.bounds._1 == 0f && a.bounds._3 == 50f)
    assert(b.bounds._1 == 60f && b.bounds._3 == 82.5f)
    assert(c.bounds._1 == 152.5f && c.bounds._3 == 247.5f && c.bounds._4 == 300f)
  }
  test("a column is as large as what is in it, and can be centered") {
    val a = Gap(50f)
    val b = Gap(20f)
    new Fixture(Anchor(Column.of(Seq(a, b), gap = 10f, cross = 0.5f)))
    assert(a.bounds == ((175f, 110f, 50f, 50f)))
    assert(b.bounds == ((190f, 170f, 20f, 20f)))
  }
  test("columns of a grid are as wide as their widest cell") {
    val cells = Vector(Gap(10f), Gap(30f), Gap(40f), Gap(20f))
    new Fixture(Anchor(Grid(2, cells, gapX = 5f, gapY = 5f), 0f, 0f))
    assert(cells(1).bounds._1 == 45f)
    assert(cells(2).bounds._2 == 35f)
  }
  test("labels wrap, and have pictures and colors within") {
    val label = Label("aaa bbb {+ccc} [coin]5 [no]")
    val f = new Fixture(Anchor(label.width(80f), 0f, 0f))
    assert(label.bounds._4 == 30f)
    assert(f.drawn() == Vector("aaa bbb", "ccc", " ", "<coin>", "5", "[no]").filter(_ => true))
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
    val (x, y, _, _) = button.bounds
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
    val f = new Fixture(Anchor(TextField(value, onEnter = () => entered += 1)(value = _).key("name"), 0f, 0f))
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
    val f = new Fixture(Scroll(content).key("list"))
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
    val f = new Fixture(Scroll(Column.of((0 until 20).map(_ => Button.of(Gap(34f))(pressed += 1)), gap = 0f)).key("list"))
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
    val f = new Fixture(Row(Button("a")(pressed += "a"), Button("b", enabled = false)(pressed += "b"), Button("c")(pressed += "c")))
    f.ui.keyDown(Keys.Tab); f.ui.keyDown(Keys.Enter); f.step()
    f.ui.keyDown(Keys.Tab); f.ui.keyDown(Keys.Enter); f.step()
    f.ui.keyDown(Keys.Tab, shift = true); f.ui.keyDown(Keys.Enter); f.step()
    assert(pressed == "aca")
  }
  test("a tooltip shows after a while") {
    val f = new Fixture(Anchor(Button("x")(()).tooltip("a tip"), 0f, 0f))
    val _ = f.ui.pointerMoved(5f, 5f)
    assert(!f.drawn().exists(_.contains("tip")))
    f.step(1f)
    assert(f.drawn().contains("a tip"))
    val _ = f.ui.pointerMoved(300f, 200f)
    assert(!f.drawn().contains("a tip"))
  }
  test("what is larger than the screen makes do with it") {
    val inner = Gap.grow
    val box = Box(Column.of(Seq(Gap(20f), inner)), Skin(0xff000000), 5f).size(900f, 900f)
    new Fixture(Anchor(box, margin = 10f))
    assert(box.bounds == ((10f, 10f, 380f, 280f)))
    assert(inner.bounds._2 + inner.bounds._4 <= 285f)
  }
  test("a text is found where it is shown") {
    val f = new Fixture(Anchor(Button("press")(()), 0f, 0f))
    assert(f.ui.boundsOf("press").exists(b => b._1 == 14f) && f.ui.boundsOf("other").isEmpty)
    val g = new Fixture(Anchor(Button("press")(()).key("b"), 0f, 0f))
    assert(g.ui.boundsOfKey("b").exists(_._1 == 0f) && g.ui.boundsOfKey("c").isEmpty)
  }

  // Layers that a test opens and closes.
  private final class Layered {
    val surface = new Recorder
    var layers = Vector.empty[Ui.Layer]
    val ui: Ui = new Ui(Theme(textSize = 10f, shade = 0x77000000), surface)(layers)
    def set(all: Ui.Layer*): Unit = { layers = all.toVector; ui.changed(); ui.update(0.1f, 400f, 300f) }
    def drawn(): Vector[String] = { surface.texts = Vector.empty; ui.draw(); surface.texts }
  }
  test("layers are drawn by their level, with one shade below the topmost modal one") {
    val f = new Layered
    f.set(
      Ui.Layer("popup", Label("popup"), modal = true, level = Ui.Level.Popup), Ui.Layer("notice", Label("notice"), level = Ui.Level.Notice),
      Ui.Layer("screen", Label("screen"), modal = true, level = Ui.Level.Screen), Ui.Layer("hud", Label("hud"))
    )
    assert(f.drawn() == Vector("hud", "notice", "screen", "#shade", "popup"))
    assert(f.ui.layerNames == Vector("hud", "notice", "screen", "popup") && f.ui.blocked)
    f.set(Ui.Layer("hold", Label("hold"), modal = true, level = Ui.Level.Screen, shade = false), Ui.Layer("hud", Label("hud")))
    assert(f.drawn() == Vector("hud", "hold") && f.ui.blocked)
    f.set(Ui.Layer("hud", Label("hud")))
    assert(!f.ui.blocked)
    assertThrows[IllegalArgumentException](f.set(Ui.Layer("a", Label("1")), Ui.Layer("a", Label("2"))))
  }
  test("what a control paints is covered by the layers above it") {
    val f = new Layered
    f.set(Ui.Layer("popup", Label("popup"), modal = true, level = Ui.Level.Popup), Ui.Layer("hud", Canvas(50f, 50f)((s, _, _, _, _) => s.text("map", 0f, 0f, 10f, 0, Font.Regular))))
    assert(f.drawn() == Vector("map", "#shade", "popup"))
  }
  test("a modal layer keeps pointers and keys from all below it") {
    val f = new Layered
    var pressed = 0
    var keys = Vector.empty[String]
    def hud = Ui.Layer("hud", Anchor(Button("under")(pressed += 1), 0f, 0f), keys = k => { keys :+= "hud"; k == Keys.N })
    f.set(hud)
    assert(f.ui.keyDown(Keys.N) && !f.ui.keyDown(Keys.M) && keys == Vector("hud", "hud"))
    f.set(hud, Ui.Layer("popup", Anchor(Gap(50f)), modal = true, level = Ui.Level.Popup))
    keys = Vector.empty
    assert(f.ui.keyDown(Keys.N) && f.ui.keyDown(Keys.Enter) && f.ui.keyDown(Keys.Escape) && f.ui.textInput("n") && keys.isEmpty)
    assert(f.ui.pointerMoved(5f, 5f) && f.ui.pointerDown(5f, 5f) && f.ui.wheel(1f, 5f, 5f) && f.ui.pointerSecondary(5f, 5f))
    val _ = f.ui.pointerUp(5f, 5f)
    assert(pressed == 0)
  }
  test("escape closes the topmost layer that can be closed") {
    val f = new Layered
    var open = Vector("screen", "popup")
    def show(): Unit = f.set((Ui.Layer("hud", Gap(1f)) +: open.map(n => Ui.Layer(n, Gap(1f), modal = true, level = if(n == "popup") Ui.Level.Popup else Ui.Level.Screen, close = Some(() => open = open.filterNot(_ == n)))))*)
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
    def field = Ui.Layer("field", Anchor(TextField(value, "", 9)(value = _).key("f"), 0f, 0f), level = Ui.Level.Screen)
    def popup = Ui.Layer("popup", Anchor(Gap(20f)), modal = true, level = Ui.Level.Popup)
    f.set(field)
    f.ui.focus("f")
    f.set(field)
    assert(f.ui.textInput("a") && value == "a")
    f.set(field, popup)
    assert(f.ui.textInput("b") && value == "a" && !f.ui.isEditing)
    def button = Ui.Layer("button", Anchor(Button("x")(pressed += 1), 0f, 0f))
    f.set(button)
    val _ = f.ui.pointerDown(5f, 5f)
    f.set(button, popup)
    val _ = f.ui.pointerUp(5f, 5f)
    assert(pressed == 0)
  }
  test("a key that comes in the same frame as a change is for what there is now") {
    val f = new Layered
    var game = 0
    f.set(Ui.Layer("hud", Gap(1f)))
    f.layers = f.layers :+ Ui.Layer("popup", Gap(1f), modal = true, level = Ui.Level.Popup)
    f.ui.changed()
    if(!f.ui.keyDown(Keys.Enter)) game += 1
    assert(game == 0)
  }
  test("screens are gone back through") {
    val s = new ScreenStack[String]
    s.open("realms"); s.push("talk"); s.push("treaty")
    assert(s.top.contains("treaty") && s.depth == 3)
    s.back()
    assert(s.top.contains("talk"))
    s.push("realms")
    assert(s.all == Vector("realms"))
    s.toggle("lore")
    assert(s.all == Vector("lore"))
    s.toggle("lore")
    s.back()
    assert(s.isEmpty)
  }
  test("popups come one after the other, in the order they came up") {
    val q = new PopupQueue[String]
    q.add("a"); q.add("b"); q.add("a")
    assert(q.current.contains("a") && q.size == 2)
    q.keep(Seq("c", "b"))
    assert(q.current.contains("b") && q.size == 2)
    q.remove("b")
    assert(q.current.contains("c"))
    q.keep(Nil)
    assert(q.isEmpty)
  }
}
