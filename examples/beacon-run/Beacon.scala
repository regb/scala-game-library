package sgl.examples.beacon

import stainless.lang.StaticChecks._
import sgl.Input
import sgl.engine.gameobject._
import sgl.engine.gameobject.render2d._
import sgl.geometry.Vec2

/** Optional observation of the state used to draw a frame. */
private[beacon] trait CoastProbe {
  def record(tile: Int, collected: Int, lit: Boolean): Unit
}

final case class Coast(stars: Set[Int], required: Int) extends Scene {
  override def load(context: GameContext)(using Scope): Unit = {
    val probe = context.world.globals.getOption[CoastProbe]
    var tile = 0
    require(0 <= tile && tile <= 2)
    var remaining = stars
    var held = false

    var tapped = false
    Input.setInputProcessor(new sgl.InputProcessor {
      override def touchDown(x: Int, y: Int, pointer: Int): Boolean = {
        tapped = true
        true
      }
    })

    context.addSystem(Stage.Update, GameSystem("collect") {
      val right = Input.isKeyPressed(Input.Keys.Right)
      if((tapped || (right && !held)) && tile < 2) {
        tile += 1
        remaining -= tile
      }
      tapped = false
      held = right
    })

    context.addSystem(Stage.Render, GameSystem("draw") {
      val collected = stars.size - remaining.size
      val lit = collected >= required
      probe.foreach(_.record(tile, collected, lit))
      summon[GameContext].global[Render2D].screen() { painter =>
        Shore.draw(painter, tile, remaining, lit)
      }
    })
  }
}

trait BeaconRun extends OpenGLGameObjectApp {
  override def configure(game: GameBuilder): Unit =
    game.install(Render2DModule)
      .setInitialScene(Coast(
        stars = Set(1, 2),
        required = 2
      ))
}

private object Shore {
  def draw(p: Painter2D, tile: Int, stars: Set[Int], lit: Boolean): Unit = {
    require(0 <= tile && tile <= 2)
    val scale = math.min(p.screenSize.x / 160f, p.screenSize.y / 80f)
    val left = (p.screenSize.x - 160f * scale) / 2f
    val top = (p.screenSize.y - 80f * scale) / 2f
    def box(x: Int, y: Int, w: Int, h: Int, rgb: Int): Unit = {
      require(w >= 0 && h >= 0)
      def channel(shift: Int): Float = {
        require(0 <= shift && shift <= 16)
        ((rgb >> shift) & 255) / 255f
      }.ensuring(value => 0f <= value && value <= 1f)
      def at(i: Int, j: Int) = Vec2(left + i * scale, top + j * scale)
      p.quad(at(x, y), at(x + w, y), at(x + w, y + h), at(x, y + h), Color(channel(16), channel(8), channel(0)))
    }
    val ink = 0x171634
    val snow = 0xfff3ce
    val gold = 0xffd456
    val red = 0xff5060
    val teal = 0x58f6cf
    val purple = 0x494481
    val sky = 0x272454
    box(0, 0, 160, 80, sky)
    for(i <- 0 until 38) box(i * 47 % 160, i * i * 13 % 40, 1, 1, 0x9694df)
    box(22, 9, 10, 10, snow)
    box(24, 7, 6, 14, snow)
    box(20, 11, 14, 6, snow)
    box(25, 6, 10, 10, sky)
    box(0, 39, 160, 19, purple)
    box(0, 45, 160, 13, 0x945183)
    box(0, 51, 160, 7, 0xff866e)
    for(i <- 0 until 20) {
      val h = 3 + i * 17 % 9
      box(i * 8, 58 - h, 8, h, 0x393468)
    }
    box(0, 58, 160, 22, 0x194373)
    for(i <- 0 until 50) box(i * 37 % 160, 59 + i * 7 % 21, 5, 1, 0x3976a2)
    for(i <- 0 until 5) {
      val x = i * 32
      box(x + 14, 62, 5, 13, ink)
      box(x, 60, 31, 5, ink)
      box(x, 60, 31, 2, 0xe79865)
      box(x + 1, 62, 29, 2, 0x994657)
    }
    // Lighthouse
    box(126, 33, 20, 27, snow)
    box(126, 39, 20, 6, red)
    box(126, 51, 20, 6, red)
    box(139, 33, 7, 27, 0x9c7290)
    box(133, 51, 6, 9, ink)
    box(123, 31, 26, 3, ink)
    box(127, 18, 18, 13, ink)
    for(i <- 0 to 5) box(125 + i * 2, 18 - i * 2, 22 - i * 4, 2, red)
    if(lit) {
      for(i <- 0 until 10) box(i * 13, 14 + i, 13, 23 - i * 2, 0xffbc48)
      box(0, 24, 132, 3, snow)
    }
    box(129, 21, 14, 9, if(lit) gold else purple)
    box(133, 22, 6, 7, if(lit) snow else sky)

    for(i <- stars) {
      val x = 16 + i * 32
      for(j <- -7 to 7) {
        val r = 7 - j.abs
        box(x - r, 49 + j, 2 * r + 1, 1, gold)
      }
      box(x - 1, 45, 3, 9, snow)
      box(x - 4, 48, 9, 3, snow)
    }
    // Courier
    val x = 16 + tile * 32
    box(x - 1, 38, 2, 6, ink)
    box(x - 2, 37, 4, 4, red)
    box(x - 8, 43, 16, 10, teal)
    box(x - 5, 45, 13, 6, ink)
    box(x - 2, 46, 2, 3, snow)
    box(x + 4, 46, 2, 3, snow)
    box(x - 6, 53, 12, 5, teal)
    box(x - 10, 53, 17, 2, red)
    box(x - 13, 51, 5, 3, red)
    box(x - 6, 58, 5, 2, ink)
    box(x + 2, 58, 5, 2, ink)
  }
}

object Wiring {
  def wire(platform: sgl.proxy.OpenGLPlatformProxy): sgl.proxy.ProxiedGameApp =
    new sgl.proxy.WiredOpenGLPlatform(platform) with BeaconRun
}
