load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:assets.bzl", "sgl_audio_assets", "sgl_raw_image_assets", "sgl_text_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app", "sgl_desktop_native_app", "sgl_html5_opengl_app")
load("//editor:defs.bzl", "sgl_editor")

# "Dodge the Creeps", from Godot's documentation, made of scene files:
#   bazel run //engines/scenetree/examples/dodge:desktop-lwjgl
# The scenes are in assets/scenes. With SGL_ASSET_DIRECTORY pointing at the
# assets the build makes (bazel-bin/engines/scenetree/examples/dodge/assets),
# a changed scene file reloads the running scene.

package(default_visibility = ["//visibility:public"])

# The source of the game, which the editor's visual test shows.
exports_files(["App.scala"])

_ASSETS = "engines/scenetree/examples/dodge/assets"

sgl_text_assets(
    name = "scenes",
    srcs = glob(["assets/scenes/*.json"]),
    strip_prefix = _ASSETS,
)

sgl_raw_image_assets(
    name = "images",
    srcs = glob(["assets/sprites/*.png"]),
    strip_prefix = _ASSETS,
)

sgl_audio_assets(
    name = "audio",
    srcs = glob(["assets/sounds/*.wav"]),
    strip_prefix = _ASSETS,
)

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    assets = [
        ":scenes",
        ":images",
        ":audio",
    ],
    package = "sgl.examples.scenetree.dodge.core",
    deps = ["//engines/scenetree:sgl-scenetree"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.scenetree.dodge.core.AbstractApp",
    data = [
        ":audio",
        ":images",
        ":scenes",
    ],
    extra_mixins = [
        "sgl.examples.scenetree.dodge.core.GeneratedAssetsProvider",
        "sgl.desktop.DesktopAssetDirectory",
    ],
    frame_height = 720,
    frame_width = 480,
    main_class = "Main",
    package = "sgl.examples.scenetree.dodge",
    resizable = True,
    window_title = "Dodge the Creeps (SGL scene tree)",
    deps = [
        ":core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

# The editor of the game, which saves the scenes in assets/ of the source tree:
#   bazel run //engines/scenetree/examples/dodge:editor
# The game's code is not linked in: after a change to App.scala, its Build
# button (Alt+B), or `bazel build //engines/scenetree/examples/dodge:editor_code`
# from a terminal, and the open editor loads the new classes.
sgl_editor(
    name = "editor",
    asset_groups = [
        ":scenes",
        ":images",
        ":audio",
    ],
    assets = "assets",
    assets_provider = "sgl.examples.scenetree.dodge.core.GeneratedAssetsProvider",
    project = "sgl.examples.scenetree.dodge.core.DodgeProject",
    window_title = "Dodge the Creeps - SGL Editor",
    deps = [":core"],
)

# The project as the editor sees it, for the editor's end-to-end test.
filegroup(
    name = "editor-project",
    # Without the editor's own files (session, settings, recovery) that a
    # run of the editor leaves in the source tree.
    srcs = glob(
        ["assets/**"],
        exclude = ["assets/.sgl-editor/**"],
    ),
)

sgl_html5_opengl_app(
    name = "html5",
    assets = [
        ":scenes",
        ":images",
        ":audio",
    ],
    assets_strip_prefix = _ASSETS,
    canvas_height = 720,
    canvas_width = 480,
    core_abstract_class = "sgl.examples.scenetree.dodge.core.AbstractApp",
    export_name = "DodgeGame",
    extra_mixins = ["sgl.examples.scenetree.dodge.core.GeneratedAssetsProvider"],
    main_class = "Main",
    package = "sgl.examples.scenetree.dodge",
    static_folder = "static",
    deps = [
        ":core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

# Development: the embedding page can call reloadAssets (doc/hot-reload.md);
# a changed scene file reloads the running scene.
sgl_html5_opengl_app(
    name = "html5-dev",
    assets = [
        ":scenes",
        ":images",
        ":audio",
    ],
    assets_strip_prefix = _ASSETS,
    canvas_height = 720,
    canvas_width = 480,
    core_abstract_class = "sgl.examples.scenetree.dodge.core.AbstractApp",
    export_name = "DodgeGame",
    extra_mixins = ["sgl.examples.scenetree.dodge.core.GeneratedAssetsProvider"],
    hot_reload = True,
    html_output_name = "index-dev.html",
    main_class = "Main",
    output_name = "index-dev.js",
    package = "sgl.examples.scenetree.dodge.dev",
    static_folder = "static",
    deps = [
        ":core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

sgl_desktop_native_app(
    name = "desktop-native",
    assets = [
        ":scenes",
        ":images",
        ":audio",
    ],
    assets_strip_prefix = _ASSETS,
    backend_app = "NativeOpenGLApp",
    core_abstract_class = "sgl.examples.scenetree.dodge.core.AbstractApp",
    extra_mixins = ["sgl.examples.scenetree.dodge.core.GeneratedAssetsProvider"],
    frame_height = 720,
    frame_width = 480,
    linkopts = [
        "-lSDL2",
        "-lSDL2_image",
        "-lGLESv2",
    ],
    main_class = "Main",
    package = "sgl.examples.scenetree.dodge",
    use_screen2d = False,
    deps = [
        ":core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

# The game without a window: scripted input, frames checked by their pixels.
scala_test(
    name = "headless-test",
    srcs = ["DodgeHeadlessSuite.scala"],
    env = {
        "DISPLAY": "",
        "EGL_PLATFORM": "surfaceless",
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "WAYLAND_DISPLAY": "",
    },
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":core",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//engines/render:sgl-render",
        "//engines/scenetree:sgl-scenetree",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
