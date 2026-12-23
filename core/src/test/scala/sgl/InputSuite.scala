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

  test("a cancelled touch is a touch that is lifted, unless a game tells them apart") {
    var seen = Vector.empty[String]
    class Plain extends InputProcessor {
      override def touchUp(x: Int, y: Int, pointer: Int): Boolean = { seen :+= s"up $x,$y $pointer"; false }
    }
    class Careful extends Plain {
      override def touchCancel(x: Int, y: Int, pointer: Int): Boolean = { seen :+= s"cancel $x,$y $pointer"; true }
    }
    try {
      Input.setInputProcessor(new CombinedInputProcessor(new Plain, new Careful))
      val events = Input.inputProcessor
      events.touchDown(3, 4, 2)
      assert(Input.isTouched(2))
      assert(events.touchCancel(5, 6, 2))
      // Its state is that of a touch that ended, where it was last.
      assert(!Input.isTouched(2) && Input.touchX(2) == 5 && Input.touchY(2) == 6)
      assert(seen == Vector("up 5,6 2", "cancel 5,6 2"))
    } finally Input.clearInputProcessor()
  }

  test("a cancelled pointer is a pointer that is lifted, unless a game tells them apart") {
    var seen = Vector.empty[String]
    class Plain extends InputProcessor with PointerInputProcessor {
      override def pointerUp(x: Int, y: Int, pointer: Int, button: Input.MouseButtons.MouseButton): Boolean = {
        seen :+= s"up $pointer $button"
        true
      }
    }
    val _ = (new Plain).touchCancel(1, 1, 3)
    val careful = new Plain {
      override def pointerCancel(x: Int, y: Int, pointer: Int): Boolean = { seen :+= s"cancel $pointer"; true }
    }
    val _ = careful.touchCancel(1, 1, 4)
    val _ = careful.touchUp(1, 1, 4)
    assert(seen == Vector("up 3 Left", "cancel 4", "up 4 Left"))
  }

  test("the mouse is a pointer of its own, which is no finger") {
    var seen = Vector.empty[String]
    val pointers = new InputProcessor with PointerInputProcessor {
      override def pointerDown(x: Int, y: Int, pointer: Int, button: Input.MouseButtons.MouseButton): Boolean = {
        seen :+= s"down $pointer"
        true
      }
      override def pointerMoved(x: Int, y: Int, pointer: Int): Boolean = { seen :+= s"moved $pointer"; true }
      override def pointerUp(x: Int, y: Int, pointer: Int, button: Input.MouseButtons.MouseButton): Boolean = {
        seen :+= s"up $pointer"
        true
      }
    }
    val mouse = PointerInputProcessor.MousePointer
    assert(!(0 to 9).contains(mouse))
    val _ = pointers.mouseDown(1, 1, Input.MouseButtons.Left)
    val _ = pointers.touchDown(2, 2, 0)
    val _ = pointers.touchDown(2, 2, 1)
    val _ = pointers.mouseMoved(3, 3)
    val _ = pointers.touchUp(2, 2, 1)
    val _ = pointers.mouseUp(3, 3, Input.MouseButtons.Left)
    assert(seen == Vector(s"down $mouse", "down 0", "down 1", s"moved $mouse", "up 1", s"up $mouse"))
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
