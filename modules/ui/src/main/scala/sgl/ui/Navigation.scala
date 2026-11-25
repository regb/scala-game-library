package sgl.ui

/** Screens opened one from another: the last one is shown, and going back shows
  * the one it was opened from.
  */
final class ScreenStack[S] {
  private var open0 = Vector.empty[S]

  def top: Option[S] = open0.lastOption
  def isEmpty: Boolean = open0.isEmpty
  def depth: Int = open0.size
  def all: Vector[S] = open0

  /** Shows a screen, and nothing to go back to. */
  def open(screen: S): Unit = open0 = Vector(screen)
  /** Shows a screen over the one there is. One that is open already is gone back to. */
  def push(screen: S): Unit = {
    val at = open0.indexOf(screen)
    open0 = if(at >= 0) open0.take(at + 1) else open0 :+ screen
  }
  /** Opens a screen, or closes everything if it is the one that is shown. */
  def toggle(screen: S): Unit = if(top.contains(screen)) close() else open(screen)
  /** Shows what was there before, or nothing. */
  def back(): Unit = open0 = open0.dropRight(1)
  def close(): Unit = open0 = Vector.empty
}

/** What has to be answered, one after the other in the order it came up. */
final class PopupQueue[P] {
  private var waiting = Vector.empty[P]

  def current: Option[P] = waiting.headOption
  def isEmpty: Boolean = waiting.isEmpty
  def size: Int = waiting.size

  /** Adds one at the end, unless it waits already. */
  def add(popup: P): Unit = if(!waiting.contains(popup)) waiting :+= popup
  /** Drops one that has been answered, or has become pointless. */
  def remove(popup: P): Unit = waiting = waiting.filterNot(_ == popup)
  /** Has exactly these wait: those that did keep their place. */
  def keep(wanted: Seq[P]): Unit = waiting = waiting.filter(wanted.contains) ++ wanted.distinct.filterNot(waiting.contains)
  def clear(): Unit = waiting = Vector.empty
}
