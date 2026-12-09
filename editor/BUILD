load("@rules_scala//scala:scala.bzl", "scala_library", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load(":defs.bzl", "sgl_editor_code")

exports_files(["EditorMain.scala.template"])

# The editor of the node engine, a clone of Godot's: documents, commands and
# undo, the scene and file docks, the inspector, the 2D viewport, the Script
# screen, Play, and the game's code built and loaded again without a
# restart. A game gets its editor with the sgl_editor macro of defs.bzl,
# which makes an LWJGL app of EditorApp that loads the game's jars on its
# own.
scala_library(
    name = "sgl-editor",
    srcs = glob(["src/main/scala/**/*.scala"]),
    scalacopts = SGL_SCALACOPTS,
    visibility = ["//visibility:public"],
    exports = [
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
        "//engines/scenetree:sgl-scenetree",
    ],
    deps = [
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//editor/gui/scenetree:sgl-editor-gui-scenetree",
        "//engines/render:sgl-render",
        "//engines/scenetree:sgl-scenetree",
    ],
)

# Two versions of a small game, the same classes with other members, and one
# whose project throws: what the tests of reloading the game's code load and
# load again. Never on the class path of the tests, only their jars, through
# the manifests that sgl_editor_code makes for the editor.
scala_library(
    name = "reload-game-v1",
    testonly = True,
    srcs = ["testdata/reload/v1/Game.scala"],
    scalacopts = SGL_SCALACOPTS,
    deps = [
        "//core:sgl-core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

scala_library(
    name = "reload-game-v2",
    testonly = True,
    srcs = ["testdata/reload/v2/Game.scala"],
    scalacopts = SGL_SCALACOPTS,
    deps = [
        "//core:sgl-core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

scala_library(
    name = "reload-game-broken",
    testonly = True,
    srcs = ["testdata/reload/broken/Game.scala"],
    scalacopts = SGL_SCALACOPTS,
    deps = [
        "//core:sgl-core",
        "//engines/scenetree:sgl-scenetree",
    ],
)

sgl_editor_code(
    name = "reload-game-v1_code",
    testonly = True,
    editor = [":sgl-editor"],
    project = "sgl.editor.testgame.ReloadProject",
    deps = [":reload-game-v1"],
)

sgl_editor_code(
    name = "reload-game-v2_code",
    testonly = True,
    editor = [":sgl-editor"],
    project = "sgl.editor.testgame.ReloadProject",
    deps = [":reload-game-v2"],
)

sgl_editor_code(
    name = "reload-game-broken_code",
    testonly = True,
    editor = [":sgl-editor"],
    project = "sgl.editor.testgame.ReloadProject",
    deps = [":reload-game-broken"],
)

# The model of the editor, headless: documents, commands, inspector edits,
# play and stop, on files kept in memory; the game's code loaded again.
scala_test(
    name = "sgl-editor-tests",
    srcs = glob(["src/test/scala/**/*.scala"]),
    data = glob(["testdata/reload/**/*.scala"]) + [
        "testdata/scalac-errors.txt",
        ":reload-game-broken_code",
        ":reload-game-v1_code",
        ":reload-game-v2_code",
        "//engines/scenetree/examples/dodge:editor-project",
        "//engines/scenetree/examples/dodge:editor_bridge_src",
        "//engines/scenetree/examples/dodge:editor_code",
    ],
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-editor",
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
        "//engines/scenetree:sgl-scenetree",
        "@maven//:org_scalatest_scalatest_3",
    ],
)

# The editor on the project of the dodge example, copied to a temporary
# folder, on OpenGL in software without a display, driven by scripted input:
# open, select, edit, move, undo, redo, save, play, stop. Screenshots of each
# stage go to the outputs of the test.
scala_test(
    name = "editor-headless-test",
    srcs = ["e2e/EditorHeadlessSuite.scala"],
    data = ["//engines/scenetree/examples/dodge:editor-project"],
    env = {
        "DISPLAY": "",
        "EGL_PLATFORM": "surfaceless",
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "WAYLAND_DISPLAY": "",
    },
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":sgl-editor",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
        "//engines/scenetree:sgl-scenetree",
        "//engines/scenetree/examples/dodge:core",
        "@maven//:org_scalatest_scalatest_3",
    ],
)

# Screenshots of the editor for a visual review: the dialogs, the menus, the
# Node dock, the tools, the remote tree, a paused game, an error, the Script
# screen, a failed build, the game's code loaded again.
scala_test(
    name = "editor-visual-test",
    srcs = ["e2e/EditorVisualSuite.scala"],
    # The game's code as sgl_editor gives it to the editor: the jars of its
    # manifest, not on the class path; its assets on the class path; its
    # source for the Script screen.
    data = [
        "//engines/scenetree/examples/dodge:App.scala",
        "//engines/scenetree/examples/dodge:editor-project",
        "//engines/scenetree/examples/dodge:editor_code",
    ],
    env = {
        "DISPLAY": "",
        "EGL_PLATFORM": "surfaceless",
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "WAYLAND_DISPLAY": "",
    },
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":sgl-editor",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
        "//engines/scenetree:sgl-scenetree",
        "//engines/scenetree/examples/dodge:editor_assets",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
