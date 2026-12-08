load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:assets.bzl", "sgl_binary_assets", "sgl_raw_image_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app")

# Repackage the existing self-generated model and its relative texture.
sgl_raw_image_assets(
    name = "images",
    srcs = ["//engines/gameobject/examples/glb-model:assets/textures/warm.png"],
    strip_prefix = "engines/gameobject/examples/glb-model/assets",
)

sgl_binary_assets(
    name = "models",
    srcs = ["//engines/gameobject/examples/glb-model:assets/boxes.glb"],
    strip_prefix = "engines/gameobject/examples/glb-model/assets",
)

ASSETS = [
    ":images",
    ":models",
]

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    assets = ASSETS,
    package = "sgl.examples.gameobject.tabletop.core",
    deps = ["//engines:sgl-gameobject"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.tabletop.core.AbstractApp",
    data = ASSETS,
    extra_mixins = ["sgl.examples.gameobject.tabletop.core.GeneratedAssetsProvider"],
    frame_height = 720,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.examples.gameobject.tabletop",
    window_title = "SGL Lit Tabletop | S: shadows, L: point lights, D: sun",
    deps = [
        ":core",
        "//engines:sgl-gameobject",
    ],
)

scala_test(
    name = "headless-test",
    srcs = ["LitTabletopHeadlessSuite.scala"],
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
