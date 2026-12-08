package sgl.engine.gameobject.render3d

import sgl.engine.gameobject.World
import sgl.geometry.{Mat4, Vec3}

private[gameobject] object ActiveCamera3D {
  def find(world: World): Option[Camera3D] = {
    var result: Option[Camera3D] = None
    world.index[Camera3D].foreach { camera =>
      if(camera.active && result.forall(existing => camera.priority > existing.priority)) {
        result = Some(camera)
      }
    }
    result
  }

  def column(matrix: Mat4, i: Int): Vec3 = {
    val v = matrix.values
    Vec3(v(4 * i), v(4 * i + 1), v(4 * i + 2))
  }

  // Clip w equals positive view depth for a perspective projection.
  def depth(viewProjection: Mat4, point: Vec3): Float =
    CameraViewport.transformComponent(viewProjection.values, point, 1f, 3)
}
