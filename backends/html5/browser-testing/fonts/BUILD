load("//backends/html5/browser-testing:defs.bzl", "html5_browser_test")
load("//bazel/sgl:assets.bzl", "sgl_font_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_html5_app", "sgl_html5_opengl_app")

# The font built into SGL, as a file: text in both has to come out the same.
genrule(
    name = "noto",
    srcs = ["//third_party/fonts/noto-sans:NotoSans-Regular.ttf"],
    outs = ["assets/noto.ttf"],
    cmd = "cp $< $@",
)

sgl_font_assets(
    name = "fonts",
    srcs = [":noto"],
    strip_prefix = "backends/html5/browser-testing/fonts/assets",
)

sgl_core_library(
    name = "core",
    srcs = ["Game.scala"],
    assets = [":fonts"],
    package = "sgl.html5.testing.fonts.core",
    deps = ["//engines:sgl-gameobject"],
)

sgl_html5_opengl_app(
    name = "game",
    assets = [":fonts"],
    assets_strip_prefix = "backends/html5/browser-testing/fonts/assets",
    canvas_height = 240,
    canvas_width = 640,
    center_canvas = False,
    core_abstract_class = "sgl.html5.testing.fonts.core.Game",
    export_name = "Game",
    extra_mixins = ["sgl.html5.testing.fonts.core.GeneratedAssetsProvider"],
    html_template = "page.html",
    main_class = "Main",
    package = "sgl.html5.testing.fonts",
    deps = [":core"],
)

# The same font on the 2D canvas of the browser, without OpenGL.
sgl_core_library(
    name = "canvas-core",
    srcs = ["CanvasGame.scala"],
    assets = [":fonts"],
    package = "sgl.html5.testing.fonts.canvas.core",
    deps = [],
)

sgl_html5_app(
    name = "canvas-game",
    assets = [":fonts"],
    assets_strip_prefix = "backends/html5/browser-testing/fonts/assets",
    canvas_height = 240,
    canvas_width = 640,
    center_canvas = False,
    core_abstract_class = "sgl.html5.testing.fonts.canvas.core.CanvasGame",
    extra_mixins = ["sgl.html5.testing.fonts.canvas.core.GeneratedAssetsProvider"],
    html_output_name = "index.html",
    html_template = "canvas-page.html",
    main_class = "Main",
    output_name = "canvas-game.js",
    package = "sgl.html5.testing.fonts.canvas",
    use_provided_canvas = True,
    use_screen2d = False,
    deps = [":canvas-core"],
)

html5_browser_test(
    name = "fonts-test",
    size = "medium",
    srcs = ["FontsTest.scala"],
    data = ["//third_party/fonts/noto-sans:NotoSans-Regular.ttf"],
    sites = [
        ":canvas-game_site",
        ":game_site",
    ],
    target_compatible_with = [
        "@platforms//cpu:x86_64",
        "@platforms//os:linux",
    ],
    deps = ["//core:sgl-core"],
)
