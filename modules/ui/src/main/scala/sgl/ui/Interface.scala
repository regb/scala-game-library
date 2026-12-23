package sgl.ui

import scala.collection.mutable

import sgl.Input.Keys

/** What is over what, from the bottom up: what is always there; what only
  * tells something; what one has opened; and what has to be answered before
  * anything else.
  */
enum Level { case Hud, Notice, Screen, Popup }

/** Widgets over the whole screen.
  *
  * @param name one that no other layer has at the same time
  * @param modal keeps all below it, and the game, out of reach
  * @param shade whether what is below a modal layer is made darker
  * @param close what Escape does. A layer without it cannot be left that way.
  * @param keys what is done with keys that no control wants; tells which were used
  */
final case class Layer(
    name: String, root: Widget, modal: Boolean = false, level: Level = Level.Hud, shade: Boolean = true,
    close: Option[() => Unit] = None, keys: Keys.Key => Boolean = _ => false
)

/** An interface: layers of widgets, what the player does to them, and what has
  * to be kept from one description of them to the next.
  *
  * Layers come from `layers`, which is asked for them again whenever something
  * has changed: after a control was used, after [[changed]], or when the size
  * of the screen did. They are drawn by their [[Level]], whatever order they
  * come in, and then tooltips.
  *
  * The topmost layer that is modal keeps what is below it, and the game, out of
  * reach of pointers and keys alike: a game asks [[blocked]] rather than
  * working out by itself what is open.
  *
  * It is told what the player does by `pointerMoved` and the like, which tell
  * whether the interface made use of it, so that the rest can go to the game.
  * [[InterfaceInput]] does that for the input of SGL.
  */
final class Interface(var theme: Theme, val surface: Surface)(layers: => Seq[Layer]) {
  private var shown: Vector[Layer] = Vector.empty
  private var stale = true
  private var width = 0f
  private var height = 0f
  // What widgets keep, by the key of the widget and the name of what it is.
  private val memories = mutable.HashMap.empty[(String, String), Any]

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
  private var pressUsed = false
  private var dragging = false
  private var focusPath = ""
  private var focused: Widget = null
  private var tipSince = 0f
  private var tipOf = ""
  // Only those who use the keyboard are shown what it is on.
  private var showFocus = false

  /** Seconds it has been there, for what moves. */
  var time: Float = 0f

  /** Called when a control was used, to play a sound for example. */
  var onUse: () => Unit = () => ()

  /** Whether a modal layer is up, so that nothing is for the game. */
  def blocked: Boolean = { fresh(); shown.exists(_.modal) }
  /** The names of the layers that are shown, from the bottom up. */
  def layerNames: Vector[String] = { fresh(); shown.map(_.name) }

  /** To be called when what is shown has changed for a reason other than a control. */
  def changed(): Unit = stale = true

  private[ui] def kept[A](key: String, what: String)(make: => A): A = memories.getOrElseUpdate((key, what), make).asInstanceOf[A]
  /** Forgets what the widget of that key kept, such as how far it was scrolled. */
  def forget(key: String): Unit = memories.keys.filter(_._1 == key).toVector.foreach(memories.remove)

  /** Gives the focus to the control of that key: what is typed goes to it. */
  def focus(key: String): Unit = setFocus("#" + key)
  def clearFocus(): Unit = setFocus("")
  /** Whether what is typed goes to a control, rather than being keys of the game. */
  def isEditing: Boolean = { fresh(); focusedWidget.exists(_.editsText) }

  /** To be called every frame, with the size of the screen in the units of the interface. */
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
    shown.foreach(_.root.place(this, 0f, 0f, width, height))
    if(held != null) held = at(heldPath)
    if(scroller != null) scroller = at(scrollerPath)
    focused = at(focusPath)
    // What has gone below a modal layer is let go of.
    if(shown.exists(_.modal)) {
      val reach = roots
      def reachable(w: Widget): Boolean = reach.exists(r => (r eq w) || within(r, w))
      if(held != null && !reachable(held)) { held = null; scroller = null; dragging = false }
      if(focused != null && !reachable(focused)) setFocus("")
    }
    rehover()
  }

  /** Draws all of it on the surface. */
  def draw(): Unit = {
    val s = surface
    fresh()
    // One shade, below the topmost modal layer: what is under it is all out of reach.
    val shaded = shown.lastIndexWhere(l => l.modal && l.shade)
    shown.zipWithIndex.foreach { case (layer, i) =>
      if(i == shaded) s.rect(0f, 0f, width, height, theme.shade)
      draw(layer.root, s)
    }
    drawTooltip(s)
  }

  /** Draws a widget: what a widget draws its children with. */
  def draw(child: Widget, s: Surface): Unit = child.draw(this, s)

  /** Draws around a widget that it has the focus, if the player uses the keyboard. */
  def drawFocus(w: Widget, s: Surface): Unit = if(showFocus) {
    val c = theme.focus
    s.rect(w.x - 1f, w.y - 1f, w.w + 2f, 1f, c)
    s.rect(w.x - 1f, w.y + w.h, w.w + 2f, 1f, c)
    s.rect(w.x - 1f, w.y, 1f, w.h, c)
    s.rect(w.x + w.w, w.y, 1f, w.h, c)
  }

  private def drawTooltip(s: Surface): Unit = if(pointerHere && held == null && tipSince >= theme.tooltipDelay) {
    tipped(pointerX, pointerY).flatMap(_.tooltipWidget).foreach { make =>
      val box = Box(make(), theme.tooltip, 10f)
      val m = box.measure(this, scala.math.min(theme.tooltipWidth + 20f, width * 0.8f), height)
      var left = pointerX + 16f
      var top = pointerY + 18f
      if(left + m.width > width - 4f) left = scala.math.max(4f, pointerX - m.width - 8f)
      if(top + m.height > height - 4f) top = scala.math.max(4f, height - m.height - 4f)
      box.place(this, left, top, m.width, m.height)
      draw(box, s)
    }
  }

  // ---------------------------------------------------------------- finding

  // The layers within reach, from the topmost modal one up.
  private def reachable: Vector[Layer] = {
    val from = shown.lastIndexWhere(_.modal)
    if(from >= 0) shown.drop(from) else shown
  }
  private def roots: Vector[Widget] = reachable.map(_.root)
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
    find(px, py)(_.tooltipWidget.nonEmpty).filter(w => top.forall(t => (t eq w) || within(w, t) || within(t, w)))
  }
  private def within(outer: Widget, inner: Widget): Boolean = outer.children.exists(c => (c eq inner) || within(c, inner))
  // What is under a point, the innermost first.
  private def chain(px: Float, py: Float)(p: Widget => Boolean): Vector[Widget] = {
    def go(w: Widget): Vector[Widget] =
      if(w.clips && !w.contains(px, py)) Vector.empty
      else w.children.reverseIterator.map(go).find(_.nonEmpty).getOrElse(Vector.empty) ++ (if(w.contains(px, py) && p(w)) Vector(w) else Vector.empty)
    roots.reverseIterator.map(go).find(_.nonEmpty).getOrElse(Vector.empty)
  }
  private def search(p: Widget => Boolean): Option[Widget] = {
    def go(w: Widget): Option[Widget] = if(p(w)) Some(w) else w.children.iterator.map(go).collectFirst { case Some(found) => found }
    roots.reverseIterator.map(go).collectFirst { case Some(found) => found }
  }

  // Widgets are made anew, so one is told by its key or by where it is in the tree.
  private def pathOf(target: Widget): String = {
    if(target.key.nonEmpty) "#" + target.key
    else {
      def go(w: Widget, path: String): Option[String] =
        if(w eq target) Some(path)
        else w.children.iterator.zipWithIndex.map { case (c, i) => go(c, path + "/" + i) }.collectFirst { case Some(found) => found }
      shown.iterator.map(l => go(l.root, l.name)).collectFirst { case Some(found) => found }.getOrElse("")
    }
  }
  private def at(path: String): Widget = {
    if(path.isEmpty) null
    else if(path.startsWith("#")) {
      val key = path.drop(1)
      def go(w: Widget): Option[Widget] = if(w.key == key) Some(w) else w.children.iterator.map(go).collectFirst { case Some(found) => found }
      shown.reverseIterator.map(l => go(l.root)).collectFirst { case Some(found) => found }.orNull
    } else {
      val parts = path.split('/')
      shown.find(_.name == parts.head).map(_.root) match {
        case Some(root) => parts.tail.foldLeft(root) { (w, i) => if(w == null || i.toInt >= w.children.size) null else w.children(i.toInt) }
        case None => null
      }
    }
  }
  private def setFocus(path: String): Unit = {
    focusPath = path
    focused = if(stale) null else at(path)
  }
  private def focusedWidget: Option[Widget] = Option(focused).filter(_.focusable)

  /** Whether the pointer is on a widget, and on nothing that covers it. */
  def hovers(w: Widget): Boolean = hovered eq w
  /** Whether the pointer went down on a widget and has not come up, nor dragged what scrolls. */
  def holds(w: Widget): Boolean = (held eq w) && !dragging
  /** Whether a widget has the focus. */
  def focuses(w: Widget): Boolean = focused eq w

  private def rehover(): Unit = {
    hovered = if(pointerHere) find(pointerX, pointerY)(_.catches).orNull else null
    val tip = if(pointerHere) tipped(pointerX, pointerY).map(pathOf).getOrElse("") else ""
    if(tip != tipOf) {
      tipOf = tip
      tipSince = 0f
    }
  }

  /** Where the label of that text is, if it is shown and within reach: for
    * tests, and for pointing at things.
    */
  def boundsOfText(text: String): Option[Bounds] = {
    fresh()
    search { case l: Label => l.value == text; case _ => false }.map(_.bounds)
  }

  /** Where the widget of a key is, if it is shown and within reach: likewise. */
  def boundsOfKey(key: String): Option[Bounds] = { fresh(); search(_.key == key).map(_.bounds) }

  // ----------------------------------------------------------------- events

  /** Whether a point is on the interface, rather than on the game behind it. */
  def catches(x: Float, y: Float): Boolean = { fresh(); shown.exists(_.modal) || find(x, y)(_.catches).nonEmpty }

  def pointerMoved(x: Float, y: Float): Boolean = {
    fresh()
    pointerX = x
    pointerY = y
    pointerHere = true
    if(held != null) {
      val far = scala.math.abs(x - pressX) + scala.math.abs(y - pressY) > theme.dragDistance
      if(far && !dragging && scroller != null && !(scroller eq held) && !held.followsPointer) {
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
      setFocus("")
      pressUsed = shown.exists(_.modal)
    } else {
      heldPath = pathOf(held)
      scroller = chain(x, y)(_.scrolls).headOption.orNull
      scrollerPath = if(scroller == null) "" else pathOf(scroller)
      setFocus(if(held.focusedByPointer) heldPath else "")
      held.pressed(this, x, y)
      pressUsed = true
    }
    pressUsed
  }

  /** Tells whether the press that it ends was the interface's: a game is not
    * given the end of what it did not see the start of.
    */
  def pointerUp(x: Float, y: Float): Boolean = {
    fresh()
    pointerX = x
    pointerY = y
    val was = held
    val drag = dragging
    val used = pressUsed
    held = null
    scroller = null
    dragging = false
    pressUsed = false
    if(was != null) {
      if(!drag) was.released(this, x, y, was.contains(x, y) && (was.followsPointer || find(x, y)(_.catches).contains(was)))
      rehover()
    }
    used
  }

  /** Ends a press without it being a click or a drop: a touch that the system
    * took from the game. Tells whether the press was the interface's.
    */
  def pointerCancel(): Boolean = {
    fresh()
    val was = held
    val drag = dragging
    val used = pressUsed
    held = null
    scroller = null
    dragging = false
    pressUsed = false
    if(was != null) {
      if(!drag) was.released(this, pointerX, pointerY, false)
      rehover()
    }
    used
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
    if(used) rehover()
    used || catches(x, y)
  }

  def textInput(text: String): Boolean = { fresh(); focusedWidget.exists(_.typed(this, text)) || shown.exists(_.modal) }

  /** A key goes to the control that has the focus, and then to the layers
    * within reach from the top down. Escape closes the topmost layer that can
    * be closed.
    *
    * Tab moves the focus through the controls within reach, once the interface
    * has the keyboard: when a modal layer is up, or a control has the focus.
    * Otherwise Tab is a key of the game as any other, however many buttons
    * there are around it. A game that wants its player to go through those
    * with Tab gives one the focus first, with [[focus]].
    */
  def keyDown(key: Keys.Key, shift: Boolean = false): Boolean = {
    fresh()
    if(key == Keys.Escape && focusedWidget.exists(_.editsText)) { setFocus(""); true }
    else if(focusedWidget.exists(_.keyed(this, key))) true
    else if(key == Keys.Tab && (shown.exists(_.modal) || focusedWidget.nonEmpty)) {
      val all = roots.flatMap(focusables)
      if(all.isEmpty) true
      else {
        showFocus = true
        val current = all.indexWhere(focuses)
        val next = if(shift) (if(current <= 0) all.size - 1 else current - 1) else (current + 1) % all.size
        setFocus(pathOf(all(next)))
        true
      }
    } else {
      val used = reachable.reverseIterator.exists { layer =>
        if(layer.keys(key)) true
        else if(key == Keys.Escape && layer.close.nonEmpty) { layer.close.get(); true }
        else false
      }
      if(used) changed()
      used || shown.exists(_.modal)
    }
  }

  /** A key that is held down repeats for the control that edits text. */
  def keyRepeated(key: Keys.Key): Boolean = {
    fresh()
    focusedWidget.exists(w => w.editsText && key != Keys.Enter && w.keyed(this, key))
  }

  private def focusables(w: Widget): Vector[Widget] = (if(w.focusable) Vector(w) else Vector.empty) ++ w.children.flatMap(focusables)
}

object Interface {
  /** Larger than any screen: the room given to what has no limit that way. */
  val Unbounded: Float = 1e6f
}
