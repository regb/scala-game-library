load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:assets.bzl", "sgl_binary_assets", "sgl_raw_image_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app")

exports_files(
    [
        "assets/boxes.glb",
        "assets/textures/warm.png",
    ],
    visibility = ["//engines/gameobject/examples/lit-tabletop:__pkg__"],
)

# Keep the PNG at the same relative path as in the GLB's image URI.
sgl_raw_image_assets(
    name = "images",
    srcs = ["assets/textures/warm.png"],
    strip_prefix = "engines/gameobject/examples/glb-model/assets",
)

sgl_binary_assets(
    name = "models",
    srcs = [
        "assets/boxes.glb",
        "assets/pendulum.glb",
    ],
    strip_prefix = "engines/gameobject/examples/glb-model/assets",
)

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    assets = [
        ":images",
        ":models",
    ],
    package = "sgl.examples.gameobject.glb.core",
    deps = [
        "//engines:sgl-gameobject",
        "//extensions:sgl-glb-gameobject",
    ],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.glb.core.AbstractApp",
    data = [
        ":images",
        ":models",
    ],
    extra_mixins = ["sgl.examples.gameobject.glb.core.GeneratedAssetsProvider"],
    frame_height = 480,
    frame_width = 800,
    main_class = "Main",
    package = "sgl.examples.gameobject.glb",
    window_title = "SGL GLB Model",
    deps = [
        ":core",
        "//engines:sgl-gameobject",
        "//extensions:sgl-glb-gameobject",
    ],
)

scala_test(
    name = "headless-test",
    srcs = ["GlbHeadlessSuite.scala"],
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
        "//extensions:sgl-glb-gameobject",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
