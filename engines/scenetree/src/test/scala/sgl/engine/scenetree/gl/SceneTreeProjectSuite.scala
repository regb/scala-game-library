package sgl.engine.scenetree.gl

import org.scalatest.funsuite.AnyFunSuite

import sgl.DesktopSystemProvider
import sgl.engine.scenetree._
import sgl.engine.scenetree.testnodes.{Player, TestRegistry}
import sgl.geometry.Vec2
import sgl.headless.opengl.HeadlessOpenGLApp
import sgl.render.Color
import sgl.util.NoLoggingProvider

/** A game described by a [[SceneTreeProject]]: the app's methods default to
  * it, and an app that overrides them itself, as before, still works.
  */
class SceneTreeProjectSuite extends AnyFunSuite {

  object Project extends SceneTreeProject {
    var inputs = 0
    override def nodeTypes: NodeRegistry = TestRegistry.registry
    override def mainScene: String = "scenes/main.scene.json"
    override def preloadScenes: Seq[String] = Seq("scenes/extra.scene.json")
    override def configureInput(input: InputMap): Unit = {
      inputs += 1
      input.addAction("jump")
    }
    override def stretch: Option[Stretch] = Some(Stretch(Vec2(480, 720)))
    override def clearColor: Color = Color(1f, 0f, 0f)
  }

  // Made, never started: the description is read without a window.
  private trait Base extends HeadlessOpenGLApp with SceneTreeApp with DesktopSystemProvider with NoLoggingProvider {
    override val frameDimension: (Int, Int) = (16, 16)
  }

  private class ProjectApp extends Base {
    override def project: Option[SceneTreeProject] = Some(Project)
  }

  // The way of apps written before projects: the methods themselves.
  private class DirectApp extends Base {
    override def nodeTypes: NodeRegistry = TestRegistry.registry
    override def mainScene: String = "scenes/direct.scene.json"
    override def stretch: Option[Stretch] = Some(Stretch(Vec2(100, 100)))
  }

  private class EmptyApp extends Base

  test("the app's description of the game comes from its project") {
    val app = new ProjectApp
    assert(app.nodeTypes eq TestRegistry.registry)
    assert(app.nodeTypes.contains(NodeType[Player].name))
    assert(app.mainScene === "scenes/main.scene.json")
    assert(app.preloadScenes === Seq("scenes/extra.scene.json"))
    assert(app.stretch === Some(Stretch(Vec2(480, 720))))
    assert(app.clearColor === Color(1f, 0f, 0f))
    val input = new SceneTree(TreeHost.headless()).input
    app.configureInput(input)
    assert(Project.inputs === 1)
    assert(input.hasAction("jump"))
  }

  test("an app that overrides the methods itself needs no project") {
    val app = new DirectApp
    assert(app.project === None)
    assert(app.nodeTypes eq TestRegistry.registry)
    assert(app.mainScene === "scenes/direct.scene.json")
    assert(app.preloadScenes === Nil)
    assert(app.stretch === Some(Stretch(Vec2(100, 100))))
    assert(app.clearColor === SceneTreeProject.DefaultClearColor)
    app.configureInput(new SceneTree(TreeHost.headless()).input)
  }

  test("without a project, the defaults are the engine's, and there is no main scene") {
    val app = new EmptyApp
    assert(app.nodeTypes eq NodeTypes.builtin)
    assert(app.stretch === None)
    val e = intercept[IllegalStateException](app.mainScene)
    assert(e.getMessage.contains("main scene"))
  }

  test("a project alone has the engine's defaults") {
    val minimal = new SceneTreeProject { def mainScene = "a.scene.json" }
    assert(minimal.nodeTypes eq NodeTypes.builtin)
    assert(minimal.preloadScenes === Nil)
    assert(minimal.stretch === None)
    assert(minimal.clearColor === SceneTreeProject.DefaultClearColor)
  }
}
