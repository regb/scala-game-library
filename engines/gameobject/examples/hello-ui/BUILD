load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_android_app", "sgl_core_library", "sgl_desktop_lwjgl_app", "sgl_desktop_native_app", "sgl_html5_opengl_app")

UI_DEPS = ["//engines:sgl-gameobject"]

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    include_default_modules = False,
    deps = UI_DEPS,
)

sgl_android_app(
    name = "android",
    label = "SGL Hello UI",
    opengl = True,
    package = "sgl.examples.gameobject.helloui",
    screen_orientation = "any",
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.helloui.core.AbstractApp",
    frame_height = 600,
    frame_width = 800,
    main_class = "Main",
    package = "sgl.examples.gameobject.helloui",
    window_title = "SGL Hello UI",
    deps = [":core"] + UI_DEPS,
)

sgl_html5_opengl_app(
    name = "html5",
    # Tab moves the focus in the interface, not out of the game.
    browser_keys = [
        "F5",
        "F11",
        "F12",
    ],
    canvas_height = 600,
    canvas_width = 800,
    core_abstract_class = "sgl.examples.gameobject.helloui.core.AbstractApp",
    export_name = "HelloUi",
    main_class = "Main",
    package = "sgl.examples.gameobject.helloui",
    deps = [":core"] + UI_DEPS,
)

sgl_desktop_native_app(
    name = "desktop-native",
    backend_app = "NativeOpenGLApp",
    core_abstract_class = "sgl.examples.gameobject.helloui.core.AbstractApp",
    frame_height = 600,
    frame_width = 800,
    linkopts = [
        "-lSDL2",
        "-lSDL2_image",
        "-lGLESv2",
    ],
    main_class = "Main",
    package = "sgl.examples.gameobject.helloui",
    use_screen2d = False,
    deps = [":core"] + UI_DEPS,
)

scala_test(
    name = "headless-test",
    srcs = ["HelloUiHeadlessSuite.scala"],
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
        "@maven//:org_scalatest_scalatest_3",
    ] + UI_DEPS,
)
