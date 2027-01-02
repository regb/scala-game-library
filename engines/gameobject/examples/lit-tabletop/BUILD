load("@rules_scala//scala:scala.bzl", "scala_test")
load("//backends/html5/browser-testing:defs.bzl", "html5_browser_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_desktop_lwjgl_app", "sgl_desktop_metal_app", "sgl_desktop_native_app", "sgl_html5_opengl_app", "sgl_ios_app")

sgl_core_library(
    name = "core",
    srcs = ["App.scala"],
    deps = ["//engines:sgl-gameobject"],
)

sgl_desktop_lwjgl_app(
    name = "desktop-lwjgl",
    core_abstract_class = "sgl.examples.gameobject.tabletop.core.AbstractApp",
    extra_mixins = ["sgl.engine.gameobject.OpenGLGameObjectApp"],
    frame_height = 720,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.examples.gameobject.tabletop",
    window_title = "SGL Lit Tabletop | S: shadows, L: lamps, D: sun",
    deps = [":core"],
)

sgl_html5_opengl_app(
    name = "html5",
    canvas_height = 720,
    canvas_width = 1280,
    core_abstract_class = "sgl.examples.gameobject.tabletop.core.AbstractApp",
    export_name = "LitTabletop",
    extra_mixins = ["sgl.engine.gameobject.OpenGLGameObjectApp"],
    main_class = "Main",
    package = "sgl.examples.gameobject.tabletop",
    deps = [":core"],
)

sgl_desktop_native_app(
    name = "desktop-native",
    backend_app = "NativeOpenGLApp",
    core_abstract_class = "sgl.examples.gameobject.tabletop.core.AbstractApp",
    extra_mixins = ["sgl.engine.gameobject.OpenGLGameObjectApp"],
    frame_height = 720,
    frame_width = 1280,
    linkopts = [
        "-lSDL2",
        "-lSDL2_image",
        "-lGLESv2",
    ],
    main_class = "Main",
    package = "sgl.examples.gameobject.tabletop",
    use_screen2d = False,
    deps = [":core"],
)

sgl_desktop_metal_app(
    name = "desktop-metal",
    core_abstract_class = "sgl.examples.gameobject.tabletop.core.AbstractApp",
    frame_height = 720,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.examples.gameobject.tabletop",
    use_gameobject = True,
    use_screen2d = False,
    window_title = "SGL Lit Tabletop | S: shadows, L: lamps, D: sun",
    deps = [":core"],
)

sgl_ios_app(
    name = "ios",
    bundle_id = "com.regblanc.sgl.littabletop",
    core_abstract_class = "sgl.examples.gameobject.tabletop.core.AbstractApp",
    label = "SGL Lit Tabletop",
    main_class = "Main",
    package = "sgl.examples.gameobject.tabletop",
    screen_orientation = "landscape",
    use_gameobject = True,
    use_screen2d = False,
    deps = [":core"],
)

html5_browser_test(
    name = "browser-test",
    size = "medium",
    srcs = ["LitTabletopBrowserTest.scala"],
    scalacopts = SGL_SCALACOPTS,
    sites = [":html5_site"],
    target_compatible_with = [
        "@platforms//cpu:x86_64",
        "@platforms//os:linux",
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
