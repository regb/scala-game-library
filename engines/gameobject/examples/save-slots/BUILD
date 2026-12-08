load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app")

sgl_core_library(
    name = "core",
    srcs = [
        "App.scala",
        "Checkpoints.scala",
    ],
    package = "sgl.examples.gameobject.saveslots",
    deps = ["//engines:sgl-gameobject"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.saveslots.AbstractApp",
    file_save = "sgl-save-slots.save",
    frame_height = 720,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.examples.gameobject.saveslots",
    window_title = "Signal Run | SGL save slots",
    deps = [
        ":core",
        "//engines:sgl-gameobject",
    ],
)

scala_test(
    name = "headless-test",
    srcs = ["SaveSlotsHeadlessSuite.scala"],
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
        "//backends/desktop-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//engines:sgl-gameobject",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
