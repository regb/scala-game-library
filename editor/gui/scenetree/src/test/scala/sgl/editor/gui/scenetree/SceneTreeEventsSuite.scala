package sgl.editor.gui.scenetree

import org.scalatest.funsuite.AnyFunSuite

import sgl.Input.{Keys, MouseButtons, ScrollUnits}
import sgl.editor.gui.GuiEvent
import sgl.engine.scenetree.InputEvent
import sgl.geometry.Vec2

class SceneTreeEventsSuite extends AnyFunSuite {
  test("events of the toolkit become the same events of the engine") {
    val p = Vec2(3f, 4f)
    assert(SceneTreeEvents.toInputEvent(GuiEvent.Key(Keys.A, pressed = true, echo = true)).contains(InputEvent.Key(Keys.A, pressed = true, echo = true)))
    assert(SceneTreeEvents.toInputEvent(GuiEvent.MouseButton(MouseButtons.Right, pressed = false, p)).contains(InputEvent.MouseButton(MouseButtons.Right, pressed = false, p)))
    assert(SceneTreeEvents.toInputEvent(GuiEvent.MouseMotion(p, Vec2(1f, 0f))).contains(InputEvent.MouseMotion(p, Vec2(1f, 0f))))
    assert(SceneTreeEvents.toInputEvent(GuiEvent.Scroll(Vec2(0f, 1f), ScrollUnits.Notches, p)).contains(InputEvent.Scroll(Vec2(0f, 1f), ScrollUnits.Notches, p)))
    assert(SceneTreeEvents.toInputEvent(GuiEvent.Text("é")).contains(InputEvent.Text("é")))
    assert(SceneTreeEvents.toInputEvent(GuiEvent.FocusLost).isEmpty)
  }
}
