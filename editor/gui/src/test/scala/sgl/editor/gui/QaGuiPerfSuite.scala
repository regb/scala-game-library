package sgl.editor.gui

import java.lang.management.ManagementFactory

import org.scalatest.funsuite.AnyFunSuite

import sgl.geometry.Vec2
import sgl.render.{Baked2D, Color, Effect2D, Painter2D, Texture2D}

/** A painter that does nothing, to measure the toolkit alone. */
final class QaNullPainter(size: Vec2) extends Painter2D {
  var calls = 0
  override def camera: Vec2 = Vec2(0f, 0f)
  override def viewport: Vec2 = size
  override def screenSize: Vec2 = size
  override def triangle(a: Vec2, b: Vec2, c: Vec2, color: Color): Unit = calls += 1
  override def quad(a: Vec2, b: Vec2, c: Vec2, d: Vec2, color: Color): Unit = calls += 1
  override def image(t: Texture2D, a: Vec2, b: Vec2, c: Vec2, d: Vec2, u0: Float, v0: Float, u1: Float, v1: Float, color: Color): Unit = calls += 1
  override def clip(position: Vec2, size: Vec2)(body: => Unit): Unit = body
  override def text(value: String, position: Vec2, size: Float, color: Color, bold: Boolean): Unit = calls += 1
  override def sprite(t: Texture2D, x: Float, y: Float, width: Float, height: Float, rotation: Float, color: Color,
      u0: Float, v0: Float, u1: Float, v1: Float): Unit = calls += 1
  override def rect(x: Float, y: Float, width: Float, height: Float, color: Color): Unit = calls += 1
  override def shaded(t: Texture2D, x: Float, y: Float, width: Float, height: Float,
      topLeft: Color, topRight: Color, bottomRight: Color, bottomLeft: Color,
      u0: Float, v0: Float, u1: Float, v1: Float): Unit = calls += 1
  override def line(x0: Float, y0: Float, x1: Float, y1: Float, thickness: Float, color: Color): Unit = calls += 1
  override def additive(draw: => Unit): Unit = draw
  override def effect(effect: Effect2D, a: Float, b: Float, c: Float, d: Float)(draw: => Unit): Unit = draw
  override def baked(baked: Baked2D, x: Float, y: Float, scale: Float, tint: Color): Unit = ()
}

/** QA: the time and the allocation of a frame of the gallery, an editor-like
  * frame: menus, docks, a tree of 5,051 rows, an inspector, an output log.
  */
class QaGuiPerfSuite extends AnyFunSuite {

  private def allocatedBytes(): Long = ManagementFactory.getThreadMXBean match {
    case b: com.sun.management.ThreadMXBean => b.getThreadAllocatedBytes(Thread.currentThread().getId)
    case _ => -1L
  }

  private def measure(label: String, scale: Float, moveMouse: Boolean): (Double, Long) = {
    val size = Vec2(1280f, 800f)
    val gui = new Gui(Theme.GodotDark.withScale(scale), new Clipboard.InMemory)
    val state = new QaGalleryState(gui.shortcuts)
    val painter = new QaNullPainter(size)
    var x = 0f
    def one(): Unit = {
      if(moveMouse) {
        x = (x + 7f) % 1280f
        gui.input(GuiEvent.MouseMotion(Vec2(x, 300f), Vec2(7f, 0f)))
      }
      gui.frame(size, 1.0 / 60)(QaGalleryCopy.ui(gui, state, null))
      gui.paint(painter)
    }
    var i = 0
    while(i < 500) { one(); i += 1 }
    val frames = 500
    val a0 = allocatedBytes()
    val t0 = System.nanoTime()
    i = 0
    while(i < frames) { one(); i += 1 }
    val ms = (System.nanoTime() - t0) / frames / 1e6
    val bytes = (allocatedBytes() - a0) / frames
    info(f"$label: $ms%.3f ms and $bytes bytes allocated a frame, ${painter.calls / (frames + 500)} painter calls a frame")
    (ms, bytes)
  }

  test("an editor-like frame: time and allocation, still and with the mouse moving, at scales 1 and 2") {
    val (still, _) = measure("gallery frame, mouse still", 1f, moveMouse = false)
    val (moving, movingBytes) = measure("gallery frame, mouse moving", 1f, moveMouse = true)
    val (scaled, _) = measure("gallery frame at scale 2, mouse moving", 2f, moveMouse = true)
    assert(still < 16.0 && moving < 16.0 && scaled < 16.0)
    // Not a target, a record: what the frame allocates.
    assert(movingBytes >= 0L)
  }

  private def perFrame(label: String)(ui: Gui => Unit): Unit = {
    val size = Vec2(1280f, 800f)
    val gui = new Gui(Theme.GodotDark, new Clipboard.InMemory)
    val painter = new QaNullPainter(size)
    def one(): Unit = { gui.frame(size, 1.0 / 60)(ui(gui)); gui.paint(painter) }
    var i = 0
    while(i < 500) { one(); i += 1 }
    val a0 = allocatedBytes()
    i = 0
    while(i < 500) { one(); i += 1 }
    info(s"$label: ${(allocatedBytes() - a0) / 500} bytes allocated a frame")
  }

  test("where a frame allocates: parts of an editor frame alone") {
    perFrame("an empty frame")(_ => ())
    perFrame("20 buttons") { gui => (0 until 20).foreach(i => gui.withId(i)(gui.button("Button"))) }
    perFrame("20 labels") { gui => (0 until 20).foreach(i => gui.withId(i)(gui.label("Label"))) }
    perFrame("20 float fields") { gui => (0 until 20).foreach(i => gui.withId(i)(gui.floatField("v", 1.5f))) }
    perFrame("20 text fields") { gui => (0 until 20).foreach(i => gui.withId(i)(gui.textField("v", "text"))) }
    perFrame("the Godot dock layout, empty panels") { gui =>
      gui.dockSpace("main", Box(0f, 0f, 1280f, 800f), DockNode.Godot) { dock => DockNode.panels(DockNode.Godot).foreach(n => dock.panel(n)(())) }
    }
    perFrame("a menu bar of 4 menus") { gui =>
      gui.menuBar() { bar => Seq("Scene", "Edit", "View", "Help").foreach(t => bar.menu(t)(_ => ())) }
    }
    perFrame("a property grid of 10 rows") { gui =>
      gui.propertyGrid("g") { g => (0 until 10).foreach(i => g.property(s"P$i")(gui.floatField("value", 1f))) }
    }
  }
}
