package sgl.engine.gameobject.extras

import sgl.geometry.Vec2

/** Screen boxes shared by HUD drawing and input. Reserve `notice` for a toast
  * or status message, even while no message is showing. It must not overlap
  * any panel. Both painting and input use top-left-origin pixels.
  */
final case class HudLayout(panels: Vector[UiBox], notice: Option[UiBox] = None) {
  require(notice.forall(box => !panels.exists(_.overlaps(box))), "A HUD notice must not overlap a panel")

  def overPanel(point: Vec2): Boolean = panels.exists(_.contains(point))

  /** Take input in the panels before sending remaining input to the game.
    * Call after any HUD widgets that should receive that input first.
    */
  def blockPanels(input: UiInput): Unit = panels.foreach(input.takeAll)
}
