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

def _add_linker_args(args, classpath, build_target, main_class, workdir, output, clang, clang_pp, target_triple, mode, gc, objects, linkopts):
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
    args.add(":".join([src.path for src in objects]))
    args.add_all(linkopts)

def compile_native_srcs(ctx, clang, copts, tools = [], **kwargs):
    """Compiles the C and Objective-C files of a rule, and returns their object files."""
    headers = [src for src in ctx.files.native_srcs if src.extension == "h"]
    objects = []
    for src in ctx.files.native_srcs:
        if src.extension == "h":
            continue

        # By its path, as files in different folders can have the same name.
        path = src.short_path.replace("../", "external/")
        output = ctx.actions.declare_file("%s_native_srcs/%s.o" % (ctx.attr.name, path))
        args = ctx.actions.args()
        args.add_all(copts)
        args.add_all(ctx.attr.native_copts)
        args.add("-c", src)
        args.add("-o", output)
        ctx.actions.run(
            inputs = [src] + headers,
            tools = tools,
            outputs = [output],
            executable = clang,
            arguments = [args],
            mnemonic = "ScalaNativeCompileSrc",
            progress_message = "Compiling %s for %s" % (src.short_path, ctx.label),
            **kwargs
        )
        objects.append(output)
    return objects

def _scala_native_binary_impl(ctx):
    unique_jars = _collect_unique_jars(ctx.attr.deps)
    objects = compile_native_srcs(
        ctx,
        ctx.attr.clang,
        ["-O0", "-g"] if ctx.attr.mode == "debug" else ["-O2"],
        use_default_shell_env = True,
    )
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
        ctx.attr.clang,
        ctx.attr.clang_pp,
        "",
        ctx.attr.mode,
        ctx.attr.gc,
        objects,
        ctx.attr.linkopts,
    )

    ctx.actions.run(
        inputs = unique_jars + objects,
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

def xcrun_wrapper(ctx, compiler):
    """Writes a script that runs a compiler of Xcode for the SDK of the rule, as Scala Native takes the path of one executable."""
    wrapper = ctx.actions.declare_file("%s_xcrun/%s" % (ctx.attr.name, compiler))
    ctx.actions.write(
        output = wrapper,
        content = """#!/bin/bash
set -euo pipefail
arguments=()
for argument in "$@"; do
  # Scala Native 0.5.12 marks the build of a static library with this option, that clang does not know.
  [[ "$argument" == --emit-static-lib ]] || arguments+=("$argument")
done
exec /usr/bin/xcrun --sdk %s %s "${arguments[@]}"
""" % (ctx.attr.sdk, compiler),
        is_executable = True,
    )
    return wrapper

def ios_target_triple(ctx):
    """The target of clang for the SDK of the rule."""
    simulator = "-simulator" if ctx.attr.sdk == "iphonesimulator" else ""
    return "arm64-apple-ios" + ctx.attr.minimum_ios_version + simulator

def _scala_native_ios_static_library_impl(ctx):
    unique_jars = _collect_unique_jars(ctx.attr.deps)
    output = ctx.actions.declare_file(ctx.attr.name + ".a")
    workdir = ctx.actions.declare_directory(ctx.attr.name + "_native_work")
    classpath = ":".join([jar.path for jar in unique_jars])
    clang = xcrun_wrapper(ctx, "clang")
    clang_pp = xcrun_wrapper(ctx, "clang++")
    target_triple = ios_target_triple(ctx)

    args = ctx.actions.args()
    _add_linker_args(
        args,
        classpath,
        "library-static",
        "",
        workdir.path,
        output.path,
        clang.path,
        clang_pp.path,
        target_triple,
        ctx.attr.mode,
        ctx.attr.gc,
        [],
        [],
    )

    ctx.actions.run(
        inputs = unique_jars,
        tools = [ctx.executable.linker, clang, clang_pp],
        outputs = [output, workdir],
        executable = ctx.executable.linker,
        arguments = [args],
        env = {"PATH": "/usr/bin:/bin"},
        execution_requirements = {"requires-darwin": "1"},
        mnemonic = "ScalaNativeLibraryLink",
        progress_message = "Linking Scala Native iOS static library %s" % ctx.label,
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
        "linker": attr.label(default = Label("//bazel/scalanative:linker"), executable = True, cfg = "exec"),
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

_SCALA_NATIVE_BINARY_ATTRS = {
    "deps": attr.label_list(providers = [JavaInfo], cfg = _scala_native_transition),
    "main_class": attr.string(mandatory = True),
    "linkopts": attr.string_list(default = ["-lSDL2", "-lSDL2_image", "-lGL", "-lGLESv2"]),
    "native_srcs": attr.label_list(
        allow_files = [".c", ".h", ".m"],
        doc = "C and Objective-C files to compile and link with the app, and their headers.",
    ),
    "native_copts": attr.string_list(doc = "Options of clang for native_srcs."),
    "clang": attr.string(
        default = "/usr/bin/clang",
        doc = "The path of the clang that compiles the app and native_srcs.",
    ),
    "clang_pp": attr.string(
        default = "/usr/bin/clang++",
        doc = "The path of the clang++ that compiles the C++ of Scala Native, and links.",
    ),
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
}

scala_native_binary = rule(
    implementation = _scala_native_binary_impl,
    attrs = _SCALA_NATIVE_BINARY_ATTRS,
    executable = True,
)

scala_native_test = rule(
    implementation = _scala_native_binary_impl,
    attrs = _SCALA_NATIVE_BINARY_ATTRS,
    doc = "A test that is a Scala Native program, which fails when it does not exit with 0.",
    test = True,
)
