# Verifying SGL games with Stainless

SGL's traits carry contracts, and [Stainless](https://github.com/epfl-lara/stainless)
proves that the GameObject engine, the desktop-awt, desktop-lwjgl and html5 backends and the examples respect them, whatever the window, the input, the time between two frames and
the platform.

```scala
def clipRect(x: Float, y: Float, width: Float, height: Float): Unit = {
  require(width >= 0f && height >= 0f)
  AbstractMethodBody[Unit]()
}
```

This is the `require` and `ensuring` of `stainless.lang.StaticChecks`, which are inline and empty in the regular builds:
nothing of them is in the class files, and nothing changes when a game runs. `Predef.require` still runs.

```bash
export STAINLESS_HOME=<checkout of Stainless> STAINLESS_JAVA=<java 21 or later>
verification/verify.sh --build        # the engine, the backends and all of the examples; needs z3 and cvc5 on the PATH
verification/verify.sh engine awt lwjgl html5 snake   # some of them
bazel test //examples/snake:snake-test   # snake's rules, on Scala's collections
```

This needs a Stainless with `--allow-unsupported`, the contracts of dependencies and support for the self types
of SGL, which the released ones do not have.

## Writing contracts

| | |
|---|---|
| `require(x >= 0)`, first in a method | the callers prove it, the method may rely on it |
| `{ ... }.ensuring(res => res >= x)` | the method proves it, the callers may rely on it |
| `AbstractMethodBody[Int]()` | the body of an abstract method that has a contract |
| `require(score >= 0)`, in the body of a class | holds whenever `score` is read, and is proved at each `new` and each assignment |
| `require(count <= items.length)`, in the body of a class | may mention several fields: it is then proved where other code may run, and at the end of each method |
| `var i = 0; require(i >= 0)`, in a method | the same, for a local variable |
| `(while(...) { ... }).invariant(i >= 0)` | holds before each iteration, and after the loop |
| `require(forall((i: Int) => (i >= 0) ==> f.pre(i)))` | the method only calls its parameter `f` with such arguments, and the function that is passed may rely on it |
| `@pure` | always gives the same value for the same arguments, as `Font.size`; it may use what is `@stable` |
| `@stable` | gives the same value during a frame, as `Window.width` |
| `@changesStable` | runs between frames, and may change what is `@stable`, as the methods of `InputProcessor` |
| `@immediate` | only calls the functions that it takes before it returns, as `withSave` |
| `@extern` | the body is trusted |
| `@pure @extern`, on a method that is final | a fact that never changes, even between frames, as `AbstractSave.wasPutInt`: the invariant of a class may mention it |
| `StaticChecks.assume(p)` | `p` is trusted from here on |

The methods that override one inherit its contracts.

Import `stainless.lang.StaticChecks._`, which hides the `require` and `assert` of `Predef`. In a file that has checks to
run, import them as `StaticChecks.require` instead, as `OpenGLRenderer.scala` does.

For Scala, a method whose body is `AbstractMethodBody` is not abstract. Its implementations need the `override` modifier,
and the compiler does not report a missing one: calling it throws a `NotImplementedError`. So only the abstract methods
that have a contract are written this way.

## Values that are stable during a frame

A game reads `Window.width` several times in a frame, and relies on it being the same. An implementation of a `@stable`
method may read private fields, and collections in private fields, that are only changed in `@changesStable` methods, and call
other `@stable` and `@pure` methods. Stainless checks it, and that only a `@changesStable` method calls another one: a game
can't change the state of the input in the middle of `frame`.

Two things are not checked: that a library that runs a `@changesStable` method, such as `Runnable.run`, does it between frames, and
what other threads do.

## Models of libraries

A backend calls a library that has no contracts. Stainless takes the result of such a call for any value, which needs no
annotation. What the proofs need to know of the library is in a model, which only Stainless reads:

```scala
@model trait ComponentModel extends java.awt.Component {
  override def getWidth(): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
}
```

The code calls `gameCanvas.getWidth` as always. The compiler checks that the method exists, and the companion object of the
trait has the static methods, and the constructors as `apply`. In a model, `@pure` is for what never changes.
No trait can override the members of a JavaScript class, so its contracts are all in the companion object, with the object
first. These also have the properties, and the public fields of a Java class:

```scala
@model trait HTMLCanvasElementModel extends dom.HTMLCanvasElement
object HTMLCanvasElementModel {
  def width(self: dom.HTMLCanvasElement): Int = { AbstractMethodBody[Int]() }.ensuring(res => 0 <= res && res <= 1048576)
  def width_=(self: dom.HTMLCanvasElement, value: Int): Unit = { require(0 <= value && value <= 1048576); AbstractMethodBody[Unit]() }
}
```

A final or sealed class can't be extended either. It is the self type of the trait: `@model trait ByteBufferModel { this: ByteBuffer => }`.

Without a model, a property of a JavaScript object gives any value each time it is read, whatever was assigned to it.

The contracts of a model are trusted: `AwtModelSuite` tries those of `models/Awt.scala` on the real AWT,
`LwjglModelSuite` those of `models/Lwjgl.scala` on OpenGL, and `ModelTest`, in
`backends/html5/browser-testing/model`, those of `models/Html5.scala` in Chrome.

## How it works

With `--allow-unsupported`, Stainless verifies the classes that it supports as it always does. Those that it
does not support, which are most of the engine's and of a game's, are verified *against contracts only*: each
method on its own. Of the other methods it knows what their contracts say. Of the fields that other code may have
changed, it knows what the `require`s in the body of the class say. An expression that it does not support is a value
of which nothing is known.
At the end it lists which classes were verified how, and why.

What it proves against contracts: the contracts of SGL and of the game, `require` and `assert`, that indexes are within
bounds, and that no integer is divided by zero.

What it does not look at: termination, exceptions such as `None.get`, `Nil.head` or a `MatchError`,
`null`, and overflows. Integers wrap as they do when the game runs, so an overflow that breaks a
contract is found.

`STAINLESS_OPTIONS=--vacuity` asserts `false` at the end of each method. These assertions must
fail: one that is proved means that contracts contradict each other, or that the end is not reachable.

In the GameObject engine, a `Scope` also has an invariant: once it is no longer active, its list of objects is empty, and so
are its destroy actions. So nothing that a hook or an action creates or registers while a scope ends can outlive it. That the
list has all of the live objects of the scope is not proved: `GameObjectSuite` tests it.

Snake goes further, as Stainless supports all of its rules. `Snake.scala` proves the rules themselves: the snake never
crosses itself or turns back, the apple is always on a free cell, the game ends only for the reason that
it gives, no overflow, and termination. `SnakeView.scala` proves the whole drawing of a frame, for any
state of the game and any window.

## What is trusted

- The contracts of SGL's core, for the implementations that are not verified: most of core itself, and the backends but
  desktop-awt, desktop-lwjgl and html5. For these they are assumptions.
- `models/Awt.scala`, for the desktop-awt backend, and that nothing else happens in AWT. In particular, its threads are not looked at.
- `models/Lwjgl.scala`, for the desktop-lwjgl backend. Most of OpenGL, GLFW and OpenAL has no contract there: what is proved is that
  sizes, offsets and counts are valid, and that the buffers have room for what OpenGL reads and writes. Their position and limit
  are not looked at, nor which thread uses the context. The part on GLFW has no test, as it needs a display.
- In the desktop-lwjgl backend, that the size of the window in pixels is not negative, that a frame that is captured has at most
  16384 pixels on each side, and that STB decodes an image into four bytes for each pixel.
- `models/Html5.scala`, for the html5 backend: that the browser respects it, and that `window` only changes between the tasks of
  the browser. What goes through `js.Dynamic`, which is all of WebGL, may do and give anything.
- In the html5 backend, that the size of the window and whether it is full screen do not change during a frame, that a
  game's canvas has between 1 and 16384 pixels on each side, and that WebGL has the minimums of its specification.
- In the desktop-awt backend, that a bitmap is not used after `release`, that `renderText` gives the same layout for the same
  text, and that a text is less than a million pixels wide and high.
- That a save only has values that were put in it, with the method of the same type, and no other program writes to it.
- Each `assume` and `@extern`, which `grep -rnE "assume\(|@extern" examples engines/*/examples` lists.
  In the engine and in core, `grep -rnE "assume\(|@extern" core/src/main engines/gameobject/src/main backends/{desktop-awt,lwjgl-shared,desktop-lwjgl,html5}/src/main` does.
  Most say that a counter does not reach the end of its type, that the window or the data of a level is
  not empty, or that a font has a size of at least one pixel.
- `BeaconPlay.scala`, a development tool, and the generated entry points of the platforms.
- `shim/Stainless.scala`, which stands for the Stainless library in the regular builds, and that Scala's
  `List` and `Option` behave as those of Stainless, for snake. `SnakeSuite` checks its invariants on
  random games with Scala's.
