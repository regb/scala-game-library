package sgl.editor.model

import scala.collection.mutable

/** A change to a document that can be undone, Godot's `UndoRedo` action.
  *
  * Panels never change nodes: they make commands and hand them to the
  * document. A command reads what it needs to undo when it runs (the index of
  * a node, its owners, a value), not when it is made, so that commands of a
  * batch see the state left by the ones before them.
  */
trait EditCommand {
  /** What the Edit menu and the History dock show: "Set position". */
  def name: String

  def run(): Unit

  def undo(): Unit

  /** This command and `next`, run after it, as one step: the steps of one
    * drag of a number field become one change. None when they cannot be one.
    */
  def mergeWith(next: EditCommand): Option[EditCommand] = None
}

/** Commands run in order and undone in reverse, as one step. */
final class Batch(val name: String, val commands: Vector[EditCommand]) extends EditCommand {
  def run(): Unit = commands.foreach(_.run())
  def undo(): Unit = commands.reverseIterator.foreach(_.undo())

  override def mergeWith(next: EditCommand): Option[EditCommand] = next match {
    case b: Batch if b.commands.size == commands.size =>
      val merged = commands.zip(b.commands).map((a, c) => a.mergeWith(c))
      if(merged.forall(_.isDefined)) Some(new Batch(name, merged.map(_.get))) else None
    case _ => None
  }
}

/** The undo and redo stacks of a document, and where it was saved.
  *
  * A command run with `mergeable` stays open: the next mergeable command is
  * merged into it if it can be (see [[EditCommand.mergeWith]]), until
  * [[seal]] closes it, at the end of a drag or an edit.
  */
final class UndoHistory {
  private final case class Entry(command: EditCommand, id: Long)

  private val done = mutable.ArrayBuffer.empty[Entry]
  private val undone = mutable.ArrayBuffer.empty[Entry]
  private var nextId = 1L
  private var open = false
  // The entry on top when saved: 0 for none, -1 when that state is gone.
  private var savedTop = 0L

  private def entry(command: EditCommand): Entry = {
    val e = Entry(command, nextId)
    nextId += 1
    e
  }

  private def topId: Long = done.lastOption.map(_.id).getOrElse(0L)

  /** Runs a command and makes it the last step. */
  def execute(command: EditCommand, mergeable: Boolean = false): Unit = {
    command.run()
    if(undone.nonEmpty) {
      // The saved state was among the steps undone: it cannot be reached.
      if(undone.exists(_.id == savedTop)) savedTop = -1L
      undone.clear()
    }
    val merged = if(mergeable && open && done.nonEmpty) done.last.command.mergeWith(command) else None
    merged match {
      case Some(m) =>
        if(done.last.id == savedTop) savedTop = -1L
        done(done.length - 1) = entry(m)
      case None => done += entry(command)
    }
    open = mergeable
  }

  /** Closes the last step to merges. */
  def seal(): Unit = open = false

  def canUndo: Boolean = done.nonEmpty
  def canRedo: Boolean = undone.nonEmpty

  def undoName: Option[String] = done.lastOption.map(_.command.name)
  def redoName: Option[String] = undone.lastOption.map(_.command.name)

  /** Undoes the last step. Returns its name. */
  def undo(): Option[String] = {
    open = false
    if(done.isEmpty) None
    else {
      val e = done.remove(done.length - 1)
      e.command.undo()
      undone += e
      Some(e.command.name)
    }
  }

  /** Runs again the last step undone. Returns its name. */
  def redo(): Option[String] = {
    open = false
    if(undone.isEmpty) None
    else {
      val e = undone.remove(undone.length - 1)
      e.command.run()
      done += e
      Some(e.command.name)
    }
  }

  /** The names of the steps, oldest first, and how many are done. */
  def steps: (Vector[String], Int) = ((done ++ undone.reverseIterator).map(_.command.name).toVector, done.length)

  /** Remembers the current state as the saved one. */
  def markSaved(): Unit = {
    savedTop = topId
    open = false
  }

  /** Whether the document is as it was saved. */
  def isAtSaved: Boolean = savedTop == topId

  /** Takes the current state as one that differs from the saved file, as
    * after [[clear]] on a document with unsaved changes.
    */
  def markUnsaved(): Unit = savedTop = -1L

  /** Forgets every step. */
  def clear(): Unit = {
    done.clear()
    undone.clear()
    open = false
    savedTop = 0L
  }
}
