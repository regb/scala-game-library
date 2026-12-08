package sgl.editor.model

import scala.collection.mutable
import scala.util.control.NonFatal

import sgl.editor.project.{FileWatcher, ProjectFiles}
import sgl.engine.scenetree._
import sgl.geometry.Vec2

/** Everything the editor knows, without any interface: the project, the
  * open scenes, the output, the running game. The panels are functions over
  * it; tests drive it directly.
  *
  * @param files the project's asset folder.
  * @param registry the node types of the game.
  * @param resources loads what is not a scene (textures, sounds).
  * @param viewportSize the size the game is made for: the outline in the
  *   viewport, and what controls anchor to while edited.
  * @param mainScene the scene Run Project starts.
  */
final class EditorModel(
  val files: ProjectFiles,
  val registry: NodeRegistry,
  val resources: ResourceLoader,
  val viewportSize: Vec2,
  val mainScene: String,
  val log: OutputLog = new OutputLog
) {

  /** Loads the scenes of the documents, from the files of the project. */
  val loader: SceneLoader = new SceneLoader(registry, path => files.readText(path), resources)

  /** The host of the trees of the documents: the game's size, the loader. */
  val host: TreeHost = TreeHost.headless(viewportSize, loader)

  private val docs = mutable.ArrayBuffer.empty[SceneDocument]
  private var currentIndex = -1

  val watcher: FileWatcher = new FileWatcher(files)

  val play: PlayController = new PlayController(this)

  /** The open scenes, in the order of their tabs. */
  def documents: Vector[SceneDocument] = docs.toVector

  def current: Option[SceneDocument] = docs.lift(currentIndex)

  def currentTab: Int = currentIndex

  def select(index: Int): Unit = if(index >= 0 && index < docs.length) currentIndex = index

  def select(doc: SceneDocument): Unit = select(docs.indexOf(doc))

  /** Moves a tab, as dragging it does. */
  def moveTab(from: Int, to: Int): Unit = if(from != to && from >= 0 && to >= 0 && from < docs.length && to < docs.length) {
    val selected = current
    val d = docs.remove(from)
    docs.insert(to, d)
    selected.foreach(select)
  }

  /** The scenes of the project, for Open Scene and the main scene. */
  def sceneFiles: Vector[String] = files.list().filter(ProjectFiles.isScene)

  /** A new empty scene in a tab, Godot's Scene > New Scene. */
  def newScene(): SceneDocument = {
    val doc = SceneDocument.empty(loader, host)
    docs += doc
    currentIndex = docs.length - 1
    doc
  }

  /** Opens the scene at `path` in a tab, or shows its tab if it is open. */
  def open(path: String): Either[String, SceneDocument] = {
    val clean = ProjectFiles.normalize(path)
    docs.indexWhere(_.path == clean) match {
      case i if i >= 0 =>
        currentIndex = i
        Right(docs(i))
      case _ =>
        try {
          val doc = SceneDocument.open(clean, loader, host)
          docs += doc
          currentIndex = docs.length - 1
          log.info(s"Opened $clean")
          doc.loadWarnings.foreach(w => log.warning(w))
          Right(doc)
        } catch {
          case e: SceneError =>
            log.error(e.getMessage)
            Left(e.getMessage)
          case NonFatal(e) =>
            val message = s"Cannot open $clean: $e"
            log.error(message)
            Left(message)
        }
    }
  }

  /** Saves a document to its file. A scene never saved needs [[saveAs]]. */
  def save(doc: SceneDocument): Either[String, Unit] =
    if(doc.path.isEmpty) Left("The scene has no file yet: use Save Scene As")
    else write(doc, doc.path)

  /** Saves a document to another file, which becomes its own. */
  def saveAs(doc: SceneDocument, path: String): Either[String, Unit] = {
    val clean = ProjectFiles.normalize(path)
    val withExtension = if(clean.endsWith(".json")) clean else clean + ".scene.json"
    if(withExtension.isEmpty) Left("A scene needs a file name")
    else if(docs.exists(d => (d ne doc) && d.path == withExtension)) Left(s"$withExtension is open in another tab")
    else {
      val old = doc.path
      doc.path = withExtension
      val result = write(doc, withExtension)
      if(result.isLeft) doc.path = old
      result
    }
  }

  private def write(doc: SceneDocument, path: String): Either[String, Unit] =
    try {
      val text = doc.text
      files.writeText(path, text)
      watcher.acknowledge()
      loader.forget(path)
      doc.history.markSaved()
      log.info(s"Saved $path")
      Right(())
    } catch {
      case NonFatal(e) =>
        val message = s"Cannot save $path: ${e.getMessage}"
        log.error(message)
        Left(message)
    }

  /** Saves every document that has a file and changes. */
  def saveAll(): Vector[String] =
    docs.toVector.filter(d => d.isDirty && d.path.nonEmpty).flatMap(d => save(d).left.toOption)

  /** Closes a document, saved or not: asking first is the interface's job. */
  def close(doc: SceneDocument): Unit = {
    val at = docs.indexOf(doc)
    if(at >= 0) {
      docs.remove(at)
      doc.dispose()
      if(currentIndex >= docs.length) currentIndex = docs.length - 1
      else if(at < currentIndex) currentIndex -= 1
    }
  }

  /** Looks for files changed outside the editor: scenes are read again by
    * whoever loads them next, and an open scene without changes is reloaded.
    * Returns the paths changed.
    */
  def pollFiles(): Set[String] = {
    val changed = watcher.poll()
    changed.foreach(loader.forget)
    changed.foreach { path =>
      docs.indexWhere(d => d.path == path && !d.isDirty) match {
        case i if i >= 0 && files.exists(path) =>
          try {
            val old = docs(i)
            val fresh = SceneDocument.open(path, loader, host)
            docs(i) = fresh
            old.dispose()
            log.info(s"Reloaded $path, changed on disk")
            fresh.loadWarnings.foreach(w => log.warning(w))
          } catch {
            case NonFatal(e) => log.warning(s"$path changed on disk and cannot be read: ${e.getMessage}")
          }
        case _ => ()
      }
    }
    changed
  }

  /** The text of a scene as the editor has it: the open document, unsaved
    * changes included, else the file.
    */
  def sceneText(path: String): Option[String] =
    docs.find(d => d.path == path && d.root.isDefined).flatMap(d => try Some(d.text) catch { case NonFatal(_) => None })
      .orElse(files.readText(path))

  /** A fresh loader for a run: scenes as [[sceneText]] gives them. */
  def runLoader(): SceneLoader = new SceneLoader(registry, sceneText, resources)

  /** Undo in the current document. */
  def undo(): Unit = current.foreach(d => d.undo() match {
    case Some(name) => log.info(s"Undo: $name")
    case None => ()
  })

  def redo(): Unit = current.foreach(d => d.redo() match {
    case Some(name) => log.info(s"Redo: $name")
    case None => ()
  })
}
