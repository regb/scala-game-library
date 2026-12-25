SGL is a cross-platform Scala game library targeting JVM desktop, Scala.js, Scala Native, Android, and iOS.

## Repository layout

- `core/`: low-level cross-platform providers APIs.
- `engines/`: Screen2D and GameObject engines, built on top of `core`.
- `modules/` and `extensions/`: optional features such as Scene2D, particles, and Tiled.
- `backends/`: platform backends for Android, Desktop JVM, Scala Native, Metal, and HTML5.
- `bazel/`: public build rules, generated platform entry points, and asset tooling.
- `examples/`: runnable integration examples.
- `website/`: end-user documentation.

## Main commands

```bash
bazel run @buildifier_prebuilt//:buildifier -- -mode=check -lint=off -r .
bazel run @buildifier_prebuilt//:buildifier -- -mode=check -lint=warn -r .
bazel build //...
bazel test //...
```

## Android

Keep the default `sgl_android_app` path for Canvas and Screen2D. For Core OpenGL or
GameObject, use `opengl = True` with `sgl.proxy.WiredOpenGLPlatform`. Check the starter
repository's SGL pin before using those APIs. See `website/src/content/docs/docs/android.mdx`.
With `ANDROID_HOME` set, JDK 17, and a GLES 3 emulator on ADB, check both paths.

```bash
backends/android-kotlin/gradlew -p backends/android-kotlin :sgl-android:testDebugUnitTest
bazel test //bazel/sgl/android:typed_assets_manifest_test
bazel run //examples/beacon-run:android-run
bazel run //engines/gameobject/examples/solar-system:android-run
bazel run //examples/snake:android-run
```
