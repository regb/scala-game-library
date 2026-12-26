load("//backends/html5/browser-testing:defs.bzl", "html5_browser_test")
load("//bazel/sgl:assets.bzl", "sgl_raw_image_assets", "sgl_text_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_html5_opengl_app")

sgl_raw_image_assets(
    name = "images",
    srcs = glob(["assets/raw-image/*.png"]),
    strip_prefix = "backends/html5/browser-testing/hot-reload/assets/raw-image",
)

sgl_text_assets(
    name = "texts",
    srcs = glob(["assets/text/*"]),
    strip_prefix = "backends/html5/browser-testing/hot-reload/assets/text",
)

ASSETS = [
    ":images",
    ":texts",
]

sgl_core_library(
    name = "core",
    srcs = ["Game.scala"],
    assets = ASSETS,
    package = "sgl.html5.testing.hotreload.core",
    deps = ["//engines:sgl-gameobject"],
)

sgl_html5_opengl_app(
    name = "game",
    assets = ASSETS,
    assets_strip_prefix = "backends/html5/browser-testing/hot-reload/assets",
    canvas_height = 100,
    canvas_width = 300,
    center_canvas = False,
    core_abstract_class = "sgl.html5.testing.hotreload.core.Game",
    export_name = "Game",
    extra_mixins = ["sgl.html5.testing.hotreload.core.GeneratedAssetsProvider"],
    hot_reload = True,
    html_template = "page.html",
    main_class = "Main",
    package = "sgl.html5.testing.hotreload",
    deps = [":core"],
)

html5_browser_test(
    name = "hot-reload-test",
    size = "medium",
    srcs = ["HotReloadTest.scala"],
    sites = [":game_site"],
    target_compatible_with = [
        "@platforms//cpu:x86_64",
        "@platforms//os:linux",
    ],
)
