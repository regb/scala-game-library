package sgl.ui

import scala.collection.mutable

import sgl.Input.Keys

/** An interface: layers of widgets, what the player does to them, and what has
  * to be kept from one description of them to the next.
  *
  * Layers come from `layers`, which is asked for them again whenever something
  * has changed: after a control was used, after [[changed]], or when the size
  * of the screen did. They are drawn by their [[Ui.Level]], whatever order they
  * come in, and then tooltips. Nothing of an interface should be drawn in any other way, or
  * it is in none of these places: for what widgets cannot draw there is
  * [[Canvas]].
  *
  * The topmost layer that is modal keeps what is below it, and the game, out of
  * reach of pointers and keys alike: a game asks [[blocked]] rather than
  * working out by itself what is open.
  *
  * Feed it events through `pointerMoved` and the like. They tell whether the
  * interface has made use of them, so that the rest can go to the game.
  */
final class Ui(var theme: Theme, val surface: Surface)(layers: => Seq[Ui.Layer]) {
  private var shown: Vector[Ui.Layer] = Vector.empty
  private var stale = true
  private var width = 0f
  private var height = 0f
  private val memories = mutable.HashMap.empty[String, Any]

  private var pointerX = -1f
  private var pointerY = -1f
  private var pointerHere = false
  private var hovered: Widget = null
  private var held: Widget = null
  // Pressing within something that scrolls is a drag once the pointer moves.
  private var scroller: Widget = null
  private var heldPath = ""
  private var scrollerPath = ""
  private var pressX = 0f
  private var pressY = 0f
  private var dragging = false
  private var focusPath = ""
  private var tipSince = 0f
  private var tipOf = ""

  /** Seconds it has been there, for what moves. */
  var time: Float = 0f

  /** Plays the sound of that name. */
  var sound: String => Unit = _ => ()

  /** Whether a modal layer is up, so that nothing is for the game. */
  def blocked: Boolean = { fresh(); shown.exists(_.modal) }
  /** The names of the layers that are shown, from the bottom up. */
  def layerNames: Vector[String] = { fresh(); shown.map(_.name) }

  /** To be called when what is shown has changed for a reason other than a control. */
  def changed(): Unit = stale = true

  /** What is kept under a name: made when first asked for. */
  private[ui] def memory[A](name: String, make: => A): A = memories.getOrElseUpdate(name, make).asInstanceOf[A]
  /** Forgets how far things were scrolled, and where carets were. */
  def forget(key: String): Unit = {
    val _ = memories.remove("scroll:" + key)
    val _ = memories.remove("caret:" + key)
  }

  /** Has the text field, or another control, of that key get what is typed. */
  def focus(key: String): Unit = focusPath = "#" + key
  def clearFocus(): Unit = focusPath = ""
  /** Whether what is typed goes to a text field, rather than being keys of the game. */
  def isEditing: Boolean = focusedWidget.exists(_.isInstanceOf[TextField])

  def update(dt: Float, screenWidth: Float, screenHeight: Float): Unit = {
    time += dt
    tipSince += dt
    if(screenWidth != width || screenHeight != height) {
      width = screenWidth
      height = screenHeight
      stale = true
    }
    if(stale) rebuild()
  }

  // What a player does is done to what there is now, not to what was drawn last.
  private def fresh(): Unit = if(stale && width > 0f) rebuild()

  private def rebuild(): Unit = {
    stale = false
    shown = layers.toVector.sortBy(_.level.ordinal)
    if(shown.map(_.name).distinct.size != shown.size) throw new IllegalArgumentException("Two layers have the same name: " + shown.map(_.name).mkString(", "))
    shown.foreach { layer =>
      layer.root.place(this, 0f, 0f, width, height)
    }
    if(held != null) held = at(heldPath)
    if(scroller != null) scroller = at(scrollerPath)
    // What has gone below a modal layer is let go of.
    if(shown.exists(_.modal)) {
      val within = roots
      def reachable(w: Widget): Boolean = within.exists(r => (r eq w) || this.within(r, w))
      if(held != null && !reachable(held)) { held = null; scroller = null; dragging = false }
      if(focusPath.nonEmpty) { val f = at(focusPath); if(f != null && !reachable(f)) focusPath = "" }
    }
    rehover()
  }

  def draw(): Unit = {
    val s = surface
    fresh()
    // One shade, below the topmost modal layer: what is under it is all out of reach.
    val shaded = shown.lastIndexWhere(l => l.modal && l.shade)
    shown.zipWithIndex.foreach { case (layer, i) =>
      if(i == shaded) s.rect(0f, 0f, width, height, theme.shade)
      drawChild(layer.root, s)
    }
    drawTooltip(s)
  }
  private[ui] def drawChild(child: Widget, s: Surface): Unit = child.draw(this, s)
  private[ui] def drawFocus(w: Widget, s: Surface): Unit = if(showFocus) {
    val c = theme.focus
    s.rect(w.x - 1f, w.y - 1f, w.w + 2f, 1f, c)
    s.rect(w.x - 1f, w.y + w.h, w.w + 2f, 1f, c)
    s.rect(w.x - 1f, w.y, 1f, w.h, c)
    s.rect(w.x + w.w, w.y, 1f, w.h, c)
  }
  // Only those who use the keyboard are shown what it is on.
  private var showFocus = false

  private def drawTooltip(s: Surface): Unit = if(pointerHere && held == null && tipSince >= theme.tooltipDelay) {
    tipped(pointerX, pointerY).foreach { w =>
      val content = w.tip()
      val box = Box(content, theme.tooltip, 10f)
      val m = box.measure(this, scala.math.min(460f, width * 0.8f), height)
      var left = pointerX + 16f
      var top = pointerY + 18f
      if(left + m.width > width - 4f) left = scala.math.max(4f, pointerX - m.width - 8f)
      if(top + m.height > height - 4f) top = scala.math.max(4f, height - m.height - 4f)
      box.place(this, left, top, m.width, m.height)
      drawChild(box, s)
    }
  }

  // ---------------------------------------------------------------- finding

  private def roots: Vector[Widget] = {
    val from = shown.lastIndexWhere(_.modal)
    (if(from >= 0) shown.drop(from) else shown).map(_.root)
  }
  private def deepest(w: Widget, px: Float, py: Float)(p: Widget => Boolean): Option[Widget] = {
    if(w.clips && !w.contains(px, py)) None
    else {
      val inner = w.children.reverseIterator.map(deepest(_, px, py)(p)).collectFirst { case Some(found) => found }
      inner.orElse(if(w.contains(px, py) && p(w)) Some(w) else None)
    }
  }
  private def find(px: Float, py: Float)(p: Widget => Boolean): Option[Widget] =
    roots.reverseIterator.map(deepest(_, px, py)(p)).collectFirst { case Some(found) => found }
  private def tipped(px: Float, py: Float): Option[Widget] = {
    // Within what is on top there, so that a tooltip never comes through it.
    val top = find(px, py)(_.catches)
    find(px, py)(w => w.tip != null).filter(w => top.forall(t => (t eq w) || within(w, t) || within(t, w)))
  }
  private def within(outer: Widget, inner: Widget): Boolean = outer.children.exists(c => (c eq inner) || within(c, inner))
  private def chain(px: Float, py: Float)(p: Widget => Boolean): Vector[Widget] = {
    def go(w: Widget): Vector[Widget] =
      if(w.clips && !w.contains(px, py)) Vector.empty
      else w.children.reverseIterator.map(go).find(_.nonEmpty).getOrElse(Vector.empty) ++ (if(w.contains(px, py) && p(w)) Vector(w) else Vector.empty)
    roots.reverseIterator.map(go).find(_.nonEmpty).getOrElse(Vector.empty)
  }

  // Widgets are made anew, so one is told by its key or by where it is in the tree.
  private def pathOf(target: Widget): String = {
    if(target.id.nonEmpty) "#" + target.id
    else {
      def go(w: Widget, path: String): Option[String] =
        if(w eq target) Some(path)
        else w.children.iterator.zipWithIndex.map { case (c, i) => go(c, path + "/" + i) }.collectFirst { case Some(found) => found }
      pathRoots.iterator.map { case (name, root) => go(root, name) }.collectFirst { case Some(found) => found }.getOrElse("")
    }
  }
  private def pathRoots: Vector[(String, Widget)] = shown.map(l => (l.name, l.root))
  private def at(path: String): Widget = {
    if(path.isEmpty) null
    else if(path.startsWith("#")) {
      val key = path.drop(1)
      def go(w: Widget): Option[Widget] = if(w.id == key) Some(w) else w.children.iterator.map(go).collectFirst { case Some(found) => found }
      pathRoots.reverseIterator.map { case (_, root) => go(root) }.collectFirst { case Some(found) => found }.orNull
    } else {
      val parts = path.split('/')
      pathRoots.find(_._1 == parts.head).map(_._2) match {
        case Some(root) => parts.tail.foldLeft(root) { (w, i) => if(w == null || i.toInt >= w.children.size) null else w.children(i.toInt) }
        case None => null
      }
    }
  }

  private[ui] def hovers(w: Widget): Boolean = hovered eq w
  private[ui] def holds(w: Widget): Boolean = (held eq w) && !dragging
  private def focusedWidget: Option[Widget] = Option(at(focusPath)).filter(_.focusable)
  private[ui] def focuses(w: Widget): Boolean = focusPath.nonEmpty && (at(focusPath) eq w)

  private def rehover(): Unit = {
    hovered = if(pointerHere) find(pointerX, pointerY)(_.catches).orNull else null
    val tip = if(pointerHere) tipped(pointerX, pointerY).map(pathOf).getOrElse("") else ""
    if(tip != tipOf) {
      tipOf = tip
      tipSince = 0f
    }
  }

  /** Where a text is shown, if it is: for tests, and for pointing at things. */
  def boundsOf(text: String): Option[(Float, Float, Float, Float)] = {
    def go(w: Widget): Option[Widget] = w match {
      case l: Label if l.value == text => Some(l)
      case other => other.children.iterator.map(go).collectFirst { case Some(found) => found }
    }
    roots.reverseIterator.map(go).collectFirst { case Some(found) => found }.map(_.bounds)
  }

  /** Where the widget of a key is, if it is shown and within reach: likewise. */
  def boundsOfKey(key: String): Option[(Float, Float, Float, Float)] = {
    def go(w: Widget): Option[Widget] = if(w.id == key) Some(w) else w.children.iterator.map(go).collectFirst { case Some(found) => found }
    roots.reverseIterator.map(go).collectFirst { case Some(found) => found }.map(_.bounds)
  }

  // ----------------------------------------------------------------- events

  /** Whether a point is on the interface. */
  def catches(x: Float, y: Float): Boolean = { fresh(); catchesNow(x, y) }
  private def catchesNow(x: Float, y: Float): Boolean = shown.exists(_.modal) || find(x, y)(_.catches).nonEmpty

  def pointerMoved(x: Float, y: Float): Boolean = {
    fresh()
    pointerX = x
    pointerY = y
    pointerHere = true
    if(held != null) {
      val far = scala.math.abs(x - pressX) + scala.math.abs(y - pressY) > 10f
      if(far && !dragging && scroller != null && !(scroller eq held) && !grabs(held)) {
        dragging = true
        scroller.pressed(this, x, y)
      }
      if(dragging) scroller.dragged(this, x, y) else held.dragged(this, x, y)
      rehover()
      true
    } else {
      rehover()
      hovered != null || shown.exists(_.modal)
    }
  }
  // What follows the pointer itself is not for scrolling by.
  private def grabs(w: Widget): Boolean = w.isInstanceOf[Slider] || w.isInstanceOf[Canvas] || w.isInstanceOf[TextField]

  def pointerDown(x: Float, y: Float): Boolean = {
    fresh()
    pointerX = x
    pointerY = y
    pointerHere = true
    showFocus = false
    rehover()
    pressX = x
    pressY = y
    dragging = false
    held = hovered
    if(held == null) {
      focusPath = ""
      shown.exists(_.modal)
    } else {
      heldPath = pathOf(held)
      scroller = chain(x, y)(_.isInstanceOf[Scroll]).headOption.orNull
      scrollerPath = if(scroller == null) "" else pathOf(scroller)
      focusPath = if(held.takesKeyboard) pathOf(held) else ""
      held.pressed(this, x, y)
      true
    }
  }
  def pointerUp(x: Float, y: Float): Boolean = {
    fresh()
    pointerX = x
    pointerY = y
    val was = held
    val drag = dragging
    held = null
    scroller = null
    dragging = false
    if(was != null) {
      if(!drag) was.released(this, x, y, was.contains(x, y) && (find(x, y)(_.catches).contains(was) || grabs(was)))
      rehover()
      true
    } else false
  }
  /** The other mouse button. */
  def pointerSecondary(x: Float, y: Float): Boolean = {
    fresh()
    val found = find(x, y)(_.catches)
    found.foreach(_.secondary(this))
    found.nonEmpty || shown.exists(_.modal)
  }
  /** Fingers are nowhere once they are lifted. */
  def pointerGone(): Unit = {
    pointerHere = false
    rehover()
  }
  /** @param notches positive is down */
  def wheel(notches: Float, x: Float, y: Float): Boolean = {
    fresh()
    val used = chain(x, y)(_.catches).exists(_.wheel(this, notches, x, y))
    if(used) {
      rehover()
      true
    } else catches(x, y)
  }
  def textInput(text: String): Boolean = { fresh(); focusedWidget.exists(_.typed(this, text)) || shown.exists(_.modal) }

  /** A key goes to what a control has opened, to the control that has the focus,
    * and then to layers from the top down, as far as the first that is modal.
    */
  def keyDown(key: Keys.Key, shift: Boolean = false): Boolean = {
    fresh()
    if(key == Keys.Escape && isEditing) { focusPath = ""; true }
    else if(focusedWidget.exists(_.keyed(this, key))) true
    else if(key == Keys.Tab) {
      val all = roots.lastOption.toVector.flatMap(focusables)
      if(all.isEmpty) shown.exists(_.modal)
      else {
        showFocus = true
        val current = all.indexWhere(w => focuses(w))
        val next = if(shift) (if(current <= 0) all.size - 1 else current - 1) else (current + 1) % all.size
        focusPath = pathOf(all(next))
        true
      }
    } else {
      val reachable = shown.drop(scala.math.max(0, shown.lastIndexWhere(_.modal))).reverseIterator
      val used = reachable.exists { layer =>
        if(layer.keys(key)) true
        else if(key == Keys.Escape && layer.close.nonEmpty) { layer.close.get(); true }
        else false
      }
      if(used) changed()
      used || shown.exists(_.modal)
    }
  }
  def keyRepeated(key: Keys.Key): Boolean = focusedWidget.exists(w => w.isInstanceOf[TextField] && key != Keys.Enter && w.keyed(this, key))

  private def focusables(w: Widget): Vector[Widget] = (if(w.focusable) Vector(w) else Vector.empty) ++ w.children.flatMap(focusables)
}

object Ui {
  /** Larger than any screen: there is no limit that way. */
  val Unbounded: Float = 1e6f

  /** What is over what, from the bottom up: what is always there; what only
    * tells something, and lets pointers through; what one has opened; and what
    * has to be answered before anything else.
    */
  enum Level { case Hud, Notice, Screen, Popup }

  /** Widgets over the whole screen.
    *
    * @param name one that no other layer has at the same time
    * @param modal keeps all below it out of reach
    * @param shade whether what is below a modal layer is made darker
    * @param close what Escape does. A layer without it cannot be left that way.
    * @param keys what is done with keys that no control wants; tells which were used
    */
  final case class Layer(
      name: String, root: Widget, modal: Boolean = false, level: Level = Level.Hud, shade: Boolean = true,
      close: Option[() => Unit] = None, keys: Keys.Key => Boolean = _ => false
  )
}
