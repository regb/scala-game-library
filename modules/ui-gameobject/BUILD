load("//bazel:cross.bzl", "scala_library")

# Draws interfaces of //modules/ui with the 2D renderer of the GameObject engine.
scala_library(
    name = "ui-gameobject",
    srcs = glob(["src/main/scala/**/*.scala"]),
    visibility = ["//visibility:public"],
    deps = [
        "//core:sgl-core",
        "//engines:sgl-gameobject",
        "//modules/ui",
    ],
)
