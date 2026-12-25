load("@rules_scala//scala:scala.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel:scalanative.bzl", "scala_native_ios_static_library")
load(":script_test.bzl", "script_test")

scala_library(
    name = "exports",
    srcs = ["IOSExports.scala"],
    plugins = ["@maven//:org_scala_native_nscplugin_3_3_8"],
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:ios"],
    visibility = ["//visibility:private"],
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

scala_native_ios_static_library(
    name = "ios_simulator",
    sdk = "iphonesimulator",
    deps = [":exports"],
)

scala_native_ios_static_library(
    name = "ios_device",
    mode = "release-fast",
    sdk = "iphoneos",
    deps = [":exports"],
)

# Manual, because it creates and boots a Simulator.
script_test(
    name = "swift_runtime_test",
    size = "enormous",
    src = "swift_runtime_test.sh",
    data = [
        ":IOSSmoke.swift",
        ":ios_simulator",
        ":sgl_ios.h",
    ],
    tags = [
        "local",
        "manual",
    ],
    target_compatible_with = ["@platforms//os:macos"],
)
