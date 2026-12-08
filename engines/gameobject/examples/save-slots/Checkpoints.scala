package sgl.examples.gameobject.saveslots

import sgl.{AbstractSave, SaveSlots}

private[saveslots] final case class Progress(level: Int = 1, xp: Int = 0) {
  def reward: Progress = {
    val earned = xp + 50
    Progress(level + earned / 100, earned % 100)
  }
}

private[saveslots] object Checkpoints {
  val ContrastKey = "settings.highContrast"

  // The game owns its payload. SaveSlots owns the version and ordering metadata.
  private val codec = SaveSlots.Codec[Progress](1, p => s"${p.level}|${p.xp}", (version, data) =>
    (version, data.split("\\|", -1)) match {
      case (1, Array(level, xp)) =>
        for {
          l <- level.toIntOption.filter(_ >= 1)
          x <- xp.toIntOption.filter(n => n >= 0 && n < 100)
        } yield Progress(l, x)
      case _ => None
    })

  def open(save: AbstractSave): SaveSlots[Progress] = new SaveSlots(save, Vector("1", "2", "3"), codec)
}
