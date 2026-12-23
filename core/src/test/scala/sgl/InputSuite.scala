package sgl

import org.scalatest.funsuite.AnyFunSuite

class InputSuite extends AnyFunSuite {
  test("text and repeated keys go to the first processor that handles them, and change no state") {
    var seen = Vector.empty[String]
    class Log(name: String, handles: String) extends InputProcessor {
      override def textInput(text: String): Boolean = { seen :+= s"$name $text"; text == handles }
      override def keyRepeated(key: Input.Keys.Key): Boolean = { seen :+= s"$name $key"; key.toString == handles }
    }
    try {
      Input.setInputProcessor(new CombinedInputProcessor(new Log("first", "a"), new Log("second", "Tab")))
      assert(Input.inputProcessor.textInput("a"))
      assert(!Input.inputProcessor.textInput("b"))
      assert(Input.inputProcessor.keyRepeated(Input.Keys.Tab))
      assert(seen == Vector("first a", "first b", "second b", "first Tab", "second Tab"))
      assert(!Input.isKeyPressed(Input.Keys.Tab))
    } finally Input.clearInputProcessor()
  }

  test("Shift, Control, Alt and Meta are down while the left or the right one is") {
    import Input.Keys
    Input.setInputProcessor(new InputProcessor {})
    try {
      val events = Input.inputProcessor
      for((either, left, right) <- Seq(
        (Keys.Shift, Keys.LeftShift, Keys.RightShift), (Keys.Control, Keys.LeftControl, Keys.RightControl),
        (Keys.Alt, Keys.LeftAlt, Keys.RightAlt), (Keys.Meta, Keys.LeftMeta, Keys.RightMeta)
      )) {
        assert(!Input.isKeyPressed(either))
        for(key <- Seq(left, right)) {
          events.keyDown(key)
          assert(Input.isKeyPressed(either), key)
          events.keyUp(key)
          assert(!Input.isKeyPressed(either), key)
        }
        events.keyDown(left)
        events.keyDown(right)
        events.keyUp(left)
        assert(Input.isKeyPressed(either) && !Input.isKeyPressed(left))
        events.keyUp(right)
        assert(!Input.isKeyPressed(either))
      }
    } finally Input.clearInputProcessor()
  }

  test("Shift, Control, Alt and Meta match either key of an event") {
    import Input.Keys
    def name(key: Keys.Key): String = key match {
      case Keys.Shift() => "shift"
      case Keys.Control() => "control"
      case Keys.Alt() => "alt"
      case Keys.Meta() => "meta"
      case _ => "other"
    }
    assert(Seq(Keys.LeftShift, Keys.RightShift).forall(name(_) == "shift"))
    assert(Seq(Keys.LeftControl, Keys.RightControl).forall(name(_) == "control"))
    assert(Seq(Keys.LeftAlt, Keys.RightAlt).forall(name(_) == "alt"))
    assert(Seq(Keys.LeftMeta, Keys.RightMeta).forall(name(_) == "meta"))
    assert(Seq(Keys.A, Keys.Space, Keys.Tab).forall(name(_) == "other"))
  }

  test("what an event could never be equal to does not compile") {
    val key: Input.Keys.Key = Input.Keys.LeftShift
    assert(key == Input.Keys.LeftShift)
    assertDoesNotCompile("key == Input.Keys.Shift")
    assertDoesNotCompile("key match { case Input.Keys.Shift => true; case _ => false }")
    assertDoesNotCompile("Input.inputProcessor.keyDown(Input.Keys.Shift)")
  }

  test("each button of the mouse is down until it comes up, and the pointer is the left one") {
    import Input.MouseButtons._
    Input.setInputProcessor(new InputProcessor {})
    try {
      val events = Input.inputProcessor
      events.mouseDown(1, 2, Right)
      assert(Input.isMousePressed(Right) && !Input.isMousePressed && !Input.isPointerPressed)
      events.mouseDown(3, 4, Left)
      events.mouseUp(3, 4, Right)
      assert(Input.isMousePressed && Input.isPointerPressed && !Input.isMousePressed(Right))
      assert((Input.mouseX, Input.mouseY) == (3, 4))
      events.mouseDown(3, 4, Other(8))
      events.mouseUp(3, 4, Left)
      assert(!Input.isMousePressed && Input.isMousePressed(Other(8)) && !Input.isPointerPressed)
      events.mouseUp(3, 4, Other(8))
      assert(!Input.isMousePressed(Other(8)))
    } finally Input.clearInputProcessor()
  }

  test("system action declarations follow the active input processor") {
    var configurationChanges = 0
    val listener = new InputConfigurationListener {
      override def onInputConfigurationChanged(): Unit = configurationChanges += 1
    }
    val processor = new InputProcessor {}

    Input.addInputConfigurationListener(listener)
    try {
      Input.setInputProcessor(processor, Set(InputActions.Back))
      assert(Input.handlesSystemAction(InputActions.Back))
      assert(configurationChanges == 1)

      Input.setInputProcessor(processor)
      assert(!Input.handlesSystemAction(InputActions.Back))
      assert(configurationChanges == 2)

      Input.setInputProcessor(processor, Set(InputActions.Back))
      Input.clearInputProcessor()
      assert(!Input.handlesSystemAction(InputActions.Back))
      assert(configurationChanges == 4)
    } finally {
      Input.removeInputConfigurationListener(listener)
      Input.clearInputProcessor()
    }
  }
}
