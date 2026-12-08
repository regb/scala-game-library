package sgl

import org.scalatest.funsuite.AnyFunSuite
import sgl.SaveSlots.{Checkpoint, Codec, Slot}

class SaveSlotsSuite extends AnyFunSuite {
  private val ids = Vector("blue", "gold", "spare")
  private val codec = Codec[String](2, identity, (version, data) => Option.when(version <= 2)(data))

  private def memory(): AbstractSave = (new MemorySaveComponent {}).Save

  test("checkpoints round-trip and Continue follows explicit use or commit rather than wall time") {
    val save = memory()
    val slots = new SaveSlots(save, ids, codec)
    assert(slots.entries == ids.map(_ -> Slot.Empty))
    assert(!slots.markUsed("spare"))
    assert(slots.latest.isEmpty)
    slots.commit("blue", "first|\nprogress", 100L)
    slots.commit("gold", "", 10L)
    assert(slots.read("blue") == Slot.Saved(Checkpoint("first|\nprogress", 100L, 1L)))
    assert(slots.latest.contains("gold" -> Checkpoint("", 10L, 2L)))
    assert(slots.markUsed("blue"))
    assert(new SaveSlots(save, ids, codec).latest.contains("blue" -> Checkpoint("first|\nprogress", 100L, 3L)))
  }

  test("unsupported and broken records are preserved and markUsed does not change the schema") {
    val save = memory()
    val slots = new SaveSlots(save, ids, codec, namespace = "campaign")
    save.putBoolean("settings.highContrast", true)
    save.putString("campaign.blue", "SGL-slot|3|8|0|future")
    save.putString("campaign.gold", "broken")
    save.putString("campaign.spare", "SGL-slot|1|2|90|older format")
    assert(slots.read("blue") == Slot.Unreadable)
    assert(slots.read("gold") == Slot.Unreadable)
    assert(!slots.markUsed("gold"))
    intercept[IllegalArgumentException](slots.commit("blue", "new", 10L))
    intercept[IllegalArgumentException](slots.commit("missing", "new", 10L))
    assert(save.getString("campaign.blue").contains("SGL-slot|3|8|0|future"))
    assert(save.getString("campaign.gold").contains("broken"))
    assert(slots.markUsed("spare"))
    assert(save.getString("campaign.spare").contains("SGL-slot|1|9|90|older format"))
    assert(save.getBoolean("settings.highContrast").contains(true))
  }

  test("a failing backend receives one write and leaves the prior checkpoint readable") {
    val host = new MemorySaveComponent {}
    class FailingSave extends host.MemorySave {
      var fail = false
      var writes = 0
      override def putString(key: String, data: String): Unit = {
        writes += 1
        if(fail) throw new IllegalStateException("cannot write") else super.putString(key, data)
      }
    }
    val save = new FailingSave
    val slots = new SaveSlots(save, ids, codec)
    slots.commit("blue", "old", 10L)
    assert(save.writes == 1)
    save.fail = true
    intercept[IllegalStateException](slots.commit("blue", "new", 11L))
    assert(save.writes == 2)
    assert(slots.latest.contains("blue" -> Checkpoint("old", 10L, 1L)))
  }
}
