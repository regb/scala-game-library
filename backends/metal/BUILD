load("@rules_scala//scala:scala.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel:scalanative.bzl", "scala_native_test")
load("//bazel/sgl:metal.bzl", "METAL_MACOS_LINKOPTS", "METAL_NATIVE_COPTS")

_SCALA_NATIVE_DEPS = [
    "@maven//:org_scala_native_auxlib_native0_5_3",
    "@maven//:org_scala_native_clib_native0_5_3",
    "@maven//:org_scala_native_javalib_native0_5_3",
    "@maven//:org_scala_native_nativelib_native0_5_3",
    "@maven//:org_scala_native_posixlib_native0_5_3",
    "@maven//:org_scala_native_scala3lib_native0_5_3",
    "@maven//:org_scala_native_scalalib_native0_5_3",
]

# Compiled and linked with the game, which is what scala_native_binary does with
# its native_srcs, and sgl_ios_app with the ones of iOS.
[filegroup(
    name = name,
    srcs = [
        "src/main/objc/sgl_audio.m",
        "src/main/objc/sgl_font.m",
        "src/main/objc/sgl_metal.h",
        "src/main/objc/sgl_metal.m",
        "src/main/objc/sgl_metal_private.h",
        "src/main/objc/sgl_render.h",
        "src/main/objc/sgl_render.m",
        platform_src,
    ],
    visibility = ["//visibility:public"],
) for name, platform_src in [
    ("ios_native_srcs", "src/main/objc/sgl_ios.m"),
    ("macos_native_srcs", "src/main/objc/sgl_window.m"),
]]

scala_library(
    name = "sgl-metal",
    srcs = glob(["src/main/scala/**/*.scala"]),
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    visibility = ["//visibility:public"],
    deps = ["//core:sgl-core"] + _SCALA_NATIVE_DEPS,
)

# Draws the games of the GameObject engine, the others do not need it.
scala_library(
    name = "sgl-metal-gameobject",
    srcs = glob(["src/gameobject/scala/**/*.scala"]),
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    visibility = ["//visibility:public"],
    deps = [
        ":sgl-metal",
        "//core:sgl-core",
        "//engines:sgl-gameobject",
    ] + _SCALA_NATIVE_DEPS,
)

# Apart, as a library has all the functions of its classes that are exported to C.
scala_library(
    name = "sgl-metal-ios",
    srcs = glob(["src/ios/scala/**/*.scala"]),
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:ios"],
    visibility = ["//visibility:public"],
    deps = [
        ":sgl-metal",
        "//core:sgl-core",
    ] + _SCALA_NATIVE_DEPS,
)

[scala_library(
    name = test + "_lib",
    testonly = True,
    srcs = [
        "src/test/scala/sgl/metal/PixelTest.scala",
        "src/test/scala/sgl/metal/%s.scala" % main_class,
    ],
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-metal",
        "//core:sgl-core",
    ] + deps + _SCALA_NATIVE_DEPS,
) for test, main_class, deps in [
    ("metal_app_test", "MetalAppTest", []),
    (
        "metal_renderer_test",
        "MetalRendererTest",
        [
            ":sgl-metal-gameobject",
            "//engines:sgl-gameobject",
        ],
    ),
]]

# They draw without a window, so they only need the GPU of a Mac.
[scala_native_test(
    name = test,
    size = "small",
    data = glob(["src/test/assets/*"]) + ["//third_party/fonts/audiowide:Audiowide-Regular.ttf"],
    linkopts = METAL_MACOS_LINKOPTS,
    main_class = "sgl.metal." + main_class,
    native_copts = METAL_NATIVE_COPTS,
    native_srcs = [":macos_native_srcs"],
    target_compatible_with = ["@platforms//os:macos"],
    deps = [":%s_lib" % test],
) for test, main_class in [
    ("metal_app_test", "MetalAppTest"),
    ("metal_renderer_test", "MetalRendererTest"),
]]
