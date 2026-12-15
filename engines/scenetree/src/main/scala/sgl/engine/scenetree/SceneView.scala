package sgl.engine.scenetree

import sgl.geometry.Vec2
import sgl.render.{Color, Frame, Painter2D, RenderTarget, Renderer}

/** How a viewport of a fixed base size is shown on a target of another size,
  * Godot's stretch mode `canvas_items` with its aspect.
  */
enum StretchAspect {
  /** The base size scaled to fit, with bars on the sides that are too long. */
  case Keep
  /** The base size scaled to fit, and the viewport grown on the longer side
    * to fill the target: the game sees more there.
    */
  case Expand
}

/** A base size the game is made for, scaled to the target. */
final case class Stretch(baseSize: Vec2, aspect: StretchAspect = StretchAspect.Keep)

/** One tree shown in one target, with its input: the reusable piece of a
  * game app and of an editor.
  *
  * It is the [[TreeHost]] of its [[tree]]. Each frame, the program that owns
  * it calls [[frame]], then [[draw]] (which draws a whole frame into the
  * target), or [[submit]] inside a frame it opened itself. Platform input is
  * handed with [[dispatchInput]] or through [[inputProcessor]], in pixels of
  * the target.
  *
  * Several views can live in one program, each with its own target, tree and
  * input, sharing only the renderer and the resource loader: an editor draws
  * the edited scene in one texture target and the running game in another,
  * then shows both in its own frame.
  *
  * @param renderer draws; shared by the views of a program.
  * @param loader loads scenes and the other resources by path; shared too, so
  *   that a texture is loaded once.
  * @param target the screen, or a texture target.
  * @param initialSize the size of the target in pixels; [[resize]] changes it.
  */
final class SceneView(
  val renderer: Renderer,
  val loader: SceneLoader,
  var target: RenderTarget,
  initialSize: Vec2,
  val mode: TreeMode = TreeMode.Run,
  override val audio: TreeAudio = TreeAudio.silent
) extends TreeHost {

  private var targetSizeValue = initialSize

  /** How the viewport is shown on the target. None: one unit per pixel, and
    * the viewport is as large as the target.
    */
  var stretch: Option[Stretch] = None

  /** What the target is filled with before the tree is drawn, Godot's
    * default clear color by default.
    */
  var clearColor: Color = Color(0.302f, 0.302f, 0.302f)

  private var suspendedValue = false

  /** Stops the clock and the input: `frame` does nothing and events are
    * dropped while suspended. Unlike the tree's `paused`, nothing runs at
    * all, not even `WhenPaused` nodes: an editor's pause. Suspending lets go
    * of what is pressed (`InputMap.releaseAll`), whose releases the tree
    * will not see.
    */
  def suspended: Boolean = suspendedValue
  def suspended_=(value: Boolean): Unit = if(value != suspendedValue) {
    suspendedValue = value
    if(value) tree.input.releaseAll()
  }

  /** The tree, hosted by this view. */
  val tree: SceneTree = new SceneTree(this, mode)

  def resources: ResourceLoader = loader

  /** The size of the target in pixels. */
  def targetSize: Vec2 = targetSizeValue

  /** Tells the view the size of its target, in pixels. */
  def resize(width: Float, height: Float): Unit = targetSizeValue = Vec2(width, height)

  private def scaleFor(base: Vec2): Float =
    if(base.x <= 0f || base.y <= 0f) 1f else (targetSizeValue.x / base.x).min(targetSizeValue.y / base.y)

  /** The size of the viewport, in the units of the game. */
  def viewportSize: Vec2 = stretch match {
    case None => targetSizeValue
    case Some(Stretch(base, StretchAspect.Keep)) => base
    case Some(Stretch(base, StretchAspect.Expand)) =>
      val scale = scaleFor(base)
      if(scale <= 0f) base else targetSizeValue * (1f / scale)
  }

  /** From the viewport to pixels of the target. */
  def viewTransform: Transform2D = stretch match {
    case None => Transform2D.Identity
    case Some(Stretch(base, aspect)) =>
      val scale = scaleFor(base)
      val offset = aspect match {
        case StretchAspect.Keep => (targetSizeValue - base * scale) * 0.5f
        case StretchAspect.Expand => Vec2(0, 0)
      }
      Transform2D(Vec2(scale, 0), Vec2(0, scale), offset)
  }

  /** Where the viewport is on the target, in pixels. */
  def viewportRectOnTarget: Rect2 = {
    val t = viewTransform
    val a = t(Vec2(0, 0))
    Rect2(a, t(viewportSize) - a)
  }

  /** Runs the tree for `delta` seconds, unless suspended. */
  def frame(delta: Float): Unit = if(!suspendedValue) tree.frame(delta)

  /** Runs one frame of the tree even while suspended: an editor's step. */
  def step(delta: Float): Unit = tree.frame(delta)

  /** Draws a whole frame of the tree into the target. Must not be called from
    * inside another frame.
    */
  def draw(): Unit = {
    val bars = stretch.exists(_.aspect == StretchAspect.Keep)
    renderer.draw(Frame(target, Some(if(bars) Color.Black else clearColor))) { submit() }
  }

  /** Submits the tree's drawings to the frame being drawn, for a program that
    * draws more in the same frame.
    *
    * @param order among the screen drawings of the frame.
    */
  def submit(order: Int = 0): Unit = renderer.render2D.screen(order)(paint)

  /** Paints the tree with a painter whose units are pixels of the target. */
  def paint(painter: Painter2D): Unit = {
    if(stretch.exists(_.aspect == StretchAspect.Keep)) {
      val area = viewportRectOnTarget
      painter.rect(area.x, area.y, area.width, area.height, clearColor)
      painter.clip(area.position, area.size)(CanvasDrawer.draw(tree, painter, viewTransform))
    } else CanvasDrawer.draw(tree, painter, viewTransform)
  }

  /** Hands an event with positions in pixels of the target to the tree.
    * Returns whether a node handled it. Dropped while [[suspended]].
    */
  def dispatchInput(event: InputEvent): Boolean =
    if(suspendedValue) false
    else {
      tree.dispatchInput(Gui.localized(event, viewTransform))
      tree.isInputHandled
    }

  /** Core's input for this view: `sgl.Input.setInputProcessor(view.inputProcessor)`
    * for a view that is the whole window. Positions are in pixels of the
    * window.
    */
  lazy val inputProcessor: TreeInputProcessor = new TreeInputProcessor(dispatchInput)

  /** Changes the scene through the loader, Godot's `change_scene_to_file`. */
  def changeSceneToFile(path: String): Unit = tree.changeSceneToFile(path)
}
