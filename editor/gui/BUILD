load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:cross.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

# An immediate-mode GUI toolkit for the editor, drawn with the shared 2D
# renderer: widgets, popups and menus, a tree, a property grid, docks and
# shortcuts. It knows nothing of nodes or scenes.
scala_library(
    name = "sgl-editor-gui",
    srcs = glob(["src/main/scala/**/*.scala"]),
    visibility = ["//visibility:public"],
    # Its drawings are made with the types of the renderer.
    exports = ["//engines/render:sgl-render"],
    deps = [
        "//core:sgl-core",
        "//engines/render:sgl-render",
    ],
)

# Widgets driven by scripted events, painted with a recording painter.
scala_test(
    name = "sgl-editor-gui-tests",
    srcs = glob(["src/test/scala/**/*.scala"]),
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-editor-gui",
        "//core:sgl-core",
        "//engines/render:sgl-render",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
