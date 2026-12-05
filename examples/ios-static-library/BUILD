load("@rules_scala//scala:scala.bzl", "scala_library")
load("@rules_shell//shell:sh_test.bzl", "sh_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel:scalanative.bzl", "scala_native_static_library")

exports_files([
    "IOSSmoke.swift",
    "sgl_ios.h",
])

scala_library(
    name = "exports",
    srcs = ["IOSExports.scala"],
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    tags = ["manual"],
    deps = [
        "@maven//:org_scala_native_auxlib_native0_5_3",
        "@maven//:org_scala_native_clib_native0_5_3",
        "@maven//:org_scala_native_javalib_native0_5_3",
        "@maven//:org_scala_native_nativelib_native0_5_3",
        "@maven//:org_scala_native_posixlib_native0_5_3",
        "@maven//:org_scala_native_scala3lib_native0_5_3",
        "@maven//:org_scala_native_scalalib_native0_5_3",
    ],
)

scala_native_static_library(
    name = "ios_simulator",
    clang = "//bazel/scalanative:xcrun-clang-iphonesimulator",
    clang_pp = "//bazel/scalanative:xcrun-clangxx-iphonesimulator",
    tags = ["manual"],
    target_triple = "arm64-apple-ios15.0-simulator",
    deps = [":exports"],
)

scala_native_static_library(
    name = "ios_device",
    clang = "//bazel/scalanative:xcrun-clang-iphoneos",
    clang_pp = "//bazel/scalanative:xcrun-clangxx-iphoneos",
    tags = ["manual"],
    target_triple = "arm64-apple-ios15.0",
    deps = [":exports"],
)

sh_test(
    name = "swift_link_smoke_test",
    srcs = ["swift_link_smoke_test.sh"],
    data = [
        ":IOSSmoke.swift",
        ":ios_simulator",
        ":sgl_ios.h",
    ],
    tags = [
        "local",
        "manual",
    ],
)
