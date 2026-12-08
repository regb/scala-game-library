load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:assets.bzl", "sgl_raw_image_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app")

sgl_raw_image_assets(
    name = "standees",
    srcs = glob(["assets/*.png"]),
    strip_prefix = "engines/gameobject/examples/world-labels/assets",
)

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    assets = [":standees"],
    package = "sgl.examples.gameobject.worldlabels.core",
    deps = ["//engines:sgl-gameobject"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.worldlabels.core.AbstractApp",
    data = [":standees"],
    extra_mixins = ["sgl.examples.gameobject.worldlabels.core.GeneratedAssetsProvider"],
    frame_height = 720,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.examples.gameobject.worldlabels",
    window_title = "Beacon Watch | World labels",
    deps = [
        ":core",
        "//engines:sgl-gameobject",
    ],
)

scala_test(
    name = "headless-test",
    srcs = ["WorldLabelsHeadlessSuite.scala"],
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
        "//engines:sgl-gameobject",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
