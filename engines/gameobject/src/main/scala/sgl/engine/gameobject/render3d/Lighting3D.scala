package sgl.engine.gameobject.render3d

import stainless.lang.StaticChecks

import sgl.engine.gameobject.{Color, ComponentOf}
import sgl.engine.gameobject.spatial3d.GameObject3D

// Meshes are lit by the scene while it has a light: the AmbientLight3D global,
// or an active DirectionalLight3D or PointLight3D. Without one, they keep the
// fixed shading they always had. Light colors are linear RGB, alpha ignored,
// scaled by their intensity.

/** Light that reaches every surface equally, from no direction. It is a global
  * of the world, like `ClearColor`: `builder.setGlobal(AmbientLight3D(...))`
  * for the whole game, or `context.setGlobal` for one scene. It also turns the
  * scene lighting on by itself.
  */
final case class AmbientLight3D(color: Color = Color.White, intensity: Float = 0.2f) {
  StaticChecks.require(intensity >= 0f)
}

/** Fog that what is drawn in 3D fades into with its distance from the camera: none up to
  * `start` world units away, then more and more of `color` up to `end`, from
  * where it has that color alone. It is a global of the world, like
  * [[AmbientLight3D]], set the same way, and there is no fog without it.
  *
  * The color is the one seen on the screen, not a light: give it the color of
  * the sky, or of `ClearColor`, for what is far to fade into the background.
  * Its alpha is ignored. The fog works with or without lights. Billboards
  * and painted drawings are fogged too, each pixel by its own distance, and
  * keep how translucent they are.
  */
final case class Fog3D(color: Color, start: Float, end: Float) {
  require(start.isFinite && start >= 0f, "Fog start must be non-negative and finite")
  require(end.isFinite && end > start, "Fog end must be finite and beyond its start")
}

/** A sun: light from far away along its object's local -Z, like the view of a
  * [[Camera3D]], which parents rotate too. Its position only places the shadow
  * volume.
  *
  * One directional light lights the scene. Of several active ones, one is
  * used and the others are ignored, and which one is not specified.
  */
final class DirectionalLight3D(
    obj: GameObject3D,
    var color: Color = Color.White,
    var intensity: Float = 1f,
    var active: Boolean = true,
    var shadows: Option[ShadowMap3D] = None
) extends ComponentOf(obj) with Rendered3D {
  StaticChecks.require(intensity >= 0f)
}

/** Light from its object's world position, which fades by
  * `(1 - distance / range)^2` and is gone beyond `range` world units. It casts
  * no shadow.
  *
  * At most [[PointLight3D.MaxActive]] point lights light a frame: among the
  * active ones with a positive range and intensity, those closest to the
  * camera. Which of equally close ones is not specified.
  */
final class PointLight3D(
    obj: GameObject3D,
    var range: Float,
    var color: Color = Color.White,
    var intensity: Float = 1f,
    var active: Boolean = true
) extends ComponentOf(obj) with Rendered3D {
  StaticChecks.require(range >= 0f)
  StaticChecks.require(intensity >= 0f)
}

object PointLight3D {
  /** How many point lights a frame uses: the mesh shader has room for four. */
  val MaxActive: Int = 4
}

/** Shadows of a [[DirectionalLight3D]], cast and received by the meshes. A
  * mesh drawn with `castsShadow` off, as a [[MeshRenderer]] can be, still
  * receives them.
  *
  * Only what is inside a cube around the light's object takes part: a cube of
  * `halfExtent` world units from its middle to each face, with a face toward
  * the light. It does not roll with the light's object. What is outside casts no shadow and is lit as if unshadowed. The
  * cube is not fitted to the camera: center the light's object on the area to
  * shadow, and move it with that area.
  *
  * The `resolution` texels of the map's side cover the cube's width, so the
  * smaller the cube, the sharper the shadows; the device's largest texture
  * caps it. `bias` is the depth, in world units, that a surface may be behind
  * the depth in the map and still be lit, which keeps surfaces from shadowing
  * themselves. The renderer adds what the slope of a surface needs to it.
  *
  * The defaults suit a scene some twenty units across, made of objects about a
  * unit large: scale `halfExtent` and `bias` with your scene.
  */
final case class ShadowMap3D(resolution: Int = 1024, halfExtent: Float = 12f, bias: Float = 0.02f) {
  require(resolution > 0, "Shadow map resolution must be positive")
  require(halfExtent.isFinite && halfExtent > 0f, "Shadow map half extent must be positive and finite")
  require(bias.isFinite && bias >= 0f, "Shadow map bias must be non-negative and finite")
}
