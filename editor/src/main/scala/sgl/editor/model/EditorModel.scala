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
  * The scenes instanced by the open documents are those the [[loader]] keeps:
  * when one changes (saved here, or changed on disk), the documents that
  * instance it are made again from what they would save, so that their
  * instances are those of the new file with their overrides, as Godot
  * reloads them. Their undo history is cleared then (its steps hold the
  * nodes replaced); whether they have unsaved changes does not change.
  *
  * @param files the project's asset folder.
  * @param registry the node types of the game.
  * @param resources loads what is not a scene (textures, sounds).
  * @param viewportSize the size the game is made for: the outline in the
  *   viewport, and what controls anchor to while edited.
  * @param mainScene the scene Run Project starts.
  * @param userSettings the user's settings, outside of the project: in
  *   memory unless given, so that a model made by a test never reads or
  *   writes the user's file.
  */
final class EditorModel(
  val files: ProjectFiles,
  initialRegistry: NodeRegistry,
  val resources: ResourceLoader,
  initialViewportSize: Vec2,
  initialMainScene: String,
  val log: OutputLog = new OutputLog,
  val userSettings: UserSettings = UserSettings.inMemory()
) {

  private var registryValue = initialRegistry
  private var viewportSizeValue = initialViewportSize
  private var mainSceneValue = initialMainScene
  private var loaderValue = makeLoader()
  private var hostValue = TreeHost.headless(viewportSizeValue, loaderValue)

  // A value of a scene that the code cannot read any more (its property
  // changed type) is skipped with a warning, so that the scene still opens.
  private def makeLoader(registry: NodeRegistry = registryValue): SceneLoader = {
    val l = new SceneLoader(registry, path => files.readText(path), resources)
    l.lenientValues = true
    l
  }

  /** The node types of the game, those of the code loaded last. */
  def registry: NodeRegistry = registryValue

  /** The size the game is made for: the outline in the viewport, and what
    * controls anchor to while edited.
    */
  def viewportSize: Vec2 = viewportSizeValue

  /** The scene Run Project starts. */
  def mainScene: String = mainSceneValue

  /** Loads the scenes of the documents, from the files of the project. */
  def loader: SceneLoader = loaderValue

  /** The host of the trees of the documents: the game's size, the loader. */
  def host: TreeHost = hostValue

  /** The settings of the editor: the project's `.sgl-editor/settings.json`,
    * and the user's own file for those that run a program.
    */
  var settings: EditorSettings = EditorSettings.load(files, userSettings, log)

  /** Changes the settings, and keeps them. */
  def changeSettings(update: EditorSettings => EditorSettings): Unit = {
    val before = settings
    settings = update(settings)
    try EditorSettings.save(files, userSettings, before, settings)
    catch { case NonFatal(e) => log.warning(s"Cannot save the editor settings: ${e.getMessage}") }
  }

  private val docs = mutable.ArrayBuffer.empty[SceneDocument]
  private var currentIndex = -1

  val watcher: FileWatcher = new FileWatcher(files)

  val play: PlayController = new PlayController(this)

  /** The scenes with unsaved changes that changed on disk, waiting for the
    * user to say which to keep: Godot's "Files changed on disk" dialog.
    */
  val conflicts: mutable.LinkedHashSet[String] = mutable.LinkedHashSet.empty

  /** The scenes opened most recently first, for Scene > Open Recent. */
  private val recentList = mutable.ArrayBuffer.empty[String]

  def recent: Vector[String] = recentList.toVector

  /** Puts a path first among the recent scenes, as opening or saving does. */
  def noteRecent(path: String): Unit = if(path.nonEmpty) {
    recentList -= path
    recentList.insert(0, path)
    if(recentList.length > EditorModel.RecentCount) recentList.remove(EditorModel.RecentCount, recentList.length - EditorModel.RecentCount)
  }

  /** Replaces the recent scenes, from a saved session. */
  def setRecent(paths: Seq[String]): Unit = {
    recentList.clear()
    recentList ++= paths.distinct.take(EditorModel.RecentCount)
  }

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
  def open(path: String): Either[String, SceneDocument] =
    ProjectFiles.clean(path) match {
      case Left(error) =>
        log.error(s"Cannot open $path: $error")
        Left(error)
      case Right(clean) =>
        docs.indexWhere(_.path == clean) match {
          case i if i >= 0 =>
            currentIndex = i
            Right(docs(i))
          case _ =>
            try {
              val doc = SceneDocument.open(clean, loader, host)
              docs += doc
              currentIndex = docs.length - 1
              noteRecent(clean)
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

  /** The scene file a path typed for Save As names: cleaned, in the
    * project, with `.scene.json` added when it has no `.json`, and a name.
    */
  def sceneFileFor(path: String): Either[String, String] =
    ProjectFiles.clean(path).flatMap { clean =>
      val withExtension = if(clean.endsWith(".json")) clean else clean + ".scene.json"
      val name = ProjectFiles.nameOf(withExtension).stripSuffix(".json").stripSuffix(".scene")
      if(name.isEmpty || name.startsWith(".") || path.trim.endsWith("/")) Left(s"'$path' is not a name for a scene: it needs a file name")
      else Right(withExtension)
    }

  /** Saves a document to another file, which becomes its own. A file that
    * exists is not replaced unless `overwrite`: Godot asks first.
    */
  def saveAs(doc: SceneDocument, path: String, overwrite: Boolean = false): Either[String, Unit] =
    sceneFileFor(path) match {
      case Left(error) => Left(error)
      case Right(target) =>
        if(docs.exists(d => (d ne doc) && d.path == target)) Left(s"$target is open in another tab")
        else if(!overwrite && target != doc.path && files.exists(target)) Left(s"$target already exists")
        else {
          val old = doc.path
          doc.path = target
          val result = write(doc, target)
          if(result.isLeft) doc.path = old
          else noteRecent(target)
          result
        }
    }

  private def write(doc: SceneDocument, path: String): Either[String, Unit] =
    try {
      val data = doc.pack().data
      val text = data.write
      sceneChanged(Set(path), Set(doc)) {
        files.writeText(path, text)
        watcher.acknowledge()
      }
      doc.wrote(data)
      doc.history.markSaved()
      conflicts -= path
      log.info(s"Saved $path")
      if(doc.dropsOnSave.nonEmpty) {
        log.warning(s"$path no longer has what the game's code dropped: ${doc.dropsOnSave.mkString("; ")}")
        doc.acceptDrops()
      }
      Right(())
    } catch {
      case NonFatal(e) =>
        val message = s"Cannot save $path: ${e.getMessage}"
        log.error(message)
        Left(message)
    }

  /** Changes the scenes at `paths` with `change` (which writes them), and
    * makes again the instances of them in the open documents, but those of
    * `skip`. Each document is packed before the change, while the loader
    * still has the scenes its instances were made from.
    */
  private def sceneChanged(paths: Set[String], skip: Set[SceneDocument])(change: => Unit): Unit = {
    val affected = docs.toVector.filter(d => !skip.contains(d) && d.root.isDefined && paths.exists(d.dependsOn))
    val packed = affected.flatMap { d =>
      try Some(d -> d.keptData)
      catch {
        case NonFatal(e) =>
          log.warning(s"${d.title} instances ${paths.mkString(", ")}, which changed, but it cannot be packed to follow it: ${e.getMessage}")
          None
      }
    }
    change
    paths.foreach(loader.forget)
    packed.foreach((d, data) => rebuild(d, data, s"${paths.toVector.sorted.mkString(", ")} changed"))
  }

  // A document made again from its packed data, and what is said about it.
  private def rebuild(doc: SceneDocument, data: SceneData, why: String): Unit =
    doc.rebuild(data) match {
      case Right(dropped) =>
        log.info(s"Updated the instances in ${doc.title}: $why (its undo history is cleared)")
        dropped.foreach(d => log.warning(s"${doc.title}: dropped $d"))
      case Left(error) =>
        log.warning(s"${doc.title} cannot follow: $why: $error")
    }

  /** Saves every document that has a file and changes, but those that
    * cannot be made with the game's code as it is, and those whose saving
    * would drop what the code no longer has ([[SceneDocument.dropsOnSave]]):
    * those wait for a save by hand. Returns why each one not saved was not.
    */
  def saveAll(): Vector[String] =
    docs.toVector.filter(d => d.isDirty && d.path.nonEmpty).flatMap { d =>
      if(d.unloadable.isDefined) Some(s"${d.path} is not saved: it cannot be made with the game's code as it is")
      else if(d.dropsOnSave.nonEmpty)
        Some(s"${d.path} is not saved: saving it would drop what the game's code no longer has " +
          s"(${d.dropsOnSave.mkString("; ")}). Save it by hand (Ctrl+S) to drop it")
      else save(d).left.toOption
    }

  /** Closes a document, saved or not: asking first is the interface's job. */
  def close(doc: SceneDocument): Unit = {
    val at = docs.indexOf(doc)
    if(at >= 0) {
      docs.remove(at)
      doc.dispose()
      conflicts -= doc.path
      if(currentIndex >= docs.length) currentIndex = docs.length - 1
      else if(at < currentIndex) currentIndex -= 1
    }
  }

  /** Looks for files changed outside the editor: scenes are read again by
    * whoever loads them next, an open scene without changes is reloaded, and
    * the instances of a changed scene in the open ones are made again. An
    * open scene with unsaved changes is not reloaded: it is added to
    * [[conflicts]], for the user to choose. Returns the paths changed.
    */
  def pollFiles(): Set[String] = {
    val changed = watcher.poll()
    if(changed.nonEmpty) {
      val scenes = changed.filter(p => ProjectFiles.isScene(p) && files.exists(p))
      val reloaded = docs.toVector.filter(d => scenes.contains(d.path) && !d.isDirty)
      sceneChanged(scenes, reloaded.toSet)(())
      changed.foreach(loader.forget)
      reloaded.foreach(reloadFromDisk)
      docs.toVector.filter(d => scenes.contains(d.path) && d.isDirty).foreach { d =>
        conflicts += d.path
        log.warning(s"${d.path} changed on disk while it has unsaved changes here: reload it, or keep these changes " +
          "(the next save replaces the file)")
      }
    }
    changed
  }

  /** Reads an open scene again from its file, dropping its unsaved changes:
    * a new document takes its tab.
    */
  def reloadFromDisk(doc: SceneDocument): Either[String, SceneDocument] = {
    val i = docs.indexOf(doc)
    if(i < 0) Left(s"$doc is not open")
    else if(!files.exists(doc.path)) Left(s"${doc.path} is not on disk")
    else
      try {
        val fresh = SceneDocument.open(doc.path, loader, host)
        docs(i) = fresh
        doc.dispose()
        conflicts -= doc.path
        log.info(s"Reloaded ${doc.path}, changed on disk")
        fresh.loadWarnings.foreach(w => log.warning(w))
        Right(fresh)
      } catch {
        case NonFatal(e) =>
          val message = s"${doc.path} changed on disk and cannot be read: ${e.getMessage}"
          log.warning(message)
          Left(message)
      }
  }

  /** Keeps the unsaved changes of a scene that changed on disk: the next
    * save replaces the file.
    */
  def keepMine(path: String): Unit = {
    conflicts -= path
    log.info(s"Kept the changes to $path made here; saving it replaces the file on disk")
  }

  /** Renames a file of the project, as the FileSystem dock does, and what
    * refers to it: the tab of the scene if it is open, and the scenes that
    * instance it or use it as a resource, on disk and open (made again with
    * the new path; their unsaved changes are kept). Returns the scenes
    * updated.
    */
  def renameFile(from: String, to: String): Either[String, Vector[String]] =
    (for {
      src <- ProjectFiles.clean(from)
      dst <- ProjectFiles.clean(to)
      _ <- if(!files.exists(src)) Left(s"$src does not exist") else Right(())
      _ <- if(src == dst) Left("The name is the same") else Right(())
      _ <- if(files.exists(dst) || docs.exists(_.path == dst)) Left(s"$dst already exists") else Right(())
      _ <- if(ProjectFiles.isScene(src) && !ProjectFiles.isScene(dst)) Left(s"A scene keeps the extension .scene.json: $dst") else Right(())
    } yield (src, dst)).flatMap { (src, dst) =>
      def moved(data: SceneData): SceneData =
        data.copy(resources = data.resources.map(r => if(r.path == src) r.copy(path = dst) else r))
      try {
        // The open scenes that refer to it, packed before anything moves.
        val renamedDoc = docs.find(_.path == src)
        val referring = docs.toVector.filter(d => !renamedDoc.contains(d) && d.root.isDefined).flatMap { d =>
          try {
            val data = d.keptData
            if(data.resources.exists(_.path == src)) Some(d -> moved(data)) else None
          } catch { case NonFatal(_) => None }
        }
        files.rename(src, dst)
        // The scene files on disk that refer to it.
        val updated = files.list().filter(p => ProjectFiles.isScene(p) && p != dst).flatMap { p =>
          files.readText(p).flatMap { text =>
            try {
              val data = SceneData.parse(text, p)
              if(data.resources.exists(_.path == src)) {
                files.writeText(p, moved(data).write)
                Some(p)
              } else None
            } catch { case NonFatal(_) => None }
          }
        }
        watcher.acknowledge()
        loader.forget(src)
        loader.forget(dst)
        updated.foreach(loader.forget)
        renamedDoc.foreach { d =>
          d.path = dst
          d.root.foreach(r => if(r.sceneFilePath == src) r.sceneFilePath = dst)
          conflicts -= src
        }
        recentList.indexOf(src) match {
          case i if i >= 0 => recentList(i) = dst
          case _ => ()
        }
        referring.foreach((d, data) => rebuild(d, data, s"$src was renamed to $dst"))
        val names = (updated ++ referring.map(_._1.path)).distinct.sorted
        log.info(s"Renamed $src to $dst${if(names.isEmpty) "" else s"; updated ${names.mkString(", ")}"}")
        Right(names)
      } catch {
        case NonFatal(e) =>
          val message = s"Cannot rename $src to $dst: ${e.getMessage}"
          log.error(message)
          Left(message)
      }
    }

  /** Saves a node and what is below it as a new scene, and puts an instance
    * of it in its place, Godot's "Save Branch as Scene". The file stays when
    * the replacement is undone, as in Godot.
    */
  def saveBranchAsScene(doc: SceneDocument, node: Node, path: String, overwrite: Boolean = false): Either[String, Node] =
    for {
      target <- sceneFileFor(path)
      _ <- if(doc.root.exists(_ eq node)) Left("The root is the whole scene: use Save Scene As") else Right(())
      _ <- if(!doc.contains(node)) Left(s"$node is not in the scene") else Right(())
      _ <- doc.foreignReason(node, "saved as a scene").toLeft(())
      _ <- if(doc.isInstance(node)) Left(s"${node.name} is an instance of ${node.sceneFilePath} already") else Right(())
      _ <- if(target == doc.path || docs.exists(_.path == target)) Left(s"$target is open: close it first") else Right(())
      _ <- if(!overwrite && files.exists(target)) Left(s"$target already exists") else Right(())
      text <-
        try {
          val copy = NodeCopier.copy(node, doc.root.get, loader)
          copy.selfAndDescendants.foreach(n => if((n ne copy) && n.owner.isEmpty) n.owner = Some(copy))
          // The connections inside the branch go with it.
          node.selfAndDescendants.filter(n => doc.isOwned(n)).foreach { from =>
            doc.typeOf(from).toVector.flatMap(_.signals).foreach { info =>
              Connections.ofSignal(doc, from, info.name).foreach { c =>
                c.persist.filter(p => (p.target eq node) || node.isAncestorOf(p.target)).filterNot(_ => doc.isForeignConnection(
                  SlotConnection(from, info.name, c.persist.get.target, c.persist.get.slot))).foreach { p =>
                  (Option(copy.getNodeOrNull[Node](node.getPathTo(from))), Option(copy.getNodeOrNull[Node](node.getPathTo(p.target)))) match {
                    case (Some(a), Some(b)) => val _ = registry.connect(a, info.name, b, p.slot, c.oneShot, None, c.deferred)
                    case _ => ()
                  }
                }
              }
            }
          }
          Right(loader.pack(copy, target).write)
        } catch { case NonFatal(e) => Left(s"Cannot save the branch: ${e.getMessage}") }
      instance <-
        try {
          files.writeText(target, text)
          watcher.acknowledge()
          loader.forget(target)
          Right(loader.loadScene(target).instantiate())
        } catch { case NonFatal(e) => Left(s"Cannot save $target: ${e.getMessage}") }
    } yield {
      val command = new ReplaceNode(doc, node, instance, s"Save Branch as Scene ${ProjectName(target)}", moveChildren = false)
      doc.execute(command)
      doc.selectOnly(instance)
      log.info(s"Saved the branch ${node.name} as $target")
      command.lost.foreach(l => log.warning(s"The connection $l does not fit the instance of $target: dropped"))
      instance
    }

  // ---------------------------------------------------------------------------
  // Recovery: the unsaved scenes written aside when the editor ends without
  // saving them (the window closed by other means than its close button, a
  // crash), offered back at the next start.

  /** Writes the scenes with unsaved changes under `.sgl-editor/recovery/`.
    * Returns the scenes written.
    */
  def writeRecovery(): Vector[String] = {
    val dirty = docs.toVector.filter(d => d.isDirty && d.hasText)
    val written = dirty.zipWithIndex.flatMap { (d, i) =>
      try {
        // With what the game's code dropped: the file still has it.
        val text = d.keptText
        files.writeText(s"${EditorModel.RecoveryFolder}/$i.scene.json", text)
        Some(d.path -> i)
      } catch { case NonFatal(e) => log.warning(s"Cannot keep the changes of ${d.title}: ${e.getMessage}"); None }
    }
    if(written.nonEmpty) {
      val index = Json.Arr(written.map((path, i) => Json.obj("path" -> Json.Str(path), "file" -> Json.Num(i))))
      files.writeText(EditorModel.RecoveryIndex, index.write + "\n")
    }
    written.map(w => if(w._1.isEmpty) "[unsaved scene]" else w._1)
  }

  /** The scenes kept by [[writeRecovery]], as (path, text); "" for a scene
    * never saved.
    */
  def recovery: Vector[(String, String)] =
    files.readText(EditorModel.RecoveryIndex).toVector.flatMap { text =>
      try Json.parse(text) match {
        case Json.Arr(entries) => entries.flatMap { e =>
          (e.field("path"), e.field("file")) match {
            case (Some(Json.Str(p)), Some(Json.Num(i))) => files.readText(s"${EditorModel.RecoveryFolder}/${i.toInt}.scene.json").map(p -> _)
            case _ => None
          }
        }
        case _ => Vector.empty
      } catch { case NonFatal(_) => Vector.empty }
    }

  /** Opens the scenes kept by [[writeRecovery]], with their changes unsaved,
    * then forgets them.
    */
  def restoreRecovery(): Unit = {
    recovery.foreach { (path, text) =>
      if(path.nonEmpty && docs.exists(_.path == path)) docs.find(_.path == path).foreach(close)
      try {
        val doc = SceneDocument.fromText(text, path, loader, host)
        doc.history.markUnsaved()
        docs += doc
        currentIndex = docs.length - 1
        log.info(s"Restored the unsaved changes of ${if(path.isEmpty) "a new scene" else path}")
      } catch { case NonFatal(e) => log.warning(s"Cannot restore ${if(path.isEmpty) "a new scene" else path}: ${e.getMessage}") }
    }
    discardRecovery()
  }

  /** Forgets the scenes kept by [[writeRecovery]]. */
  def discardRecovery(): Unit = {
    val n = recovery.size.max(16)
    (0 until n).foreach(i => files.delete(s"${EditorModel.RecoveryFolder}/$i.scene.json"))
    files.delete(EditorModel.RecoveryIndex)
  }

  /** The text of a scene as the editor has it: the open document, unsaved
    * changes included, else the file.
    */
  def sceneText(path: String): Option[String] =
    docs.find(d => d.path == path && d.hasText).flatMap(d => try Some(d.text) catch { case NonFatal(_) => None })
      .orElse(files.readText(path))

  /** A fresh loader for a run: scenes as [[sceneText]] gives them. */
  def runLoader(): SceneLoader = new SceneLoader(registry, sceneText, resources)

  // ---------------------------------------------------------------------------
  // The game's code, loaded again.

  /** Takes the node types of other code (the game's, built again): the
    * running game stops, and every open scene is made again from its text
    * with the new types, its unsaved changes, selection and editable
    * instances kept (by path). Nothing made with the old types is kept, so
    * that the classes of the old code can be unloaded: the undo histories
    * are cleared, their steps holding old nodes.
    *
    * A scene whose properties or connections the code no longer has is made
    * without them and is then unsaved, but Save All leaves it alone (see
    * [[SceneDocument.dropsOnSave]]); a scene with a type the code no longer
    * has keeps its text until code that has it comes
    * ([[SceneDocument.unloadable]]), as does one whose nodes the game's code
    * throws while it makes them.
    *
    * Nothing changes until every scene is made again: a scene with unsaved
    * changes that cannot be packed (and so cannot be made again) refuses the
    * new code, which is not taken, rather than losing them (Left). Returns
    * each document replaced with the one that replaces it, for the interface
    * to follow.
    */
  def replaceCode(newRegistry: NodeRegistry, newViewportSize: Vec2, newMainScene: String)
      : Either[String, Vector[(SceneDocument, SceneDocument)]] = {
    // Everything is taken from the documents before anything changes.
    final case class Snapshot(doc: SceneDocument, text: Either[String, String], dirty: Boolean,
      selection: Vector[String], editable: Vector[String]) {
      // Opened without changes and with values skipped: it stays clean.
      def dropsMakeDirty: Boolean = doc.isDirty || doc.dropsOnSave.isEmpty
    }
    val snapshots = docs.toVector.map { d =>
      val text =
        if(!d.hasText) Left("empty")
        else try Right(d.keptText) catch { case NonFatal(e) => Left(s"${e.getMessage}") }
      // A scene whose only change is what code dropped is clean again when
      // the new code puts it back.
      val dirty = d.isDirty && !d.dirtyOnlyByCode
      Snapshot(d, text, dirty, d.selection.map(d.pathOf), d.editableInstances.toVector.filter(d.contains).map(d.pathOf))
    }
    snapshots.collectFirst { case s if s.dirty && s.text.left.exists(_ != "empty") => s } match {
      case Some(s) =>
        Left(s"${s.doc.title} has unsaved changes that cannot be packed (${s.text.left.toOption.get}): the new code is not " +
          "loaded, as making the scene again would lose them. Undo the change that broke it, then load the code (Project > Reload Game Code)")
      case None =>
        if(play.isRunning) {
          play.stop()
          log.info("The game stopped: its code is loaded again")
        }
        val loader = makeLoader(newRegistry)
        val host = TreeHost.headless(newViewportSize, loader)
        val made = mutable.ArrayBuffer.empty[SceneDocument]
        val replaced =
          try snapshots.map { s =>
            val fresh = s.text match {
              case Right(text) => SceneDocument.remade(text, s.doc.path, s.dirty, loader, host, s.dropsMakeDirty)
              case Left("empty") => SceneDocument.empty(loader, host)
              case Left(why) =>
                // It could not be packed with the old code, and has no
                // unsaved change: what is on disk.
                log.warning(s"${s.doc.title} could not be packed with the old code ($why): it is read again from its file")
                files.readText(s.doc.path) match {
                  case Some(text) => SceneDocument.remade(text, s.doc.path, wasDirty = false, loader, host)
                  case None => SceneDocument.empty(loader, host)
                }
            }
            made += fresh
            fresh.select(s.selection.flatMap(fresh.nodeAt))
            fresh.editableInstances ++= s.editable.flatMap(fresh.nodeAt)
            s -> fresh
          } catch {
            case NonFatal(e) =>
              // Nothing was changed: the documents made so far go.
              made.foreach(_.dispose())
              throw e
          }
        registryValue = newRegistry
        viewportSizeValue = newViewportSize
        mainSceneValue = newMainScene
        loaderValue = loader
        hostValue = host
        Inspection.forget()
        val cleared = snapshots.count(s => s.doc.history.canUndo || s.doc.history.canRedo)
        replaced.foreach { (s, fresh) =>
          fresh.unloadable.foreach(why => log.warning(s"${s.doc.title} cannot be made with the new code: $why. " +
            "It keeps its text, unsaved changes included, until code that can make it is loaded; meanwhile it cannot be edited or saved"))
          fresh.dropsOnSave.foreach(d => log.warning(s"${s.doc.title}: $d. The file keeps it until you save the scene by hand"))
          s.doc.dispose()
        }
        docs.clear()
        docs ++= replaced.map(_._2)
        if(cleared > 0) log.info(s"Undo history cleared in $cleared scene(s): its steps held nodes of the old code")
        Right(replaced.map((s, fresh) => s.doc -> fresh))
    }
  }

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

object EditorModel {
  /** How many scenes Open Recent lists. */
  val RecentCount = 10

  /** Where unsaved scenes are kept when the editor ends without saving. */
  val RecoveryFolder = ".sgl-editor/recovery"
  val RecoveryIndex: String = s"$RecoveryFolder/index.json"
}
