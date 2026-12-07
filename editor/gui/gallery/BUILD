load("@rules_scala//scala:scala.bzl", "scala_library", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_desktop_lwjgl_app")

# Every widget of the editor toolkit in a layout like Godot's editor, for
# checking them by hand and as the subject of the screenshot test.
scala_library(
    name = "gallery-core",
    srcs = [
        "Gallery.scala",
        "GalleryApp.scala",
    ],
    scalacopts = SGL_SCALACOPTS,
    # The generated main extends the app, whose types are those of the toolkit.
    exports = [
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
    ],
    deps = [
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
    ],
)

#   bazel run //editor/gui/gallery:gallery
sgl_desktop_lwjgl_app(
    name = "gallery",
    core_abstract_class = "sgl.editor.gui.gallery.GalleryApp",
    frame_height = 800,
    frame_width = 1280,
    main_class = "Main",
    package = "sgl.editor.gui.gallery",
    resizable = True,
    window_title = "SGL Editor GUI Gallery",
    deps = [":gallery-core"],
)

# Runs the gallery with scripted input on OpenGL in software, without a
# display, checks pixels, and leaves screenshots in the outputs of the test.
scala_test(
    name = "gallery-headless-test",
    srcs = ["GalleryHeadlessSuite.scala"],
    env = {
        "DISPLAY": "",
        "EGL_PLATFORM": "surfaceless",
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "WAYLAND_DISPLAY": "",
    },
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":gallery-core",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//editor/gui:sgl-editor-gui",
        "//engines/render:sgl-render",
        "@maven//:org_scalatest_scalatest_3",
    ],
)
