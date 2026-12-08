# Beacon Watch

Five surveyors stand on a 3D grid. Click one to show their signal strength in
the field terminal and update dispatch. Click the terminal and the selection
stays put. Click an empty tile to clear it. Scout and Pilot overlap near the
middle of the board so you can see the nearer sprite drawn over the farther one.

```bash
bazel run //engines/gameobject/examples/world-labels:desktop-lwjgl
bazel test //engines/gameobject/examples/world-labels:headless-test
```

Use `Billboard.Frame` for a crop and foot pivot if your texture has transparent
padding or several poses. UVs are relative to the `Texture2D`, even in an atlas.
Pass the same frame to `Render3D.billboard` when submitting an animated sprite
from a Render system instead of attaching a component. Use a component if you
also want `Billboard.pick` and `WorldLabels.onBillboard`.

`WorldLabels` can draw bar-only plates. Set `barColor` per unit; add HUD boxes
to `avoid` to keep plates out of reserved space. Use the same `UiBox` values for
HUD painting and `HudLayout.blockPanels` before passing clicks to the board.

The headless test saves before and after PNGs in its Bazel test outputs.
Run `python3 engines/gameobject/examples/world-labels/generate_assets.py`
to regenerate the transparent PNGs. The script needs only the standard library.
