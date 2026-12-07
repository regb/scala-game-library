load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:assets.bzl", "sgl_font_assets")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app", "sgl_desktop_native_app", "sgl_html5_opengl_app")

# The example writes with the bold Noto Sans that SGL already ships with, taken
# as a font file like a game would take its own.
genrule(
    name = "title",
    srcs = ["//third_party/fonts/noto-sans:NotoSans-Bold.ttf"],
    outs = ["assets/title.ttf"],
    cmd = "cp $< $@",
)

sgl_font_assets(
    name = "fonts",
    srcs = [":title"],
    strip_prefix = "examples/hello-fonts/assets",
)

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    assets = [":fonts"],
    package = "sgl.examples.hello.fonts.core",
    deps = ["//engines:sgl-gameobject"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.hello.fonts.core.AbstractApp",
    data = [":fonts"],
    extra_mixins = ["sgl.examples.hello.fonts.core.GeneratedAssetsProvider"],
    frame_height = 480,
    frame_width = 800,
    main_class = "Main",
    package = "sgl.examples.hello.fonts",
    window_title = "SGL Hello Fonts",
    deps = [":core"],
)

sgl_html5_opengl_app(
    name = "html5",
    assets = [":fonts"],
    assets_strip_prefix = "examples/hello-fonts/assets",
    canvas_height = 480,
    canvas_width = 800,
    core_abstract_class = "sgl.examples.hello.fonts.core.AbstractApp",
    export_name = "HelloFonts",
    extra_mixins = ["sgl.examples.hello.fonts.core.GeneratedAssetsProvider"],
    main_class = "Main",
    package = "sgl.examples.hello.fonts",
    deps = [":core"],
)

sgl_desktop_native_app(
    name = "desktop-native",
    assets = [":fonts"],
    assets_strip_prefix = "examples/hello-fonts/assets",
    backend_app = "NativeOpenGLApp",
    core_abstract_class = "sgl.examples.hello.fonts.core.AbstractApp",
    extra_mixins = ["sgl.examples.hello.fonts.core.GeneratedAssetsProvider"],
    frame_height = 480,
    frame_width = 800,
    linkopts = [
        "-lSDL2",
        "-lSDL2_image",
        "-lGLESv2",
    ],
    main_class = "Main",
    package = "sgl.examples.hello.fonts",
    use_screen2d = False,
    deps = [":core"],
)

scala_test(
    name = "headless-test",
    srcs = ["FontsHeadlessSuite.scala"],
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
