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
# its native_srcs.
filegroup(
    name = "native_srcs",
    srcs = glob([
        "src/main/objc/*.h",
        "src/main/objc/*.m",
    ]),
    visibility = ["//visibility:public"],
)

scala_library(
    name = "sgl-metal",
    srcs = glob(["src/main/scala/**/*.scala"]),
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    visibility = ["//visibility:public"],
    deps = ["//core:sgl-core"] + _SCALA_NATIVE_DEPS,
)

scala_library(
    name = "metal_app_test_lib",
    testonly = True,
    srcs = ["src/test/scala/sgl/metal/MetalAppTest.scala"],
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-metal",
        "//core:sgl-core",
    ] + _SCALA_NATIVE_DEPS,
)

# It draws without a window, so it only needs the GPU of a Mac.
scala_native_test(
    name = "metal_app_test",
    size = "small",
    data = glob(["src/test/assets/*"]) + ["//third_party/fonts/audiowide:Audiowide-Regular.ttf"],
    linkopts = METAL_MACOS_LINKOPTS,
    main_class = "sgl.metal.MetalAppTest",
    native_copts = METAL_NATIVE_COPTS,
    native_srcs = [":native_srcs"],
    target_compatible_with = ["@platforms//os:macos"],
    deps = [":metal_app_test_lib"],
)
