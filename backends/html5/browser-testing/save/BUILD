load("//backends/html5/browser-testing:defs.bzl", "html5_browser_test")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load("//bazel/sgl:defs.bzl", "sgl_core_library", "sgl_html5_app")

sgl_core_library(
    name = "core",
    srcs = ["SaveProbe.scala"],
    package = "sgl.html5.testing.save.core",
    deps = [],
)

[sgl_html5_app(
    name = storage.lower(),
    canvas_height = 200,
    canvas_width = 300,
    core_abstract_class = "sgl.html5.testing.save.core.SaveProbe",
    html_output_name = "index.html",
    html_template = "page.html",
    main_class = "Probe",
    output_name = storage.lower() + ".js",
    package = "sgl.html5.testing.save." + storage.lower(),
    save_component = storage + "StorageSaveComponent",
    use_screen2d = False,
    deps = [":core"],
) for storage in [
    "Local",
    "Session",
]]

html5_browser_test(
    name = "save-test",
    size = "medium",
    srcs = ["SaveTest.scala"],
    scalacopts = SGL_SCALACOPTS,
    sites = [
        ":local_site",
        ":session_site",
    ],
    target_compatible_with = [
        "@platforms//cpu:x86_64",
        "@platforms//os:linux",
    ],
)
