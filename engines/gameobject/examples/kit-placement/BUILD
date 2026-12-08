load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:assets.bzl", "sgl_binary_assets", "sgl_raw_image_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app")

sgl_raw_image_assets(
    name = "images",
    srcs = [
        "assets/textures/brass.png",
        "assets/textures/stone.png",
    ],
    strip_prefix = "engines/gameobject/examples/kit-placement/assets",
)

sgl_binary_assets(
    name = "models",
    srcs = [
        "assets/floor.glb",
        "assets/pillar.glb",
        "assets/prop.glb",
        "assets/wall.glb",
    ],
    strip_prefix = "engines/gameobject/examples/kit-placement/assets",
)

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    assets = [
        ":images",
        ":models",
    ],
    package = "sgl.examples.gameobject.kit.core",
    deps = ["//engines:sgl-gameobject"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.kit.core.AbstractApp",
    data = [
        ":images",
        ":models",
    ],
    extra_mixins = ["sgl.examples.gameobject.kit.core.GeneratedAssetsProvider"],
    frame_height = 720,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.examples.gameobject.kit",
    window_title = "SGL Kit Placement",
    deps = [
        ":core",
        "//engines:sgl-gameobject",
    ],
)

scala_test(
    name = "headless-test",
    srcs = ["KitPlacementSuite.scala"],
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
        "@maven//:org_lwjgl_lwjgl_opengl",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
