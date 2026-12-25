load("@rules_java//java/common:java_info.bzl", "JavaInfo")

def _scala_native_transition_impl(settings, attr):
    return {"//command_line_option:platforms": ["//bazel/platforms:scala_native_x86"]}

_scala_native_transition = transition(
    implementation = _scala_native_transition_impl,
    inputs = [],
    outputs = ["//command_line_option:platforms"],
)

def _scala_native_ios_transition_impl(settings, attr):
    return {
        # Compiling Scala needs a Java runtime for the target platform, and there is none for iOS.
        # It is only added here: registered in MODULE.bazel, every game would have it.
        "//command_line_option:extra_toolchains": [str(Label("//bazel/platforms:ios_java_runtime_toolchain"))] + settings["//command_line_option:extra_toolchains"],
        "//command_line_option:platforms": [str(Label("//bazel/platforms:scala_native_ios_arm64"))],
    }

_scala_native_ios_transition = transition(
    implementation = _scala_native_ios_transition_impl,
    inputs = ["//command_line_option:extra_toolchains"],
    outputs = [
        "//command_line_option:extra_toolchains",
        "//command_line_option:platforms",
    ],
)

def _collect_unique_jars(deps):
    transitive_jars = []
    for dep in deps:
        if JavaInfo in dep:
            transitive_jars.extend(dep[JavaInfo].transitive_runtime_jars.to_list())
        transitive_jars.extend(dep.files.to_list())

    seen = {}
    unique_jars = []
    for jar in transitive_jars:
        if jar.path not in seen:
            seen[jar.path] = True
            unique_jars.append(jar)
    return unique_jars

def _add_linker_args(args, classpath, build_target, main_class, workdir, output, clang, clang_pp, target_triple, mode, gc, linkopts):
    args.add(classpath)
    args.add(build_target)
    args.add(main_class)
    args.add(workdir)
    args.add(output)
    args.add(clang)
    args.add(clang_pp)
    args.add(target_triple)
    args.add(mode)
    args.add(gc)
    args.add_all(linkopts)

def _scala_native_binary_impl(ctx):
    unique_jars = _collect_unique_jars(ctx.attr.deps)
    native_output = ctx.actions.declare_file(ctx.attr.name + ".bin")
    wrapper = ctx.actions.declare_file(ctx.attr.name)
    data_files = ctx.files.data
    workdir = ctx.actions.declare_directory(ctx.attr.name + "_native_work")
    classpath = ":".join([jar.path for jar in unique_jars])

    args = ctx.actions.args()
    _add_linker_args(
        args,
        classpath,
        "application",
        ctx.attr.main_class,
        workdir.path,
        native_output.path,
        "/usr/bin/clang",
        "/usr/bin/clang++",
        "",
        ctx.attr.mode,
        ctx.attr.gc,
        ctx.attr.linkopts,
    )

    ctx.actions.run(
        inputs = unique_jars,
        tools = [ctx.executable.linker],
        outputs = [native_output, workdir],
        executable = ctx.executable.linker,
        arguments = [args],
        # clang finds the system linker through PATH.
        use_default_shell_env = True,
        mnemonic = "ScalaNativeLink",
        progress_message = "Linking Scala Native binary %s" % ctx.label,
    )

    script = """#!/usr/bin/env bash
set -euo pipefail
self="$0"
runfiles_dir="${RUNFILES_DIR:-${self}.runfiles}"
# The script changes directory below, so a relative path must be resolved first.
if [[ "${runfiles_dir}" != /* ]]; then
  runfiles_dir="${PWD}/${runfiles_dir}"
fi
workspace="_main"
if [[ ! -d "${runfiles_dir}/${workspace}" ]]; then
  workspace="%s"
fi
if [[ ! -d "${runfiles_dir}/${workspace}" ]]; then
  echo "Could not find Bazel runfiles workspace under ${runfiles_dir}" >&2
  exit 1
fi
cd "${runfiles_dir}/${workspace}"
exec "${runfiles_dir}/${workspace}/%s" "$@"
""" % (ctx.workspace_name, native_output.short_path)
    ctx.actions.write(output = wrapper, content = script, is_executable = True)

    runfiles = ctx.runfiles(files = [native_output] + data_files)
    return [DefaultInfo(files = depset([wrapper, native_output]), executable = wrapper, runfiles = runfiles)]

def _scala_native_ios_static_library_impl(ctx):
    unique_jars = _collect_unique_jars(ctx.attr.deps)
    output = ctx.actions.declare_file(ctx.attr.name + ".a")
    workdir = ctx.actions.declare_directory(ctx.attr.name + "_native_work")
    classpath = ":".join([jar.path for jar in unique_jars])
    target_triple = "arm64-apple-ios%s" % ctx.attr.minimum_ios_version
    if ctx.attr.sdk == "iphonesimulator":
        target_triple += "-simulator"

    args = ctx.actions.args()
    _add_linker_args(
        args,
        classpath,
        "library-static",
        "",
        workdir.path,
        output.path,
        ctx.executable._clang.path,
        ctx.executable._clang_pp.path,
        target_triple,
        ctx.attr.mode,
        ctx.attr.gc,
        ctx.attr.linkopts,
    )

    ctx.actions.run(
        inputs = unique_jars,
        tools = [ctx.executable.linker, ctx.executable._clang, ctx.executable._clang_pp],
        outputs = [output, workdir],
        executable = ctx.executable.linker,
        arguments = [args],
        env = {
            "PATH": "/usr/bin:/bin",
            "SGL_IOS_MINIMUM_VERSION": ctx.attr.minimum_ios_version,
            "SGL_IOS_SDK": ctx.attr.sdk,
        },
        execution_requirements = {"requires-darwin": "1"},
        mnemonic = "ScalaNativeLibraryLink",
        progress_message = "Linking Scala Native static library %s" % ctx.label,
    )
    return [DefaultInfo(files = depset([output]))]

_scala_native_ios_static_library = rule(
    implementation = _scala_native_ios_static_library_impl,
    attrs = {
        "deps": attr.label_list(providers = [JavaInfo], cfg = _scala_native_ios_transition),
        "sdk": attr.string(
            mandatory = True,
            values = ["iphoneos", "iphonesimulator"],
            doc = "The Xcode SDK used for the archive.",
        ),
        "minimum_ios_version": attr.string(
            default = "15.0",
            doc = "The minimum iOS version encoded in the target triple.",
        ),
        "gc": attr.string(
            default = "immix",
            values = ["immix", "commix", "none"],
            doc = "The garbage collector linked into the static library. With none, memory is never freed.",
        ),
        "mode": attr.string(
            default = "debug",
            values = ["debug", "release-fast", "release-size", "release-full"],
            doc = "The Scala Native optimization mode.",
        ),
        "linkopts": attr.string_list(),
        "linker": attr.label(default = Label("//bazel/scalanative:linker"), executable = True, cfg = "exec"),
        "_clang": attr.label(default = Label("//bazel/scalanative:xcrun-ios-clang"), executable = True, cfg = "exec"),
        "_clang_pp": attr.label(default = Label("//bazel/scalanative:xcrun-ios-clangxx"), executable = True, cfg = "exec"),
    },
)

def scala_native_ios_static_library(name, target_compatible_with = [], **kwargs):
    """Links a Scala Native archive for an iOS SDK on a macOS executor."""
    _scala_native_ios_static_library(
        name = name,
        # A Label, so that it resolves in SGL's module and not in the module of the caller.
        target_compatible_with = target_compatible_with + [Label("@platforms//os:macos")],
        **kwargs
    )

scala_native_binary = rule(
    implementation = _scala_native_binary_impl,
    attrs = {
        "deps": attr.label_list(providers = [JavaInfo], cfg = _scala_native_transition),
        "main_class": attr.string(mandatory = True),
        "linkopts": attr.string_list(default = ["-lSDL2", "-lSDL2_image", "-lGL", "-lGLESv2"]),
        "data": attr.label_list(allow_files = True),
        "gc": attr.string(
            default = "immix",
            values = ["immix", "commix", "none"],
            doc = "The garbage collector of the app. With none, memory is never freed.",
        ),
        "mode": attr.string(
            default = "debug",
            values = ["debug", "release-fast", "release-size", "release-full"],
            doc = "The Scala Native optimization mode.",
        ),
        "linker": attr.label(default = Label("//bazel/scalanative:linker"), executable = True, cfg = "exec"),
    },
    executable = True,
)
