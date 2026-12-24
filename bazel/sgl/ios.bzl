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
