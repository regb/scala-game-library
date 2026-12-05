load("@rules_scala//scala:scala.bzl", "scala_binary")
load("//bazel:scala_opts.bzl", "SGL_SCALACOPTS")
load(":save.bzl", "save_substitutions")

def _absolute_scala_type(type_name):
    return type_name if type_name.startswith("_root_.") else "_root_." + type_name

def _desktop_lwjgl_main_impl(ctx):
    extra_mixins = "" if not ctx.attr.extra_mixins else "\n  with " + "\n  with ".join([_absolute_scala_type(m) for m in ctx.attr.extra_mixins])

    substitutions = {
        "{{PACKAGE}}": ctx.attr.package,
        "{{MAIN_CLASS}}": ctx.attr.main_class,
        "{{CORE_ABSTRACT_CLASS}}": _absolute_scala_type(ctx.attr.core_abstract_class),
        "{{EXTRA_MIXINS}}": extra_mixins,
        "{{FRAME_WIDTH}}": str(ctx.attr.frame_width),
        "{{FRAME_HEIGHT}}": str(ctx.attr.frame_height),
        "{{WINDOW_TITLE}}": ctx.attr.window_title,
        "{{TARGET_FPS}}": "Some({})".format(ctx.attr.target_fps) if ctx.attr.target_fps > 0 else "None",
        "{{RESIZABLE}}": "true" if ctx.attr.resizable else "false",
    }
    substitutions.update(save_substitutions(ctx.attr.file_save, ctx.attr.save_component))

    output = ctx.actions.declare_file(ctx.attr.name + ".scala")
    ctx.actions.expand_template(
        template = ctx.file._template,
        output = output,
        substitutions = substitutions,
    )

    return [DefaultInfo(files = depset([output]))]

desktop_lwjgl_main = rule(
    implementation = _desktop_lwjgl_main_impl,
    attrs = {
        "_template": attr.label(
            default = ":DesktopLwjglMain.scala.template",
            allow_single_file = True,
        ),
        "package": attr.string(
            mandatory = True,
            doc = "The base package for the game",
        ),
        "main_class": attr.string(
            mandatory = True,
            doc = "The name for the main class",
        ),
        "core_abstract_class": attr.string(
            mandatory = True,
            doc = "The fully qualified path to the core shared code",
        ),
        "frame_width": attr.int(
            mandatory = False,
            default = 800,
            doc = "The width of the frame that will be created on the system, in pixels.",
        ),
        "frame_height": attr.int(
            mandatory = False,
            default = 600,
            doc = "The height of the frame that will be created on the system, in pixels.",
        ),
        "window_title": attr.string(
            mandatory = False,
            default = "SGL LWJGL App",
            doc = "The title for the GLFW window.",
        ),
        "target_fps": attr.int(
            mandatory = False,
            default = 60,
            doc = "Target FPS. Use 0 for uncapped/requested by backend.",
        ),
        "resizable": attr.bool(
            mandatory = False,
            default = False,
            doc = "Whether the player can resize the window. The game is told of it through resize.",
        ),
        "file_save": attr.string(
            mandatory = False,
            default = "",
            doc = "A file for the game to save in. A relative name is in the user's data folder, in a folder named after the file, such as ~/.local/share/mygame/mygame.save on Linux. A game that needs a SaveComponent has to have this or save_component set.",
        ),
        "save_component": attr.string(
            mandatory = False,
            default = "",
            doc = "A SaveComponent to mix into the generated app instead, such as MemorySaveComponent, which forgets everything when the game stops.",
        ),
        "extra_mixins": attr.string_list(
            mandatory = False,
            default = [],
            doc = "Additional Scala traits to mix into the generated desktop app object.",
        ),
    },
    doc = "Generate a Main entrypoint for the Desktop LWJGL backend of SGL",
)

def sgl_desktop_lwjgl_app(
        name,
        deps,
        package,
        main_class,
        core_abstract_class,
        data = [],
        frame_width = 800,
        frame_height = 600,
        window_title = "SGL LWJGL App",
        target_fps = 60,
        file_save = "",
        save_component = "",
        resizable = False,
        extra_mixins = []):
    full_deps = deps + [
        Label("//core:sgl-core"),
        Label("//backends/desktop-jvm-shared:desktop-jvm-shared"),
        Label("//backends/desktop-shared:desktop-shared"),
        Label("//backends/desktop-lwjgl:sgl-desktop-lwjgl"),
    ]

    desktop_lwjgl_main(
        name = name + "_Main",
        package = package,
        main_class = main_class,
        core_abstract_class = core_abstract_class,
        frame_width = frame_width,
        frame_height = frame_height,
        window_title = window_title,
        target_fps = target_fps,
        file_save = file_save,
        save_component = save_component,
        resizable = resizable,
        extra_mixins = extra_mixins,
    )

    scala_binary(
        name = name,
        srcs = [":" + name + "_Main"],
        deps = full_deps,
        data = data,
        jvm_flags = select({
            "@platforms//os:macos": ["-XstartOnFirstThread"],
            "//conditions:default": [],
        }),
        scalacopts = SGL_SCALACOPTS,
        main_class = package + ".desktop." + main_class,
    )
