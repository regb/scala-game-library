load("@rules_scala//scala:scala.bzl", "scala_binary")
load("@rules_shell//shell:sh_binary.bzl", "sh_binary")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

scala_binary(
    name = "linker",
    srcs = ["ScalaNativeLinker.scala"],
    main_class = "ScalaNativeLinker",
    scalacopts = SGL_SCALACOPTS,
    visibility = ["//visibility:public"],
    deps = [
        "@maven//:org_scala_native_tools_3",
        "@maven//:org_scala_native_util_3",
    ],
)

sh_binary(
    name = "xcrun-ios-clang",
    srcs = ["xcrun-ios.sh"],
    visibility = ["//visibility:public"],
)

sh_binary(
    name = "xcrun-ios-clangxx",
    srcs = ["xcrun-ios.sh"],
    visibility = ["//visibility:public"],
)
