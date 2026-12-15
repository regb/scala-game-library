package sgl.engine.scenetree

import sgl.render.Color

/** What a game made of scene files is, apart from the platform it runs on:
  * its node types, its main scene, its input actions, how it is scaled,
  * Godot's `project.godot`.
  *
  * A plain object, not a trait of the app, so that an editor can obtain it
  * from the game's code without becoming the game's app: the editor of the
  * node engine loads the game's classes on their own and finds the project
  * by name, which lets it load them again after a build.
  *
  * {{{
  * object MyProject extends SceneTreeProject {
  *   override def nodeTypes = NodeTypes.builtin ++ NodeTypes.of[(Player, Coin)]
  *   override def mainScene = "scenes/main.scene.json"
  *   override def configureInput(input: InputMap): Unit =
  *     input.addAction("jump", InputTrigger.Key(Keys.Space))
  * }
  *
  * trait AbstractApp extends SceneTreeApp {
  *   override def project = Some(MyProject)
  * }
  * }}}
  *
  * It holds configuration only, as the app does: the game's state lives in
  * the nodes. An editor that loads the game's code again makes a new one.
  */
trait SceneTreeProject {

  /** The node types the scenes of the game use. */
  def nodeTypes: NodeRegistry = NodeTypes.builtin

  /** The asset path of the scene the game starts with. */
  def mainScene: String

  /** Scenes to load before starting that no loaded scene refers to: those
    * that code loads by path.
    */
  def preloadScenes: Seq[String] = Nil

  /** Declares the input actions of a tree, for every tree made. */
  def configureInput(input: InputMap): Unit = ()

  /** The size the game is made for, scaled to the window, or None to see the
    * window at one unit per pixel.
    */
  def stretch: Option[Stretch] = None

  /** What is behind the scene. */
  def clearColor: Color = SceneTreeProject.DefaultClearColor
}

object SceneTreeProject {
  /** Godot's default clear color. */
  val DefaultClearColor: Color = Color(0.302f, 0.302f, 0.302f)
}
