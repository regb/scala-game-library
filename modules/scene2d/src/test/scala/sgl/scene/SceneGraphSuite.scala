package sgl
package scene

import org.scalatest.funsuite.AnyFunSuite

class SceneGraphSuite extends AnyFunSuite {

  object TestApp extends SceneGraphComponent with ViewportComponent with TestCanvasProvider with TestSystemProvider
  import TestApp.*

  private class Button(x: Float, y: Float) extends SceneNode(x, y, 10f, 10f) {
    var seen = Vector.empty[String]
    override def update(dt: Long): Unit = ()
    override def render(canvas: Graphics.Canvas): Unit = ()
    override def notifyDown(x: Float, y: Float): Unit = seen :+= "down"
    override def notifyUp(x: Float, y: Float): Unit = seen :+= "up"
    override def notifyClick(x: Float, y: Float): Unit = seen :+= "click"
    override def notifyPointerLeave(): Unit = seen :+= "leave"
  }

  // Two buttons side by side, with room around them.
  private def scene(): (SceneGraph, Button, Button) = {
    val graph = new SceneGraph(100, 100, new Viewport(100, 100))
    val left = new Button(10f, 10f)
    val right = new Button(30f, 10f)
    graph.addNode(left)
    graph.addNode(right)
    (graph, left, right)
  }

  test("a touch that goes down and up on a node clicks it") {
    val (graph, left, right) = scene()
    assert(graph.touchDown(15, 15, 0))
    assert(graph.touchUp(15, 15, 0))
    assert(left.seen == Vector("down", "up", "click") && right.seen.isEmpty)
    assert(!graph.touchDown(60, 60, 0) && !graph.touchUp(60, 60, 0), "beside the nodes")
  }

  test("a touch that is cancelled leaves the node without a click") {
    val (graph, left, _) = scene()
    assert(graph.touchDown(15, 15, 0))
    assert(graph.touchCancel(15, 15, 0))
    assert(left.seen == Vector("down", "leave"))
    assert(!graph.touchCancel(15, 15, 0), "it is over")
    // The pointer is free for another touch.
    assert(graph.touchDown(15, 15, 0) && graph.touchUp(15, 15, 0))
    assert(left.seen == Vector("down", "leave", "down", "up", "click"))
  }

  test("the mouse and the first fingers are apart") {
    val (graph, left, right) = scene()
    assert(graph.mouseDown(15, 15, Input.MouseButtons.Left))
    assert(graph.touchDown(35, 15, 0))
    assert(graph.touchDown(35, 15, 1))
    assert(graph.touchUp(35, 15, 1) && graph.touchUp(35, 15, 0))
    assert(graph.mouseUp(15, 15, Input.MouseButtons.Left))
    assert(left.seen == Vector("down", "up", "click"))
    assert(right.seen == Vector("down", "down", "up", "click", "up", "click"))
  }

  test("a mouse that leaves the node it pressed does not click it") {
    val (graph, left, _) = scene()
    assert(graph.mouseDown(15, 15, Input.MouseButtons.Left))
    val _ = graph.mouseMoved(60, 60)
    val _ = graph.mouseMoved(15, 15)
    assert(graph.mouseUp(15, 15, Input.MouseButtons.Left))
    assert(left.seen == Vector("down", "leave", "up"))
  }
}
