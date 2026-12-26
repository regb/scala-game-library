package sgl.engine.gameobject

import scala.collection.mutable

import org.scalatest.funsuite.AnyFunSuite

import sgl.{NoFontProvider, OpenGLProvider, PartsResourcePathProvider, SystemProvider, WindowProvider}
import sgl.assets.{AssetChange, AssetFactory, AssetReloadHub, BinaryAsset, DrawableAsset, TextAsset, TextureFilter}
import sgl.engine.gameobject.opengl.OpenGLRenderer
import sgl.engine.gameobject.spatial2d._
import sgl.engine.gameobject.render2d.{Camera2D, Painter2D, Render2DModule, SpriteRenderSystem, SpriteRenderer, SpriteVisual, Text2D, Texture2D, TileQuad, Tilemap, TilemapRenderSystem}
import sgl.engine.gameobject.render3d.{AmbientLight3D, Camera3D, DirectionalLight3D, Fog3D, MeshData, PassStats3D, PointLight3D, Render3DModule, RenderStats3D, ShadowMap3D, TextureSampling}
import sgl.engine.gameobject.spatial3d._
import sgl.geometry.{Mat4, Vec2, Vec3}
import sgl.util.{DefaultLoader, Loader, LoggingProvider}

class OpenGLRendererSuite extends AnyFunSuite {

  /** Records the calls that matter for texture sharing and batching. */
  final class FakeGLApp(maxTexture: Int = 2048) extends OpenGLProvider with NoFontProvider with SystemProvider with PartsResourcePathProvider with WindowProvider with LoggingProvider {
    val warnings = mutable.ArrayBuffer.empty[String]
    override val logger: Logger = new Logger {
      override def logLevel: Logger.LogLevel = Logger.Warning
      override protected def log(level: Logger.LogLevel, tag: Logger.Tag, msg: String): Unit = warnings += msg
    }
    final case class Upload(resourceName: String, filter: TextureFilter, mipmaps: Boolean, loader: DefaultLoader[Int], texture: Int) {
      def complete(): Unit = loader.success(texture)
    }
    val uploads = mutable.ArrayBuffer.empty[Upload]
    val deleted = mutable.ArrayBuffer.empty[Int]
    var clipped = false
    private var scissorBox = (0, 0, 0, 0)
    /** What each draw call was clipped to. */
    val drawScissors = mutable.ArrayBuffer.empty[Option[(Int, Int, Int, Int)]]
    /** Textures made from pixels: their handle and size. */
    val created = mutable.ArrayBuffer.empty[(Int, Int, Int)]
    // Rectangles replaced in a texture: the texture, then x, y, width and height.
    val subUploads = mutable.ArrayBuffer.empty[(Int, Int, Int, Int, Int)]
    /** One entry per consecutive vertices of a texture (0 when none), without their slot. */
    val draws = mutable.ArrayBuffer.empty[(Int, Array[Float])]
    private var nextTexture = 100
    private var bound = 0
    private var buffer = Array.empty[Float]
    private var stride = 0
    var bufferUploads = 0
    var drawCalls = 0
    private val units = new Array[Int](8)
    private var unit = 0
    var depthWrites = true
    /** One entry per mesh drawn: the bound texture and the matrices set for it. */
    val meshDraws = mutable.ArrayBuffer.empty[(Int, Vector[Vector[Float]])]
    /** The type of the indices of each mesh drawn. */
    val indexTypes = mutable.ArrayBuffer.empty[Int]
    /** Parameters set on textures: the texture, the parameter and its value. */
    val sampled = mutable.ArrayBuffer.empty[(Int, Int, Int)]
    private var matrices = Vector.empty[Vector[Float]]
    /** Depth targets made: the handle of both the framebuffer and the texture, then the size. */
    val depthTargets = mutable.ArrayBuffer.empty[(Int, Int, Int)]
    var failDepthTargets = false
    val deletedFramebuffers = mutable.ArrayBuffer.empty[Int]

    override val ResourcesRoot: ResourcePath = PartsResourcePath(Vector.empty)
    override val MultiDPIResourcesRoot: ResourcePath = PartsResourcePath(Vector.empty)
    override val System: System = new System {
      override def exit(): Unit = ()
      override def currentTimeMillis: Long = 0L
      override def nanoTime: Long = 0L
      override def loadText(asset: TextAsset): Loader[Array[String]] = Loader.failed(new NoSuchElementException)
      override def loadBinary(asset: BinaryAsset): Loader[Array[Byte]] = Loader.failed(new NoSuchElementException)
      override def openWebpage(uri: java.net.URI): Unit = ()
    }

    final class FakeWindow extends AbstractWindow {
      override def width: Int = 200
      override def height: Int = 100
      override def xppi: Float = 160f
      override def yppi: Float = 160f
      override def logicalPpi: Float = 160f
    }
    override type Window = FakeWindow
    override val Window: Window = new FakeWindow

    object FakeGL extends OpenGL {
      type Shader = Int; type Program = Int; type Buffer = Int; type VertexArray = Int; type Texture = Int; type Framebuffer = Int
      override def createRenderTexture(width: Int, height: Int): Int = { nextTexture += 1; nextTexture }
      override def genFramebuffer(texture: Int): Int = texture
      override def createDepthTarget(width: Int, height: Int): (Int, Int) = {
        if(failDepthTargets) throw new IllegalStateException("no depth target")
        nextTexture += 1
        depthTargets += ((nextTexture, width, height))
        (nextTexture, nextTexture)
      }
      override def bindFramebuffer(framebuffer: Int): Unit = ()
      override def unbindFramebuffer(): Unit = ()
      override def deleteFramebuffer(framebuffer: Int): Unit = deletedFramebuffers += framebuffer
      type UniformLocation = Int; type AttributeLocation = Int
      type ShaderType = Int; type ShaderParameter = Int; type ProgramParameter = Int; type Capability = Int
      type Face = Int; type BlendFactor = Int; type BufferTarget = Int; type BufferUsage = Int
      type TextureTarget = Int; type TextureUnit = Int; type TextureParameter = Int; type TextureParameterValue = Int
      type DataType = Int; type DrawMode = Int; type ClearMask = Int

      override val ShaderHeader: String = ""
      override val ColorBufferBit, DepthBufferBit, FloatType, UnsignedShortType, Triangles = 0
      override val UnsignedIntType = 7
      override val ScissorTest = 1
      override val DepthTest, CullFace, Back, Blend, One, SrcAlpha, OneMinusSrcAlpha = 0
      override val VertexShader, FragmentShader, CompileStatus, LinkStatus = 0
      override val ArrayBuffer, ElementArrayBuffer, StaticDraw = 0
      override val Texture2D, Texture0, TextureMagFilter = 0
      override val TextureMinFilter = 21
      override val TextureWrapS = 22
      override val TextureWrapT = 23
      override val Linear, Nearest, ClampToEdge = 0
      override val Repeat = 31
      override val NearestMipmapLinear = 32
      override val LinearMipmapLinear = 33

      override def clearMask(mask: Int, masks: Int*): Int = mask
      override def viewport(x: Int, y: Int, width: Int, height: Int): Unit = ()
      override def enable(capability: Int): Unit = if(capability == ScissorTest) clipped = true
      override def disable(capability: Int): Unit = if(capability == ScissorTest) clipped = false
      override def scissor(x: Int, y: Int, width: Int, height: Int): Unit = {
        assert(width >= 0 && height >= 0)
        scissorBox = (x, y, width, height)
      }
      override def cullFace(mode: Int): Unit = ()
      override def blendFunc(source: Int, destination: Int): Unit = ()
      override def blendFuncSeparate(sourceRGB: Int, destinationRGB: Int, sourceAlpha: Int, destinationAlpha: Int): Unit = ()
      override def depthMask(write: Boolean): Unit = depthWrites = write
      override def clearColor(red: Float, green: Float, blue: Float, alpha: Float): Unit = ()
      override def clear(mask: Int): Unit = ()
      override def createShader(shaderType: Int): Int = 1
      override def shaderSource(shader: Int, source: String): Unit = ()
      override def compileShader(shader: Int): Unit = ()
      override def getShaderParameter(shader: Int, parameter: Int): Int = 1
      override def getShaderInfoLog(shader: Int): String = ""
      override def deleteShader(shader: Int): Unit = ()
      override def createProgram(): Int = 1
      override def attachShader(program: Int, shader: Int): Unit = ()
      override def linkProgram(program: Int): Unit = ()
      override def getProgramParameter(program: Int, parameter: Int): Int = 1
      override def getProgramInfoLog(program: Int): String = ""
      override def useProgram(program: Int): Unit = ()
      override def useNoProgram(): Unit = ()
      override def deleteProgram(program: Int): Unit = ()
      override def genVertexArray(): Int = 1
      override def bindVertexArray(vertexArray: Int): Unit = ()
      override def unbindVertexArray(): Unit = ()
      override def deleteVertexArray(vertexArray: Int): Unit = ()
      override def genBuffer(): Int = 1
      override def bindBuffer(target: Int, buffer: Int): Unit = ()
      override def unbindBuffer(target: Int): Unit = ()
      override def deleteBuffer(buffer: Int): Unit = ()
      override def bufferDataFloat(target: Int, data: Array[Float], usage: Int): Unit = {
        buffer = data.clone()
        bufferUploads += 1
      }
      override def bufferDataShort(target: Int, data: Array[Short], usage: Int): Unit = ()
      override def getAttribLocation(program: Int, name: String): Option[Int] = Some(1)
      override def getUniformLocation(program: Int, name: String): Option[Int] = Some(1)
      override def uniformMatrix4fv(location: Int, transpose: Boolean, value: Array[Float]): Unit = matrices :+= value.toVector
      override def uniform1i(location: Int, value: Int): Unit = ()
      override def uniform1f(location: Int, value: Float): Unit = ()
      override def enableVertexAttribArray(index: Int): Unit = ()
      override def vertexAttribPointer(index: Int, size: Int, dataType: Int, normalized: Boolean, vertexStride: Int, offset: Long): Unit = stride = vertexStride
      override def genTexture(): Int = 1
      override val maxTextureUnits: Int = 16
      override def textureUnit(index: Int): Int = index
      override def activeTexture(texture: Int): Unit = unit = texture
      override def bindTexture(target: Int, texture: Int): Unit = {
        units(unit) = texture
        bound = units(0)
      }
      override def unbindTexture(target: Int): Unit = bindTexture(target, 0)
      override def deleteTexture(texture: Int): Unit = deleted += texture
      override def texParameteri(target: Int, parameter: Int, value: Int): Unit = sampled += ((units(unit), parameter, value))
      override def createTextureImage2D(width: Int, height: Int, rgba: Array[Byte]): TextureImage = {
        nextTexture += 1
        created += ((nextTexture, width, height))
        new TextureImage(nextTexture, width, height)
      }
      override def texSubImage2D(target: Int, x: Int, y: Int, width: Int, height: Int, rgba: Array[Byte]): Unit =
        subUploads += ((bound, x, y, width, height))
      override def loadTextureImage2D(asset: DrawableAsset): Loader[TextureImage] = fail("Renderer should load physical images")
      // An image uploaded on its own, as the renderer does for a scope.
      override def loadTextureImage2D(asset: sgl.assets.RawImageAsset): Loader[TextureImage] = {
        val loader = new DefaultLoader[Int]
        nextTexture += 1
        uploads += Upload(asset.resourceName, TextureFilter.Nearest, mipmaps = true, loader, nextTexture)
        loader.loader.map(new TextureImage(_, 1, 1))
      }
      override private[sgl] def loadTexture2DResource(resourceName: String, filter: TextureFilter, generateMipmaps: Boolean): Loader[TextureImage] = {
        val loader = new DefaultLoader[Int]
        nextTexture += 1
        uploads += Upload(resourceName, filter, generateMipmaps, loader, nextTexture)
        loader.loader.map(new TextureImage(_, 1, 1))
      }
      override private[sgl] def loadTexture2DImage(encoded: Array[Byte], filter: TextureFilter, generateMipmaps: Boolean): Loader[TextureImage] =
        loadTexture2DResource("image in memory", filter, generateMipmaps)
      override private[sgl] def maxTextureSize: Int = maxTexture
      override def drawArrays(mode: Int, first: Int, count: Int): Unit = {
        val floats = stride / 4
        assert((first + count) * floats <= buffer.length)
        drawCalls += 1
        drawScissors += Option.when(clipped)(scissorBox)
        // Split by the slot each vertex ends with, which is then dropped.
        var rest = buffer.slice(first * floats, (first + count) * floats).grouped(floats).toVector
        while(rest.nonEmpty) {
          val slot = rest.head.last.toInt
          val (run, next) = rest.span(_.last.toInt == slot)
          draws += ((if(slot == 0) 0 else units(slot - 1), run.flatMap(_.init).toArray))
          rest = next
        }
      }
      override def drawElements(mode: Int, count: Int, dataType: Int, offset: Long): Unit = {
        indexTypes += dataType
        meshDraws += ((bound, matrices))
        matrices = Vector.empty
      }
    }
    override val OpenGL: OpenGL = FakeGL
  }

  private val page = "atlas/sprites/mdpi/page-000.png"
  private def atlasDrawable(name: String, x: Int, y: Int, w: Int, h: Int, pageWidth: Int = 64, pageHeight: Int = 32): DrawableAsset =
    AssetFactory.drawableVariants(Vector(
      AssetFactory.atlasVariant("mdpi", s"drawable-mdpi/$name.png", page, pageWidth, pageHeight, x, y, w, h, "nearest")
    ))
  private val coin = atlasDrawable("coin", 2, 2, 16, 16)
  private val gem = atlasDrawable("gem", 20, 2, 8, 12)
  private val standalone = AssetFactory.drawable(Vector("mdpi" -> "drawable-mdpi/hero.png"))

  private def sprite(world: World, texture: Texture2D, z: Float, visual: Texture2D => SpriteVisual = SpriteVisual.Texture(_)): Unit = {
    val obj = world.spawn2D("sprite-" + z)(using world.globalScope)
    obj.attach(new SpriteRenderer(_, visual(texture), 10f, 10f, z))
  }

  private def uvs(vertices: Array[Float]): Vector[(Float, Float)] =
    vertices.grouped(8).map(v => (v(6), v(7))).toVector

  // A world as the runtime sets it up when Render2DModule is installed.
  private def renderWorld(): World = {
    val world = new World
    world.globals.set[Render2DModule.type](Render2DModule)
    world
  }

  // One frame as the runtime draws it: open, let the 2D systems submit, close.
  private def drawFrame(renderer: OpenGLRenderer, world: World): Unit = {
    renderer.beginFrame(world)
    SpriteRenderSystem.submit(world, renderer.render2D)
    TilemapRenderSystem.submit(world, renderer.render2D)
    renderer.endFrame(world)
  }

  // A drawable loaded for good, in a scope of its own that is never destroyed.
  private def load(renderer: OpenGLRenderer, asset: DrawableAsset): Loader[Texture2D] = {
    val world = new World
    renderer.whenReady(renderer.loadTexture2D(asset)(using world.globalScope))
  }

  private def loaded(loader: Loader[Texture2D]): Texture2D = {
    assert(loader.isLoaded)
    loader.value.get.get
  }

  test("drawables on one atlas page share a single upload, even when requested concurrently") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val coinLoader = load(renderer, coin)
    val gemLoader = load(renderer, gem)
    val coinAgain = load(renderer, coin)
    assert(app.uploads.map(u => (u.resourceName, u.filter, u.mipmaps)) == Seq((page, TextureFilter.Nearest, false)))
    assert(!coinLoader.isLoaded && !gemLoader.isLoaded)
    app.uploads.head.complete()
    assert(coinLoader.isLoaded && gemLoader.isLoaded && coinAgain.isLoaded)
    assert(load(renderer, gem).isLoaded)
    assert(app.uploads.size == 1)
  }

  test("standalone drawables keep loading their own image with mipmaps") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    load(renderer, standalone)
    assert(app.uploads.map(u => (u.resourceName, u.mipmaps)) == Seq(("drawable-mdpi/hero.png", true)))
  }

  test("atlas pages larger than the device limit fall back to the standalone image") {
    val app = new FakeGLApp(maxTexture = 32)
    val renderer = new OpenGLRenderer(app)
    load(renderer, coin)
    assert(app.uploads.map(u => (u.resourceName, u.mipmaps)) == Seq(("drawable-mdpi/coin.png", true)))
  }

  test("what a scope loads is released with the scope, and usable by sprites and materials until then") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val scene = world.createScope("scene")

    val texture = renderer.loadTexture2D(AssetFactory.rawImage("images/wood.png"))(using scene)
    val mesh = renderer.createMesh(MeshData(Array.empty[Float], Array.empty[Short]))(using scene)
    val material = renderer.createMaterial(texture, emissive = 0f)(using scene)
    assert(mesh.toString == "Mesh(0)" && material.toString == "Material(0)")
    val ready = renderer.whenReady(texture)
    assert(!ready.isLoaded)
    app.uploads.head.complete()
    assert(ready.value.map(_.get) == Some(texture))
    val uploaded = app.uploads.head.texture

    world.spawn2D("sprite")(using scene).attach(new SpriteRenderer(_, SpriteVisual.Texture(texture), 10f, 10f))
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(uploaded))
    assert(app.deleted.isEmpty)

    world.destroyScope(scene)
    assert(app.deleted.toSeq == Seq(uploaded))
    // Releasing again, by hand, is harmless.
    renderer.releaseTexture(texture)
    renderer.releaseMesh(mesh)
    renderer.releaseMaterial(material)
    assert(app.deleted.toSeq == Seq(uploaded))

    intercept[CompositionError] {
      renderer.loadTexture2D(AssetFactory.rawImage("images/late.png"))(using scene)
    }
    assert(app.uploads.size == 1)
  }

  test("an image is uploaded once and leaves with the last texture that shows it") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val first = world.createScope("first")
    val second = world.createScope("second")
    renderer.loadTexture2D(coin)(using first)
    val gemTexture = renderer.loadTexture2D(gem)(using second)
    assert(app.uploads.size == 1)
    app.uploads.head.complete()

    world.destroyScope(first)
    assert(app.deleted.isEmpty && renderer.whenReady(gemTexture).isLoaded)
    world.destroyScope(second)
    assert(app.deleted.toSeq == Seq(app.uploads.head.texture))
    assert(renderer.whenReady(gemTexture).value.exists(_.isFailure))

    // It is uploaded again for whoever needs it next. One released while it is
    // still uploading is deleted as it arrives, and does not stand in for a newer one.
    val third = world.createScope("third")
    val released = renderer.whenReady(renderer.loadTexture2D(coin)(using third))
    world.destroyScope(third)
    assert(released.value.exists(_.isFailure), "what waited for it is told at once")
    val fourth = world.createScope("fourth")
    val again = renderer.loadTexture2D(coin)(using fourth)
    app.uploads(1).complete()
    assert(app.deleted.last == app.uploads(1).texture && !renderer.whenReady(again).isLoaded)
    assert(released.value.exists(_.isFailure), "a deleted texture is not a texture that loaded")
    app.uploads(2).complete()
    assert(renderer.whenReady(again).isLoaded && app.deleted.size == 2)
  }

  // A world with a 3D camera at the origin, looking along -Z.
  private def world3D(): World = {
    val world = renderWorld()
    world.globals.set[Render3DModule.type](Render3DModule)
    world.spawn3D("camera")(using world.globalScope).attach(new Camera3D(_, 1f, 0.1f, 100f))
    world
  }

  test("a material draws the region of an atlas page its texture is, clamped to its edge texels") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    import world.given
    val mesh = renderer.createMesh(MeshData(Array.empty, Array.empty))
    val coinMaterial = renderer.createMaterial(loadedAfter(app, load(renderer, coin)), emissive = 0f)
    val heroMaterial = renderer.createMaterial(loadedAfter(app, load(renderer, standalone)), emissive = 0f)
    renderer.beginFrame(world)
    renderer.render3D.mesh(mesh, coinMaterial, Mat4.Identity)
    renderer.render3D.mesh(mesh, heroMaterial, Mat4.Identity)
    renderer.endFrame(world)

    assert(app.meshDraws.map(_._1) == app.uploads.map(_.texture))
    assert(app.meshDraws.map(_._2(2).take(8)) == Seq(
      Vector(2f / 64f, 2f / 32f, 16f / 64f, 16f / 32f, 2.5f / 64f, 2.5f / 32f, 17.5f / 64f, 17.5f / 32f),
      Vector(0f, 0f, 1f, 1f, 0f, 0f, 1f, 1f)
    ))
  }

  test("meshes are drawn with the projection of the camera's view of the screen") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    import world.given
    world.globals.set[Render3DModule.type](Render3DModule)
    val camera = world.spawn3D("camera", Transform3D.lookAt(Vec3(3f, 4f, 5f), Vec3.Zero))
      .attach(new Camera3D(_, 1f, 0.1f, 100f)).get[Camera3D]
    val mesh = renderer.createMesh(MeshData(Array.empty, Array.empty))
    val material = renderer.createMaterial(None, emissive = 0f, baseColor = Color.White)
    val model = Mat4.translation(1f, 2f, 3f)
    renderer.beginFrame(world)
    renderer.render3D.mesh(mesh, material, model)
    renderer.endFrame(world)

    val expected = camera.view(Vec2(200f, 100f)).viewProjection * model
    assert(app.meshDraws.map(_._2.head) == Seq(expected.values.toVector))
  }

  test("painted 3D drawings are sorted by how far in front of the camera they are, not by distance") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    def at(p: Vec3): Unit = renderer.render3D.painted(p)(_.triangle(p, p + Vec3.UnitX, p + Vec3.UnitY, Color.White))
    renderer.beginFrame(world)
    // Farther from the camera, but less far in front of it.
    at(Vec3(5f, 0f, -4f))
    at(Vec3(0f, 0f, -5f))
    // As far in front, so after the one submitted before it.
    at(Vec3(1f, 0f, -5f))
    renderer.endFrame(world)
    val firstCorners = app.draws.head._2.grouped(9).grouped(3).map(t => (t.head(0), t.head(2))).toVector
    assert(firstCorners == Vector((0f, -5f), (1f, -5f), (5f, -4f)))
  }

  test("a billboard is a quad along the screen, with the corners and pivot of its frame") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    val texture = loadedAfter(app, load(renderer, standalone))
    renderer.beginFrame(world)
    // Mirrored, and anchored a quarter of the way across its bottom side.
    renderer.render3D.billboard(Vec3(0f, 0f, -5f), texture, Vec2(2f, 4f), Color.White,
      render3d.Billboard.Frame(1f, 0f, 0.5f, 1f, pivot = Vec2(0.25f, 1f)))
    renderer.endFrame(world)
    val corners = app.draws.flatMap(_._2.grouped(9).map(v => (Vec3(v(0), v(1), v(2)), Vec2(v(7), v(8))))).toSet
    assert(corners == Set(
      (Vec3(-0.5f, 4f, -5f), Vec2(1f, 0f)), (Vec3(1.5f, 4f, -5f), Vec2(0.5f, 0f)),
      (Vec3(1.5f, 0f, -5f), Vec2(0.5f, 1f)), (Vec3(-0.5f, 0f, -5f), Vec2(1f, 1f))
    ))
  }

  test("painted 3D drawings go from the farthest to the closest, after meshes and without writing depth") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    var writes = Vector.empty[Boolean]
    var seen = Vector.empty[(Vec3, Vec3, Vec3)]
    def at(z: Float, color: Color): Unit =
      renderer.render3D.painted(Vec3(0f, 0f, z)) { painter =>
        writes :+= app.depthWrites
        seen :+= ((painter.camera, painter.right, painter.up))
        painter.triangle(Vec3(0f, 0f, z), Vec3(1f, 0f, z), Vec3(0f, 1f, z), color)
      }
    renderer.beginFrame(world)
    at(-2f, Color(1f, 0f, 0f))
    at(-9f, Color(0f, 1f, 0f))
    at(-5f, Color(0f, 0f, 1f))
    renderer.endFrame(world)

    assert(app.draws.size == 1)
    assert(app.draws.head._2.grouped(9).grouped(3).map(_.head(2)).toVector == Vector(-9f, -5f, -2f))
    assert(writes == Vector(false, false, false) && app.depthWrites)
    assert(seen.distinct == Vector((Vec3.Zero, Vec3.UnitX, Vec3.UnitY)))

    // Nothing is carried over, and nothing is drawn without a camera.
    renderer.beginFrame(world)
    renderer.endFrame(world)
    val bare = renderWorld()
    renderer.beginFrame(bare)
    at(-2f, Color.White)
    renderer.endFrame(bare)
    assert(app.draws.size == 1)

    // A failing drawing leaves the renderer usable.
    renderer.beginFrame(world)
    renderer.render3D.painted(Vec3.Zero)(_ => throw new IllegalStateException("paint failed"))
    intercept[IllegalStateException](renderer.endFrame(world))
    assert(app.depthWrites)
    renderer.beginFrame(world)
    renderer.endFrame(world)
  }

  // A mesh before the camera of `world3D`, drawn once a frame.
  private final class MeshScene(maxTexture: Int = 2048) {
    val app = new FakeGLApp(maxTexture)
    val renderer = new OpenGLRenderer(app)
    val world: World = world3D()
    private val mesh = renderer.createMesh(MeshData(Array.empty, Array.empty))(using world.globalScope)
    private val material = renderer.createMaterial(None, 0f, Color.White)(using world.globalScope)

    def spawn(name: String, position: Vec3 = Vec3.Zero): GameObject3D =
      world.spawn3D(name, Transform3D(position = position))(using world.globalScope)

    /** The matrices set for the mesh on the screen, since the draw before it,
      * into the shadow map if any.
      */
    def frame(castsShadow: Boolean = true): Vector[Vector[Float]] = {
      app.meshDraws.clear()
      renderer.beginFrame(world)
      renderer.render3D.mesh(mesh, material, Mat4.translation(0f, 0f, -5f), castsShadow)
      renderer.endFrame(world)
      app.meshDraws.last._2
    }
  }

  test("fog is given to the mesh shader with the camera's position, and taken back once when it goes") {
    val scene = new MeshScene
    import scene.{frame, world}
    assert(frame().size == 3)
    world.index[Camera3D].foreach(_.spatial.local = Transform3D(position = Vec3(1f, 2f, 3f)))
    world.globals.set(Fog3D(Color(0.5f, 0.25f, 1f), start = 10f, end = 30f))
    val fogged = frame()
    assert(fogged.size == 4)
    // The color and the fog added by a unit of distance, then the camera and the start.
    assert(fogged(0).take(8) == Vector(0.5f, 0.25f, 1f, 1f / 20f, 1f, 2f, 3f, 10f))
    world.globals.remove[Fog3D]
    val cleared = frame()
    assert(cleared.size == 4 && cleared(0).forall(_ == 0f))
    assert(frame().size == 3)

    intercept[IllegalArgumentException](Fog3D(Color.White, start = 5f, end = 5f))
    intercept[IllegalArgumentException](Fog3D(Color.White, start = -1f, end = 5f))
  }

  test("a mesh that casts no shadow is left out of the shadow map and still drawn with it") {
    val scene = new MeshScene
    import scene.{app, frame, spawn}
    spawn("sun").attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 10f, bias = 0.2f))))
    val _ = frame()
    assert(app.meshDraws.size == 2)
    val lit = frame(castsShadow = false)
    // Drawn on the screen alone, with the bias of the map it receives from:
    // the lights come after the matrix of the map, which nothing was drawn into.
    assert(app.meshDraws.size == 1 && scala.math.abs(lit(1)(11) - 0.01f) < 1e-6f)
    assert(app.depthTargets.size == 1)
  }

  test("meshes are lit by the scene while it has an active light, by the point lights closest to the camera") {
    val scene = new MeshScene
    import scene.{frame, spawn, world}
    // Without a light, the mesh's own matrices alone, as before lights.
    assert(frame().size == 3)
    val off = spawn("off", Vec3(0f, 0f, -0.5f)).attach(new PointLight3D(_, range = 1f, active = false)).get[PointLight3D]
    val sun = spawn("sun").attach(new DirectionalLight3D(_, active = false)).get[DirectionalLight3D]
    assert(frame().size == 3)

    world.globals.set(AmbientLight3D(Color(1f, 0.5f, 0f), intensity = 0.5f))
    val ambient = frame()
    // Light values, point positions and colors come before the mesh's matrices.
    assert(ambient.size == 6)
    assert(ambient(0) == Vector(0.5f, 0.25f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f))
    assert(ambient(1).forall(_ == 0f))
    world.globals.remove[AmbientLight3D]
    assert(frame().size == 3)

    // The sun along its -Z, toward +Z here, and the second active sun ignored.
    sun.active = true
    spawn("second sun").attach(new DirectionalLight3D(_, color = Color(1f, 0f, 0f)))
    assert(frame()(0).slice(4, 12) == Vector(0f, 0f, 1f, 0f, 1f, 1f, 1f, -1f))
    world.index[DirectionalLight3D].foreach(_.active = false)

    // Six lights, a range each to tell them apart, at 6, 1, 5, 2, 4 and 2 from
    // the camera. The four closest are used, closest first, and the first
    // attached of the two at 2 comes first.
    Vector(Vec3(0f, 0f, -6f), Vec3(0f, 0f, -1f), Vec3(0f, 0f, -5f), Vec3(0f, 0f, -2f), Vec3(0f, 0f, -4f), Vec3(2f, 0f, 0f))
      .zipWithIndex.foreach { case (at, i) => spawn(s"lamp $i", at).attach(new PointLight3D(_, range = 10f + i, intensity = 0.5f)) }
    val lit = frame()
    assert(lit(1).grouped(4).toVector == Vector(
      Vector(0f, 0f, -1f, 11f), Vector(0f, 0f, -2f, 13f), Vector(2f, 0f, 0f, 15f), Vector(0f, 0f, -4f, 14f)
    ))
    assert(lit(2).grouped(4).toVector == Vector.fill(4)(Vector(0.5f, 0.5f, 0.5f, 0f)))
    // Switched on, the closest light of all pushes out the farthest of the four.
    off.active = true
    assert(frame()(1).grouped(4).map(_(3)).toVector == Vector(1f, 11f, 13f, 15f))
  }

  test("a shadow map is made for the sun's shadows, made again for another resolution, and goes when shadows are off") {
    val scene = new MeshScene(maxTexture = 1024)
    import scene.{app, frame, spawn}
    val sun = spawn("sun").attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 10f, bias = 0.2f))))
      .get[DirectionalLight3D]
    val matrices = frame()
    // The bias is in the depth of the map, which spans 20 units.
    assert(scala.math.abs(matrices(0)(11) - 0.01f) < 1e-6f)
    // The mesh is drawn into the shadow map, then on the screen.
    assert(app.meshDraws.size == 2)
    val _ = frame()
    assert(app.depthTargets.map(target => (target._2, target._3)) == Seq((512, 512)))
    val first = app.depthTargets.head._1

    // Capped by the largest texture of the device.
    sun.shadows = Some(ShadowMap3D(resolution = 4096))
    val _ = frame()
    assert(app.depthTargets.map(target => (target._2, target._3)) == Seq((512, 512), (1024, 1024)))
    assert(app.deleted.contains(first) && app.deletedFramebuffers.contains(first))

    val second = app.depthTargets.last._1
    sun.shadows = None
    assert(frame()(0)(11) == -1f && app.meshDraws.size == 1)
    assert(app.deleted.contains(second) && app.deletedFramebuffers.contains(second))

    // A sun switched off draws no shadow either.
    sun.shadows = Some(ShadowMap3D(resolution = 512))
    val _ = frame()
    sun.active = false
    val _ = frame()
    assert(app.depthTargets.size == 3 && app.deleted.contains(app.depthTargets.last._1))
    scene.renderer.dispose()
  }

  test("the meshes of a frame are counted, and those outside of the shadow cube are left out of the map") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    import world.given
    // A square of side 1 facing +Z.
    val square = renderer.createMesh(MeshData(Array(
      -0.5f, -0.5f, 0f, 0f, 0f, 1f, 0f, 0f,
      0.5f, -0.5f, 0f, 0f, 0f, 1f, 1f, 0f,
      0.5f, 0.5f, 0f, 0f, 0f, 1f, 1f, 1f,
      -0.5f, 0.5f, 0f, 0f, 0f, 1f, 0f, 1f
    ), Array[Short](0, 1, 2, 0, 2, 3)))
    val material = renderer.createMaterial(None, 0f, Color.White)
    def frame(castsShadow: Boolean, at: Vec3*): RenderStats3D = {
      renderer.beginFrame(world)
      at.foreach(position => renderer.render3D.mesh(square, material, Mat4.translation(position.x, position.y, position.z), castsShadow))
      renderer.endFrame(world)
      renderer.stats3D
    }
    def stats(shadows: Int, meshes: Int): RenderStats3D =
      RenderStats3D(PassStats3D(shadows, shadows * 2), PassStats3D(meshes, meshes * 2))
    assert(renderer.stats3D == RenderStats3D.Empty)
    // From far enough to see all of what follows: 71 units to each side at the origin.
    world.index[Camera3D].foreach(_.spatial.local = Transform3D(position = Vec3(0f, 0f, 60f)))
    assert(frame(castsShadow = true, Vec3(0f, 0f, -5f)) == stats(shadows = 0, meshes = 1))
    // Beside the view, behind the camera and beyond its far plane: not drawn.
    assert(frame(castsShadow = true, Vec3(80f, 0f, -5f), Vec3(0f, 0f, 61f), Vec3(0f, 0f, -45f), Vec3(0f, 40f, 0f)) == stats(shadows = 0, meshes = 0))
    // Across a side of the view, it is.
    assert(frame(castsShadow = true, Vec3(71f, 0f, -5f)) == stats(shadows = 0, meshes = 1))

    // The sun shines along -Z, on a cube of 10 units around the origin.
    world.spawn3D("sun").attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 10f))))
    assert(frame(castsShadow = true, Vec3(0f, 0f, -5f), Vec3(3f, 0f, -5f)) == stats(shadows = 2, meshes = 2))
    assert(frame(castsShadow = false, Vec3(0f, 0f, -5f)) == stats(shadows = 0, meshes = 1))
    // Beside the cube, above it, and behind its far face: drawn on the screen alone.
    assert(frame(castsShadow = true, Vec3(11f, 0f, -5f), Vec3(0f, -30f, -5f), Vec3(0f, 0f, -11f)) == stats(shadows = 0, meshes = 3))
    // Across a face of the cube, it is still in the map.
    assert(frame(castsShadow = true, Vec3(10.4f, 0f, -5f), Vec3(-10.4f, 10.4f, 0f)) == stats(shadows = 2, meshes = 2))
    // A mesh without vertices has no box to tell by.
    val empty = renderer.createMesh(MeshData(Array.empty, Array.empty))
    renderer.beginFrame(world)
    renderer.render3D.mesh(empty, material, Mat4.translation(50f, 0f, 0f))
    renderer.endFrame(world)
    assert(renderer.stats3D == RenderStats3D(PassStats3D(1, 0), PassStats3D(1, 0)))
    // Nothing is carried over.
    assert(frame(castsShadow = true) == RenderStats3D.Empty)
  }

  test("a mesh with 32-bit indices is drawn with them") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    import world.given
    val vertices = Array.fill(3 * 8)(0f)
    val narrow = renderer.createMesh(MeshData(vertices, Array[Short](0, 1, 2)))
    val wide = renderer.createMesh(MeshData.wide(vertices, Array(0, 1, 2, 2, 1, 0)))
    val material = renderer.createMaterial(None, 0f, Color.White)
    renderer.beginFrame(world)
    renderer.render3D.mesh(narrow, material, Mat4.translation(0f, 0f, -5f))
    renderer.render3D.mesh(wide, material, Mat4.translation(0f, 0f, -5f))
    renderer.endFrame(world)
    assert(app.indexTypes == Seq(app.FakeGL.UnsignedShortType, app.FakeGL.UnsignedIntType))
    assert(renderer.stats3D.meshes == PassStats3D(2, 3))

    val data = MeshData.wide(vertices, Array(0, 70000))
    assert(data.isWide && data.indexCount == 2 && data.index(1) == 70000)
    assert(MeshData(vertices, Array[Short](-1)).index(0) == 65535)
    intercept[IllegalArgumentException](MeshData(vertices, Array[Short](0), Array(0)))
  }

  test("a sampling is another upload of an image, read from its mipmaps and repeated as asked") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    import world.given
    import app.FakeGL
    val wood = AssetFactory.rawImage("images/wood.png")
    val plain = renderer.loadTexture2D(wood)
    val same = renderer.loadTexture2D(wood, TextureSampling.Default)
    val tiled = renderer.loadTexture2D(wood, TextureSampling(smooth = true, mipmaps = true, repeat = true))
    val sharp = renderer.loadTexture2D(Array[Byte](1, 2, 3), TextureSampling(mipmaps = true))
    assert(app.uploads.map(upload => (upload.resourceName, upload.filter, upload.mipmaps)) == Seq(
      ("images/wood.png", TextureFilter.Nearest, true),
      ("images/wood.png", TextureFilter.Linear, true),
      ("image in memory", TextureFilter.Nearest, true)
    ))
    app.uploads.foreach(_.complete())
    val Seq(_, smooth, embedded) = app.uploads.map(_.texture).toSeq
    assert(app.sampled == Seq(
      (smooth, FakeGL.TextureMinFilter, FakeGL.LinearMipmapLinear),
      (smooth, FakeGL.TextureWrapS, FakeGL.Repeat),
      (smooth, FakeGL.TextureWrapT, FakeGL.Repeat),
      (embedded, FakeGL.TextureMinFilter, FakeGL.NearestMipmapLinear)
    ))

    // A material tells the shader not to clamp the coordinates of an image that repeats.
    val mesh = renderer.createMesh(MeshData(Array.empty, Array.empty))
    val materials = Vector(plain, same, tiled, sharp).map(renderer.createMaterial(_, emissive = 0f))
    renderer.beginFrame(world)
    materials.foreach(renderer.render3D.mesh(mesh, _, Mat4.Identity))
    renderer.endFrame(world)
    assert(app.meshDraws.map(_._2.last(13)) == Seq(0f, 0f, 1f, 0f))
  }

  test("a cutout material gives its cutoff to the mesh shader and to its own pass of the shadow map") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = world3D()
    import world.given
    val mesh = renderer.createMesh(MeshData(Array.empty, Array.empty))
    val solid = renderer.createMaterial(None, 0f, Color.White)
    val cutout = renderer.createMaterial(None, 0f, Color(1f, 1f, 1f, 0.5f), alphaCutoff = 0.25f)
    intercept[IllegalArgumentException](renderer.createMaterial(None, 0f, Color.White, alphaCutoff = -0.1f))
    world.spawn3D("sun").attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512))))
    renderer.beginFrame(world)
    renderer.render3D.mesh(mesh, cutout, Mat4.Identity)
    renderer.render3D.mesh(mesh, solid, Mat4.Identity)
    renderer.endFrame(world)
    assert(renderer.stats3D.shadows.draws == 2 && renderer.stats3D.meshes.draws == 2)
    // In the map the solid one first, then the cutout one with its placement:
    // the alpha of the base color, then the cutoff.
    val shadows = app.meshDraws.take(2).map(_._2)
    assert(shadows(0).forall(matrix => matrix(11) != 0.5f || matrix(12) != 0.25f))
    assert(shadows(1).exists(matrix => matrix(11) == 0.5f && matrix(12) == 0.25f))
    val drawn = app.meshDraws.drop(2).map(_._2.last)
    assert(drawn.map(matrix => (matrix(11), matrix(12))) == Seq((0.5f, 0.25f), (1f, 0f)))
  }

  test("a shadow map the device cannot make is a warning once, and meshes are drawn without shadows") {
    val scene = new MeshScene
    import scene.{app, frame, spawn}
    val sun = spawn("sun").attach(new DirectionalLight3D(_, shadows = Some(ShadowMap3D(resolution = 512)))).get[DirectionalLight3D]
    app.failDepthTargets = true
    assert(frame()(0)(11) == -1f && app.meshDraws.size == 1)
    assert(frame()(0)(11) == -1f)
    assert(app.warnings.size == 1 && app.warnings.head.contains("512x512 shadow map"))

    // Another resolution is tried again.
    app.failDepthTargets = false
    sun.shadows = Some(ShadowMap3D(resolution = 256))
    val _ = frame()
    assert(app.depthTargets.map(_._2) == Seq(256) && app.meshDraws.size == 2)
  }

  test("submitted drawings are composed by z, then screen order, whatever order they arrive in") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val draw = renderer.render2D
    val red = Color(1f, 0f, 0f, 1f)
    val green = Color(0f, 1f, 0f, 1f)
    val blue = Color(0f, 0f, 1f, 1f)
    val white = Color(1f, 1f, 1f, 1f)
    def corner(painter: Painter2D, color: Color): Unit =
      painter.triangle(Vec2(0f, 0f), Vec2(1f, 0f), Vec2(0f, 1f), color)

    renderer.beginFrame(world)
    draw.screen(order = 5)(corner(_, white))
    draw.world(z = 2f)(corner(_, red))
    draw.screen(order = 1)(corner(_, blue))
    draw.world(z = 1f)(corner(_, green))
    renderer.endFrame(world)

    // Untextured drawings share one draw; each vertex is x, y, r, g, b, a, u, v.
    assert(app.draws.size == 1)
    val vertices = app.draws.head._2.grouped(8).toVector
    val firstOfEach = vertices.grouped(3).map(_.head).toVector
    assert(firstOfEach.map(v => Color(v(2), v(3), v(4), v(5))) == Vector(green, red, blue, white))
    // A world origin is the middle of the view; a screen origin is its top left.
    assert(firstOfEach.map(v => (v(0), v(1))) == Vector((0f, 0f), (0f, 0f), (-1f, 1f), (-1f, 1f)))

    // Nothing is carried over to the next frame.
    renderer.beginFrame(world)
    renderer.endFrame(world)
    assert(app.draws.size == 1)
  }

  test("consecutive sprites on a shared page render in one draw with page-relative UVs") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val coinTexture = load(renderer, coin)
    val gemTexture = load(renderer, gem)
    app.uploads.head.complete()
    sprite(world, loaded(coinTexture), 0f)
    sprite(world, loaded(gemTexture), 1f)
    drawFrame(renderer, world)

    assert(app.draws.size == 1)
    val (texture, vertices) = app.draws.head
    assert(texture == app.uploads.head.texture)
    val coinUvs = uvs(vertices).take(6)
    val gemUvs = uvs(vertices).drop(6)
    assert(coinUvs.head == ((2f / 64f, 2f / 32f)))
    assert(coinUvs(2) == ((18f / 64f, 18f / 32f)))
    assert(gemUvs.head == ((20f / 64f, 2f / 32f)))
    assert(gemUvs(2) == ((28f / 64f, 14f / 32f)))
  }

  test("crops and flips stay relative to the logical image") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val coinTexture = load(renderer, coin)
    app.uploads.head.complete()
    // Right half of the coin, mirrored horizontally.
    sprite(world, loaded(coinTexture), 0f, SpriteVisual.Texture(_, u0 = 1f, v0 = 0f, u1 = 0.5f, v1 = 1f))
    drawFrame(renderer, world)
    val quad = uvs(app.draws.head._2)
    assert(quad.head == ((18f / 64f, 2f / 32f)))
    assert(quad(2) == ((10f / 64f, 18f / 32f)))
  }

  test("sprites and tiles are multiplied by their color") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val loading = load(renderer, standalone)
    app.uploads.foreach(_.complete())
    val texture = loaded(loading)
    val tint = Color(1f, 0.5f, 0.25f, 0.5f)
    Seq(SpriteVisual.Texture(texture), SpriteVisual.Triangle(Color(0.5f, 0.5f, 1f)), SpriteVisual.Circle(Color(0f, 1f, 1f, 0.5f)))
      .zipWithIndex
      .foreach { case (visual, i) =>
        world.spawn2D("sprite")(using world.globalScope)
          .attach(new SpriteRenderer(_, visual, 8f, 8f, z = i * 0.1f, color = tint))
      }
    val quad = TileQuad(texture, 0f, 0f, 8f, 8f, 0f, 0f, 1f, 1f, color = Color(0f, 1f, 0.5f, 0.25f))
    world.spawn2D("map")(using world.globalScope).attach(new Tilemap(_, Vector(quad), z = 1f))
    drawFrame(renderer, world)
    val colors = app.draws.flatMap(_._2.grouped(8).map(_.slice(2, 6).toVector)).distinct
    assert(colors == Seq(
      Vector(1f, 0.5f, 0.25f, 0.5f), Vector(0.5f, 0.25f, 0.25f, 0.5f), Vector(0f, 0.5f, 0.25f, 0.25f),
      Vector(0f, 1f, 0.5f, 0.25f)
    ))
  }

  test("text is drawn a quad per visible character, from a font uploaded once") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    def draw(bold: Boolean): Array[Float] = {
      app.draws.clear()
      renderer.beginFrame(world)
      renderer.render2D.screen()(_.text("Hi you", Vec2(10f, 20f), 16f, Color(1f, 0f, 0f), bold))
      renderer.endFrame(world)
      assert(app.draws.size == 1)
      assert(app.draws.head._1 == app.created.last._1)
      app.draws.head._2
    }
    val vertices = draw(bold = false)
    assert(vertices.length == 5 * 6 * 8)
    assert(vertices.grouped(8).forall(_.slice(2, 6).toVector == Vector(1f, 0f, 0f, 1f)))
    // Within the box that Text2D measures, in the pixels of the 200x100 screen.
    val xs = vertices.grouped(8).map(v => (v(0) + 1f) * 100f).toVector
    val ys = vertices.grouped(8).map(v => (1f - v(1)) * 50f).toVector
    assert(xs.min >= 10f && xs.max <= 10f + Text2D.width("Hi you", 16f))
    assert(ys.min >= 20f && ys.max <= 20f + Text2D.lineHeight(16f))

    val _ = draw(bold = false)
    assert(app.created.size == 1)
    val _ = draw(bold = true)
    assert(app.created.size == 2)
    renderer.dispose()
    assert(app.created.forall(font => app.deleted.contains(font._1)))
  }

  test("text is wrapped between words, and measured in proportion to its size") {
    assert((Text2D.width("Hello", 32f) - 2f * Text2D.width("Hello", 16f)).abs < 0.01f)
    for(size <- Vector(16f, 0.5f)) {
      val lines = Text2D.wrap("one two three\n\nfour", Text2D.width("one two ", size) * 1.01f, size)
      assert(lines == Vector("one two", "three", "", "four"))
    }
  }

  test("images that the camera does not show are not drawn") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val loading = load(renderer, standalone)
    app.uploads.foreach(_.complete())
    val texture = loaded(loading)
    // A hundred tiles of 10, of which the camera shows 40 by 20 around (500, 5).
    val quads = Vector.tabulate(100)(i => TileQuad(texture, i * 10f, 0f, 10f, 10f, 0f, 0f, 1f, 1f))
    val camera = world.spawn2D("camera", Transform2D(Vec2(500f, 5f)))(using world.globalScope).attach(new Camera2D(_, Vec2(40f, 20f)))
    val map = world.spawn2D("map")(using world.globalScope)
    map.attach(new Tilemap(_, quads))
    def drawn(): Int = {
      app.draws.clear()
      drawFrame(renderer, world)
      app.draws.map(_._2.length / (6 * 8)).sum
    }
    // Four, and the two that touch the edges.
    assert(drawn() == 6)
    // Where the tiles end up is what counts.
    map.spatial.local = Transform2D(Vec2(0f, 100f))
    assert(drawn() == 0)
    map.spatial.local = Transform2D(Vec2(500f, 5f), rotation = (scala.math.Pi / 2).toFloat)
    assert(drawn() == 2)
    // One larger than the screen has all of its corners off it.
    map.spatial.local = Transform2D(Vec2(-500f, 5f), scale = Vec2(100f, 100f))
    camera.spatial.local = Transform2D(Vec2(0f, 500f))
    assert(drawn() == 1)
  }

  test("shapes that are off the screen are not drawn") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val loading = load(renderer, standalone)
    app.uploads.foreach(_.complete())
    val texture = loaded(loading)
    // On a screen of 200 by 100.
    def drawn(draw: Painter2D => Unit): Int = {
      app.draws.clear()
      renderer.beginFrame(world)
      renderer.render2D.screen()(draw)
      renderer.endFrame(world)
      app.draws.map(_._2.length / (6 * 8)).sum
    }
    val shapes = Vector[(Painter2D, Float, Float) => Unit](
      (painter, x, y) => painter.sprite(texture, x, y, 10f, 20f),
      (painter, x, y) => painter.rect(x - 5f, y - 10f, 10f, 20f, Color.White),
      (painter, x, y) => painter.rect(x + 5f, y + 10f, -10f, -20f, Color.White),
      (painter, x, y) => painter.shaded(texture, x - 5f, y - 10f, 10f, 20f, Color.White, Color.White, Color.White, Color.White),
      (painter, x, y) => painter.line(x, y - 10f, x, y + 10f, 10f, Color.White)
    )
    for(shape <- shapes) {
      val near = Vector((-4f, 50f), (204f, 50f), (100f, -9f), (100f, 109f))
      val off = Vector((-6f, 50f), (206f, 50f), (100f, -11f), (100f, 111f))
      assert(drawn(painter => near.foreach((x, y) => shape(painter, x, y))) == 4)
      assert(drawn(painter => off.foreach((x, y) => shape(painter, x, y))) == 0)
    }
    // Turned, it is twice as wide.
    val turned = (scala.math.Pi / 2).toFloat
    assert(drawn(_.sprite(texture, -6f, 50f, 10f, 20f, turned)) == 1)
    assert(drawn(_.sprite(texture, 100f, -6f, 10f, 20f, turned)) == 0)
    // One larger than the screen has all of its corners off it.
    assert(drawn(_.rect(-100f, -100f, 1000f, 1000f, Color.White)) == 1)
  }

  test("an image that failed to load is an error even where the camera does not show it") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val texture = renderer.loadTexture2D(standalone)(using world.globalScope)
    app.uploads.foreach(_.loader.failure(new RuntimeException("no such image")))
    world.spawn2D("sprite", Transform2D(Vec2(10000f, 0f)))(using world.globalScope)
      .attach(new SpriteRenderer(_, SpriteVisual.Texture(texture), 10f, 10f))
    val error = intercept[RuntimeException](drawFrame(renderer, world))
    assert(error.getMessage == "no such image")
  }

  private def shape(painter: Painter2D, at: Vec2 = Vec2(0f, 0f)): Unit =
    painter.triangle(at, at + Vec2(1f, 0f), at + Vec2(0f, 1f), Color.White)

  test("a clip is where it is on the screen, within the one around it") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    renderer.beginFrame(world)
    renderer.render2D.screen() { painter =>
      shape(painter)
      painter.clip(Vec2(10f, 20f), Vec2(50f, 30f)) {
        shape(painter)
        painter.clip(Vec2(40f, 0f), Vec2(100f, 40f))(shape(painter))
        shape(painter)
        // Beside the one around it, and it shows nothing.
        painter.clip(Vec2(100f, 20f), Vec2(50f, 30f))(shape(painter))
      }
      shape(painter)
    }
    renderer.endFrame(world)
    // From the bottom of a screen of 200 by 100. A clip is set again when the
    // one inside of it ends.
    assert(app.drawScissors == Seq(
      None, Some((10, 50, 50, 30)), Some((40, 60, 20, 20)), Some((10, 50, 50, 30)), Some((100, 50, 0, 30)), None
    ))
    assert(!app.clipped)
  }

  test("a clip of a drawing in the world is where the camera shows it") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    // Five pixels per unit.
    world.spawn2D("camera", Transform2D(Vec2(500f, 5f)))(using world.globalScope).attach(new Camera2D(_, Vec2(40f, 20f)))
    renderer.beginFrame(world)
    renderer.render2D.world(0f)(painter => painter.clip(Vec2(490f, 0f), Vec2(4f, 10f))(shape(painter)))
    // Its size can be negative, and ends off the screen.
    renderer.render2D.world(1f)(painter => painter.clip(Vec2(482f, 17f), Vec2(-10f, -4f))(shape(painter)))
    renderer.render2D.screen()(shape(_))
    renderer.endFrame(world)
    assert(app.drawScissors == Seq(Some((50, 25, 20, 50)), Some((0, 0, 10, 10)), None))
  }

  test("a clip ends with what is drawn in it, even when that fails") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    renderer.beginFrame(world)
    renderer.render2D.screen()(_.clip(Vec2(0f, 0f), Vec2(1f, 1f))(throw new RuntimeException("drawing")))
    val _ = intercept[RuntimeException](renderer.endFrame(world))
    assert(!app.clipped)
  }

  test("a camera maps the screen to the world and back") {
    val world = renderWorld()
    val camera = world.spawn2D("camera", Transform2D(Vec2(100f, 50f)))(using world.globalScope)
      .attach(new Camera2D(_, Vec2(40f, 20f))).get[Camera2D]
    val screen = Vec2(400f, 200f)
    assert(camera.position == Vec2(100f, 50f))
    assert(camera.screenToWorld(Vec2(200f, 100f), screen) == Vec2(100f, 50f))
    assert(camera.screenToWorld(Vec2(0f, 200f), screen) == Vec2(80f, 60f))
    assert(camera.worldToScreen(Vec2(80f, 60f), screen) == Vec2(0f, 200f))
  }

  test("draws are batched only when consecutive, so z order is preserved") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val coinTexture = load(renderer, coin)
    val heroTexture = load(renderer, standalone)
    app.uploads.foreach(_.complete())
    sprite(world, loaded(coinTexture), 0f)
    sprite(world, loaded(heroTexture), 1f)
    sprite(world, loaded(coinTexture), 2f)
    drawFrame(renderer, world)
    val atlasTexture = app.uploads.find(_.resourceName == page).get.texture
    val heroPage = app.uploads.find(_.resourceName == "drawable-mdpi/hero.png").get.texture
    assert(app.draws.map(_._1) == Seq(atlasTexture, heroPage, atlasTexture))
    // Uploaded once, and drawn by one call that reads both textures.
    assert(app.bufferUploads == 1 && app.drawCalls == 1 && app.draws.forall(_._2.length == 6 * 8))

    // More shapes than the batch starts with, then few again.
    app.draws.clear()
    renderer.beginFrame(world)
    (0 until 5000).foreach { i =>
      renderer.render2D.world(i.toFloat)(_.triangle(Vec2(i.toFloat, 0f), Vec2(0f, 0f), Vec2(0f, 0f), Color.White))
    }
    renderer.endFrame(world)
    assert(app.draws.map(_._2.length) == Seq(5000 * 3 * 8))
    val drawn = app.draws.head._2.grouped(24).map(_(0)).toVector
    assert(drawn.size == 5000 && drawn.zipWithIndex.forall { case (x, i) => scala.math.abs(x - i / 100f) < 0.0001f })
    app.draws.clear()
    drawFrame(renderer, world)
    assert(app.draws.map(_._2.length) == Seq(48, 48, 48))
  }

  test("a draw call mixes as many textures as it has slots for, then another one starts") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val textures = Vector.tabulate(10)(i => load(renderer, AssetFactory.drawable(Vector("mdpi" -> s"drawable-mdpi/$i.png"))))
    app.uploads.foreach(_.complete())
    // 0 to 9, a shape without texture, then 0 to 9 again.
    val order = (0 until 10).toVector ++ Vector(-1) ++ (0 until 10)
    renderer.beginFrame(world)
    order.zipWithIndex.foreach { case (i, z) =>
      renderer.render2D.world(z.toFloat) { painter =>
        val p = Vec2(0f, 0f)
        if(i < 0) painter.triangle(p, p, p, Color.White) else painter.image(loaded(textures(i)), p, p, p, p)
      }
    }
    renderer.endFrame(world)
    assert(app.draws.map(_._1) == order.map(i => if(i < 0) 0 else app.uploads(i).texture))
    // 0 to 7, then 8, 9, none and 0 to 5, then 6 to 9.
    assert(app.drawCalls == 3 && app.bufferUploads == 1)
  }

  test("overlapping translucent tilemap quads keep painter order while sharing one draw") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    import world.given
    val coinTexture = loadedAfter(app, load(renderer, coin))
    val gemTexture = load(renderer, gem)
    val obj = world.spawn2D("map")
    obj.attach(new Tilemap(_, Vector(
      TileQuad(coinTexture, 0f, 0f, 8f, 8f, 0f, 0f, 0.5f, 0.5f, color = Color.White.withAlpha(0.25f)),
      TileQuad(loaded(gemTexture), 0f, 0f, 8f, 8f, 0f, 0f, 1f, 1f, color = Color.White.withAlpha(0.5f)),
      TileQuad(coinTexture, 0f, 0f, 8f, 8f, 0.5f, 0.5f, 1f, 1f, color = Color.White.withAlpha(0.75f)),
    )))
    drawFrame(renderer, world)
    assert(app.draws.size == 1)
    assert(app.draws.head._2.length == 3 * 6 * 8)
    val vertices = app.draws.head._2
    assert(vertices.grouped(6 * 8).map(_(5)).toVector == Vector(0.25f, 0.5f, 0.75f))
    assert(uvs(vertices).grouped(6).map(_.head).toVector == Vector(
      (2f / 64f, 2f / 32f), (20f / 64f, 2f / 32f), (10f / 64f, 10f / 32f)
    ))
  }

  test("tilemap batches flush at intervening pages without changing painter order") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    import world.given
    val coinLoader = load(renderer, coin)
    val heroLoader = load(renderer, standalone)
    app.uploads.foreach(_.complete())
    val coinTexture = loaded(coinLoader)
    val heroTexture = loaded(heroLoader)
    world.spawn2D("map").attach(new Tilemap(_, Vector(
      TileQuad(coinTexture, 0f, 0f, 8f, 8f, 0f, 0f, 1f, 1f, color = Color.White.withAlpha(0.25f)),
      TileQuad(heroTexture, 0f, 0f, 8f, 8f, 0f, 0f, 1f, 1f, color = Color.White.withAlpha(0.5f)),
      TileQuad(coinTexture, 0f, 0f, 8f, 8f, 0f, 0f, 1f, 1f, color = Color.White.withAlpha(0.75f))
    )))
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(app.uploads(0).texture, app.uploads(1).texture, app.uploads(0).texture))
    assert(app.draws.map(_._2(5)) == Seq(0.25f, 0.5f, 0.75f))
  }

  private def loadedAfter(app: FakeGLApp, loader: Loader[Texture2D]): Texture2D = {
    app.uploads.foreach(u => if(!u.loader.isLoaded) u.complete())
    loaded(loader)
  }

  test("a shared page is deleted once on dispose, and late uploads are deleted too") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    load(renderer, coin)
    load(renderer, gem)
    val hero = load(renderer, standalone)
    val atlasUpload = app.uploads.find(_.resourceName == page).get
    val heroUpload = app.uploads.find(_.resourceName != page).get
    atlasUpload.complete()
    renderer.dispose()
    assert(app.deleted == Seq(atlasUpload.texture))
    assert(hero.value.exists(_.isFailure), "what waited for a page that never loaded is told")
    heroUpload.complete()
    assert(app.deleted == Seq(atlasUpload.texture, heroUpload.texture))
    assert(hero.value.exists(_.isFailure))
  }

  test("a hot reload uploads a changed atlas page again and swaps it under every texture cut from it") {
    val app = new FakeGLApp
    val hub = new AssetReloadHub()
    val renderer = new OpenGLRenderer(app, hub)
    val world = renderWorld()
    val coinTexture = loadedAfter(app, load(renderer, coin))
    val gemTexture = loadedAfter(app, load(renderer, gem))
    sprite(world, coinTexture, 0f)
    sprite(world, gemTexture, 1f)
    val first = app.uploads.head.texture

    // Another file: nothing is uploaded.
    hub.reload(AssetChange.paths(Seq("drawable-mdpi/other.png")))
    hub.drain()
    assert(app.uploads.size == 1)

    val report = hub.reload(AssetChange.paths(Seq(page)))
    hub.drain()
    assert(app.uploads.map(_.resourceName) == Seq(page, page))
    // Until the new page has loaded, the old one is drawn.
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(first))
    assert(!report.isLoaded)

    app.uploads.last.complete()
    val second = app.uploads.last.texture
    assert(app.deleted == Seq(first))
    assert(report.value.exists(_.toOption.exists(_.ok)))
    app.draws.clear()
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(second))
  }

  test("a hot reload swaps a standalone texture, and a failed reload keeps the old image") {
    val app = new FakeGLApp
    val hub = new AssetReloadHub()
    val renderer = new OpenGLRenderer(app, hub)
    val world = renderWorld()
    val scene = world.createScope("scene")
    val texture = renderer.loadTexture2D(AssetFactory.rawImage("images/wood.png"))(using scene)
    app.uploads.head.complete()
    sprite(world, texture, 0f)
    val first = app.uploads.head.texture

    val failing = hub.reload(AssetChange.paths(Seq("images/wood.png")))
    hub.drain()
    assert(app.uploads.size == 2)
    app.uploads.last.loader.failure(new RuntimeException("not a PNG"))
    assert(failing.value.get.get.failures.map(_.name) == Vector("images/wood.png"))
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(first))
    assert(app.deleted.isEmpty)

    hub.reload(AssetChange.everything)
    hub.drain()
    app.uploads.last.complete()
    val second = app.uploads.last.texture
    assert(app.deleted == Seq(first))
    app.draws.clear()
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(second))

    // Released with the scope; later changes upload nothing.
    world.destroyScope(scene)
    assert(app.deleted == Seq(first, second))
    hub.reload(AssetChange.everything)
    hub.drain()
    assert(app.uploads.size == 3)
  }

  private def painted(app: FakeGLApp, renderer: OpenGLRenderer, world: World)(draw: render2d.Painter2D => Unit): Vector[Vector[Float]] = {
    app.draws.clear()
    renderer.beginFrame(world)
    renderer.render2D.screen()(draw)
    renderer.endFrame(world)
    app.draws.toVector.flatMap(_._2.grouped(8).map(_.toVector))
  }
  private def close(a: Vector[Vector[Float]], b: Vector[Vector[Float]]): Boolean =
    a.size == b.size && a.flatten.zip(b.flatten).forall { case (x, y) => scala.math.abs(x - y) < 0.0001f }

  test("sprites and shaded rectangles are the images they stand for") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val loading = load(renderer, standalone)
    // Colors alone, until the image has loaded.
    val unloaded = painted(app, renderer, world)(_.rect(1f, 2f, 3f, 4f, Color.White))
    assert(unloaded.size == 6)
    app.uploads.foreach(_.complete())
    val texture = loaded(loading)
    val color = Color(1f, 0.5f, 0.25f, 0.5f)
    def corners(a: (Float, Float), b: (Float, Float), c: (Float, Float), d: (Float, Float)) = painted(app, renderer, world)(
      _.image(texture, Vec2(a._1, a._2), Vec2(b._1, b._2), Vec2(c._1, c._2), Vec2(d._1, d._2), 0.25f, 0f, 0.75f, 1f, color)
    )
    assert(close(
      painted(app, renderer, world)(_.sprite(texture, 20f, 10f, 8f, 4f, 0f, color, 0.25f, 0f, 0.75f, 1f)),
      corners((16f, 8f), (24f, 8f), (24f, 12f), (16f, 12f))
    ))
    // A quarter turn, clockwise on the screen.
    assert(close(
      painted(app, renderer, world)(_.sprite(texture, 20f, 10f, 8f, 4f, (scala.math.Pi / 2).toFloat, color, 0.25f, 0f, 0.75f, 1f)),
      corners((22f, 6f), (22f, 14f), (18f, 14f), (18f, 6f))
    ))
    assert(close(
      painted(app, renderer, world)(_.shaded(texture, 16f, 8f, 8f, 4f, color, color, color, color, 0.25f, 0f, 0.75f, 1f)),
      corners((16f, 8f), (24f, 8f), (24f, 12f), (16f, 12f))
    ))
    val four = Vector(Color.White, Color(1f, 0f, 0f), Color(0f, 1f, 0f), Color(0f, 0f, 1f))
    val shades = painted(app, renderer, world)(_.shaded(texture, 0f, 0f, 1f, 1f, four(0), four(1), four(2), four(3))).map(_.slice(2, 5))
    assert(shades == Vector(0, 1, 2, 0, 2, 3).map(i => Vector(four(i).red, four(i).green, four(i).blue)))
  }

  test("a baked drawing is painted again once its image has loaded, and goes with its scope") {
    val app = new FakeGLApp
    val renderer = new OpenGLRenderer(app)
    val world = renderWorld()
    val scope = world.createScope("baked")
    val loading = load(renderer, standalone)
    var paintings = 0
    var texture: Texture2D = null
    val baked = renderer.bake2D { painter =>
      paintings += 1
      painter.sprite(texture, 0f, 0f, 2f, 2f)
    }(using scope)
    texture = renderer.loadTexture2D(standalone)(using world.globalScope)
    def frame(): Unit = { val _ = painted(app, renderer, world)(_.baked(baked)) }
    frame(); frame()
    assert(paintings == 1)
    app.uploads.foreach(_.complete())
    val _ = loaded(loading)
    frame(); frame()
    assert(paintings == 2)
    baked.invalidate()
    frame()
    assert(paintings == 3)
    world.destroyScope(scope)
    frame()
    assert(paintings == 3)
  }

  test("a hot reload during the first load of a texture keeps the image that loads first") {
    val app = new FakeGLApp
    val hub = new AssetReloadHub()
    val renderer = new OpenGLRenderer(app, hub)
    val world = renderWorld()
    val texture = renderer.loadTexture2D(AssetFactory.rawImage("images/wood.png"))(using world.globalScope)
    val ready = renderer.whenReady(texture)
    sprite(world, texture, 0f)

    // The file changes while the scene is still loading it.
    val report = hub.reloadPaths(Seq("images/wood.png"))
    hub.drain()
    val (first, reloaded) = (app.uploads(0), app.uploads(1))
    first.complete()
    assert(ready.isLoaded && app.deleted.isEmpty, "the scene starts with the image it asked for")
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(first.texture))

    // A reload that fails leaves it there, and the next frame still draws.
    reloaded.loader.failure(new RuntimeException("not a PNG"))
    assert(report.value.get.get.failures.map(_.name) == Vector("images/wood.png"))
    app.draws.clear()
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(first.texture) && app.deleted.isEmpty)
  }

  test("a texture whose first load fails still gets the image of a reload on its way") {
    val app = new FakeGLApp
    val hub = new AssetReloadHub()
    val renderer = new OpenGLRenderer(app, hub)
    val world = renderWorld()
    val texture = renderer.loadTexture2D(AssetFactory.rawImage("images/wood.png"))(using world.globalScope)
    val ready = renderer.whenReady(texture)
    sprite(world, texture, 0f)

    val report = hub.reloadPaths(Seq("images/wood.png"))
    hub.drain()
    app.uploads(0).loader.failure(new RuntimeException("half written"))
    assert(!ready.isLoaded, "the reload can still give the page its image")
    drawFrame(renderer, world)
    app.uploads(1).complete()
    assert(ready.isLoaded && report.value.get.get.ok)
    app.draws.clear()
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(app.uploads(1).texture))

    // With nothing left on its way, a first load that fails is a failed texture.
    val other = renderer.loadTexture2D(AssetFactory.rawImage("images/iron.png"))(using world.globalScope)
    val otherReady = renderer.whenReady(other)
    hub.reloadPaths(Seq("images/iron.png"))
    hub.drain()
    app.uploads(3).loader.failure(new RuntimeException("not a PNG"))
    assert(!otherReady.isLoaded)
    app.uploads(2).loader.failure(new RuntimeException("missing"))
    assert(otherReady.value.exists(_.isFailure))
  }

  test("a page reload that fails does not discard an older one that loads after it") {
    val app = new FakeGLApp
    val hub = new AssetReloadHub()
    val renderer = new OpenGLRenderer(app, hub)
    val world = renderWorld()
    sprite(world, loadedAfter(app, load(renderer, coin)), 0f)
    val olderReport = hub.reloadAll()
    hub.drain()
    val newerReport = hub.reloadAll()
    hub.drain()
    val older = app.uploads(1)
    app.uploads(2).loader.failure(new RuntimeException("not a PNG"))
    older.complete()
    assert(app.deleted == Seq(app.uploads.head.texture))
    drawFrame(renderer, world)
    assert(app.draws.map(_._1) == Seq(older.texture), "the most recent image that loaded is drawn")
    assert(olderReport.value.get.get.ok && !newerReport.value.get.get.ok)
  }

  test("when page reloads overlap only the latest upload is kept, and dispose stops reloading") {
    val app = new FakeGLApp
    val hub = new AssetReloadHub()
    val renderer = new OpenGLRenderer(app, hub)
    loadedAfter(app, load(renderer, coin))
    hub.reloadAll()
    hub.drain()
    hub.reloadAll()
    hub.drain()
    val older = app.uploads(1)
    val newer = app.uploads(2)
    newer.complete()
    older.complete()
    assert(app.deleted == Seq(app.uploads.head.texture, older.texture))
    renderer.dispose()
    hub.reloadAll()
    hub.drain()
    assert(app.uploads.size == 3)
  }
}
