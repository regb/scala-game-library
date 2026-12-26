---
name: sgl
description: Build, modify, and verify cross-platform games using SGL (Scala Game Library) in Scala 3 and Bazel. Use whenever writing SGL game code, GameObject components/systems/scenes, Screen2D screens, typed Bazel assets, platform targets (JVM desktop, HTML5/WebGL, Scala Native, Android), or headless OpenGL integration tests with frame capture.
license: MIT
---

# SGL (Scala Game Library)

SGL is a code-first, declaratively composed, compiler-verified game framework in Scala 3 built with Bazel. One game core compiles to Desktop JVM (AWT/LWJGL), Web (Scala.js Canvas/WebGL 2), Native (Scala Native SDL2/OpenGL ES), Android (Canvas or GLES 3), and Headless OpenGL.

Documentation index for agents: `https://libsgl.com/llms.txt` (full reference: `https://libsgl.com/llms-full.txt`). Check [release notes](https://libsgl.com/docs/releases/) before upgrading. When docs and source disagree, **the SGL source and examples at the pinned commit win**.

To start a new game project, follow `https://libsgl.com/start.md`, which selects the matching starter archive. In a game project, SGL labels are prefixed with `@sgl` (`//core:sgl-core` is `@sgl//core:sgl-core`).

## Check a mechanic

- Beacon Run in SGL: https://libsgl.com/examples/beacon-run/ — run `tools/test-beacon` from a checkout with that script. First Right leaves the lamp dark, second lights it. Report only files from the printed directory.
- Experimental input scripts for newer SGL checkouts with examples/beacon-run/BeaconPlay.scala: https://libsgl.com/docs/testing/#explore-beacon-run. Use the JSON and PNGs for exploration. Keep ScalaTest authoritative.
- Coin Dash in the unmodified starter: https://libsgl.com/docs/tutorials/coin-dash/#check-a-pickup — use `bazel test //:game_test --nocache_test_results --test_output=all --nozip_undeclared_test_outputs`. The score probe in test/GameTest.scala expects one point per pickup. Report skipped gameplay as unverified.

## Choose the Right Layer

Pick **at most one** engine on top of `//core:sgl-core`:

- **Core only (`//core:sgl-core`)**: Small games, prototypes, custom renderers. Implement `Application` (`create`, `frame(dt: Double)` in seconds) and list providers in the trait self-type (`CanvasProvider`, `OpenGLProvider`, `WindowProvider`, `AudioProvider`, `SystemProvider`).
- **GameObject (`//engines:sgl-gameobject`)**: Recommended for 2D/3D OpenGL games with interacting entities. Extend `OpenGLGameObjectApp`, install modules in `configure(builder)`, and compose `TypedObject` chains, `GameSystem`s, and `Scene` / `AsyncScene`. Targets LWJGL, HTML5 WebGL, Scala Native (`NativeOpenGLApp`), Android GLES 3, and Headless OpenGL. To also run with Metal (`sgl_desktop_metal_app` and `sgl_ios_app` with `use_gameobject = True, use_screen2d = False`), extend `GameObjectApp` without calling OpenGL or `createEffect2D`, and add `sgl.engine.gameobject.OpenGLGameObjectApp` to the `extra_mixins` of the OpenGL targets. Check the starter’s SGL pin for `sgl.proxy.WiredOpenGLPlatform`. Use that factory base with `sgl_android_app(opengl = True, …)`, pass matching typed assets, and verify touch on an emulator.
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
5. **Install required engine modules.** `Updatable`/`FixedUpdatable` require `UpdateCapabilitiesModule`; 2D sprites/tilemaps require `Render2DModule`; 3D meshes/cameras require `Render3DModule`; `TextOverlay` requires `TextOverlayModule`; `CircleMaskTransition` requires `CircleMaskModule`. Missing modules throw `CompositionError` on attach. For text: `TextOverlay(_, lines, x, y, size)` is a box of plain lines for a score or debug readout; `painter.text` with `Text2D.width`/`wrap` (in a `Render2D` `screen` or `world` drawing) places single lines; menus, dialogue and HUDs with layout use `sgl.ui` with `InterfaceModule`. All draw mixed case and punctuation in the built-in font, or a `FontFace` from `renderer.loadFont(Assets.font.x)`.
6. **Set `use_screen2d = False` for Core and GameObject targets** on rules that default to `True` (`sgl_desktop_awt_app`, `sgl_html5_app`, `sgl_desktop_native_app`).
7. **Frame delta time and virtual time:** `Application.frame(dt)` and GameObject (`context.dt: Float`, `DeltaTime.seconds: Double`) use **seconds**. `Screen2D` `GameScreen.update(dt: Long)` uses **milliseconds**. Drive gameplay timers and animations from `context.dt` / `ElapsedTime` / `FixedUpdate`—never `System.nanoTime()`—so `HeadlessOpenGLApp.step(dt)` fast-forwards deterministically.
8. **Do not reuse names that the app trait inherits.** In an `OpenGLGameObjectApp`, your own member with one of these names is an error such as `error overriding method pause ... needs override modifier` or `cannot have the same name as trait System`. Rename it, or keep it in a scene or an object of its own:
   - `create`, `frame(dt: Double)`, `resize`, `pause`, `resume`, `closeRequested`, `dispose`: the lifecycle. `pause()` is called when the app leaves the foreground, and calling it does not pause the game. Name yours `paused` or `togglePause()`, and stop systems with `addSystem(..., when = ...)`.
   - `System`, `Window`, `OpenGL`, `Logger`, `logger`: the providers. Extend `GameSystem` for a system; Java's is `java.lang.System`.
   - `start`, `stop`, `step(dt: Double)`, `Controller`, `Audio`, `Scheduler`: members of `HeadlessOpenGLApp`, and some of other backends. The game compiles, and the test or app that mixes it in does not.
9. **`Input.Keys.Shift`, `Control`, `Alt` and `Meta` are either key**, for `Input.isKeyPressed(Input.Keys.Shift)`. In events, match `case Input.Keys.Shift() =>` with the parentheses, or `LeftShift` / `RightShift`.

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

## Vectors

`sgl.geometry.Vec2` and `Vec3` are immutable and share `+`, `-`, `*` by a `Float`, `length`, `dot`,
`normalized`, `lerp`, `moveTowards`, `Zero`, `One`, `UnitX` and `UnitY`. `Vec3` also has `UnitZ` and
`cross` (right-handed: X cross Y is Z).

## Plain shapes

In a `Render2D` `screen` or `world` drawing, the painter has `rect`, `rectOutline`, `circle`, `ring`,
`ellipse` and `line`, next to `triangle`, `quad`, `image` and `text`. Outlines and rings are drawn
inside of the size they are given. Pass more `segments` than the default 32 for a large circle.

## GameObject 3D

### Load and place GLB models

Depend on `@sgl//extensions:sgl-glb-gameobject`. Package the `.glb` with `sgl_binary_assets` and external textures with
`sgl_raw_image_assets`. Use the same `strip_prefix` so image URIs resolve
relative to the model.

```scala
import sgl.engine.gameobject.{GameContext, Scope}
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.Vec3
import sgl.glb.gameobject.GlbModel
import sgl.util.Loader

// Inside an AsyncScene[GlbModel.Loaded] in an OpenGLGameObjectApp:
override def preload(context: GameContext)(using Scope): Loader[GlbModel.Loaded] =
  context.track(GlbModel.load(context, System, Assets.binary.tile))

override def load(context: GameContext, tile: GlbModel.Loaded)(using Scope): Unit = {
  val board = context.spawn3D("Board")
  // As large as a cell of the board holds, whatever size the model was made at.
  val fit = tile.fit(Vec3(1f, Float.PositiveInfinity, 1f))
  for(x <- 0 until 6; z <- 0 until 5) {
    val cell = context.spawn3D("Cell", Transform3D(position = Vec3(x.toFloat, 0f, z.toFloat))).childOf(board)
    tile.instantiate(cell, transform = fit)
  }
}
```

Load the model once per scope. Instances share meshes and materials; moving,
scaling or destroying an instance's `root` does so to its parts.

`fit(size, pivot, stretch)` gives the transform that makes a model as large as
`size` holds, with its proportions (each side by itself with `stretch = true`),
and puts its `pivot` at the origin of the parent: `Vec3(0.5f, 0f, 0.5f)`, the
bottom center, by default. An infinite side does not limit it. Move and turn the
parent, not `root`. `tile.bounds` and `tile.parts(i).bounds` are the boxes.

To change the look of some instances, make the materials once, not every frame:

```scala
val red = tile.materials(tint = Color(1f, 0.4f, 0.4f))  // also emissive =, texture =
instance.setMaterials(red)
instance.setMaterials(tile.parts.map(_.material))       // as in the file again
```

They belong to the scope they are made in. For one part, replace one in the
vector, made with `renderer.createMaterial` from the part's `texture`,
`baseColor` and `alphaCutoff`.

Clips that move the nodes of a model play with a `GlbAnimation` per instance:

```scala
import sgl.glb.gameobject.{GlbAnimation, GlbAnimationModule}

// In configure:
builder.install(Render3DModule).install(GlbAnimationModule)

// In load, with a loaded `door`:
val instance = door.instantiate(place)
val animation = instance.root.attach(new GlbAnimation(_, instance)).get[GlbAnimation]
animation.play(door.clip("Open").get, loop = false) // loops by default; isDone tells when it ended
```

`door.clips` lists them. `speed`, `paused`, `seek(seconds)` and `stop()` control
the one that plays. Without the component and module, `instance.pose(clip, seconds)`
puts the nodes at a time of a clip.

Materials with the `MASK` alpha mode are cutouts; `BLEND` draws opaque. Other
PBR inputs, morph weights and clips with cubic spline keys are ignored: check
`tile.warnings`. Models with skins or morph targets fail to load.

See `engines/gameobject/examples/glb-model/` for a model with an external and
an embedded texture, one with clips, and a headless test.

### Go between the world and the screen

Make a `CameraView3D` from the camera once a frame, after moving the camera,
and project every point of the frame with it.

```scala
import sgl.engine.gameobject.ScreenSize
import sgl.geometry.{Box3, Vec2, Vec3}

val view = camera.view(context.global[ScreenSize].size)
val shown = view.worldToScreen(worldPoint)         // Option[ScreenPoint]: position, depth
val ray = view.screenRay(Vec2(x + 0.5f, y + 0.5f)) // through the middle of pixel (x, y)
val onGround = ray.intersectPlane(Vec3.Zero, Vec3.UnitY).map(ray.at)
val onBox = ray.intersectAabb(Box3(boxMin, boxMax)) // Option[Float]

// The nearest object under a point: Option[PickHit], with value, point and distance.
val hovered = view.pickBoxes(pointer, crates)(_.worldBox)
// Any other shape: say where the ray meets it. Here, a box in the space of a turned object.
val turned = view.pick(pointer, doors) { (ray, door) =>
  ray.transformed(door.globalMatrix.inverse).intersectAabb(doorBox)
}
```

Picking finds nothing off the screen or past the far plane, and the first
candidate wins a tie. It tests only the candidates, not what hides them.

Screen points are in `ScreenSize` (framebuffer) pixels, origin at the top
left, Y down, and pointer positions are in them. `worldToScreen` is `None` outside the
near and far planes; a point beside the view gets a position off the screen.
`depth` is the distance in front of the camera. The ray starts on the near plane with a unit direction, so
hits are distances from the near plane; a box the ray starts inside is hit at 0.
Neither tests occlusion. On a screen without area (a minimized window)
`worldToScreen` is `None`.

### Billboards and labels over 3D points

Attach a `Billboard` for an image that faces the screen at its object's world
position, sized in world units, such as a standee. Object rotation and scale
do not affect it; it lies parallel to the screen (it leans back under a camera
that looks down; there is no upright mode). It draws unlit among the painted
drawings, which are sorted back to front by depth in front of the camera.

```scala
import sgl.engine.gameobject.render3d.{Billboard, Render3D}

val scout = context.spawn3D("Scout", Transform3D(position = Vec3(1f, 0f, 2f)))
  .attach(new Billboard(_, scoutTexture, Vec2(1.1f, 1.4f)))
  .get[Billboard]
// Crop to the right half, mirrored, anchored at its bottom left (texture UVs, pivot in the shown rect).
scout.frame = Billboard.Frame(1f, 0f, 0.5f, 1f, pivot = Vec2(0f, 1f))
// Without a component, from a Render-stage system:
context.global[Render3D].billboard(at, texture, size)

// Pick: the nearest billboard whose screen rectangle (a core Rect) holds the pointer.
val picked = standees.filter(_.screenBounds(view).exists(_.intersect(pointer)))
  .minByOption(b => view.worldToScreen(b.anchor).fold(Float.PositiveInfinity)(_.depth))
```

For a label over a 3D point, put an `sgl.ui` widget in an `Absolute` layer of
the `InterfaceModule` at `view.worldToScreen(point)` divided by
`interface.surface.scale`, and call `context.global[Interface].changed()` when
that position changes. See `engines/gameobject/examples/standees/` for picking
standees and tiles, a name tag and a headless test.

### Light the meshes

Without an active light, meshes keep their fixed shading. Lit shading applies
while there is an `AmbientLight3D` global or an active `DirectionalLight3D` or
`PointLight3D`; switching the last one off brings the fixed shading back.

```scala
import sgl.engine.gameobject.Color
import sgl.engine.gameobject.render3d.*
import sgl.engine.gameobject.spatial3d.*
import sgl.geometry.Vec3

// In a scene's load, with its Scope:
context.setGlobal(AmbientLight3D(Color(0.8f, 0.9f, 1f), intensity = 0.15f))
context.spawn3D("Sun", Transform3D.lookAt(Vec3.Zero, Vec3(0.5f, -1f, 0.8f)))
  .attach(new DirectionalLight3D(_, intensity = 1.1f,
    shadows = Some(ShadowMap3D(resolution = 1024, halfExtent = 7f, bias = 0.02f))))
context.spawn3D("Torch", Transform3D(position = Vec3(2f, 1f, 0f)))
  .attach(new PointLight3D(_, range = 3f, color = Color(1f, 0.25f, 0.05f), intensity = 4f))
```

A sun shines along its object's local -Z; keep one active at a time, since only one
is used. At most `PointLight3D.MaxActive` (4) point lights light a frame: the
active ones closest to the camera. Light colors are linear. Shadows come only
from the sun, from meshes inside a cube of `halfExtent` around the sun's
object, which does not follow the camera: center it on the action. Scale
`halfExtent` and `bias` with the scene; raise `bias` if surfaces stripe
themselves. Start at 512 or 1024 texels and let players turn shadows off;
`shadows = None` frees the map. Painted 3D drawings are never lit.

See `engines/gameobject/examples/lit-tabletop/` (S: shadows, L: lamps, D: sun),
with a headless test and a browser test.

## Local notifications

Schedule reminders from shared code through `sgl.notifications.LocalNotificationsProvider`: require
it in the self-type and call `LocalNotifications.schedule(id, atMillis, title, text)`, `cancel(id)`,
`isAllowed`, `requestPermission(cb)` (from a player action; the callback may come on another
thread) and `openSettings()`. Ids are zero or more; scheduling an id again replaces it. Use
`System.utcOffsetMillis(at)` to place one at a local hour. Desktop and web mix in
`NoLocalNotificationsProvider`; Android sets `local_notifications = True` on `sgl_android_app` and
assigns `AndroidLocalNotifications(context)` from the wiring expression to `LocalNotifications`. See
`website/src/content/docs/docs/android.mdx` (Local notifications). Verify on an emulator: the
alarm, the permission prompt (API 33+) and the reboot are device behaviour.

## Canonical Reference Examples

Read these directly when in doubt about current signatures:

- **GameObject 2D (typed composition, systems, scenes, HUD):** `engines/gameobject/examples/asteroids/App.scala`
- **GameObject 3D (spatial hierarchy, meshes, materials):** `engines/gameobject/examples/solar-system/`
- **GameObject 3D lights and shadows:** `engines/gameobject/examples/lit-tabletop/`
- **Headless verification & pixel assertions:** `engines/gameobject/examples/headless-control/HeadlessControlIntegrationSuite.scala`
- **Core Canvas + typed assets:** `examples/hello-canvas/`
- **Raw OpenGL + shaders:** `examples/hello-scalagl/`
- **Texture atlases:** `examples/hello-atlas/`
- **Hot reload & live config:** `examples/live-config/`
- **Complete game with Android & safe-area layout:** `examples/snake/`
