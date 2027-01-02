package sgl.engine.gameobject.render

import sgl.engine.gameobject.{Color, World}
import sgl.engine.gameobject.render3d.{AmbientLight3D, DirectionalLight3D, PointLight3D, ShadowMap3D}
import sgl.geometry.{Mat4, Vec3}

/** How the sun sees what it shadows. The bias is in the depth of the map, which
  * goes from 0 to 1, while the matrix has depths from -1 to 1, as in OpenGL.
  */
private[gameobject] final case class ShadowPass(resolution: Int, lightViewProjection: Mat4, depthBias: Float)

/** The lights of a scene, as the shader of meshes takes them. They are gathered
  * again every frame.
  */
private[gameobject] final class SceneLights {
  /** The columns are the ambient color; the direction toward the sun; the sun's
    * color, with in w the depth bias of its shadow map, negative without one.
    */
  val values = new Array[Float](16)
  /** A point light per column: its position with its range in w, 0 for an
    * unused column.
    */
  val pointPositions = new Array[Float](4 * PointLight3D.MaxActive)
  /** The colors of the same point lights. */
  val pointColors = new Array[Float](4 * PointLight3D.MaxActive)

  // The point lights closest to the camera, closest first, and the squares of
  // their distances.
  private val closestPoints = new Array[PointLight3D](PointLight3D.MaxActive)
  private val closestDistances = new Array[Float](PointLight3D.MaxActive)
  private var shadowOfSun: Option[ShadowPass] = None

  /** The shadow map that the sun asks for. */
  def shadow: Option[ShadowPass] = shadowOfSun

  /** Gathers the lights of a frame seen from `cameraPosition`. False when no
    * light is on, which leaves meshes to their fixed shading.
    */
  def gather(world: World, cameraPosition: Vec3, maxTextureSize: Int): Boolean = {
    shadowOfSun = None
    val ambient = world.globals.getOption[AmbientLight3D]
    var sun: DirectionalLight3D = null
    world.index[DirectionalLight3D].foreach(light => if(sun == null && light.active) sun = light)
    var anyPoint = false
    var count = 0
    world.index[PointLight3D].foreach { light =>
      anyPoint ||= light.active
      if(light.active && light.range > 0f && light.intensity > 0f) {
        val at = light.globalMatrix.values
        val dx = at(12) - cameraPosition.x
        val dy = at(13) - cameraPosition.y
        val dz = at(14) - cameraPosition.z
        val distance = dx * dx + dy * dy + dz * dz
        // Kept sorted by distance. An equally close light goes after those
        // already there, so the first attached stays.
        if(count < closestPoints.length || distance < closestDistances(count - 1)) {
          var i = scala.math.min(count, closestPoints.length - 1)
          while(i > 0 && closestDistances(i - 1) > distance) {
            closestPoints(i) = closestPoints(i - 1)
            closestDistances(i) = closestDistances(i - 1)
            i -= 1
          }
          closestPoints(i) = light
          closestDistances(i) = distance
          count = scala.math.min(count + 1, closestPoints.length)
        }
      }
    }
    if(ambient.isEmpty && sun == null && !anyPoint) return false

    java.util.Arrays.fill(values, 0f)
    java.util.Arrays.fill(pointPositions, 0f)
    java.util.Arrays.fill(pointColors, 0f)
    def putColor(to: Array[Float], offset: Int, color: Color, intensity: Float): Unit = {
      to(offset) = color.red * intensity
      to(offset + 1) = color.green * intensity
      to(offset + 2) = color.blue * intensity
    }
    ambient.foreach(light => putColor(values, 0, light.color, light.intensity))

    var i = 0
    while(i < count) {
      val light = closestPoints(i)
      val at = light.globalMatrix.values
      pointPositions(i * 4) = at(12)
      pointPositions(i * 4 + 1) = at(13)
      pointPositions(i * 4 + 2) = at(14)
      pointPositions(i * 4 + 3) = light.range
      putColor(pointColors, i * 4, light.color, light.intensity)
      closestPoints(i) = null
      i += 1
    }

    shadowOfSun = Option(sun).flatMap { sun =>
      val placed = sun.globalMatrix.values
      // The light shines along its -Z axis: +Z points toward it.
      val towardLight = Vec3(placed(8), placed(9), placed(10)).normalized
      if(towardLight.length == 0f) None
      else {
        values(4) = towardLight.x
        values(5) = towardLight.y
        values(6) = towardLight.z
        putColor(values, 8, sun.color, sun.intensity)
        sun.shadows.map(settings => shadowPass(settings, towardLight, Vec3(placed(12), placed(13), placed(14)), maxTextureSize))
      }
    }
    true
  }

  /** How the light sees the cube of `settings.halfExtent` around `center`:
    * from the face toward the light, at depth 0, to the opposite one, at 1.
    */
  private def shadowPass(settings: ShadowMap3D, towardLight: Vec3, center: Vec3, maxTextureSize: Int): ShadowPass = {
    val resolution = scala.math.min(maxTextureSize, settings.resolution)
    val up = if(scala.math.abs(towardLight.y) > 0.98f) Vec3.UnitZ else Vec3.UnitY
    val rotation = Mat4.lookAt(Vec3.Zero, towardLight * -1f, up)
    // The cube moves across the map by whole texels, so that the edges of the
    // shadows stay where they are while the light's object moves.
    val r = rotation.values
    val texel = 2f * settings.halfExtent / resolution
    def snapped(value: Float): Float = scala.math.floor(value / texel).toFloat * texel
    val x = snapped(r(0) * center.x + r(4) * center.y + r(8) * center.z)
    val y = snapped(r(1) * center.x + r(5) * center.y + r(9) * center.z)
    val z = r(2) * center.x + r(6) * center.y + r(10) * center.z
    val view = Mat4.translation(-x, -y, -z) * rotation
    val scale = 1f / settings.halfExtent
    // The depth of the map spans the cube's 2 * halfExtent.
    ShadowPass(resolution, Mat4.scale(scale, scale, -scale) * view, settings.bias * scale * 0.5f)
  }
}
