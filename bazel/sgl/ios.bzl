_IOS_APP_ICON_SIZES = [
    ("AppIcon-20.png", 20),
    ("AppIcon-20@2x.png", 40),
    ("AppIcon-20@3x.png", 60),
    ("AppIcon-29.png", 29),
    ("AppIcon-29@2x.png", 58),
    ("AppIcon-29@3x.png", 87),
    ("AppIcon-40.png", 40),
    ("AppIcon-40@2x.png", 80),
    ("AppIcon-40@3x.png", 120),
    ("AppIcon-60@2x.png", 120),
    ("AppIcon-60@3x.png", 180),
    ("AppIcon-76.png", 76),
    ("AppIcon-76@2x.png", 152),
    ("AppIcon-83.5@2x.png", 167),
    ("AppIcon-1024.png", 1024),
]

def _sgl_ios_app_icons_impl(ctx):
    outputs = []
    for filename, size in _IOS_APP_ICON_SIZES:
        output = ctx.actions.declare_file(ctx.attr.output_prefix + "/" + filename)
        ctx.actions.run(
            executable = ctx.executable._image_tool,
            inputs = [ctx.file.source],
            outputs = [output],
            arguments = ["ios-icon", ctx.file.source.path, str(size), output.path],
            mnemonic = "SglIosAppIcon",
            progress_message = "Generating iOS app icon %s" % filename,
        )
        outputs.append(output)
    return [DefaultInfo(files = depset(outputs))]

sgl_ios_app_icons = rule(
    implementation = _sgl_ios_app_icons_impl,
    attrs = {
        "source": attr.label(allow_single_file = [".png"], mandatory = True),
        "output_prefix": attr.string(default = "ios-icons"),
        "_image_tool": attr.label(default = "//bazel/tools:image_asset_tool", executable = True, cfg = "exec"),
    },
)
