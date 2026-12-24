load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:cross.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

scala_library(
    name = "sgl-scene2d",
    srcs = glob(["scene2d/src/main/scala/**/*.scala"]),
    visibility = ["//visibility:public"],
    deps = [
        "//core:sgl-core",
        "//engines:sgl-screen2d",
    ],
)

scala_test(
    name = "sgl-scene2d-tests",
    size = "small",
    srcs = glob(["scene2d/src/test/scala/**/*.scala"]),
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-scene2d",
        "//core:sgl-core",
        "//core:sgl-core-test-providers",
        "//engines:sgl-screen2d",
        "@maven//:org_scalatest_scalatest_3",
    ],
)

scala_library(
    name = "sgl-particles",
    srcs = glob(["particles/src/main/scala/**/*.scala"]),
    visibility = ["//visibility:public"],
    deps = [
        "//core:sgl-core",
    ],
)
