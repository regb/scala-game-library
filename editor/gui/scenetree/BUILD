load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:cross.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

# The events of the toolkit as the node engine takes them, for a viewport
# that runs a game. Apart from the toolkit, which depends on core only.
scala_library(
    name = "sgl-editor-gui-scenetree",
    srcs = glob(["src/main/scala/**/*.scala"]),
    visibility = ["//visibility:public"],
    deps = [
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/scenetree:sgl-scenetree",
    ],
)

scala_test(
    name = "sgl-editor-gui-scenetree-tests",
    srcs = glob(["src/test/scala/**/*.scala"]),
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-editor-gui-scenetree",
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/scenetree:sgl-scenetree",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
