load("@rules_scala//scala:scala.bzl", "scala_binary", "scala_library", "scala_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_android_app", "sgl_core_library")

sgl_core_library(
    name = "core",
    srcs = ["Beacon.scala"],
    include_default_modules = False,
    deps = ["//engines:sgl-gameobject"],
)

sgl_android_app(
    name = "android",
    label = "Beacon Run",
    opengl = True,
    package = "sgl.examples.beacon",
    screen_orientation = "landscape",
    wiring_expression = "sgl.examples.beacon.Wiring.wire(platformProxy)",
)

scala_library(
    name = "play-script",
    testonly = True,
    srcs = ["BeaconPlay.scala"],
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":core",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//engines:sgl-gameobject",
        "@maven//:net_liftweb_lift_json_2_13",
    ],
)

scala_binary(
    name = "play",
    testonly = True,
    main_class = "sgl.examples.beacon.BeaconPlay",
    target_compatible_with = ["@platforms//os:linux"],
    runtime_deps = [":play-script"],
)

_HEADLESS_ENV = {
    "DISPLAY": "",
    "EGL_PLATFORM": "surfaceless",
    "LIBGL_ALWAYS_SOFTWARE": "1",
    "WAYLAND_DISPLAY": "",
}

scala_test(
    name = "play-test",
    srcs = ["BeaconPlaySuite.scala"],
    env = _HEADLESS_ENV,
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":play-script",
        "@maven//:net_liftweb_lift_json_2_13",
        "@maven//:org_scalatest_scalatest_3",
    ],
)

scala_test(
    name = "headless-test",
    srcs = ["BeaconSuite.scala"],
    env = _HEADLESS_ENV,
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
