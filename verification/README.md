# Verifying SGL games with Stainless

An experiment: the rules and the drawing of `examples/snake`, and the `sgl.Insets` of core that they
use, carry contracts that [Stainless](https://github.com/epfl-lara/stainless) proves.

```bash
export STAINLESS_JAVA=<java 21 or later>
verification/verify.sh rules               # examples/snake/Snake.scala
verification/verify.sh view                # examples/snake/SnakeView.scala, needs z3 on the PATH
bazel test //examples/snake:snake-test     # the same rules on Scala's collections
```

`stainless.sh` runs the classes of a Stainless checkout (`STAINLESS_HOME`, by default
`~/vcs/stainless`), compiled there with sbt. It keeps a cache of proofs in the current directory.

## What is proved

The rules, for all windows, random numbers and sequences of moves:

- No overflow, division by zero, `head` of an empty list or index out of bounds, and every
  function terminates.
- The snake has at least two cells, all in the grid, all different, each next to the previous one.
  The apple is in the grid and not on the snake. A new game, a step and a resize all keep this.
- The snake never turns back on itself. It grows exactly when it eats. The game ends only for the
  reason it gives, and a win means that the grid has no free cell.
- The grid is within the safe area of the window, and each square is within the grid.
- The clock runs at most 12 steps a frame, and loses no time except after a long pause.

The drawing, a trait on the providers of SGL, for all backends that respect the contracts of
`spec/Providers.scala`:

- It respects the contracts of the canvas and of the colors, such as components from 0 to 255.
- It only draws squares of cells of the grid, does not overflow, and terminates.

## What is trusted

- The platform backends, which respect the contracts, and `App.scala`, which respects the `require`s
  of `Snake.scala` and `SnakeView.scala`.
- `spec/Providers.scala`: a copy by hand of the parts of `WindowProvider` and `CanvasProvider` that
  snake uses, with contracts. Nothing checks that it matches the real traits, which `SnakeView.scala`
  compiles against in the regular builds. It assumes that the window does not change during a frame.
- That Scala's `List` and `Option` behave as those of `stainless.covcollection`. `SnakeSuite` checks
  the invariants on random games with Scala's.
- `shim/Stainless.scala`, which replaces the Stainless library in the regular builds. The contracts
  are inline and empty there. The proof functions stay in the class files, but nothing calls them.

## Limits met

- Stainless has no support for calls on a value whose type is an abstract member, such as
  `type Window <: AbstractWindow`: hence the copy, where `Window` is the abstract class itself. With
  this support, the contracts could be in the providers of core.
- It rejects a self type that is not a subtype of the trait (`this: A & B =>`). `SnakeView` extends
  the providers instead.
- It rejects `==` on a class with `Float` fields, and so a `List[Vec2]`: the grid uses integer cells.
- The native Z3 has no floating point: the clock counts nanoseconds in a `Long`, and the drawing is
  verified with the Z3 executable.
