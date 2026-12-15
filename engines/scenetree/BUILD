load("@rules_scala//scala:scala.bzl", "scala_test")
load("//bazel:cross.bzl", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel:scalajs.bzl", "scalajs_link")
load("//bazel:scalanative.bzl", "scala_native_binary")

# Where code is defined (SourceLocation), recorded at compile time by a
# macro. A library of its own because the engine uses the macro for its
# built-in types, and Scala 3 runs a macro only from a compiled library.
scala_library(
    name = "sgl-scenetree-source",
    srcs = glob(["src/source/scala/**/*.scala"]),
    build_ijar = False,
    visibility = ["//visibility:public"],
)

# A Godot-like engine: a tree of nodes, scenes as data, signals. Depends on
# core only, and is cross-built for the JVM, Scala.js and Scala Native.
scala_library(
    name = "sgl-scenetree",
    srcs = glob(["src/main/scala/**/*.scala"]),
    # The NodeType.derived macro runs in the compiler of the targets that use
    # it, which needs the code of the library, not an interface jar.
    build_ijar = False,
    visibility = ["//visibility:public"],
    # The renderer's handles and interfaces (Painter2D, Render2D, Color) are
    # plain values: a tree without a renderer, headless, never touches GL.
    # Only SceneTreeApp creates the OpenGL renderer.
    exports = [
        ":sgl-scenetree-source",
        "//engines/render:sgl-render",
    ],
    deps = [
        ":sgl-scenetree-source",
        "//core:sgl-core",
        "//engines/render:sgl-render",
    ],
)

# Node classes that go through the NodeType.derived macro. They are a library
# of their own, cross-built like the engine, so that building it with
# --platforms=//bazel/platforms:scala_js or :scala_native_x86 proves the code
# the macro generates on those platforms.
scala_library(
    name = "sgl-scenetree-testnodes",
    testonly = True,
    srcs = glob(["src/test/scala/sgl/engine/scenetree/testnodes/*.scala"]),
    deps = [
        ":sgl-scenetree",
        "//core:sgl-core",
    ],
)

scala_test(
    name = "sgl-scenetree-tests",
    srcs = glob(
        ["src/test/scala/**/*.scala"],
        exclude = [
            "src/test/scala/sgl/engine/scenetree/gl/*.scala",
            "src/test/scala/sgl/engine/scenetree/smoke/*.scala",
            "src/test/scala/sgl/engine/scenetree/testnodes/*.scala",
        ],
    ),
    # SourceLocationSuite reads the sources to find the lines it expects.
    data = glob([
        "src/main/scala/sgl/engine/scenetree/*.scala",
        "src/test/scala/sgl/engine/scenetree/*.scala",
        "src/test/scala/sgl/engine/scenetree/testnodes/*.scala",
    ]),
    scalacopts = SGL_SCALACOPTS,
    deps = [
        ":sgl-scenetree",
        ":sgl-scenetree-testnodes",
        "//core:sgl-core",
        "//engines/render:sgl-render",
        "@maven//:org_scalatest_scalatest_3",
    ],
)

# Trees drawn with a real OpenGL context, in software, without a display.
scala_test(
    name = "sgl-scenetree-gl-tests",
    srcs = glob(["src/test/scala/sgl/engine/scenetree/gl/*.scala"]),
    env = {
        "DISPLAY": "",
        "EGL_PLATFORM": "surfaceless",
        "LIBGL_ALWAYS_SOFTWARE": "1",
        "WAYLAND_DISPLAY": "",
    },
    scalacopts = SGL_SCALACOPTS,
    target_compatible_with = ["@platforms//os:linux"],
    deps = [
        ":sgl-scenetree",
        ":sgl-scenetree-testnodes",
        "//backends/desktop-jvm-shared",
        "//backends/headless-opengl:sgl-headless-opengl",
        "//backends/lwjgl-shared:sgl-lwjgl-shared",
        "//core:sgl-core",
        "//engines/render:sgl-render",
        "@maven//:org_scalatest_scalatest_3",
    ],
)

# A program that runs the engine end to end, linked for Scala.js and Scala
# Native where the unit tests do not run:
#   bazel build //engines/scenetree:sgl-scenetree-smoke-js && node bazel-bin/engines/scenetree/scenetree-smoke.mjs
#   bazel run //engines/scenetree:sgl-scenetree-smoke-native
scala_library(
    name = "sgl-scenetree-smoke",
    testonly = True,
    srcs = glob(["src/test/scala/sgl/engine/scenetree/smoke/*.scala"]),
    deps = [
        ":sgl-scenetree",
        ":sgl-scenetree-testnodes",
        "//core:sgl-core",
    ],
)

scalajs_link(
    name = "sgl-scenetree-smoke-js",
    testonly = True,
    linker = "//bazel/scalajs:linker",
    main_class = "sgl.engine.scenetree.smoke.CrossSmoke",
    main_method = "run",
    output_name = "scenetree-smoke.mjs",
    # The Scala 3 library for Scala.js (enums, Mirror). The cross macro does
    # not add it; HTML5 apps get it through scalajs-dom.
    scala_libs = [
        ":sgl-scenetree-smoke",
        "@maven//:org_scala_lang_scala3_library_sjs1_3",
    ],
)

scala_native_binary(
    name = "sgl-scenetree-smoke-native",
    testonly = True,
    linkopts = [],
    main_class = "sgl.engine.scenetree.smoke.CrossSmoke",
    deps = [":sgl-scenetree-smoke"],
)
