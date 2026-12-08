# Mixed Kit

```sh
bazel run //engines/gameobject/examples/kit-placement:desktop-lwjgl
bazel test //engines/gameobject/examples/kit-placement:headless-test
```

`App.scala` loads four GLBs and two textures in `AsyncScene.preload`. The floor
uses `KitUv.floor` to project model-space X/Z onto the top and run the texture's
striped band up the sides. Each floor instance selects a warm or cool half of
`stone.png` with `MaterialOverride.uv`. They still share the same meshes. The
crate with the brass latch uses an imported hierarchy and moves its lid node.
Run `python3 engines/gameobject/examples/kit-placement/generate_assets.py` to
regenerate all the original fixtures without additional packages.

Press **L** for Low and **M** for Medium. Both use the same lights. Medium adds
one 512×512 map with a 4.8-unit half extent around the room and a 0.035 bias.
Start with an extent that covers both casters and receivers. Increase bias only
enough to remove self-shadowing; too much separates a shadow from its caster.
The headless test compares both renders, checks color on the floor and sides,
and checks that placing all 104 parts did not upload another mesh.
