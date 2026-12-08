---
name: sgl
description: Build, modify, and verify cross-platform games using SGL (Scala Game Library) in Scala 3 and Bazel. Use whenever writing SGL game code, GameObject components/systems/scenes, Screen2D screens, typed Bazel assets, platform targets (JVM desktop, HTML5/WebGL, Scala Native, Android), or headless OpenGL integration tests with frame capture.
license: MIT
---

# SGL (Scala Game Library)

SGL is a code-first, declaratively composed, compiler-verified game framework in Scala 3 built with Bazel. One game core compiles to Desktop JVM (AWT/LWJGL), Web (Scala.js Canvas/WebGL 2), Native (Scala Native SDL2/OpenGL ES), Android, and Headless OpenGL.

Documentation index for agents: `https://libsgl.com/llms.txt` (full reference: `https://libsgl.com/llms-full.txt`). SGL is pre-0.1 and evolves quickly: when docs and source disagree, **the SGL source and examples at the pinned commit win**.

To start a new game project, follow `https://libsgl.com/start.md`, which uses the template at `https://github.com/regb/sgl-starter-project`. In a game project, SGL labels are prefixed with `@sgl` (`//core:sgl-core` is `@sgl//core:sgl-core`).

## Choose the Right Layer

Pick **at most one** engine on top of `//core:sgl-core`:

- **Core only (`//core:sgl-core`)**: Small games, prototypes, custom renderers. Implement `Application` (`create`, `frame(dt: Double)` in seconds) and list providers in the trait self-type (`CanvasProvider`, `OpenGLProvider`, `WindowProvider`, `AudioProvider`, `SystemProvider`).
- **GameObject (`//engines:sgl-gameobject`)**: Recommended for 2D/3D OpenGL games with interacting entities. Extend `OpenGLGameObjectApp`, install modules in `configure(builder)`, and compose `TypedObject` chains, `GameSystem`s, and `Scene` / `AsyncScene`. Targets LWJGL, HTML5 WebGL, Scala Native (`NativeOpenGLApp`), and Headless OpenGL (not Android yet).
- **Screen2D (`//engines:sgl-screen2d`)**: Canvas screen stack (`GameScreen`, `update(dt: Long)` in **milliseconds**, `Viewport`, `scene2d`, `particles`). Targets AWT, HTML5 Canvas, Scala Native, and Android.

## Non-Negotiable Rules

1. **Never load assets in a plain `val`.** `GeneratedAssetsProvider` is mixed in *after* the game trait, so `Assets` is `null` during trait field initialization. Load assets in `create()`, a `lazy val`, or `AsyncScene.preload`.
2. **Always use typed generated assets (`Assets.drawable.*`, `Assets.audio.*`, `Assets.text.*`, `Assets.rawImage.*`, `Assets.font.*`, `Assets.binary.*`).** Never construct string paths or use deprecated `ResourcesRoot` / `MultiDPIResourcesRoot`. Declare assets with typed Bazel rules (`sgl_drawable_assets`, `sgl_audio_assets`, `sgl_text_assets`, `sgl_texture_atlas`, `sgl_tiled_import`), pass them to `sgl_core_library(assets = [...])`, and add `<pkg>.GeneratedAssetsProvider` to `extra_mixins` on every app target.
3. **Never cast or bypass `TypedObject` errors.** In GameObject, a component's constructor parameter (`TypedObject[Spatial2D & Velocity & Collider]`) declares required sibling components, and `attach` grows the type.
   - `"This object is not known to have a X"` → attach `X` earlier in the chain (or use `spawn2D`/`spawn3D` for spatials).
   - `"This object already has a X"` → remove the duplicate `attach`.
   - Extend `ComponentOf(obj)` for typed components; use `attachPlain` only for plain `owner: GameObject` components.
   - `GameObject2D` is `TypedObject[Spatial2D]`; `GameObject3D` is `TypedObject[Spatial3D]`.
   - Destroy objects with `obj.destroy()` or `component.destroy()` (via `HasGameObject`), not `world.destroy(typedObj)`—`World.destroy` expects a raw `GameObject` (`obj.gameObject`).
4. **Propagate `(using Scope)` explicitly and respect `AsyncScene` readiness.** Scene objects live in the scene's `Scope` and are destroyed on scene change. Never create objects inside `loader.foreach` / `loader.onLoad` (wrong thread, survives scene change); use `AsyncScene` or `context.whenLoaded(loader) { ... }`. In `AsyncScene`, keep any ready/playing state `false` until `load(...)` runs, and step until ready before capturing frame 0 so initial frames are not blank.
5. **Install required engine modules.** `Updatable`/`FixedUpdatable` require `UpdateCapabilitiesModule`; 2D sprites/tilemaps require `Render2DModule`; 3D meshes/cameras require `Render3DModule`; `TextOverlay` requires `TextOverlayModule`; `CircleMaskTransition` requires `CircleMaskModule`. Missing modules throw `CompositionError` on attach.
6. **Set `use_screen2d = False` for Core and GameObject targets** on rules that default to `True` (`sgl_desktop_awt_app`, `sgl_html5_app`, `sgl_desktop_native_app`).
7. **Frame delta time and virtual time:** `Application.frame(dt)` and GameObject (`context.dt: Float`, `DeltaTime.seconds: Double`) use **seconds**. `Screen2D` `GameScreen.update(dt: Long)` uses **milliseconds**. Drive gameplay timers and animations from `context.dt` / `ElapsedTime` / `FixedUpdate`—never `System.nanoTime()`—so `HeadlessOpenGLApp.step(dt)` fast-forwards deterministically.

## Closed Verification Loop

Follow this loop on every change rather than guessing whether rendering or gameplay works:

1. **Compile and type-check first:**
   ```bash
   bazel build //...
   ```
   Treat compiler errors (missing provider, unknown `Assets.*`, `TypedObject` mismatch, missing `using Scope`) as exact repair specs—fix the declaration or composition cleanly.
   Inside restricted sandboxes that block loopback sockets or network metrics, invoke Bazel with:
   ```bash
   bazel --batch --noexperimental_collect_system_network_usage build //...
   ```
2. **Run unit and headless OpenGL integration tests:**
   ```bash
   bazel test //...
   ```
   To verify gameplay, input handling, and rendering without a window, Xvfb, or GPU, mix `HeadlessOpenGLApp` (from `//backends/headless-opengl:sgl-headless-opengl`) with your game trait, drive synthetic inputs via `app.Controller` (`keyDown`, `keyUp`, `mouseDown`, `touchDown`, etc.), advance deterministic virtual frames with `app.step(1.0 / 60.0)`, and capture RGBA8 pixels with `app.captureNextFrame()`.
   Cover more than happy-path movement: test rejected/invalid inputs, full win and game-over transitions (including frozen input after terminal states), clean restarts, and—when using `FileSaveComponent`—reloading saves in a fresh process so leaked singleton state (such as `Input`) cannot hide persistence bugs.
   On Linux without a display, run with:
   ```bash
   DISPLAY="" WAYLAND_DISPLAY="" EGL_PLATFORM=surfaceless LIBGL_ALWAYS_SOFTWARE=1 bazel test //...
   ```
3. **Inspect rendered frames visually when checking art, layout, or shaders:**
   Write a `CapturedFrame` to PNG with `sgl.desktop.DesktopFrameIO.writePng(frame, path)` in a headless test (after waiting for any `AsyncScene` to finish `load()`), or capture a desktop example directly:
   ```bash
   SGL_SCREENSHOT_PATH=/tmp/frame.png bazel run //examples/hello-scalagl:desktop-lwjgl
   ```
   **Saving a PNG is not verification by itself—open and visually inspect the rendered images** across key states (entry, active play, pause, win/loss) to catch HUD overlap, aspect-ratio clipping, and camera framing issues.
4. **Format Bazel files after `BUILD`/`.bzl` edits:**
   ```bash
   bazel run @buildifier_prebuilt//:buildifier -- -mode=check -lint=warn -r .
   ```

## GameObject 3D

### Set up the camera

Install `Render3DModule` in `configure`. In scene setup, attach a perspective
`Camera3D` to a `GameObject3D`. The active camera with the highest priority
draws the scene. It looks along local -Z.

```scala
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.Vec3

val camera = context.spawn3D("Camera", Transform3D.lookAt(Vec3(4f, 6f, 8f), Vec3.Zero))
  .attach(new Camera3D(_, 45f.toRadians, near = 0.1f, far = 50f))
  .get[Camera3D]
```

### Project and pick with the camera

Pass the current window size in framebuffer pixels. The origin is top left
and Y increases down, as in `Render2D.screen`. Convert logical mouse coordinates
to framebuffer pixels if the backend uses different units, as LWJGL does on HiDPI.

```scala
import sgl.Input
import sgl.geometry.{Vec2, Vec3}

val size = Vec2(Window.width.toFloat, Window.height.toFloat)
val ray = camera.viewportRay(Input.mouseX.toFloat, Input.mouseY.toFloat, size)
val ground = ray.intersectPlane(Vec3.Zero, Vec3.UnitY).map(ray.at)
val boxDistance = ray.intersectAabb(boxMinInWorld, boxMaxInWorld)
val marker = camera.worldToViewport(markerInWorld, size) // Option[ViewportPoint]
```

Rays start at the near
plane and extend past the far plane. `worldToViewport` drops points outside
the frustum and returns pixel `position` and depth (0 near, 1 far). It does not
test occlusion. Use `camera.pickBoxes(mouse, size, tiles)(_.bounds)` for the
nearest world-space box in the frustum; the result has `value`, `point` and
`distance`. See `engines/gameobject/examples/board-picking/` for mouse
hover, left-button selection, panning, and a headless test with frame captures.

### Load and place GLB models

Package the `.glb` with `sgl_binary_assets` and external textures with
`sgl_raw_image_assets`. Use the same `strip_prefix` so image URIs resolve
relative to the model.

```scala
import sgl.engine.gameobject.{GameContext, Scope}
import sgl.engine.gameobject.render3d.GlbModel
import sgl.engine.gameobject.render3d.GlbModel.{Fit, Pivot}
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.Vec3
import sgl.util.Loader

// Inside an AsyncScene[GlbModel.Loaded] in an OpenGLGameObjectApp:
override def preload(context: GameContext)(using Scope): Loader[GlbModel.Loaded] =
  context.track(GlbModel.load(context, System, Assets.binary.tile))

override def load(context: GameContext, tile: GlbModel.Loaded)(using Scope): Unit = {
  val board = context.spawn3D("Board")
  val cell = tile.fit(Vec3(1f, 0.15f, 1f), Fit.PerAxis, Pivot.BottomCenter)
  for(x <- 0 until 6; z <- 0 until 5)
    tile.instantiate(board, transform = Transform3D(position = Vec3(x.toFloat, 0f, z.toFloat)),
      adjustment = cell)
}
```

Load the model once per scope. Instances share meshes and materials; moving or
destroying an instance's `root` moves or removes its parts. `tile.bounds` and
`tile.parts(i).bounds` describe the original pose in model space. `fit` can scale
uniformly instead and `repivot(Pivot.Center)` changes the pivot without resizing.

Pass `material = GlbModel.MaterialOverride(tint = Some(Color(...)))` when
instantiating to multiply the imported color. The same override also accepts
`emissive`, a replacement `Texture2D` and `uv = Some(TextureUvTransform(scale, offset))`.
A UV transform crops or offsets an image without uploading another mesh. If
the original UVs don't fit the replacement image, pass a baked `uvMapping` to
`GlbModel.load`. It takes `(bounds, position, normal, importedUv)` and returns a
`Vec2` before upload. Use `partMaterials = Map(index -> settings)` for specific parts. For editable named nodes, load with
`keepHierarchy = true` and look up `instance.nodes` by glTF node index. Edit a
node's `spatial.local` without moving other instances. The default bakes node
transforms. Check `model.warnings` or the log for ignored animation,
alpha modes and PBR inputs.

See `engines/gameobject/examples/glb-model/` for two instances of a model with
different materials and UV transforms, and a headless test.

### Light the meshes

With no light components, meshes keep their built-in lighting. Once you attach
a light, only active scene lights and material emissive contribute. Turning the
last light off does not switch back to the built-in lighting.

```scala
import sgl.engine.gameobject.Color
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.Vec3

// In a scene's load or enter method, with a Scope:
context.spawn3D("Ambient")
  .attach(new AmbientLight3D(_, Color(0.8f, 0.9f, 1f), intensity = 0.2f))
context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(1f, -2f, 1f)))
  .attach(new DirectionalLight3D(_, intensity = 1.1f,
    shadows = Some(ShadowMap3D(resolution = 512, halfExtent = 10f, bias = 0.02f))))
context.spawn3D("Torch", Transform3D(position = Vec3(2f, 1.5f, 0f)))
  .attach(new PointLight3D(_, range = 5f, color = Color(1f, 0.25f, 0.05f), intensity = 3f))
```

A directional light shines along its object's local -Z. The first active
directional light and up to four active point lights with positive intensity
are used. Point lights follow their parents and fade to zero at their range.
Start with 512×512 directional shadows and measure your scene before raising
the resolution; offer a setting to turn shadows off. Center the sun's position and set `halfExtent`
to enclose both casters and receivers. Only opaque mesh submissions cast and
receive shadows. GLB instances use the same lighting and shadows as other
meshes.

Run `bazel run //engines/gameobject/examples/lit-tabletop:desktop-lwjgl`.
Press S for shadows, L for point lights, or D for the sun.
See `engines/gameobject/examples/kit-placement/` for a lit room of fitted GLB
instances with Low and Medium lighting.

## Canonical Reference Examples

Read these directly when in doubt about current signatures:

- **GameObject 2D (typed composition, systems, scenes, HUD):** `engines/gameobject/examples/asteroids/App.scala`
- **GameObject 3D (spatial hierarchy, meshes, materials):** `engines/gameobject/examples/solar-system/`
- **Headless verification & pixel assertions:** `engines/gameobject/examples/headless-control/HeadlessControlIntegrationSuite.scala`
- **Core Canvas + typed assets:** `examples/hello-canvas/`
- **Raw OpenGL + shaders:** `examples/hello-scalagl/`
- **Texture atlases:** `examples/hello-atlas/`
- **Hot reload & live config:** `examples/live-config/`
- **Complete game with Android & safe-area layout:** `examples/snake/`
