load("//backends/html5/browser-testing:defs.bzl", "html5_browser_test")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_html5_opengl_app")

sgl_core_library(
    name = "core",
    srcs = ["LitGame.scala"],
    package = "sgl.html5.testing.webgl.lit",
    deps = ["//engines:sgl-gameobject"],
)

sgl_html5_opengl_app(
    name = "game",
    canvas_height = 256,
    canvas_width = 256,
    center_canvas = False,
    core_abstract_class = "sgl.html5.testing.webgl.lit.LitGame",
    export_name = "Game",
    html_template = "page.html",
    main_class = "Main",
    package = "sgl.html5.testing.webgl.lit.app",
    deps = [":core"],
)

html5_browser_test(
    name = "webgl-lit-test",
    size = "medium",
    srcs = ["LitWebGLTest.scala"],
    sites = [":game_site"],
    target_compatible_with = [
        "@platforms//cpu:x86_64",
        "@platforms//os:linux",
    ],
)
