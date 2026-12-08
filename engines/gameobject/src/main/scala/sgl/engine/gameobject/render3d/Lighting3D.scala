package sgl.engine.gameobject.render3d

import sgl.engine.gameobject.{Color, ComponentOf}
import sgl.engine.gameobject.spatial3d.GameObject3D

/** Uniform light that adds no shadows. Active ambient lights add together.
  * Lights use linear RGB (alpha is ignored) and non-negative intensity.
  * Attaching any light, even an inactive one, replaces the legacy mesh lighting.
  */
final class AmbientLight3D(
    obj: GameObject3D,
    var color: Color = Color.White,
    var intensity: Float = 0.2f,
    var active: Boolean = true
) extends ComponentOf(obj) with Rendered3D

/** A sun that shines along its object's local -Z, like [[Camera3D]]. The
  * first active directional light with positive intensity is used. Position
  * matters only for shadows, and the object's parents also move the light.
  */
final class DirectionalLight3D(
    obj: GameObject3D,
    var color: Color = Color.White,
    var intensity: Float = 1f,
    var active: Boolean = true,
    var shadows: Option[ShadowMap3D] = None
) extends ComponentOf(obj) with Rendered3D

/** A light at its object's world position. Its diffuse contribution fades by
  * `(1 - distance / range)^2` within `range` world units, and is zero beyond
  * it. Only the first [[PointLight3D.MaxActive]] active point lights with
  * positive intensity and range are used. Point lights do not cast shadows.
  */
final class PointLight3D(
    obj: GameObject3D,
    var range: Float,
    var color: Color = Color.White,
    var intensity: Float = 1f,
    var active: Boolean = true
) extends ComponentOf(obj) with Rendered3D

object PointLight3D {
  val MaxActive: Int = 4
}

/** Opts a directional light into shadows from opaque meshes. `resolution` is
  * the width and height in texels, capped by the device's texture limit.
  * `halfExtent` is the distance from the light's world position to each side
  * of its light-aligned shadow volume. Include both casters and receivers in
  * that volume. Outside it, the light is unshadowed. `bias` is the depth
  * tolerance in world units; increase it if surfaces shadow themselves.
  */
final case class ShadowMap3D(resolution: Int = 1024, halfExtent: Float = 12f, bias: Float = 0.02f) {
  require(resolution > 0, "Shadow map resolution must be positive")
  require(halfExtent.isFinite && halfExtent > 0f, "Shadow map half extent must be positive and finite")
  require(bias.isFinite && bias >= 0f, "Shadow map bias must be non-negative and finite")
}
