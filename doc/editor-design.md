# A node engine and an editor on top of core

Status: an experiment, kept on the branch `worktree-editor-design` and not meant to be merged. The
sections up to "Open questions" are the proposal as it was written; the dated sections after them
say what was built.

State of the branch as of 2026-12-15: it is one commit on top of `master`. `//engines/render` is a
copy of the GameObject renderer as it was on 2026-12-06, with `Frame`, render targets and bloom
added. GameObject itself is left as it is on `master`, with its own renderer, which has since
gained fonts, lights, shadows and fog that the copy does not have. Sharing one renderer between the
two engines again is work that remains.

## Goal

SGL claims that `core` is enough to build an engine on, and that Screen2D and GameObject are two
engines among others. This design tests the claim with the engine that is furthest from what we
have: a Godot-like one, where a game is a tree of nodes described in scene files, and where those
files are made in a graphical editor.

It has two parts:

- **`engines/scenetree`**, a third engine. Nodes, scenes as data, signals. It depends on
  `//core:sgl-core` only.
- **`editor/`**, an SGL application built with that engine: scene dock, inspector, 2D viewport,
  file dock, play button.

The test is passed if neither part needs anything from `engines/gameobject` or `engines/screen2d`,
and if what they need from core and do not find is a short list. The list expected so far is in
[What this asks of core](#what-this-asks-of-core).

## Why a new engine and not an editor for GameObject

GameObject is built against being edited. A scene is Scala code (`Scene.load`), a component takes
its dependencies as constructor parameters typed with what the object has
(`TypedObject[Spatial2D & Collider]`), components are never detached, and composition mistakes are
compile errors. All of that is the point of the engine, and none of it survives an inspector that
adds a component at runtime from a file.

An editor needs the opposite: objects made by a constructor without arguments, then configured
through properties that can be listed, read, written and saved. That is Godot's node model, so the
engine is new, and GameObject stays as it is.

## Overview

```
 editor/           EditorApp: panels, commands, undo, play mode        (JVM first)
   gui/            immediate-mode widgets, docking, text fields
 ──────────────────────────────────────────────────────────────────────
 engines/scenetree SceneTree, Node, Node2D, Control, Signal, PackedScene
                   NodeType (properties, derived at compile time)
 engines/render    Painter2D, Render2D, textures, the OpenGL 2D renderer (moved here)
 ──────────────────────────────────────────────────────────────────────
 core              OpenGLProvider, Input, WindowProvider, SystemProvider,
                   AudioProvider, assets and AssetReloads, geometry, JSON
 ──────────────────────────────────────────────────────────────────────
 backends          desktop-lwjgl, html5 (WebGL), desktop-native
```

Three decisions shape the rest. Each is argued in its section.

1. **The engine draws on OpenGL**, through the 2D painter that GameObject has today, moved out of
   that engine so both can use it. It runs on LWJGL, WebGL and Scala Native, and a game is drawn
   into a panel of the editor through a render target.
2. **The editor is built per project**. Scripts are compiled Scala, so the editor cannot load them
   the way Godot loads GDScript. A Bazel macro produces `//mygame:editor` the same way
   `sgl_desktop_lwjgl_app` produces a game. (Since 2026-12-09 the game's code is not linked in: the
   editor loads the game's jars on its own and loads them again after a build, as Godot does with
   the assembly of a C# project. See [Source locations and code reload](#source-locations-and-code-reload-2026-12-09).)
3. **Play runs in the editor's process**, as a second scene tree. The editor owns its clock, input
   and drawing, so pause, step and live inspection need no debugger protocol.

## The engine: `sgl.engine.scenetree`

### Nodes

Inheritance, as in Godot, where GameObject uses composition:

```scala
class Node {
  var name: String
  def parent: Option[Node]
  def children: IndexedSeq[Node]
  def addChild(node: Node): Unit
  def removeChild(node: Node): Unit
  def queueFree(): Unit                       // removed at the end of the frame
  def node[A <: Node](path: String): A        // "../Player/Sprite"
  def tree: SceneTree                         // only while inside a tree

  protected def enterTree(): Unit = ()
  protected def ready(): Unit = ()            // children are ready first
  protected def process(dt: Float): Unit = ()
  protected def physicsProcess(dt: Float): Unit = ()
  protected def input(event: InputEvent): Unit = ()
  protected def exitTree(): Unit = ()
}

class CanvasItem extends Node { var visible; var modulate; var zIndex; protected def draw(painter: Painter2D): Unit }
class Node2D extends CanvasItem { var position: Vec2; var rotation: Float; var scale: Vec2 }
class Control extends CanvasItem { anchors, offsets, minimum size, mouse filter }
```

First set of built-in nodes: `Sprite2D`, `AnimatedSprite2D`, `Label`, `Camera2D`, `Timer`,
`AudioPlayer`, `Area2D` with `CollisionShape2D` (on `sgl.geometry.Collisions`), `Panel`, `Button`,
`VBox`/`HBox`, and `TileMap` in `extensions/tiled-scenetree`. No physics bodies and no 3D at first.

`Signal[A]` is a typed list of listeners, disconnected when the listening node leaves the tree:

```scala
class Player extends Sprite2D {
  @exported var speed: Float = 120f
  val died = Signal[Unit]()
  @slot def onCoinPicked(coin: Node): Unit = ...
}
```

### The tree owns the platform

Core has ambient state: `sgl.Input` is a global object with one `InputProcessor` slot, and the
window size is `Window.width` on the app. A node must use neither. `SceneTree` takes the input
processor and hands nodes `InputEvent` values and an action map (`tree.input.isPressed("jump")`),
and the size a game sees is `tree.viewportSize`. Audio and asset loading go through the tree too.

This is what makes a game embeddable. A tree is constructed from a `TreeHost`:

```scala
trait TreeHost {
  def viewportSize: Vec2
  def target: RenderTarget        // the screen for a game, a texture for an editor panel
  def resources: ResourceLoader   // textures, sounds, fonts, scenes, by asset path
  def audio: AudioOut
}
```

A game app provides a host that is the whole window. The editor provides one per viewport panel,
and feeds it the input events that fall inside the panel, in the panel's coordinates.

### Drawing: OpenGL, through a shared 2D renderer

Core offers two ways to draw: `CanvasProvider` and raw `OpenGLProvider`. OpenGL is the general
one: batching, shaders, render targets, and 3D later. But core stops at the GL calls. What turns
them into something a game draws with (`Painter2D`, `Render2D`, `Texture2D`, `Baked2D`, `Effect2D`,
the batch, the atlas pages, the text) is `opengl/OpenGLRenderer.scala`, inside `engines/gameobject`,
and it reads the clear color, the cameras and `Bloom` from a `World`.

A second engine must not write that again, so the first piece of work is to move it:

- **`//engines:sgl-render`** (or a package of core, to decide): the painter interfaces, the handles
  and the OpenGL implementation. It depends on core only. A frame is described by values passed
  in, not read from a world:

  ```scala
  final case class Frame2D(target: RenderTarget, clear: Color, camera: Vec2, viewport: Vec2, bloom: Option[Bloom])
  renderer.draw(frame) { render2D => … }
  ```

- **`engines/gameobject`** keeps its components and systems, and builds the `Frame2D` from its
  world. Its public API does not change.
- **`engines/scenetree`** builds the `Frame2D` from its tree: the current `Camera2D` node, the
  host's target.

`RenderTarget` is new: the screen, or a texture. Core already has `genFramebuffer(texture)`, and
the renderer already draws to one for bloom. The editor gives each viewport panel a texture target
and draws it as an image, which also gives thumbnails of scenes.

Nodes draw with `Painter2D` as it is. Its points are already in the space of the drawing, so
`Node2D` applies its transform the way `SpriteRenderSystem` does with `globalAffine`.

Two consequences. The engine and the editor run where OpenGL does (LWJGL, WebGL, Scala Native),
not on AWT or the Android Canvas. And all text, the editor's included, is the built-in
`PortableFont` until the font design for OpenGL is done, which makes the editor its first heavy
user.

### Properties without reflection

The inspector and the scene files both need to list a node's properties, and Scala.js and Scala
Native have no runtime reflection. A Scala 3 macro derives the description at compile time:

```scala
object Player { given NodeType[Player] = NodeType.derived }
```

`NodeType.derived` collects the `@exported var`s and `@slot` methods of the class, requires a
constructor without parameters, and links to the `NodeType` of the parent class. It produces:

```scala
trait NodeType[A <: Node] {
  def name: String                      // "game.Player"
  def parent: Option[NodeType[?]]
  def create(): A
  def properties: Vector[Property[A, ?]]   // name, get, set, default, PropertyKind, hints
  def signals: Vector[SignalInfo[A]]
  def slots: Vector[SlotInfo[A]]
}
```

Each property type has a `PropertyCodec[T]` that gives its JSON form and its `PropertyKind`
(`Bool`, `Number(min, max, step)`, `Text`, `Vec2`, `Color`, `Enum(cases)`, `Resource(kind)`,
`NodePath`, `List(of)`). The kind is plain data in the engine. The editor maps a kind to a widget,
so the engine knows nothing of the editor.

There is no classpath scanning either, so a game lists its types:
`override def nodeTypes = NodeTypes.builtin ++ NodeTypes.of[(Player, Enemy, Coin)]`. A Bazel step
could generate that list later.

### Scenes

A scene is a text asset, `scenes/level1.scene.json`, parsed with core's JSON:

```json
{
  "format": 1,
  "resources": [
    {"id": 1, "type": "Texture", "path": "sprites/player.png"},
    {"id": 2, "type": "Scene",   "path": "scenes/coin.scene.json"}
  ],
  "nodes": [
    {"name": "Level",  "type": "Node2D"},
    {"name": "Player", "type": "game.Player", "parent": ".",
     "props": {"position": [120, 80], "texture": {"res": 1}, "speed": 140}},
    {"name": "Coin1",  "instance": {"res": 2}, "parent": ".", "props": {"position": [300, 80]}}
  ],
  "connections": [
    {"from": "Coin1", "signal": "picked", "to": "Player", "slot": "onCoinPicked"}
  ]
}
```

Only the properties that differ from a fresh instance are written, one node per line group, so
diffs stay readable. An instanced scene stores its overrides; a scene whose root is an instance is an
inherited scene, saved as that instance with what it changes and adds. `PackedScene.instantiate()`
builds the nodes through the registry and fails on an unknown type with the file and the node. As in
Godot, an unknown property (renamed or removed since the scene was saved) is skipped with a warning,
so that the editor still opens the scene: `instantiateWithWarnings()` returns them, and
`instantiate()` gives them to `SceneLoader.onWarning`.

Resources are named by asset path. Core already resolves a drawable from a path
(`AssetRuntime.drawableAssetFromUri`, used by Tiled); the same is needed for sounds, fonts and
text.

Because scenes are assets, the existing hot reload applies: a game running on its own with
`DesktopAssetDirectory` reloads a scene when the editor saves it.

## The editor

```
┌ Scene  Project  Help ──────────────────────── ▶ Play  ⏸  ⏹  ⏭ ────────────┐
├──────────────┬──────────────────────────────────────────┬─────────────────┤
│ Scene        │  level1.scene*   coin.scene              │ Inspector       │
│ ▾ Level      │ ┌──────────────────────────────────────┐ │ Player          │
│   ▸ Player   │ │                                      │ │ ▾ Player        │
│     Coin1    │ │        2D viewport                   │ │   speed   [140] │
│     Camera   │ │   grid, pan, zoom, selection box,    │ │ ▾ Sprite2D      │
│              │ │   move / rotate / scale handles      │ │   texture [▣ …] │
├──────────────┤ │                                      │ │ ▾ Node2D        │
│ Files        │ │                                      │ │   position x  y │
│ ▾ sprites    │ └──────────────────────────────────────┘ │   rotation  [0] │
│   player.png ├──────────────────────────────────────────┤ │   scale    x  y │
│ ▾ scenes     │ Output                                   │ ▸ Signals       │
│   level1     │ > scene saved                            │                 │
└──────────────┴──────────────────────────────────────────┴─────────────────┘
```

### Built per project

The editor has to create a `Player`, show its `speed` and run its `process`. Those are compiled
Scala classes, so they are linked into the editor:

```python
sgl_editor(
    name = "editor",
    project = "game.core.MyProject",
    asset_groups = [":scenes", ":images", ":audio"],
    deps = [":core"],
)
```

`bazel run //mygame:editor` starts it. The macro generates a main that is `EditorApp` on the
LWJGL backend, and passes the path of the asset folder in the source tree (from
`BUILD_WORKSPACE_DIRECTORY`), since the editor writes there and not in the runfiles.

*Superseded on 2026-12-09:* the first version mixed the game's app trait into the editor, and a
change to Scala code meant a rebuild and a restart. Now the game's code is loaded from its jars
and loaded again after a build without a restart; see
[Source locations and code reload](#source-locations-and-code-reload-2026-12-09). The editor still
keeps its session (open scenes, docks, views) in `.sgl-editor/session.json` for the next start.

### Model, commands, undo

An open scene is a `SceneDocument`: a tree of real nodes instantiated in edit mode, in which
`ready`, `process` and `input` are not called (a type can opt in, as `@tool` does in Godot), with a
selection and an undo stack. A custom node is therefore drawn in the viewport by its own `draw`,
with its real properties.

Every change is a `Command` with `run` and `undo`: `SetProperty`, `AddNode`, `RemoveNode`,
`Reparent`, `Reorder`, `Rename`, `Connect`. Panels never write to a node. Commands of one drag are
merged into one undo step. Saving serializes the tree.

### GUI

The editor's own interface is immediate-mode, on the shared `Painter2D` and input events, in the
manner of `extras/Ui.scala` (boxes, `tapped(box)`) grown to what an editor needs: split docks and
tabs, tree, property grid, text field with caret, selection and clipboard, number field that is
dragged, dropdown, menu bar, popup, scroll area.

Godot builds its editor from its own `Control` nodes. That is the stronger test, but it requires a
complete retained toolkit before the first panel shows. Immediate mode keeps all state in the
document and is a fraction of the code. The engine's `Control` nodes stay a small set for games.
If the toolkit of PR #32 lands, its widgets should be looked at before writing these.

### Viewport

Draws the document into its texture target, with a camera that carries the pan and zoom, then the overlay: grid,
origin, bounds of the selection, handles. Picking uses `CanvasItem.editorBounds`, which built-in
nodes define and a custom node can override. Dropping an image from the file dock creates a
`Sprite2D`; dropping a scene instances it.

### Play

Play serializes the document in memory and instantiates it into a second `SceneTree`, hosted by
the viewport panel (or by the whole window, with a toggle). The editor calls its `frame`, so pause
and single step are a flag. While it runs, the scene dock shows the running tree and the inspector
edits live nodes, as Godot's remote tree does, without a protocol. Stop drops the tree; the
document was never touched.

An exception thrown by a node is caught at the frame boundary, pauses the game, and goes to the
output panel with the node's path. An infinite loop in game code freezes the editor: that is the
cost of one process. The alternative, for when it matters, is to `bazel run` the game target next
to the editor and let asset hot reload carry scene changes to it.

## What this asks of core

From reading the code. The spike in phase 0 is there to confirm and complete it.

| Need | In core today | Proposal |
| --- | --- | --- |
| Draw 2D from a second engine | Raw OpenGL. The batched painter is inside GameObject and reads its `World` | Move the 2D renderer to a target both engines depend on, with the frame passed in |
| Draw into part of the window | The renderer draws to the screen; core has `genFramebuffer` | A `RenderTarget` in the shared renderer |
| Fonts on OpenGL | The built-in `PortableFont` only | The font design in progress; the editor works without it |
| Mouse cursor shape | none | `Window.setCursor(Arrow, Text, ResizeH, ResizeV, Move, Hand)` |
| Window title | set once by the build macro | `Window.setTitle`, for the name of the scene and its unsaved mark |
| Text editing | `textInput`, `keyRepeated`, clipboard are there | none |
| Modifier keys, double click | key state is there | done in the editor's input layer |
| Asset by path | drawables only (`drawableAssetFromUri`) | the same for audio, font, text and binary |
| Files of the project: list, write, watch | none; core reads packaged resources | not core. A `ProjectFiles` trait in `editor/`, implemented on the JVM |
| One input consumer per app | `sgl.Input` is global | no change; the tree owns it and nodes go through the tree |

The first row is the main result: between the GL calls of core and an engine there is a layer
that every engine needs and that only one has. The input row says something close: core assumes
that one game is the whole application. An engine can hide that, which is what `SceneTree` and
`TreeHost` do.

## Plan

0. **Shared renderer, then a spike.** Move the 2D renderer out of `engines/gameobject`, with
   `Frame2D` and `RenderTarget`; the GameObject tests and examples must pass unchanged. Then
   `Node`, `Node2D`, `Sprite2D` and `SceneTree` with a scene built in code, on LWJGL and WebGL,
   and two trees in one window, each in its target with its input. This validates decisions 1
   and 3 and corrects the table above.
1. **Engine.** `NodeType.derived`, codecs, scene files, instancing, signals, the first set of
   nodes, headless tests. A small example game made of scene files written by hand.
2. **Editor shell.** `gui`, docks, scene dock, inspector, viewport with select and move, commands
   and undo, open and save, `sgl_editor`.
3. **Play.** The second tree, pause and step, running tree in the dock, output panel, session
   restore.
4. **Editing comfort.** File dock and drops, editing instanced scenes and their overrides, signal
   connections, rotate and scale handles, anchors of `Control`, cursors.
5. **Beyond.** 3D, a tile map editor, an animation editor, the editor in the browser, scene files
   checked at build time against the node types.

## Open questions

- **Where the shared renderer goes.** A target next to the engines, or core. Core is the honest
  answer to "an engine needs only core", and makes core larger.
- **One process or two for Play.** One is proposed. Two is safer against game code that hangs, and
  costs a protocol for the running tree.
- **Immediate-mode editor GUI or `Control` nodes.** Immediate is proposed.
- **Where it lives.** `engines/scenetree` and `editor/` in this repository, or a repository of its
  own under `~/vcs/opensource/sgl/` that consumes SGL as the games do, which would also test the
  public Bazel rules.

## Decisions taken (2026-12-07)

- **Godot is the reference.** The aim is a close clone that feels familiar to a Godot user: the
  same node names (`Node2D`, `Sprite2D`, `CanvasItem`, `Control`, `Timer`, `Area2D`), the same
  lifecycle (`ready`, `process(delta)`, `physicsProcess(delta)`, `input(event)`, without the
  underscore), `addChild`, `getNode`, `queueFree`, groups, signals with `connect` and `emit`, and
  the same editor layout, docks and shortcuts. Where SGL has to differ (compiled Scala scripts,
  rebuild on code change) the difference is stated, not hidden.
- **OpenGL**, through the shared renderer.
- **One process**: `object EditorMain extends LwjglApp with AbstractApp with EditorApp`, generated
  by `sgl_editor` (since 2026-12-09 `LwjglApp with EditorApp`, the game's code loaded by name).
  The published game is `LwjglApp with AbstractApp` and never depends on `//editor`.
  - `SceneTreeApp` leaves the lifecycle overridable (`GameObjectEngineApp` makes `create` and
    `frame` final), so that `EditorApp`, last in the linearization, decides what is hosted.
  - There is one app instance for a whole editor session. Game state lives in nodes, created on
    Play and dropped on Stop. The app trait holds configuration only.
- **Experimental.** Everything stays on the branch `worktree-editor-design`: nothing is pushed or
  merged. Changes to `core` are kept to the minimum, and each one is listed in the table above.
  Existing engines keep their public API.

## Results of the stress test (2026-12-08)

Phases 0 to 4 of the plan are built on the branch, with **no change to `core/` or `backends/`**.
The claim holds: a second engine with a different abstraction, and a full editor on top of it,
fit on core as it is. What follows is what it cost and where core was worked around.

### What was built

| Part | Target | State |
| --- | --- | --- |
| Shared renderer `sgl.render` | `//engines/render:sgl-render` | A copy of the GameObject renderer of 2026-12-06, on core only, with `Frame`, render targets and bloom. GameObject keeps its own renderer |
| Node engine `sgl.engine.scenetree` | `//engines/scenetree:sgl-scenetree` | Nodes, signals, `NodeType.derived`, JSON scenes with instances, overrides and inherited scenes, 2D drawing nodes, `Control`s, areas and bodies, audio. JVM, Scala.js and Scala Native compile; JVM and headless GL are tested |
| Example | `//engines/scenetree/examples/dodge` | Dodge the Creeps from four scene files, with `desktop-lwjgl`, `html5`, `desktop-native` and `editor` targets |
| GUI toolkit `sgl.editor.gui` | `//editor/gui:sgl-editor-gui` | Immediate mode: docking, trees, property grid, fields, menus, modals, text views, icons |
| Editor `sgl.editor` | `//editor`, macro `sgl_editor` | Scene documents with undo, Scene/FileSystem/Inspector/Node/Output docks, 2D viewport with gizmos, embedded Play with pause, step and a remote tree |

Each part went through build, an adversarial QA pass that pinned defects as ignored tests, and a
fix pass. `bazel test //editor/... //engines/...` runs 13 targets.

### Answers to the open questions

- **Where the shared renderer goes:** a target next to the engines (`//engines/render`). Both
  engines and the editor depend on it and nothing in core had to move. It is still true that an
  engine needs more than core to draw anything batched: the honest statement is "core plus
  `sgl-render`".
- **One process for Play:** works. Isolation held under QA (a running game cannot change the
  edited documents). A game that hangs still hangs the editor.
- **Immediate-mode GUI:** kept. The toolkit is about as large as the editor that uses it.
- **Where it lives:** in this repository, on the branch.

### The table "What this asks of core", corrected

| Need | Outcome |
| --- | --- |
| Draw 2D from a second engine | Solved by extraction, without core |
| Draw into part of the window | `RenderTarget` in the shared renderer, on core's framebuffer calls. **Two gaps remain:** framebuffers have no depth attachment (3D in a viewport is not possible), and blending into a transparent target is wrong without premultiplied output, which needs a change in core's `VertexBatch` shader. Targets are cleared opaque for now and two tests are ignored |
| Asset by path | **Worked around, badly.** The engine guesses the build's layout (`text/<path>`, `raw-image/`, `audio/`) and uses the `private[sgl]` `AssetFactory`. Core should load any asset kind by project path |
| Assets added while the editor runs | Not possible: assets are packaged at build time. The editor reads scene text from the source tree through its own `ProjectFiles`, but a new texture needs a rebuild |
| Mouse cursor shape | Missing. The toolkit computes `wantedCursor` and nobody can apply it |
| Window title | Missing. The scene name and its unsaved mark are not in the title |
| Window close request | Missing. The generated `EditorMain` installs a GLFW callback itself, which is backend code in an application. Core should let an app veto a close |
| Meta key | Missing from core's keys; shortcuts are Ctrl only |
| Audio end | Not reported by core; `AudioStreamPlayer.finished` is estimated |
| Gradients in the painter | Missing in `Painter2D` |
| Text editing, clipboard, key repeat | Sufficient as they are |
| One input consumer per app | No change needed; `SceneTree` and `TreeHost` hide it, and two trees share a window |

### Build findings

- A library that defines macros needs `build_ijar = False`.
- On Scala.js the standard library on the link path is 3.1.3 (through scalajs-dom) while the
  compiler is 3.3.8, so `.nn` does not link. The engine has its own `Nulls.scala`.
- In Scala 3.3 a registry and the `given NodeType`s it reads must not sit in the same object:
  their lazy vals deadlock.
- `sgl_editor` works as designed: it generates `EditorMain` mixing the game's abstract app with
  `EditorApp`, and the game's own targets do not depend on `//editor`. (Replaced on 2026-12-09 by
  a main without the game's code; the game's targets still do not depend on `//editor`.)

### Friction inside the new engine, found by writing the editor

- `SceneView` owns its tree, so the editor draws its headless document tree by calling the
  canvas drawer itself.
- `SceneTreeApp.create` does everything at once; the editor wants the resources without the
  hosting. (Split on 2026-12-09: `createResources(registry)` is the first half.)
- An exception does not say which node was running; the editor reads it from the stack.
- Drawing is queued, so an exception in a node's `draw` surfaces at the end of the frame.

### Where it differs from Godot today

Compiled Scala classes instead of scripts, built by Bazel and loaded again without a restart
(2026-12-09); JSON scene files; a read-only Script screen instead of a script editor; no 3D,
animation or tile map editors; no file dialogs, folders, rulers or guides;
saving a scene clears the undo history of the other open scenes that instance it; no cursor
shapes or window title (core). The window-close prompt compiles and its logic is tested, but the
real close button was not exercised.

## Source locations and code reload (2026-12-09)

Godot with C# shows where a node's code is, opens it, and after a build swaps the new assembly into
the open editor. The editor now does the same with the game's Scala classes. Nothing in `core/` or
`backends/` changed.

### Where code is

`NodeType` records where its class is defined, as a `SourceLocation(file, line)`; each
`Property`, `SignalInfo` and `SlotInfo` of a derived type records its own line. The paths are those
the compiler was given: under Bazel, relative to the workspace (`engines/scenetree/examples/dodge/App.scala`;
a file of another repository is under `external/`). `NodeType.derived` reads them from the symbols
of the class; built-in types get the line of their class through `SourceLocation.ofClass`, and
their properties the line of their description (`Property(...)` takes an implicit
`SourceLocation`). The macro lives in a small library of its own, `:sgl-scenetree-source`, because
the engine itself uses it and Scala 3 runs a macro only from a compiled library. The cost is a few
strings per type, the same on the JVM, Scala.js and Scala Native; nothing is looked up at runtime.
Slots and signals of built-in types written by hand have no line of their own: their type's is
used.

The editor opens a location two ways, both always there:

- the **Script** main screen (next to 2D and Game), read only: the file with line numbers, at the
  line, highlighted, read from the workspace (`BUILD_WORKSPACE_DIRECTORY`) and read again when it
  changes on disk;
- **Open in External Editor**: a command template (`{file}`, `{line}`, `{col}`) from Editor >
  Editor Settings (kept in the user's own file, see "Settings that run a program" below), else
  `SGL_EDITOR_OPEN`, else the first installed of `code -g {file}:{line}`, `idea --line {line} {file}`
  and `xdg-open {file}`. Processes are started through a `ProcessLauncher`, faked in tests.

They are reached from the script icon of a node of a game type in the Scene dock, Open Script and
Open Script in External Editor in its context menu (any type, the engine's included), a double
click on a connection in the Node dock (the slot's line) and a double click on a line of the Output
that names a file (a compiler error). A file outside the workspace is refused with a message, and
"outside" is checked after `..` is resolved and for absolute paths too: a line of a build, which
anything can print, opens nothing but a file of the workspace. The external editor's command is run
without a shell, the file one argument; `{file}`, `{line}` and `{col}` are replaced in one pass, so a
file name holding `{line}` stays as it is. The Script screen shows tabs as spaces (stops of 4) and
takes `\r\n`, `\r` and `\n` as line ends.

### The game's code, loaded on its own

A game describes itself with a `SceneTreeProject`, a plain object (node types, main scene,
preloaded scenes, input actions, stretch, clear color). `SceneTreeApp` has
`def project: Option[SceneTreeProject]`, and its methods default to it, so apps that override them
directly still work. Dodge is `object DodgeProject extends SceneTreeProject` and
`trait AbstractApp extends SceneTreeApp { override def project = Some(DodgeProject) }`. No
reflection in the engine.

`sgl_editor(project = "pkg.MyProject", deps = [":core"], asset_groups = [...])` makes:

- `editor_code`, a rule that computes the transitive runtime jars of `deps` minus those the editor
  binary has (the engine, core, the backends, Scala), ships them as runfiles, and writes a JSON
  manifest: the project's class, the jars by execution-root path and by runfiles path, its own
  label, which is what the editor builds, what it was built with that decides where Bazel writes
  (`build`: the compilation mode and the `bazel-out/<config>/bin` folder), and what the jars are made
  from (`sources`): an aspect over `deps` (on every attribute) collects the source files of every
  target of the workspace in their transitive closure, with their packages, minus the asset folder;
  the files of the targets whose own jar is one of the game's are listed apart (`game_files`);
- `editor_assets`, a jar of the game's packaged assets on the editor's class path. The LWJGL audio
  backend reads sounds with `getClass.getClassLoader.getResource`, which a child loader cannot
  serve, so the assets cannot come from the game's jar. They are packaged at build time anyway: a
  new texture or sound still needs a restart;
- `editor_bridge`, generated code compiled into the game's side (its jar is one of the game's). It
  always has `object EditorProjectCheck { val project: SceneTreeProject = _root_.<project> }`, so a
  wrong `project` is an error of the build of the editor, not of its start: scalac's error shows
  the generated line, which ends with a comment that names the `sgl_editor` target and what
  `project` must be (a name that is not a dotted name of identifiers fails earlier, when the BUILD
  file is loaded). For a misspelt name and an object of another type it prints:

  ```
  -- [E008] Not Found Error: bazel-out/k8-fastbuild/bin/.../misspelt_bridge_src.scala:9:45
  9 |    _root_.sgl.examples.scenetree.dodge.core.DodgeProjct // <- sgl_editor(project = "sgl.examples.scenetree.dodge.core.DodgeProjct") of //engines/scenetree/examples/tmpcheck:misspelt: must be an object of the game's code (deps) that extends sgl.engine.scenetree.SceneTreeProject
    |    ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^
    |value DodgeProjct is not a member of sgl.examples.scenetree.dodge.core - did you mean core.DodgeProject?

  -- [E007] Type Mismatch Error: bazel-out/k8-fastbuild/bin/.../wrongtype_bridge_src.scala:9:45
  9 |    _root_.sgl.examples.scenetree.dodge.core.DodgeTypes // <- sgl_editor(project = ...) of ...:wrongtype: must be an object ...
    |    Found:    sgl.examples.scenetree.dodge.core.DodgeTypes.type
    |    Required: sgl.engine.scenetree².SceneTreeProject
  ```

  The project must now be an `object` (the editor still makes a class with a constructor without
  parameters by name, for manifests written by hand). With `assets_provider`, the same file has
  `class EditorAssetsBridge extends DesktopSystemProvider with game.GeneratedAssetsProvider` (this
  target was `editor_assets_bridge`). `GeneratedAssetsProvider` gives the editor one thing,
  `drawableAssetFromUri` for `sgl_drawable_assets` (its `Assets` object is not used: scenes name
  assets by path, and raw images do not need it). The editor makes the bridge by name and asks it,
  so no trait of the game is mixed into the editor;
- the binary, `object EditorMain extends LwjglApp with EditorApp ...`, whose class path has no jar
  of the game (checked by a test: `Class.forName` of the project fails in the visual test).

At start, and at each reload, the editor copies the jars (so that a build writing them is no harm),
loads them in a `URLClassLoader` whose parent is the editor's own (the engine's classes are shared),
and gets the project object by name. The parent is asked first, so a class that both have is the
editor's: a game jar with such classes (a library the editor has too, maybe at another version) is
named in the Output. The copies go to a temporary folder locked while the editor runs; the folders
of editors that were killed are deleted at the next start. The old `sgl_editor(core_abstract_class
= ...)` fails at loading time with what to write instead. It reads the jars through the runfiles: those are symbolic
links into `bazel-out`, which a later build writes, so the running editor sees the new jars
(verified: a `bazel build //engines/scenetree/examples/dodge:core` from a terminal reloaded the
open editor); a jar listed by a newer manifest but missing from the runfiles is found in the
execution root, whose path the manifest gives.

### Loading it again

New code comes from the **Build** button (Godot's hammer, Alt+B, Project > Build), which runs
`bazel build --color=no --curses=no {flags} //pkg:editor_code` in the workspace as a process
(`{flags}` is `--compilation_mode=<mode>` of the manifest, see "Builds with other flags"), its output
streamed to the Output (errors in red, double click to see the line; the progress lines go to the
status bar), and from a **watch** on the jars, once a second, for builds from a terminal or ibazel:
jars that changed and then stayed the same for half a second are loaded. A `bazel build` started by
the editor under `bazel run` is not blocked by Bazel's lock (`bazel run` releases it before starting
the program; verified with the editor's own build runner, 2.2 s for a build with nothing to do).

A reload waits until no dialog is open and no mouse button is held (a drag holds nodes), and while
the game runs, until it stops: a build from a terminal or the Build button does not end a play
session (the Output says the new code waits). Play, which restarts the game anyway, takes the new
code first. Then the reload:

1. takes the text of every open scene with what earlier code dropped put back
   (`SceneDocument.keptText`), whether it is unsaved, its selection and editable instances by node
   path. A scene with unsaved changes that cannot be packed (a node an instance makes, renamed by a
   tool script) stops the reload there, before anything changed: making it again would lose them;
2. loads the new jars; if that fails (no project object, an exception while making the registry, a
   missing class, a jar half written) the old code stays and the Output says why; the same jars are
   not tried again until they change;
3. makes every document again from its text with the new types (`SceneDocument.remade`), all of
   them before any is replaced: if anything throws, the model is as it was. Game code that throws
   while a node is made (its constructor, a setter) makes that one scene keep its text, as a missing
   type does;
4. stops Play (Output says so), swaps the documents in; the cameras follow; undo histories are
   cleared (their commands hold old nodes) and the Output says so; the node clipboard is emptied;
   the toolkit's trees forget their rows; the Output lists what changed (types added and removed,
   properties, signals and slots);
5. closes the old loader and deletes its copies, and names any thread still running classes of the
   old jars.

What the new code does not have is never lost, silently or not. A value of a property that is gone,
or that the property cannot read any more (it changed type, an enum case was renamed), and a
connection whose slot or signal is gone or no longer fits, are dropped from the nodes as Godot does
but kept aside by the document, on the node they were on (a rename or a move since is followed; a
node deleted since takes them with it). The document is then unsaved, the Output says what saving
would drop, and Save All (which runs before Play, and by Save & Quit) leaves that scene alone. When
code that has them again is loaded, they are put back, and a scene whose only change was what the
code dropped is clean again. A save by hand drops them for good, after a dialog that lists them.
Opening a scene with such values (the editor's scene loader skips a value it cannot read with a
warning, `SceneLoader.lenientValues`, where a game fails) keeps them the same way, without making the
scene unsaved. The scenes kept aside for recovery have them too. A scene with a type that is gone is
not made at all: it keeps its text, unsaved changes included, shows why in the Scene dock and the
viewport, cannot be saved, and comes back when code that has the type is loaded, as Godot keeps a
`MissingNode`; so does a scene that instances it. A reload with the same code leaves every scene's
text byte for byte as it was, and whether it is unsaved.

Saving keeps the ids of the resources the file gives them, as Godot does, and lists them by id; a
new resource takes the next free id. A scene opened and saved without a change is the same file.
(Before, resources were numbered again in the order first met, which reordered them in a file
written by hand: what the dodge `main.scene.json` showed.)

**Play builds first** by default (Editor Settings > Build Before Play), as Godot does for C#: the
scene runs once the build is done and the new code loaded, and not if the build fails or the new
code cannot be loaded (it would run the old code as if it were the new). **But only when a source
changed** since the code in use was built: otherwise the scene runs at once, and the Output says
nothing of a build (when one runs, its first line says why: `Building the game's code
(game/App.scala changed): ...`). `SourceWatch` compares the sources of the manifest with the state
recorded for the code in use:

- what is looked at: the files of `sources`, the `BUILD`/`BUILD.bazel` and `.bzl` files of its
  packages, the names in the folders of both (a file added or removed: editors' `.x.swp`, `x~` and
  `#x#` aside), and `MODULE.bazel`, `WORKSPACE(.bazel)`, `.bazelrc` and `.bazelversion` at the root.
  The asset folder is not: the editor writes its scenes, which it reads from the source tree, and
  the rest of the assets needs a restart anyway;
- a file is compared by size and time, and when only its time changed, by a SHA-256 of its content
  (kept from the last look), so a file saved again without a change is no change;
- the state is recorded at the start of each build from the editor, and becomes that of the code
  when the build changed the jars and they are loaded (files that its new manifest adds are taken
  then, and count as changed if modified after the build started), or when the build succeeded
  without changing them and none of the game's own files (`game_files`) changed (then the jars were
  already those of the sources); at any other load (the editor's start, a build from a terminal,
  Reload Game Code) it is taken then, and files modified less than a minute before the newest jar
  count as changed, as the build may have read them before (one build, the first Play, settles it);
- any doubt is a build: no `sources` in the manifest, no workspace, jars on disk that are not those
  loaded, a code that failed to load, a folder that cannot be listed.

Measured on dodge (134 files, 27 folders, the engine's sources included since it is in this
workspace): the check before Play takes about 1 ms (6 ms the first time; recording the state at a
build's start about 6 ms, 70 ms cold at the editor's start, which hashes 1.3 MB). Before, Play ran a
build with nothing to do first: 100 to 180 ms here through the editor's build runner, started with
`bazel run` (an earlier measurement found 0.7 to 1.3 s), and then a frame to start the scene.

The error count of a failed build is the compiler's (Bazel's own `ERROR:` lines when there is none,
never its summary lines). The Output finds the file of an error in scalac's, Bazel's and javac's
forms even when the path has spaces (a workspace under `My Games/`). Cancel Build asks the build to
stop; a second Cancel kills it. A build whose program ended is over within a second and a half even
if a process it started still holds its output. A build program that is not installed says so
(the editor started from a desktop launcher may not have `bazel` on its `PATH`); without
`BUILD_WORKSPACE_DIRECTORY` the Build button says that the workspace is unknown, not that the code
is linked in. The manifest is read again at most four times a second (the interface asked for it at
every frame).

Measured on dodge: a reload takes 100 to 200 ms. The watch costs a `stat` of two jars and a read of
the manifest once a second.

### Builds with other flags

The output folder of Bazel depends on its flags (`bazel-out/k8-opt/bin` for `-c opt`), and the editor
reads the jars of the folder it was built in. The manifest records that folder and the compilation
mode (`ctx.var["COMPILATION_MODE"]`, `ctx.bin_dir`), and the build command's `{flags}` is
`--compilation_mode=<mode>`, so the Build button writes where the editor reads (an explicit
`-c fastbuild` changes no option of Bazel's, and does not drop its analysis cache). Flags that
change the folder in other ways (`--config`, `--platforms`, `--cpu`, an `ST-` hash of a transition)
are not in the manifest. A build that writes elsewhere is said once in the Output (until code is
loaded again), with the command that would work:

- a build from the editor that succeeds without changing the jars although one of the game's own
  files changed (by content): when the build command lacks the flags, put `{flags}` in it, or run
  `bazel build --compilation_mode=<mode> //pkg:editor_code`; when it has them, the editor was
  started with other flags, which the build must be given too. The state of the sources is not
  recorded then, so Play keeps building;
- a build from a terminal: once a second, when one of the game's own files changed since the code in
  use was built, the same jar under another `bazel-out/<config>/bin` that is newer than that change
  and than the editor's, for 5 seconds (a build with the editor's flags may follow), names that
  folder and the command. Folders of transitions (`-ST-<hash>`, `-exec`) are not looked at: a build
  of the game for the web or Scala Native writes the same jar there (seen in this workspace). A build that failed writes no jar and is not taken for one with other
  flags; a build in another output base or workspace is not seen at all.

### Settings that run a program

`.sgl-editor/settings.json` is in the project: a repository that ships it could set the build
command or the external editor, and make the editor run a program of its choice when its user
presses Build or opens a script. Those two are now the user's, in
`$XDG_CONFIG_HOME/sgl-editor/settings.json`, else `~/.config/sgl-editor/settings.json`
(`{"externalEditor": ..., "buildCommand": ..., "projects": {"<asset folder>": {"buildCommand": ...}}}`:
the external editor for every project, the build command per project, keyed by the path of the
asset folder, else for all, else the default); the project's file keeps Build Before Play. Found in
a project's file, they are ignored with one warning in the Output, which says where to set them,
and nothing is copied (the defaults that earlier editors wrote into every file are not warned
about). Saving the settings writes the project's file with its other fields as they were (the
ignored ones included), and the user's only when a command changed. `EditorApp.editorUserSettings`
gives the place; a model made without one keeps them in memory, so tests never read or write the
user's file.

### What keeps old classes, and what does not

Tests load two versions of a small game (`editor/testdata/reload`, jars given only through
manifests) and check that the old class loader is collected after a reload, from the model and from
the whole interface with a selected row, a running game, the remote tree and the clipboard. Making
them pass found two holders: `NodeTypes.builtin` cached by class every node it was asked about,
for the life of the program (it now caches only its own classes), and the toolkit's tree states
(`Gui.forgetTrees`). The editor does not make the game's loader the context class loader of its
thread: threads it starts later (the future pool that loads assets) would inherit it and keep it.

### Limits

- The game's `object`s start again from their initial state; threads the game started are not
  stopped (they are named in the Output and keep the old classes until they end).
- A build with other flags than the editor's writes other files, which the editor does not load: the
  Build button passes the compilation mode, and a build elsewhere is said once (see "Builds with
  other flags"), but flags other than the compilation mode are not known, and a build in another
  output base is not seen.
- Play without a build trusts the sources of the manifest: a change to a `.bzl` file outside the
  packages of the game's closure (a macro of a rule set of the workspace), or to the environment,
  is not seen; Build does it.
- Assets (textures, sounds, packaged scenes) are on the editor's class path: adding one needs a
  restart. Scene files are read from the source tree as before.
- Code that registers game objects in engine-wide state (an `object` of the engine) keeps the old
  classes; none does in the engine today.
- The Script screen is read only, without highlighting or search.
- The watch loads jars that stayed the same for half a second: a build from a terminal that writes
  the jars of two targets further apart than that is loaded twice, the first time with a mix of old
  and new jars. Nothing is lost (what the mix cannot make is kept aside, see above), but the Output
  shows the intermediate reload.
- Opening a scene with an override of a node that an instanced scene no longer makes still fails.
  A reload drops such an override (Save All then leaves the scene alone until a save by hand); a
  change of the instanced scene while the scene is open drops it as Godot does, and saving writes
  the scene without it. Such overrides are not code, and are not put back.
- The build runs the project's BUILD files anyway: a hostile repository can run code through them
  with Build, as with any `bazel build`. What the editor no longer does is run a program that the
  project's own settings name.
- `sgl_editor` targets the JVM: everything about class loaders, processes and files is in
  `editor/`; the engine still builds for Scala.js and Scala Native.
