# Two leaks of the GameObject engine, as Stainless reports them

This branch is not to be merged. It is the engine with the specification of a scope, and *without* the fix, so that
Stainless can be seen catching the two bugs. The fix is on `sgl-verified`.

## The specification

A `Scope` owns objects, and actions to run when it is destroyed. Nothing may outlive it. In `Core.scala`:

```scala
final class Scope {
  private var activeValue = true
  private var firstObject: GameObject = null            // the live objects, linked through themselves
  private var destroyActions: List[() => Unit] = Nil

  // Nothing outlives its scope: one that is no longer active has no object, and no action left to run.
  StaticChecks.require(activeValue || firstObject == null)
  StaticChecks.require(activeValue || destroyActions.isEmpty)
```

This is an invariant of the class: Stainless checks it wherever other code may run. So `deactivate`, which sets
`activeValue` to false, can only be called on a scope that has nothing left:

```scala
  private[gameobject] def deactivate(): Unit = {
    StaticChecks.require(firstObject == null)       // broken by the first bug
    StaticChecks.require(destroyActions.isEmpty)    // broken by the second one
    activeValue = false
  }
```

## What Stainless says

`verification/verify.sh engine`, with commit `6017505451a72860faf1c8bdb77b42f28624c329` of the branch `sgl-verified`
of https://github.com/regb/stainless, proves all of the engine but this. Each bug is reported twice, as there are two ways to end a scope:

```
Core.scala:524:7: World#destroyScope   require of deactivate   invalid     firstObject == null
Core.scala:524:7: World#destroyScope   require of deactivate   invalid     destroyActions.isEmpty
Core.scala:565:7: World#dispose        require of deactivate   invalid     firstObject == null
Core.scala:565:7: World#dispose        require of deactivate   invalid     destroyActions.isEmpty
```

(The last column is not in its output: it is the condition of the counterexample.) They are about these lines:

```scala
val objectsFailure = destroyAll(scope.liveObjects)   // 1. no object is left
val actionsFailure = scope.runDestroyActions()       // 2. runs the code of the game
if(scope ne globalScope) {
  scope.deactivate()                                 // 3. is there still no object, and no action?
```

A counterexample is a state of the scope at 3 where the condition is false. As Stainless prints it for the first one,
objects and states are only numbers: `scope` is an active scope of `this` world, and in the second `state`, the one
after 2, `firstObject(scope, state)` is not null.

```
Found counter-example:
  scope: BigInt -> BigInt("2")
  state: BigInt -> BigInt("7")
  state: BigInt -> BigInt("4")
  this: BigInt  -> BigInt("8")
```

It does not say how a game gets there. What it says is that nothing prevents it: between 1 and 3 the actions run, and
these can do whatever the interface of `Scope` allows while it is active. That is where to look, and there are two ways.

## The two bugs

**An object that a destroy action creates outlives its scope.** The objects are destroyed before the actions run, and not
again after.

```scala
scene.onDestroy(() => late = world.createObject("late")(using scene))
world.destroyScope(scene)
// scene.isActive is false, but late.isAlive is true: it stays in the world, and its components are still updated and drawn
```

**An action that a destroy action registers never runs.** `runDestroyActions` takes the list of the actions before it runs
them, so the new one is in a list that nobody reads again. What it was to release leaks, without an error.

```scala
scene.onDestroy(() => scene.onDestroy(() => texture.release()))
world.destroyScope(scene)
// texture is never released
```

`GameObjectSuite` has a test for each. They are marked `pendingUntilFixed`: they fail here, as they should.

The two bugs were first noticed by reading the code, and then specified. The invariant does not mention actions that
create objects or register others: it would have found both without knowing of them.
