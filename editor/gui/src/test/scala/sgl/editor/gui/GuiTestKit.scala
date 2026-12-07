package sgl.editor.gui

import scala.collection.mutable

import sgl.Input.{Keys, MouseButtons}
import sgl.geometry.Vec2
import sgl.render.{Baked2D, Color, Effect2D, Painter2D, Texture2D}

/** A painter that records what is painted: texts with where they are, and
  * rectangles, for tests to find them.
  */
final class RecordingPainter(size: Vec2 = Vec2(800f, 600f)) extends Painter2D {
  final case class Painted(text: String, x: Float, y: Float, color: Color)
  final case class Filled(x: Float, y: Float, width: Float, height: Float, color: Color)

  val texts = mutable.ArrayBuffer.empty[Painted]
  val rects = mutable.ArrayBuffer.empty[Filled]
  val clips = mutable.ArrayBuffer.empty[Box]
  var images = 0
  var gradients = 0

  override def camera: Vec2 = Vec2(0f, 0f)
  override def viewport: Vec2 = size
  override def screenSize: Vec2 = size
  override def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit = ()
  override def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit = ()
  override def image(t: Texture2D, a: Vec2, b: Vec2, c: Vec2, d: Vec2, u0: Float, v0: Float, u1: Float, v1: Float, color: Color): Unit = images += 1
  override def clip(position: Vec2, size: Vec2)(body: => Unit): Unit = {
    clips += Box(position.x, position.y, size.x, size.y)
    body
  }
  override def text(value: String, position: Vec2, size: Float, color: Color, bold: Boolean): Unit =
    texts += Painted(value, position.x, position.y, color)
  override def sprite(
      t: Texture2D, x: Float, y: Float, width: Float, height: Float, rotation: Float, color: Color,
      u0: Float, v0: Float, u1: Float, v1: Float
  ): Unit = images += 1
  override def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit =
    rects += Filled(x, y, width, height, color)
  override def shaded(
      t: Texture2D, x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
      u0: Float, v0: Float, u1: Float, v1: Float
  ): Unit = gradients += 1
  override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit = ()
  override def additive(draw: => Unit): Unit = draw
  override def effect(effect: Effect2D, a: Float, b: Float, c: Float, d: Float)(draw: => Unit): Unit = draw
  override def baked(baked: Baked2D, x: Float, y: Float, scale: Float, tint: Color): Unit = ()

  def hasText(text: String): Boolean = texts.exists(_.text == text)
  def textAt(text: String): Option[Painted] = texts.find(_.text == text)
}

/** Drives a [[Gui]] with scripted input, a frame at a time, as a host would. */
class GuiDriver(val gui: Gui = new Gui(clipboard = new Clipboard.InMemory), val size: Vec2 = Vec2(800f, 600f)) {
  val clipboard: Clipboard.InMemory = gui.clipboard.asInstanceOf[Clipboard.InMemory]
  private var mouse = Vec2(-100f, -100f)
  var painter = new RecordingPainter(size)

  /** Runs a frame with `ui`, and paints it in a new recording. */
  def frame(ui: Gui => Any): RecordingPainter = frame(1.0 / 60.0)(ui)

  def frame(dt: Double)(ui: Gui => Any): RecordingPainter = {
    gui.frame(size, dt)(ui(gui))
    painter = new RecordingPainter(size)
    gui.paint(painter)
    painter
  }

  /** Runs `n` frames. */
  def frames(n: Int)(ui: Gui => Any): RecordingPainter = {
    var i = 0
    while(i < n - 1) { frame(ui); i += 1 }
    frame(ui)
  }

  def move(x: Float, y: Float): Unit = {
    val to = Vec2(x, y)
    gui.input(GuiEvent.MouseMotion(to, to - mouse))
    mouse = to
  }

  def press(x: Float, y: Float, button: MouseButtons.MouseButton = MouseButtons.Left): Unit = {
    move(x, y)
    gui.input(GuiEvent.MouseButton(button, pressed = true, Vec2(x, y)))
  }

  def release(x: Float, y: Float, button: MouseButtons.MouseButton = MouseButtons.Left): Unit = {
    move(x, y)
    gui.input(GuiEvent.MouseButton(button, pressed = false, Vec2(x, y)))
  }

  def releaseHere(button: MouseButtons.MouseButton = MouseButtons.Left): Unit =
    gui.input(GuiEvent.MouseButton(button, pressed = false, mouse))

  /** A press and a release at a point, then frames for them to be seen. */
  def click(x: Float, y: Float, ui: Gui => Any, button: MouseButtons.MouseButton = MouseButtons.Left): RecordingPainter = {
    press(x, y, button)
    releaseHere(button)
    frames(2)(ui)
  }

  def click(box: Box, ui: Gui => Any): RecordingPainter = click(box.centerX, box.centerY, ui)

  def key(key: Keys.Key): Unit = {
    gui.input(GuiEvent.Key(key, pressed = true))
    gui.input(GuiEvent.Key(key, pressed = false))
  }

  def down(key: Keys.Key): Unit = gui.input(GuiEvent.Key(key, pressed = true))
  def up(key: Keys.Key): Unit = gui.input(GuiEvent.Key(key, pressed = false))

  /** A key with Ctrl held. */
  def ctrl(k: Keys.Key): Unit = {
    down(Keys.LeftControl)
    key(k)
    up(Keys.LeftControl)
  }

  def shift(k: Keys.Key): Unit = {
    down(Keys.LeftShift)
    key(k)
    up(Keys.LeftShift)
  }

  def typeText(text: String): Unit = gui.input(GuiEvent.Text(text))

  def scroll(dy: Float, at: Vec2 = mouse): Unit =
    gui.input(GuiEvent.Scroll(Vec2(0f, dy), sgl.Input.ScrollUnits.Pixels, at))
}
