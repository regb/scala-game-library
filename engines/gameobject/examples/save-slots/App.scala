package sgl.examples.gameobject.saveslots

import java.time.{Instant, ZoneOffset}
import java.time.format.DateTimeFormatter

import scala.util.{Failure, Success, Try}

import sgl.{Input, SaveComponent, SaveSlots}
import sgl.Input.Keys
import sgl.SaveSlots.{Checkpoint, Slot}
import sgl.engine.gameobject.*
import sgl.engine.gameobject.render2d.{Painter2D, Render2D, Render2DModule}
import sgl.geometry.Vec2

/** Collect three signals, then decide whether to bank the XP. */
trait AbstractApp extends OpenGLGameObjectApp { this: SaveComponent =>
  private lazy val checkpoints = Checkpoints.open(Save)
  private val slotKeys = Vector(Keys.Num1, Keys.Num2, Keys.Num3)
  private val utc = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss 'UTC'").withZone(ZoneOffset.UTC)
  private var highContrast = false

  // Wall time is only metadata. Input drives the game and tests can supply a clock.
  protected def checkpointTimeMillis: Long = System.currentTimeMillis

  override def configure(builder: GameBuilder): Unit =
    builder.install(Render2DModule).setInitialScene(Title)

  private object Title extends Scene {
    override def load(context: GameContext)(using Scope): Unit = {
      val loaded = Try(checkpoints.entries -> Save.getBooleanOrElse(Checkpoints.ContrastKey, false))
      loaded.foreach { case (_, contrast) => highContrast = contrast }
      val slots = loaded.toOption.map(_._1).getOrElse(Vector.empty)
      val latest = SaveSlots.latest(slots)

      screen(context, "01 / FLIGHT LOG", "Signal Run", "Pick a slot for your next signal run.") { p =>
        slots.zipWithIndex.foreach { case ((id, slot), index) =>
          val x = 64f + index * 392f
          val newest = latest.exists(_._1 == id)
          p.rect(x, 274f, 368f, 216f, panel)
          p.rect(x, 274f, 368f, 5f, if(newest) accent else muted)
          label(p, s"SLOT 0$id", x + 24f, 300f, 20f, muted)
          slot match {
            case Slot.Empty =>
              label(p, "Empty", x + 24f, 350f, 30f, Color.White)
              label(p, s"[$id] New game", x + 24f, 432f, 20f, accent)
            case Slot.Saved(Checkpoint(progress, updatedAt, _)) =>
              label(p, summary(progress), x + 24f, 350f, 28f, Color.White)
              label(p, utc.format(Instant.ofEpochMilli(updatedAt)), x + 24f, 396f, 18f, muted)
              val action = if(newest) s"[$id] Open latest save" else s"[$id] Open save"
              label(p, action, x + 24f, 432f, 20f, accent)
            case Slot.Unreadable =>
              label(p, "Unreadable", x + 24f, 350f, 30f, Color.White)
              label(p, "Save kept unchanged", x + 24f, 432f, 18f, muted)
          }
        }
        val status = if(loaded.isFailure) "Could not read the save file. No slots were changed."
          else if(latest.isEmpty) "No checkpoint yet. Start an empty slot."
          else "[C] Continue latest checkpoint"
        label(p, status, 64f, 556f, 22f, if(latest.nonEmpty) accent else muted)
        label(p, "[O] Options", 64f, 602f, 22f, Color.White)
      }
      onKey(context, slotKeys ++ Vector(Keys.C, Keys.O)) {
        case Keys.O => context.runtime.loadScene(Options)
        case Keys.C => latest.foreach { case (id, checkpoint) =>
          context.runtime.loadScene(new Run(id, checkpoint.value))
        }
        case key => slots.lift(slotKeys.indexOf(key)).foreach {
          case (id, Slot.Empty) => context.runtime.loadScene(new Run(id, Progress()))
          case (id, Slot.Saved(checkpoint)) => context.runtime.loadScene(new Run(id, checkpoint.value))
          case (_, Slot.Unreadable) => ()
        }
      }
    }
  }

  private final class Run(id: String, progress: Progress) extends Scene {
    override def load(context: GameContext)(using Scope): Unit = {
      var collected = 0
      screen(context, s"02 / SLOT 0$id", "Collect signals", summary(progress)) { p =>
        for(i <- 0 until 3) {
          val x = 64f + i * 124f
          p.rect(x, 298f, 100f, 100f, if(i < collected) accent else panel)
        }
        label(p, s"$collected / 3 collected", 64f, 436f, 28f, Color.White)
        label(p, "[Space] Collect a signal     [Esc] Leave without saving", 64f, 556f, 22f, muted)
      }
      onKey(context, Vector(Keys.Space, Keys.Escape)) {
        case Keys.Space =>
          collected += 1
          if(collected == 3) context.runtime.loadScene(new Victory(id, progress.reward))
        case Keys.Escape => context.runtime.loadScene(Title)
        case _ => ()
      }
    }
  }

  private final class Victory(id: String, reward: Progress) extends Scene {
    override def load(context: GameContext)(using Scope): Unit = {
      var error = false
      screen(context, s"03 / SLOT 0$id", "Victory", "Three signals recovered. You earned 50 XP.") { p =>
        p.rect(64f, 274f, 764f, 136f, panel)
        p.rect(64f, 274f, 5f, 136f, accent)
        label(p, "PENDING CHECKPOINT", 88f, 296f, 20f, accent)
        label(p, summary(reward), 88f, 330f, 36f, Color.White)
        label(p, "[Enter] Save and return     [Esc] Discard reward", 64f, 530f, 22f, Color.White)
        if(error) label(p, "Could not save. Retry or discard.", 64f, 578f, 22f, accent)
      }
      onKey(context, Vector(Keys.Enter, Keys.Escape)) {
        case Keys.Enter =>
          // This is the only progress write. Landing on this screen does not save.
          Try(checkpoints.commit(id, reward, checkpointTimeMillis)) match {
            case Success(_) => context.runtime.loadScene(Title)
            case Failure(_) => error = true
          }
        case Keys.Escape => context.runtime.loadScene(Title)
        case _ => ()
      }
    }
  }

  private object Options extends Scene {
    override def load(context: GameContext)(using Scope): Unit = {
      var draft = highContrast
      var error = false
      screen(context, "04 / PREFERENCES", "Options", "Display preferences apply to every slot.") { p =>
        p.rect(64f, 274f, 764f, 136f, panel)
        label(p, "HIGH CONTRAST", 88f, 296f, 20f, muted)
        label(p, if(draft) "On" else "Off", 88f, 330f, 36f, accent)
        label(p, "[Space] Toggle     [Enter] Apply     [Esc] Cancel", 64f, 530f, 22f, Color.White)
        if(error) label(p, "Could not apply settings. Retry or cancel.", 64f, 578f, 22f, accent)
      }
      onKey(context, Vector(Keys.Space, Keys.Enter, Keys.Escape)) {
        case Keys.Space => draft = !draft
        case Keys.Enter =>
          Try(Save.putBoolean(Checkpoints.ContrastKey, draft)) match {
            case Success(_) => context.runtime.loadScene(Title)
            case Failure(_) => error = true
          }
        case Keys.Escape => context.runtime.loadScene(Title)
        case _ => ()
      }
    }
  }

  private def summary(progress: Progress): String = s"Level ${progress.level} / ${progress.xp} XP"
  private def accent: Color = if(highContrast) Color(1f, 0.88f, 0.35f) else Color(0.30f, 0.89f, 0.77f)
  private def muted: Color = if(highContrast) Color.White else Color(0.59f, 0.69f, 0.79f)
  private def panel: Color = if(highContrast) Color(0.12f, 0.12f, 0.12f) else Color(0.10f, 0.16f, 0.22f)

  private def label(p: Painter2D, text: String, x: Float, y: Float, size: Float, color: Color): Unit =
    p.text(text, Vec2(x, y), size, color)

  private def screen(context: GameContext, section: String, title: String, subtitle: String)
      (draw: Painter2D => Unit)(using Scope): Unit = {
    context.addSystem(Stage.Render, GameSystem("signal-run.screen") {
      summon[GameContext].global[Render2D].screen() { p =>
        val background = if(highContrast) Color(0f, 0f, 0f) else Color(0.04f, 0.07f, 0.11f)
        p.rect(0f, 0f, p.screenSize.x, p.screenSize.y, background)
        p.rect(64f, 64f, 1152f, 3f, accent)
        label(p, section, 64f, 92f, 18f, accent)
        p.text(title, Vec2(64f, 126f), 64f, Color.White, bold = true)
        label(p, subtitle, 64f, 206f, 24f, muted)
        draw(p)
      }
    })
  }

  private def onKey(context: GameContext, keys: Vector[Keys.Key])(act: Keys.Key => Unit)(using Scope): Unit = {
    // Do not repeat the key that opened the new scene while it is still held.
    def pressed: Set[Keys.Key] = keys.iterator.filter(Input.isKeyPressed).toSet
    var held = pressed
    context.addSystem(Stage.Update, GameSystem("signal-run.keys") {
      val now = pressed
      keys.find(key => now.contains(key) && !held.contains(key)).foreach(act)
      held = now
    })
  }
}
