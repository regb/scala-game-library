package sgl.engine.scenetree

import org.scalatest.funsuite.AnyFunSuite

/** What a changed scene file reloads in a running game. */
class SceneReloadSuite extends AnyFunSuite {
  private def scene(refs: String*): String = {
    val resources = refs.zipWithIndex.map((p, i) => s"""{"id": ${i + 1}, "type": "Scene", "path": "$p"}""").mkString(", ")
    s"""{"format": 1, "resources": [$resources], "nodes": [{"name": "Root", "type": "Node"}]}"""
  }

  private val files = Map(
    "main.scene.json" -> scene("player.scene.json", "hud.scene.json"),
    "player.scene.json" -> scene("gun.scene.json"),
    "hud.scene.json" -> scene(),
    "gun.scene.json" -> scene("player.scene.json"),
    "menu.scene.json" -> scene()
  )

  test("the running scene reloads for its own file and the files it refers to, directly or not, and not for others") {
    def depends(changed: String*): Boolean = SceneTreeApp.dependsOn("main.scene.json", changed.toSet, files.get)
    assert(depends("main.scene.json"))
    assert(depends("hud.scene.json"))
    assert(depends("gun.scene.json"), "through the player")
    assert(!depends("menu.scene.json"))
    assert(!depends("unknown.scene.json"))
    assert(SceneTreeApp.dependsOn("menu.scene.json", Set("gun.scene.json"), files.get) === false)
  }
}
