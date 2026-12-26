load("//bazel:cross.bzl", sgl_scala_library = "scala_library")
load("//bazel:scalanative.bzl", "scala_native_binary")
load(":save.bzl", "save_substitutions")

# Loaded by ios.bzl, and by backends/metal for its test.
METAL_NATIVE_COPTS = [
    "-fmodules",
    "-fobjc-arc",
]

METAL_MACOS_LINKOPTS = [
    option
    for framework in [
        "AVFoundation",
        "Accelerate",
        "AppKit",
        "CoreGraphics",
        "CoreText",
        "Foundation",
        "ImageIO",
        "Metal",
        "QuartzCore",
    ]
    for option in ["-framework", framework]
]

def _absolute_scala_type(type_name):
    return type_name if type_name.startswith("_root_.") else "_root_." + type_name

# What the generated mains of macOS and iOS have in common.
METAL_MAIN_ATTRS = {
    "package": attr.string(mandatory = True),
    "main_class": attr.string(mandatory = True),
    "core_abstract_class": attr.string(mandatory = True),
    "target_fps": attr.int(default = 60),
    "file_save": attr.string(default = "", doc = "A file for the game to save in, as in sgl_desktop_native_app."),
    "save_component": attr.string(default = "", doc = "A SaveComponent to mix into the generated app instead, such as MemorySaveComponent, which forgets everything when the game stops."),
    "use_extension_tiled": attr.bool(default = False),
    "use_gameobject": attr.bool(default = False, doc = "Draw a game of the GameObject engine, that extends GameObjectApp."),
    "use_screen2d": attr.bool(default = True),
    "screen_force_ppi": attr.int(default = 0),
    "extra_mixins": attr.string_list(default = [], doc = "Additional Scala traits to mix into the generated app object."),
}

def metal_main_substitutions(ctx):
    """The substitutions of METAL_MAIN_ATTRS in the template of a main."""
    mixins = [_absolute_scala_type(m) for m in ctx.attr.extra_mixins]
    if ctx.attr.use_extension_tiled:
        mixins = [
            "_root_.sgl.tiled.TiledMapRendererComponent",
            "_root_.sgl.tiled.TmxJsonParserComponent",
            "_root_.sgl.util.SimpleJsonProvider",
            "_root_.sgl.util.metrics.NoInstrumentationProvider",
        ] + mixins
    if ctx.attr.use_gameobject:
        mixins = ["_root_.sgl.engine.gameobject.MetalGameObjectApp"] + mixins

    return {
        "{{PACKAGE}}": ctx.attr.package,
        "{{MAIN_CLASS}}": ctx.attr.main_class,
        "{{CORE_ABSTRACT_CLASS}}": _absolute_scala_type(ctx.attr.core_abstract_class),
        "{{TARGET_FPS}}": "Some(%d)" % ctx.attr.target_fps if ctx.attr.target_fps > 0 else "None",
        "{{SCREEN_FORCE_PPI}}": "override val ScreenForcePPI: Option[Float] = Some(%sf)" % ctx.attr.screen_force_ppi if ctx.attr.screen_force_ppi > 0 else "",
        "{{SCREEN2D_MIXIN}}": "with _root_.sgl.Screen2DGameApp" if ctx.attr.use_screen2d else "",
        "{{MIXINS}}": "".join(["\n  with " + mixin for mixin in mixins]),
    } | save_substitutions(ctx.attr.file_save, ctx.attr.save_component)

def metal_app_deps(use_screen2d, use_extension_tiled, use_gameobject):
    """What every game on Metal depends on."""
    deps = [
        Label("//core:sgl-core"),
        Label("//backends/desktop-shared:desktop-shared"),
        Label("//backends/metal:sgl-metal"),
    ]
    if use_screen2d:
        deps.extend([
            Label("//engines:sgl-screen2d"),
            Label("//modules:sgl-scene2d"),
            Label("//modules:sgl-particles"),
        ])
    if use_extension_tiled:
        deps.append(Label("//extensions:sgl-tiled"))
    if use_gameobject:
        deps.extend([
            Label("//backends/metal:sgl-metal-gameobject"),
            Label("//engines:sgl-gameobject"),
        ])
    return deps

def _desktop_metal_main_impl(ctx):
    substitutions = metal_main_substitutions(ctx) | {
        "{{FRAME_WIDTH}}": str(ctx.attr.frame_width),
        "{{FRAME_HEIGHT}}": str(ctx.attr.frame_height),
        "{{WINDOW_TITLE}}": json.encode(ctx.attr.window_title),
        "{{RESIZABLE}}": "true" if ctx.attr.resizable else "false",
        "{{HIGH_DPI}}": "true" if ctx.attr.high_dpi else "false",
        "{{ASSETS_ROOT}}": "override protected val MetalAssetsRoot: String = " + json.encode(ctx.attr.resources_root) if ctx.attr.resources_root else "",
    }
    output = ctx.actions.declare_file(ctx.attr.name + ".scala")
    ctx.actions.expand_template(
        template = ctx.file._template,
        output = output,
        substitutions = substitutions,
    )
    return [DefaultInfo(files = depset([output]))]

desktop_metal_main = rule(
    implementation = _desktop_metal_main_impl,
    attrs = METAL_MAIN_ATTRS | {
        "_template": attr.label(
            default = ":DesktopMetalMain.scala.template",
            allow_single_file = True,
        ),
        "frame_width": attr.int(default = 800),
        "frame_height": attr.int(default = 800),
        "window_title": attr.string(default = "SGL Metal App"),
        "resizable": attr.bool(default = False),
        "high_dpi": attr.bool(default = False, doc = "Give the game every pixel of a Retina display, instead of one for each point."),
        "resources_root": attr.string(default = ""),
    },
    doc = "Generate a Main entrypoint for the Metal backend of SGL on macOS",
)

def sgl_desktop_metal_app(
        name,
        deps,
        package,
        main_class,
        core_abstract_class,
        assets = [],
        assets_strip_prefix = "",
        resources_root = "",
        frame_width = 800,
        frame_height = 800,
        window_title = "SGL Metal App",
        resizable = False,
        high_dpi = False,
        target_fps = 60,
        file_save = "",
        save_component = "",
        gc = "immix",
        mode = "debug",
        use_extension_tiled = False,
        use_gameobject = False,
        use_screen2d = True,
        screen_force_ppi = 0,
        extra_mixins = []):
    """A game in a window on macOS, compiled with Scala Native and drawn with Metal.

    It is for games that draw on the Canvas, and for games of the GameObject
    engine that extend GameObjectApp, with `use_gameobject = True` and
    `use_screen2d = False`. There is no OpenGL in it.
    """
    if assets and not resources_root:
        resources_root = assets_strip_prefix or native.package_name()

    desktop_metal_main(
        name = name + "_Main",
        package = package,
        main_class = main_class,
        core_abstract_class = core_abstract_class,
        frame_width = frame_width,
        frame_height = frame_height,
        window_title = window_title,
        resizable = resizable,
        high_dpi = high_dpi,
        target_fps = target_fps,
        file_save = file_save,
        save_component = save_component,
        resources_root = resources_root,
        use_extension_tiled = use_extension_tiled,
        use_gameobject = use_gameobject,
        use_screen2d = use_screen2d,
        screen_force_ppi = screen_force_ppi,
        extra_mixins = extra_mixins,
    )

    sgl_scala_library(
        name = name + "-lib",
        srcs = [":" + name + "_Main"],
        tags = ["manual"],
        deps = deps + metal_app_deps(use_screen2d, use_extension_tiled, use_gameobject),
    )

    scala_native_binary(
        name = name,
        tags = ["manual"],
        target_compatible_with = [Label("@platforms//os:macos")],
        deps = [":" + name + "-lib"],
        data = assets,
        linkopts = METAL_MACOS_LINKOPTS,
        native_copts = METAL_NATIVE_COPTS,
        native_srcs = [Label("//backends/metal:macos_native_srcs")],
        gc = gc,
        mode = mode,
        main_class = package + ".desktop." + main_class,
    )
