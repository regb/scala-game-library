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

_SourcesInfo = provider(
    doc = "The source files of the workspace targets of a transitive closure, for the editor's check before Play.",
    fields = {
        "entries": "depset of struct(package, files, jars): per target of the workspace, its package, its source files and its own runtime jars (paths).",
    },
)

def _attr_targets(value):
    if type(value) == "Target":
        return [value]
    if type(value) == "list":
        return [v for v in value if type(v) == "Target"]
    if type(value) == "dict":
        return [k for k in value.keys() if type(k) == "Target"] + [v for v in value.values() if type(v) == "Target"]
    return []

def _editor_sources_aspect_impl(target, ctx):
    transitive = []
    for name in dir(ctx.rule.attr):
        for t in _attr_targets(getattr(ctx.rule.attr, name)):
            if _SourcesInfo in t:
                transitive.append(t[_SourcesInfo].entries)
    direct = []

    # Only the workspace's own targets: an external repository changes with
    # MODULE.bazel, which the editor looks at anyway.
    if not target.label.workspace_name:
        files = {}
        for name in dir(ctx.rule.files):
            for f in getattr(ctx.rule.files, name):
                if f.is_source and not f.path.startswith("external/") and not f.path.startswith("../"):
                    files[f.path] = True
        jars = [j.path for j in target[JavaInfo].runtime_output_jars] if JavaInfo in target else []
        direct.append(struct(package = target.label.package, files = tuple(sorted(files.keys())), jars = tuple(jars)))
    return [_SourcesInfo(entries = depset(direct, transitive = transitive))]

_editor_sources_aspect = aspect(
    implementation = _editor_sources_aspect_impl,
    attr_aspects = ["*"],
    doc = "Collects the source files and packages of the workspace targets of the game's code.",
)

def _under(path, folders):
    for d in folders:
        if path == d or path.startswith(d + "/"):
            return True
    return False

def _editor_code_impl(ctx):
    have = {f.path: True for f in _runtime_jars(ctx.attr.editor).to_list()}
    jars = [f for f in _runtime_jars(ctx.attr.deps).to_list() if f.path not in have]
    game_jars = {f.path: True for f in jars}
    label = ctx.label
    target = "//%s:%s" % (label.package, label.name) if not label.workspace_name else str(label)
    excluded = [d.rstrip("/") for d in ctx.attr.unwatched if d.rstrip("/")]
    entries = depset(transitive = [d[_SourcesInfo].entries for d in ctx.attr.deps]).to_list()
    sources = {}
    game_sources = {}
    packages = {}
    for e in entries:
        packages[e.package] = True
        game = len([j for j in e.jars if j in game_jars]) > 0
        for f in e.files:
            if not _under(f, excluded):
                sources[f] = True
                if game:
                    game_sources[f] = True
    manifest = ctx.actions.declare_file(ctx.attr.name + ".json")
    ctx.actions.write(manifest, json.encode_indent({
        "assets_bridge": ctx.attr.assets_bridge,
        # What the jars were built with: a build with other flags writes
        # other files, which the editor does not see.
        "build": {
            "bin_dir": ctx.bin_dir.path,
            "compilation_mode": ctx.var["COMPILATION_MODE"],
        },
        "jars": [{"path": f.path, "short": f.short_path} for f in jars],
        "labels": [target],
        "project": ctx.attr.project,
        "self": manifest.path,
        "self_short": manifest.short_path,
        # What the jars are made from, relative to the workspace: the source
        # files of the workspace targets of `deps` and their packages (with
        # their BUILD files), but those under `unwatched`. Those of the
        # targets whose own jar is one of `jars` are in `game_sources` too.
        "sources": {
            "files": sorted(sources.keys()),
            "game_files": sorted(game_sources.keys()),
            "packages": sorted(packages.keys()),
            "unwatched": excluded,
        },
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
            aspects = [_editor_sources_aspect],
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
        "unwatched": attr.string_list(
            default = [],
            doc = "Folders of the workspace whose files are not sources of the code: the asset folder, whose scenes the editor writes.",
        ),
    },
    doc = """The game's code as the editor loads it: a JSON manifest that lists the
    runtime jars of `deps` that `editor` does not have, the project, this
    target, which the editor builds to make them again, the flags it was
    built with, and the source files of the workspace that they are made
    from. The jars are in the runfiles and are built with this target.""",
)

def _editor_bridge_impl(ctx):
    output = ctx.actions.declare_file(ctx.attr.name + ".scala")
    text = """package {package}

/** Generated by sgl_editor: makes a wrong `project` an error of the build of
  * the editor, not of its start. The editor finds the project by name in the
  * game's jars, where nothing else would check it.
  */
object EditorProjectCheck {{
  val project: _root_.sgl.engine.scenetree.SceneTreeProject =
    {project} // <- sgl_editor(project = "{name}") of {editor}: must be an object of the game's code (deps) that extends sgl.engine.scenetree.SceneTreeProject
}}
""".format(package = ctx.attr.package, project = _absolute_scala_type(ctx.attr.project), name = ctx.attr.project, editor = ctx.attr.editor)
    if ctx.attr.provider:
        text += """
/** The game's generated assets provider as an object the editor can make by
  * name from the game's code, which it does not mix in: the drawables of
  * `sgl_drawable_assets` are known by it alone. Generated by sgl_editor.
  */
final class EditorAssetsBridge extends _root_.sgl.DesktopSystemProvider with {provider}
""".format(provider = _absolute_scala_type(ctx.attr.provider))
    ctx.actions.write(output, text)
    return [DefaultInfo(files = depset([output]))]

_editor_bridge = rule(
    implementation = _editor_bridge_impl,
    attrs = {
        "editor": attr.string(mandatory = True),
        "package": attr.string(mandatory = True),
        "project": attr.string(mandatory = True),
        "provider": attr.string(default = ""),
    },
)

_IDENTIFIER_START = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_$"
_IDENTIFIER_PART = _IDENTIFIER_START + "0123456789"

def _check_qualified_name(what, value):
    """Fails unless `value` is a dotted name of plain Scala identifiers."""
    name = value[len("_root_."):] if value.startswith("_root_.") else value
    for part in name.split("."):
        ok = part != "" and part[0] in _IDENTIFIER_START
        for c in part.elems():
            ok = ok and c in _IDENTIFIER_PART
        if not ok:
            fail("sgl_editor: %s = \"%s\" is not the fully qualified name of a Scala object (pkg.sub.Name): \"%s\"" % (what, value, part))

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
    (the audio backend finds them there); and `name_bridge`, generated code
    of the game's side: a check that `project` is the game's project, which
    makes a wrong name an error of the build, and with `assets_provider`,
    the bridge to it.

    Args:
      name: the name of the binary.
      project: the game's SceneTreeProject object, fully qualified (an
        object, not a class).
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
    _check_qualified_name("project", project)
    if assets_provider:
        _check_qualified_name("assets_provider", assets_provider)
    pkg = package or ("sgl.editor.generated." + native.package_name().replace("/", "_").replace("-", "_"))
    asset_directory = native.package_name() + "/" + assets if native.package_name() else assets

    # Code of the game's side, generated: the check of `project`, and the
    # bridge to the assets provider. It is in the game's jars.
    _editor_bridge(
        name = name + "_bridge_src",
        editor = "//%s:%s" % (native.package_name(), name),
        package = pkg + ".bridge",
        project = project,
        provider = assets_provider or "",
    )
    scala_library(
        name = name + "_bridge",
        srcs = [":" + name + "_bridge_src"],
        scalacopts = SGL_SCALACOPTS,
        deps = deps + [
            Label("//backends/desktop-jvm-shared:desktop-jvm-shared"),
            Label("//core:sgl-core"),
            Label("//engines/scenetree:sgl-scenetree"),
        ],
    )
    code_deps = list(deps) + [":" + name + "_bridge"]
    bridge = pkg + ".bridge.EditorAssetsBridge" if assets_provider else ""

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
        # The editor writes the scenes there; the rest needs a restart.
        unwatched = [asset_directory],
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
