# Scala Native iOS static library

This example exports a small Scala Native C ABI as static arm64 archives for iOS devices and the Simulator.

```bash
bazel build //examples/ios-static-library:ios_device \
  //examples/ios-static-library:ios_simulator
bazel test //examples/ios-static-library:swift_link_smoke_test
```

The smoke test links the Simulator archive into a Swift executable and verifies both `ScalaNativeInit` and the exported `sgl_add` symbol. The targets are `manual` because they require macOS and Xcode.
