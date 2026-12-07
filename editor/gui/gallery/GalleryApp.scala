package sgl.editor.gui.gallery

import sgl.{Application, Input, OpenGLProvider, SystemProvider, WindowProvider}
import sgl.geometry.Vec2
import sgl.render.{Color, Frame, TextureTarget}
import sgl.render.opengl.OpenGLRenderer
import sgl.editor.gui.{Clipboard, Gui, GuiInputProcessor, Theme}

/** The gallery as an application on OpenGL, without an engine: the toolkit
  * drawn with the shared renderer, over a texture that stands for a game.
  */
trait GalleryApp extends Application {
  this: OpenGLProvider with SystemProvider with WindowProvider =>

  var renderer: OpenGLRenderer = null
  var gui: Gui = null
  var state: GalleryState = null
  /** What the viewport shows: drawn into every frame, as a game would be. */
  var target: TextureTarget = null
  private var time = 0.0

  private val Sky = Color(0.16f, 0.24f, 0.36f)
  private val Ground = Color(0.20f, 0.42f, 0.22f)
  private val Sun = Color(1.00f, 0.80f, 0.30f)
  private val Marker = Color(0.95f, 0.30f, 0.35f)

  override def create(): Unit = {
    renderer = new OpenGLRenderer(this)
    gui = new Gui(Theme.GodotDark, Clipboard(text => Window.copyText(text), () => Window.pasteText()))
    Input.setInputProcessor(new GuiInputProcessor(gui))
    state = new GalleryState(gui.shortcuts)
    target = renderer.createRenderTarget(480, 270)
  }

  override def frame(dt: Double): Unit = {
    time += dt
    // The game, into its texture: frames do not nest, so before the screen.
    renderer.draw(Frame(target, clear = Some(Sky))) {
      renderer.render2D.screen() { painter =>
        painter.rect(0f, 200f, 480f, 70f, Ground)
        val x = 240f + 160f * scala.math.sin(time).toFloat
        painter.rect(x - 20f, 60f, 40f, 40f, Sun)
        if(state.showGrid) {
          var gx = 0f
          while(gx < 480f) { painter.rect(gx, 0f, 1f, 270f, Color(1f, 1f, 1f, 0.08f)); gx += 32f }
        }
        painter.rect(state.marker.x - 4f, state.marker.y - 4f, 8f, 8f, Marker)
      }
    }
    gui.frame(Vec2(Window.width.toFloat, Window.height.toFloat), dt) {
      Gallery.ui(gui, state, target.texture)
    }
    renderer.draw(Frame(clear = Some(gui.theme.colors.background))) {
      renderer.render2D.screen()(gui.paint)
    }
  }

  override def resize(width: Int, height: Int): Unit = if(renderer != null) renderer.resize(width, height)

  override def dispose(): Unit = {
    Input.clearInputProcessor()
    if(renderer != null) renderer.dispose()
  }
}
