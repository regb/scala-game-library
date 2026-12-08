load("@rules_scala//scala:scala.bzl", "scala_library", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

exports_files(["EditorMain.scala.template"])

# The editor of the node engine, a clone of Godot's: documents, commands and
# undo, the scene and file docks, the inspector, the 2D viewport, Play.
# A game gets its editor with the sgl_editor macro of defs.bzl, which mixes
# EditorApp into the game's app trait on LWJGL.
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

# The model of the editor, headless: documents, commands, inspector edits,
# play and stop, on files kept in memory.
scala_test(
    name = "sgl-editor-tests",
    srcs = glob(["src/test/scala/**/*.scala"]),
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
# Node dock, the tools, the remote tree, a paused game, an error.
scala_test(
    name = "editor-visual-test",
    srcs = ["e2e/EditorVisualSuite.scala"],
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
