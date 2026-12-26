load("//bazel:cross.bzl", sgl_scala_library = "scala_library")
load("//bazel:scalanative.bzl", "compile_native_srcs", "ios_target_triple", "scala_native_ios_static_library", "xcrun_wrapper")
load(":metal.bzl", "METAL_MAIN_ATTRS", "METAL_NATIVE_COPTS", "metal_app_deps", "metal_main_substitutions")

# Points, scale, pixels, and the kinds of devices that use the icon.
_IOS_APP_ICONS = [
    ("20", 1, 20, ["ipad"]),
    ("20", 2, 40, ["iphone", "ipad"]),
    ("20", 3, 60, ["iphone"]),
    ("29", 1, 29, ["ipad"]),
    ("29", 2, 58, ["iphone", "ipad"]),
    ("29", 3, 87, ["iphone"]),
    ("40", 1, 40, ["ipad"]),
    ("40", 2, 80, ["iphone", "ipad"]),
    ("40", 3, 120, ["iphone"]),
    ("60", 2, 120, ["iphone"]),
    ("60", 3, 180, ["iphone"]),
    ("76", 1, 76, ["ipad"]),
    ("76", 2, 152, ["ipad"]),
    ("83.5", 2, 167, ["ipad"]),
    ("1024", 1, 1024, ["ios-marketing"]),
]

def _sgl_ios_app_icons_impl(ctx):
    directory = ctx.attr.output_prefix + "/AppIcon.appiconset/"
    outputs = []
    images = []
    for points, scale, pixels, idioms in _IOS_APP_ICONS:
        filename = "AppIcon-%s%s.png" % (points, "" if scale == 1 else "@%dx" % scale)
        output = ctx.actions.declare_file(directory + filename)
        ctx.actions.run(
            executable = ctx.executable._image_tool,
            inputs = [ctx.file.source],
            outputs = [output],
            arguments = ["ios-icon", ctx.file.source.path, str(pixels), output.path],
            mnemonic = "SglIosAppIcon",
            progress_message = "Generating iOS app icon %s" % filename,
        )
        outputs.append(output)
        for idiom in idioms:
            images.append({
                "filename": filename,
                "idiom": idiom,
                "scale": "%dx" % scale,
                "size": "%sx%s" % (points, points),
            })

    contents = ctx.actions.declare_file(directory + "Contents.json")
    ctx.actions.write(contents, json.encode_indent({
        "images": images,
        "info": {"author": "xcode", "version": 1},
    }, indent = "  ") + "\n")
    outputs.append(contents)
    return [DefaultInfo(files = depset(outputs))]

sgl_ios_app_icons = rule(
    implementation = _sgl_ios_app_icons_impl,
    doc = "Generates AppIcon.appiconset, the app icon in an asset catalog of Xcode: a PNG of each size, and Contents.json.",
    attrs = {
        "source": attr.label(
            allow_single_file = [".png"],
            mandatory = True,
            doc = "A PNG of 1024x1024 pixels, without an alpha channel.",
        ),
        "output_prefix": attr.string(
            default = "ios-icons",
            doc = "The directory of AppIcon.appiconset, in the output directory of the package.",
        ),
        "_image_tool": attr.label(default = "//bazel/tools:image_asset_tool", executable = True, cfg = "exec"),
    },
)

_IOS_LINKOPTS = [
    option
    for framework in [
        "AVFoundation",
        "Accelerate",
        "CoreGraphics",
        "CoreText",
        "Foundation",
        "ImageIO",
        "Metal",
        "QuartzCore",
        "UIKit",
    ]
    for option in ["-framework", framework]
]

_PORTRAIT = ["UIInterfaceOrientationPortrait"]
_LANDSCAPE = ["UIInterfaceOrientationLandscapeLeft", "UIInterfaceOrientationLandscapeRight"]
_ANY_ORIENTATION = _PORTRAIT + ["UIInterfaceOrientationPortraitUpsideDown"] + _LANDSCAPE

# On an iPhone and on an iPad, for each screen_orientation value of sgl_android_app.
_SCREEN_ORIENTATIONS = {
    "portrait": (_PORTRAIT, _PORTRAIT),
    "landscape": (_LANDSCAPE, _LANDSCAPE),
    "any": (_ANY_ORIENTATION, _ANY_ORIENTATION),
    "portrait-on-phones": (_PORTRAIT, _ANY_ORIENTATION),
}

def _ios_main_impl(ctx):
    substitutions = metal_main_substitutions(ctx)
    if ctx.attr.file_save:
        # An app cannot write where its files are.
        substitutions["{{SAVE_MEMBER}}"] = "override protected def saveFile: String = _root_.sgl.metal.MetalIOSApp.dataFile(%s)" % json.encode(ctx.attr.file_save)

    output = ctx.actions.declare_file(ctx.attr.name + ".scala")
    ctx.actions.expand_template(
        template = ctx.file._template,
        output = output,
        substitutions = substitutions,
    )
    return [DefaultInfo(files = depset([output]))]

_ios_main = rule(
    implementation = _ios_main_impl,
    attrs = METAL_MAIN_ATTRS | {
        "_template": attr.label(
            default = ":IOSMain.scala.template",
            allow_single_file = True,
        ),
    },
    doc = "Generate the game object of an iOS app.",
)

def _info_plist(ctx, executable):
    phone, tablet = _SCREEN_ORIENTATIONS[ctx.attr.screen_orientation]
    simulator = ctx.attr.sdk == "iphonesimulator"
    return {
        "CFBundleDevelopmentRegion": "en",
        "CFBundleDisplayName": ctx.attr.label,
        "CFBundleExecutable": executable,
        "CFBundleIdentifier": ctx.attr.bundle_id,
        "CFBundleInfoDictionaryVersion": "6.0",
        "CFBundleName": ctx.attr.label,
        "CFBundlePackageType": "APPL",
        "CFBundleShortVersionString": ctx.attr.version_name,
        "CFBundleSupportedPlatforms": ["iPhoneSimulator" if simulator else "iPhoneOS"],
        "CFBundleVersion": str(ctx.attr.version_code),
        # Otherwise iPhones never draw more than 60 frames a second.
        "CADisableMinimumFrameDurationOnPhone": True,
        "LSRequiresIPhoneOS": True,
        "MinimumOSVersion": ctx.attr.minimum_ios_version,
        "UIApplicationSceneManifest": {"UIApplicationSupportsMultipleScenes": False},
        "UIDeviceFamily": [1, 2],
        # An empty screen. Without one, the app is shown in the size of an old iPhone.
        "UILaunchScreen": {},
        "UIRequiredDeviceCapabilities": ["arm64", "metal"],
        # An iPad only locks the orientation of an app that has the whole screen.
        "UIRequiresFullScreen": tablet != _ANY_ORIENTATION,
        "UIStatusBarHidden": True,
        "UISupportedInterfaceOrientations": phone,
        "UISupportedInterfaceOrientations~ipad": tablet,
    }

def _asset_path(src, strip_prefix):
    """Where an asset is from the folder of the assets."""
    path = src.short_path
    marker = strip_prefix + "/"
    index = path.find(marker) if strip_prefix else -1
    return path[index + len(marker):] if index >= 0 else path

def _sgl_ios_app_impl(ctx):
    # Its name is what the logs and the crash reports of iOS show.
    executable = ctx.attr.bundle_id.split(".")[-1]
    clang = xcrun_wrapper(ctx, "clang")
    target = ["-target", ios_target_triple(ctx)]
    xcode = {
        "env": {"PATH": "/usr/bin:/bin"},
        "execution_requirements": {"requires-darwin": "1"},
    }

    objects = compile_native_srcs(
        ctx,
        clang,
        target + (["-O0", "-g"] if ctx.attr.mode == "debug" else ["-O2"]),
        **xcode
    )
    binary = ctx.actions.declare_file("%s_app/%s" % (ctx.attr.name, executable))
    link = ctx.actions.args()
    link.add_all(target)
    link.add_all(objects)
    link.add(ctx.file.library)
    link.add_all(_IOS_LINKOPTS)
    link.add("-lc++")
    link.add("-dead_strip")
    link.add("-o", binary)
    ctx.actions.run(
        inputs = objects + [ctx.file.library],
        outputs = [binary],
        executable = clang,
        arguments = [link],
        mnemonic = "SglIosLink",
        progress_message = "Linking iOS app %s" % ctx.label,
        **xcode
    )

    # plutil converts it to a property list.
    info = ctx.actions.declare_file("%s_app/Info.json" % ctx.attr.name)
    ctx.actions.write(info, json.encode_indent(_info_plist(ctx, executable)))

    assets = ctx.actions.declare_file("%s_app/assets.txt" % ctx.attr.name)
    ctx.actions.write(assets, "".join([
        "%s\t%s\n" % (src.path, _asset_path(src, ctx.attr.assets_strip_prefix))
        for src in ctx.files.assets
    ]))

    app = ctx.actions.declare_directory(ctx.attr.name + ".app")
    ctx.actions.run_shell(
        inputs = [binary, info, assets] + ctx.files.assets + ctx.files.icons,
        outputs = [app],
        arguments = [
            app.path,
            binary.path,
            info.path,
            assets.path,
            ctx.attr.sdk,
            ctx.attr.minimum_ios_version,
        ] + [icon.path for icon in ctx.files.icons],
        command = """
set -euo pipefail
app="$1" binary="$2" info="$3" assets="$4" sdk="$5" minimum="$6"
shift 6

cp "$binary" "$app/"
plutil -convert xml1 -o "$app/Info.plist" "$info"
while IFS=$'\\t' read -r source path; do
  mkdir -p "$app/assets/$(dirname "$path")"
  cp -L "$source" "$app/assets/$path"
done < "$assets"

if [[ $# -gt 0 ]]; then
  work="$(mktemp -d)"
  trap 'rm -rf "$work"' EXIT
  mkdir -p "$work/Assets.xcassets/AppIcon.appiconset"
  cp -L "$@" "$work/Assets.xcassets/AppIcon.appiconset/"
  # It writes what it did, and also its errors, on the standard output.
  if ! xcrun actool "$work/Assets.xcassets" --compile "$app" --platform "$sdk" \\
      --minimum-deployment-target "$minimum" --target-device iphone --target-device ipad \\
      --app-icon AppIcon --output-partial-info-plist "$work/icons.plist" > "$work/log"; then
    cat "$work/log" >&2
    exit 1
  fi
  /usr/libexec/PlistBuddy -c "Merge $work/icons.plist" "$app/Info.plist"
fi

chmod -R u+w "$app"
# A Simulator only asks for a signature, whoever it is from.
if [[ "$sdk" == iphonesimulator ]]; then
  log="$(codesign --force --sign - --timestamp=none "$app" 2>&1)" || { echo "$log" >&2; exit 1; }
fi
""",
        mnemonic = "SglIosApp",
        progress_message = "Assembling iOS app %s" % ctx.label,
        **xcode
    )

    runner = ctx.actions.declare_file(ctx.attr.name + "_run.sh")
    if ctx.attr.sdk == "iphoneos":
        # A rule always has something to run, or never has.
        ctx.actions.write(runner, "#!/bin/bash\necho 'Sign %s to install it on a device.' >&2\nexit 1\n" % app.short_path, is_executable = True)
    else:
        ctx.actions.expand_template(
            template = ctx.file._runner,
            output = runner,
            substitutions = {
                "{{APP}}": ctx.workspace_name + "/" + app.short_path,
                "{{BUNDLE_ID}}": ctx.attr.bundle_id,
            },
            is_executable = True,
        )
    return [DefaultInfo(
        executable = runner,
        files = depset([app]),
        runfiles = ctx.runfiles(files = [app]),
    )]

_sgl_ios_app = rule(
    implementation = _sgl_ios_app_impl,
    executable = True,
    doc = "Links and assembles the .app of a game for a Simulator or for devices.",
    attrs = {
        "library": attr.label(mandatory = True, allow_single_file = [".a"], doc = "The game, from scala_native_ios_static_library."),
        "sdk": attr.string(mandatory = True, values = ["iphoneos", "iphonesimulator"]),
        "minimum_ios_version": attr.string(mandatory = True),
        "mode": attr.string(mandatory = True),
        "native_srcs": attr.label_list(allow_files = [".h", ".m"]),
        "native_copts": attr.string_list(),
        "bundle_id": attr.string(mandatory = True),
        "label": attr.string(mandatory = True),
        "version_name": attr.string(mandatory = True),
        "version_code": attr.int(mandatory = True),
        "screen_orientation": attr.string(mandatory = True, values = _SCREEN_ORIENTATIONS.keys()),
        "icons": attr.label(allow_files = True),
        "assets": attr.label_list(allow_files = True),
        "assets_strip_prefix": attr.string(),
        "_runner": attr.label(
            default = ":IOSSimulatorRunner.sh.template",
            allow_single_file = True,
        ),
    },
)

def sgl_ios_app(
        name,
        deps,
        package,
        main_class,
        core_abstract_class,
        bundle_id,
        label,
        version_code = 1,
        version_name = "1.0",
        icons = None,
        screen_orientation = "portrait",
        minimum_ios_version = "15.0",
        assets = [],
        assets_strip_prefix = "",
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
    """An app for iPhone and iPad, compiled with Scala Native and drawn with Metal.

    It is for games that draw on the Canvas, and for games of the GameObject
    engine that extend GameObjectApp. There is no OpenGL in it. It needs a Mac
    with Apple silicon, and Xcode.

    `name` is the app for a Simulator, and `bazel run` starts it there.
    `name-device` is the app for devices, which is not signed.

    Args:
      name: the name of the target.
      deps: the libraries of the game.
      package: the package of the generated game object.
      main_class: the name of the generated game object.
      core_abstract_class: the class of the game that it extends.
      bundle_id: the identifier of the app, such as "com.example.game".
      label: the name under the icon.
      version_code: the number of the build, as on Android.
      version_name: the version that players see, as on Android.
      icons: an sgl_ios_app_icons target.
      screen_orientation: "portrait", "landscape", "any", or "portrait-on-phones", as on Android.
      minimum_ios_version: the oldest iOS that can install it.
      assets: the files that the game loads.
      assets_strip_prefix: the folder of the assets, which paths start from.
      target_fps: the most frames in a second.
      file_save: the name of a file for the game to save in, in the private files of the app.
      save_component: a SaveComponent to use instead, as in the desktop rules.
      gc: the garbage collector of Scala Native.
      mode: the optimization mode of Scala Native.
      use_extension_tiled: whether the game loads Tiled maps.
      use_gameobject: whether the game uses the GameObject engine. Set `use_screen2d = False` too.
      use_screen2d: whether the game uses Screen2D.
      screen_force_ppi: a density to use instead of the one of the screen.
      extra_mixins: Scala traits to mix into the generated game object.
    """
    _ios_main(
        name = name + "_Main",
        package = package,
        main_class = main_class,
        core_abstract_class = core_abstract_class,
        target_fps = target_fps,
        file_save = file_save,
        save_component = save_component,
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
        deps = deps + metal_app_deps(use_screen2d, use_extension_tiled, use_gameobject) + [Label("//backends/metal:sgl-metal-ios")],
    )

    for app, sdk in [(name, "iphonesimulator"), (name + "-device", "iphoneos")]:
        scala_native_ios_static_library(
            name = app + "-library",
            sdk = sdk,
            gc = gc,
            minimum_ios_version = minimum_ios_version,
            mode = mode,
            tags = ["manual"],
            deps = [":" + name + "-lib"],
        )
        _sgl_ios_app(
            name = app,
            assets = assets,
            assets_strip_prefix = assets_strip_prefix,
            bundle_id = bundle_id,
            icons = icons,
            label = label,
            library = ":" + app + "-library",
            minimum_ios_version = minimum_ios_version,
            mode = mode,
            native_copts = METAL_NATIVE_COPTS,
            native_srcs = [Label("//backends/metal:ios_native_srcs")],
            screen_orientation = screen_orientation,
            sdk = sdk,
            tags = ["manual"],
            target_compatible_with = [Label("@platforms//os:macos")],
            version_code = version_code,
            version_name = version_name,
        )
