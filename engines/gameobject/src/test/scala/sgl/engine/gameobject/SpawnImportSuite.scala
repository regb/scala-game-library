// Outside of the packages of the engine, like a game: only what is imported is
// in scope, and each object has other imports.
package spawnimports {
  import sgl.engine.gameobject.{GameContext, Scope}

  object WithoutImport {
    def load(context: GameContext)(using Scope): Unit = {
      context.spawn2D("a")
      context.spawn2D("b", sgl.engine.gameobject.spatial2d.Transform2D.Identity)
      context.spawn3D("c")
      context.spawn3D("d", transform = sgl.engine.gameobject.spatial3d.Transform3D.Identity)
      context.world.spawn2D("e")
      context.world.spawn3D("f", transform = sgl.engine.gameobject.spatial3d.Transform3D.Identity)
    }
  }

  object WithSpatial2D {
    import sgl.engine.gameobject.spatial2d._
    def load(context: GameContext)(using Scope): Unit = {
      context.spawn2D("a")
      context.spawn2D("b", Transform2D.Identity)
      context.spawn3D("c")
      context.world.spawn2D("d")
    }
  }

  object WithSpatial3D {
    import sgl.engine.gameobject.spatial3d._
    def load(context: GameContext)(using Scope): Unit = {
      context.spawn2D("a")
      context.spawn3D("b")
      context.spawn3D("c", Transform3D.Identity)
      context.world.spawn3D("d")
    }
  }

  object WithBoth {
    import sgl.engine.gameobject.spatial2d._
    import sgl.engine.gameobject.spatial3d._
    def load(context: GameContext)(using Scope): Unit = {
      context.spawn2D("a")
      context.spawn2D("b", Transform2D.Identity)
      context.spawn3D("c")
      context.spawn3D("d", Transform3D.Identity)
    }
  }

  object WithItsOwn {
    extension (context: GameContext) {
      def spawn2D(name: String): String = "my " + name
    }
    def load(context: GameContext): String = context.spawn2D("a")
  }
}

package sgl.engine.gameobject {
  import org.scalatest.funsuite.AnyFunSuite
  import sgl.engine.gameobject.spatial2d.Spatial2D
  import sgl.engine.gameobject.spatial3d.Spatial3D

  class SpawnImportSuite extends AnyFunSuite {

    /** The names of what is spawned in 2D, then in 3D. */
    private def spawned(load: GameContext => Scope ?=> Unit): (Vector[String], Vector[String]) = {
      val world = new World
      import world.given
      // Spawning needs no more than the world.
      load(new GameContext(world, null, null))
      (world.index[Spatial2D].toVector.map(_.owner.name), world.index[Spatial3D].toVector.map(_.owner.name))
    }

    test("a context and a world spawn 2D and 3D objects without an import") {
      assert(spawned(spawnimports.WithoutImport.load(_)) === (Vector("a", "b", "e"), Vector("c", "d", "f")))
    }

    test("and with the import of one package, or of both") {
      assert(spawned(spawnimports.WithSpatial2D.load(_)) === (Vector("a", "b", "d"), Vector("c")))
      assert(spawned(spawnimports.WithSpatial3D.load(_)) === (Vector("a"), Vector("b", "c", "d")))
      assert(spawned(spawnimports.WithBoth.load(_)) === (Vector("a", "b"), Vector("c", "d")))
    }

    test("a game's own extension of that name comes first") {
      var made = ""
      assert(spawned(context => made = spawnimports.WithItsOwn.load(context)) === (Vector.empty, Vector.empty))
      assert(made === "my a")
    }
  }
}
