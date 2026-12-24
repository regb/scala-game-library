load("//backends/html5/browser-testing:defs.bzl", "html5_browser_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_html5_app")

sgl_core_library(
    name = "core",
    srcs = ["Game.scala"],
    package = "sgl.html5.testing.model.core",
    deps = [],
)

sgl_html5_app(
    name = "game",
    assets = glob(["assets/*.png"]),
    assets_strip_prefix = "backends/html5/browser-testing/model/assets",
    canvas_height = 100,
    canvas_width = 100,
    center_canvas = False,
    core_abstract_class = "sgl.html5.testing.model.core.Game",
    html_output_name = "index.html",
    html_template = "page.html",
    main_class = "Main",
    package = "sgl.html5.testing.model",
    use_screen2d = False,
    deps = [":core"],
)

html5_browser_test(
    name = "model-test",
    size = "medium",
    srcs = ["ModelTest.scala"],
    scalacopts = SGL_SCALACOPTS,
    sites = [":game_site"],
    target_compatible_with = [
        "@platforms//cpu:x86_64",
        "@platforms//os:linux",
    ],
)
