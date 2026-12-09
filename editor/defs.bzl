"""The editor of a game made with the node engine, built per project."""

load("@rules_java//java/common:java_info.bzl", "JavaInfo")
load("@rules_scala//scala:scala.bzl", "scala_binary", "scala_library")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")

# What the editor binary is made of, without the game.
_EDITOR_DEPS = [
    Label("//backends/desktop-jvm-shared:desktop-jvm-shared"),
    Label("//backends/desktop-lwjgl:sgl-desktop-lwjgl"),
    Label("//backends/desktop-shared:desktop-shared"),
    Label("//core:sgl-core"),
    Label("//editor:sgl-editor"),
    Label("//engines/scenetree:sgl-scenetree"),
    # The close callback of the window, in the generated main.
    Label("@maven//:org_lwjgl_lwjgl"),
    Label("@maven//:org_lwjgl_lwjgl_glfw"),
]

def _absolute_scala_type(type_name):
    return type_name if type_name.startswith("_root_.") else "_root_." + type_name

def _manifest_of(code):
    manifests = [f for f in code[DefaultInfo].files.to_list() if f.extension == "json"]
    if len(manifests) != 1:
        fail("%s is not a sgl_editor_code target: it has no manifest" % code.label)
    return manifests[0]

def _editor_main_impl(ctx):
    extra_mixins = "" if not ctx.attr.extra_mixins else "\n  with " + "\n  with ".join([_absolute_scala_type(m) for m in ctx.attr.extra_mixins])
    output = ctx.actions.declare_file(ctx.attr.name + ".scala")
    ctx.actions.expand_template(
        template = ctx.file._template,
        output = output,
        substitutions = {
            "{{ASSET_DIRECTORY}}": ctx.attr.asset_directory,
            "{{CODE_MANIFEST}}": _manifest_of(ctx.attr.code).short_path,
            "{{EXTRA_MIXINS}}": extra_mixins,
            "{{FRAME_HEIGHT}}": str(ctx.attr.frame_height),
            "{{FRAME_WIDTH}}": str(ctx.attr.frame_width),
            "{{MAIN_CLASS}}": ctx.attr.main_class,
            "{{PACKAGE}}": ctx.attr.package,
            "{{WINDOW_TITLE}}": ctx.attr.window_title,
        },
    )
    return [DefaultInfo(files = depset([output]))]

editor_main = rule(
    implementation = _editor_main_impl,
    attrs = {
        "asset_directory": attr.string(
            mandatory = True,
            doc = "The asset folder of the game, relative to the workspace: the editor reads and writes scenes there.",
        ),
        "code": attr.label(
            mandatory = True,
            doc = "The game's code, a sgl_editor_code target: its manifest is named in the main.",
        ),
        "extra_mixins": attr.string_list(
            default = [],
            doc = "More traits to mix in. Not from the game's code, which the editor loads on its own.",
        ),
        "frame_height": attr.int(default = 900),
        "frame_width": attr.int(default = 1600),
        "main_class": attr.string(mandatory = True),
        "package": attr.string(mandatory = True),
        "window_title": attr.string(default = "SGL Editor"),
        "_template": attr.label(
            default = "//editor:EditorMain.scala.template",
            allow_single_file = True,
        ),
    },
    doc = "Generates the main of a game's editor: LwjglApp with EditorApp, without the game's code.",
)

def _runtime_jars(targets):
    return depset(transitive = [t[JavaInfo].transitive_runtime_jars for t in targets if JavaInfo in t])

def _editor_code_impl(ctx):
    have = {f.path: True for f in _runtime_jars(ctx.attr.editor).to_list()}
    jars = [f for f in _runtime_jars(ctx.attr.deps).to_list() if f.path not in have]
    label = ctx.label
    target = "//%s:%s" % (label.package, label.name) if not label.workspace_name else str(label)
    manifest = ctx.actions.declare_file(ctx.attr.name + ".json")
    ctx.actions.write(manifest, json.encode_indent({
        "assets_bridge": ctx.attr.assets_bridge,
        "jars": [{"path": f.path, "short": f.short_path} for f in jars],
        "labels": [target],
        "project": ctx.attr.project,
        "self": manifest.path,
        "self_short": manifest.short_path,
    }) + "\n")
    return [DefaultInfo(
        files = depset([manifest] + jars),
        runfiles = ctx.runfiles(files = [manifest] + jars),
    )]

sgl_editor_code = rule(
    implementation = _editor_code_impl,
    attrs = {
        "assets_bridge": attr.string(
            default = "",
            doc = "A class of the game's code that is its generated assets provider, made by sgl_editor; empty for none.",
        ),
        "deps": attr.label_list(
            providers = [JavaInfo],
            doc = "The game's code.",
        ),
        "editor": attr.label_list(
            providers = [JavaInfo],
            doc = "What the editor binary has: the jars of these are not the game's, and are not loaded again.",
        ),
        "project": attr.string(
            mandatory = True,
            doc = "The fully qualified name of the game's SceneTreeProject object.",
        ),
    },
    doc = """The game's code as the editor loads it: a JSON manifest that lists the
    runtime jars of `deps` that `editor` does not have, the project, and this
    target, which the editor builds to make them again. The jars are in the
    runfiles and are built with this target.""",
)

def _editor_assets_bridge_impl(ctx):
    output = ctx.actions.declare_file(ctx.attr.name + ".scala")
    ctx.actions.write(output, """package {package}

/** The game's generated assets provider as an object the editor can make by
  * name from the game's code, which it does not mix in: the drawables of
  * `sgl_drawable_assets` are known by it alone. Generated by sgl_editor.
  */
final class EditorAssetsBridge extends _root_.sgl.DesktopSystemProvider with {provider}
""".format(package = ctx.attr.package, provider = _absolute_scala_type(ctx.attr.provider)))
    return [DefaultInfo(files = depset([output]))]

_editor_assets_bridge = rule(
    implementation = _editor_assets_bridge_impl,
    attrs = {
        "package": attr.string(mandatory = True),
        "provider": attr.string(mandatory = True),
    },
)

def sgl_editor(
        name,
        project = None,
        deps = [],
        core_abstract_class = None,
        assets = "assets",
        asset_groups = [],
        assets_provider = None,
        data = [],
        extra_mixins = [],
        package = None,
        main_class = "EditorMain",
        frame_width = 1600,
        frame_height = 900,
        window_title = None):
    """The editor of a game made of scene files, Godot's editor for SGL.

    `bazel run //mygame:editor` starts it on the asset folder of the game in
    the source tree, where it saves scenes.

    The game's code is not linked into the editor. The editor finds the
    game's `SceneTreeProject` by name in the game's jars, loaded in a class
    loader of their own; its Build button (or `bazel build //mygame:editor_code`
    from a terminal) builds them again, and the editor loads the new ones
    without restarting, as Godot does with the assembly of a C# project.

        sgl_editor(
            name = "editor",
            project = "game.core.MyProject",
            asset_groups = [":scenes", ":images", ":audio"],
            assets_provider = "game.core.GeneratedAssetsProvider",
            deps = [":core"],
        )

    Makes `name`, the binary; `name_code`, the game's code as the editor
    loads it; `name_assets`, the game's assets on the editor's class path
    (the audio backend finds them there); and with `assets_provider`,
    `name_assets_bridge`.

    Args:
      name: the name of the binary.
      project: the game's SceneTreeProject object, fully qualified.
      deps: the game's code. Never on the editor's class path.
      assets: the asset folder, relative to this package.
      asset_groups: the packaged assets (sgl_*_assets), which give the editor
        textures and sounds: changing them needs a restart of the editor.
      assets_provider: the game's GeneratedAssetsProvider (made by
        sgl_core_library), for drawables of sgl_drawable_assets; raw images,
        scenes and sounds do not need it.
      data: more files for the runfiles.
      extra_mixins: traits mixed into the editor's main, not from the game.
      package: the package of the generated main; one under sgl.editor.generated by default.
      main_class: the name of the generated main object.
      frame_width: the width of the window at start.
      frame_height: the height of the window at start.
      window_title: the title of the window.
      core_abstract_class: no longer taken: the editor does not mix the game's
        app trait in any more. Give `project` instead.
    """
    if core_abstract_class:
        fail(("sgl_editor no longer takes core_abstract_class (%s): the editor loads the game's code on its own. " +
              "Describe the game in an object that extends sgl.engine.scenetree.SceneTreeProject (node types, " +
              "main scene, stretch, input), return it from the app trait's `project`, and give its fully " +
              "qualified name as `project`. A GeneratedAssetsProvider in extra_mixins goes to " +
              "`assets_provider`, the asset groups in data to `asset_groups`.") % core_abstract_class)
    if not project:
        fail("sgl_editor needs `project`: the fully qualified name of the game's SceneTreeProject object")
    if not deps:
        fail("sgl_editor needs `deps`: the game's code, which holds `project`")
    pkg = package or ("sgl.editor.generated." + native.package_name().replace("/", "_").replace("-", "_"))
    asset_directory = native.package_name() + "/" + assets if native.package_name() else assets

    code_deps = list(deps)
    bridge = ""
    if assets_provider:
        _editor_assets_bridge(
            name = name + "_assets_bridge_src",
            package = pkg + ".bridge",
            provider = assets_provider,
        )
        scala_library(
            name = name + "_assets_bridge",
            srcs = [":" + name + "_assets_bridge_src"],
            scalacopts = SGL_SCALACOPTS,
            deps = deps + [
                Label("//backends/desktop-jvm-shared:desktop-jvm-shared"),
                Label("//core:sgl-core"),
            ],
        )
        code_deps.append(":" + name + "_assets_bridge")
        bridge = pkg + ".bridge.EditorAssetsBridge"

    editor_deps = list(_EDITOR_DEPS)
    if asset_groups:
        scala_library(
            name = name + "_assets",
            resources = asset_groups,
            resource_strip_prefix = asset_directory,
        )
        editor_deps.append(":" + name + "_assets")

    sgl_editor_code(
        name = name + "_code",
        assets_bridge = bridge,
        editor = editor_deps,
        project = project,
        deps = code_deps,
    )
    editor_main(
        name = name + "_Main",
        asset_directory = asset_directory,
        code = ":" + name + "_code",
        extra_mixins = extra_mixins,
        frame_height = frame_height,
        frame_width = frame_width,
        main_class = main_class,
        package = pkg,
        window_title = window_title or ("SGL Editor - " + native.package_name()),
    )
    scala_binary(
        name = name,
        srcs = [":" + name + "_Main"],
        data = data + [":" + name + "_code"],
        main_class = pkg + "." + main_class,
        scalacopts = SGL_SCALACOPTS,
        deps = editor_deps,
    )
