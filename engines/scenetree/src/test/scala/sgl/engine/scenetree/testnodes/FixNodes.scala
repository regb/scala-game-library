package sgl.engine.scenetree.testnodes

import sgl.engine.scenetree._

/** Slots that take a subclass of what a signal carries, or anything. */
class Watcher extends Node {
  var players = 0
  var anything: Vector[Any] = Vector.empty
  @slot def onPlayer(player: Player): Unit = if(player != null) players += 1
  @slot def onAnything(value: Any): Unit = anything :+= value
}

object Watcher {
  given NodeType[Watcher] = NodeType.derived
}

/** A node that uses Godot's spellings for input inside its callbacks. */
class Jumper extends Node2D {
  var log: Vector[String] = Vector.empty
  override def input(event: InputEvent): Unit = {
    if(event.isActionPressed("jump")) log :+= "pressed"
    if(event.isActionPressed("jump", allowEcho = true) && event.isEcho) log :+= "echo"
    if(event.isActionReleased("jump")) log :+= "released"
    if(event.isActionPressed("jump") && Input.isActionJustPressed("jump")) log :+= "just"
    if(event.isPressed && !event.isAction("jump")) log :+= "other"
  }
  override def physicsProcess(delta: Float): Unit = {
    val direction = Input.getVector("left", "right", "up", "down")
    if(direction.x != 0 || direction.y != 0) position = position + direction
  }
}

object Jumper {
  given NodeType[Jumper] = NodeType.derived
}

/** A class that overrides the slot of a trait: one slot, the class's. */
class StrongHealth extends Node2D with QaHealth {
  @slot override def heal(): Unit = hp += 5
}

object StrongHealth {
  given NodeType[StrongHealth] = NodeType.derived
}

object FixRegistry {
  val registry: NodeRegistry = QaRegistry.registry ++ NodeTypes.of[(Watcher, Jumper, StrongHealth)]
}
