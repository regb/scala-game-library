load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:cross.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

# The 2D and 3D renderer that engines draw with, on OpenGL: painters,
# textures, frames and render targets. It depends on core only.
scala_library(
    name = "sgl-render",
    srcs = glob(["src/main/scala/**/*.scala"]),
    visibility = ["//visibility:public"],
    deps = [
        "//core:sgl-core",
    ],
)

# Draws with a real OpenGL context, in software, without a display.
scala_test(
    name = "sgl-render-tests",
    srcs = glob(["src/test/scala/**/*.scala"]),
    env = {
        "DISPLAY": "",
        "EGL_PLATFORM": "surfaceless",
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "WAYLAND_DISPLAY": "",
    },
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":sgl-render",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
