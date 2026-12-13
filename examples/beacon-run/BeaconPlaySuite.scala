package sgl.examples.beacon

import java.nio.file.Files
import net.liftweb.json._
import org.scalatest.funsuite.AnyFunSuite

class BeaconPlaySuite extends AnyFunSuite {
  private def play(args: String*)(limit: Int = 120) = {
    val dir = Files.createTempDirectory("beacon-test-")
    val (code, result) = BeaconPlay.run(args.toList, dir, limit)
    assert((parse(compactRender(result)) \ "exit") == JInt(code))
    (code, result, dir)
  }

  test("scripts require safe unique shots and bounded steps") {
    for(bad <- Seq("step -1", "step 601", "shot ../x 1 dark", "shot win 2 lit", "quit"))
      assert(play(bad, "shot win 2 lit")()._1 == 2)
    assert(play("right")()._1 == 2)
  }

  test("missing readiness stops before input") {
    val (code, result, _) = play("shot start 0 dark")(0)
    assert(code == 3 && compactRender(result).contains("coast rendered"))
  }

  test("key and touch reach the same pickup, a mismatch saves only the failed checkpoint") {
    val (first, _, a) = play("right", "shot one 1 dark")()
    val (second, _, b) = play("step 2", "tap", "shot one 1 dark", "right", "shot win 2 lit")()
    assert(first == 0 && second == 0 && a != b)
    assert(Files.readAllBytes(a.resolve("one.png")).sameElements(Files.readAllBytes(b.resolve("one.png"))))
    val (code, result, dir) = play("right", "shot early 1 lit", "shot skipped 1 dark")()
    assert(code == 1 && compactRender(result).contains("#272454"))
    assert(Files.exists(dir.resolve("early.png")) && !Files.exists(dir.resolve("skipped.png")))
  }
}
