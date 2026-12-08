package sgl.engine.gameobject.spatial3d

import sgl.engine.gameobject.{Component, ComponentOf, GameContext, GameObject, Hierarchy, Scope, TypedObject, World}
import sgl.geometry.{Mat4, Quaternion, Vec3}

// The 3D spatial layer, written against the public API of the core package.
// See the spatial2d package for the 2D counterpart.

final case class Transform3D(
    position: Vec3 = Vec3.Zero,
    rotation: Quaternion = Quaternion.Identity,
    scale: Vec3 = Vec3.One
) {
  def matrix: Mat4 = Mat4.trs(position, rotation, scale)
}

object Transform3D {
  val Identity: Transform3D = Transform3D()

  /** A transform at `eye` facing `target`, for cameras and anything else that
    * looks along its local -Z axis. `up` says which way is overhead and must
    * not be parallel to the viewing direction.
    */
  def lookAt(eye: Vec3, target: Vec3, up: Vec3 = Vec3.UnitY): Transform3D =
    Transform3D(position = eye, rotation = Quaternion.lookAlong(target - eye, up))
}

/** Optional 3D spatial capability. Non-spatial game objects do not need one. */
final class Spatial3D private[spatial3d] (override val owner: GameObject, var local: Transform3D)
    extends Component with Hierarchy[Spatial3D] {

  // Matrix-authored imports retain their exact affine transform. Ordinary
  // objects and TRS-authored imports have only the editable local TRS.
  private[gameobject] var importedMatrix: Option[Mat4] = None

  /** Local-to-parent matrix. For a matrix-authored node, `local` is an offset
    * in the node's authored coordinate system.
    */
  def localMatrix: Mat4 = importedMatrix.fold(local.matrix)(_ * local.matrix)

  /** Local-to-world matrix, computed from the current parent chain. */
  def globalMatrix: Mat4 = parent.fold(localMatrix)(_.globalMatrix * localMatrix)
}

object Spatial3D {
  // Spatial operations for any object known to have a Spatial3D. Being in this
  // companion, they are found without an import wherever such an object is used.
  extension [Has <: Spatial3D](obj: TypedObject[Has]) {
    def spatial: Spatial3D = obj.get[Spatial3D]
    def local: Transform3D = obj.spatial.local
    def globalMatrix: Mat4 = obj.spatial.globalMatrix
    def parent: Option[Spatial3D] = obj.spatial.parent
    def children: Vector[Spatial3D] = obj.spatial.children
    def setParent(parent: GameObject3D): Unit = obj.spatial.setParent(parent.spatial)
    def clearParent(): Unit = obj.spatial.clearParent()

    /** Places this object under `parent` and returns it, for use in a chain. */
    def childOf(parent: GameObject3D): TypedObject[Has] = {
      obj.spatial.setParent(parent.spatial)
      obj
    }
  }

  // The same reads for a component built from such an object.
  extension [Has <: Spatial3D](component: ComponentOf[Has]) {
    def spatial: Spatial3D = component.obj.spatial
    def local: Transform3D = component.obj.spatial.local
    def globalMatrix: Mat4 = component.obj.spatial.globalMatrix
  }
}

/** A game object statically known to have a [[Spatial3D]]. It is a
  * [[TypedObject]] like any other: `attach` grows its type, and a component
  * that needs a spatial asks for a `GameObject3D` in its constructor.
  */
type GameObject3D = TypedObject[Spatial3D]

extension (world: World) {
  def spawn3D(name: String, transform: Transform3D = Transform3D.Identity)(using scope: Scope): GameObject3D =
    TypedObject(world.createObject(name)).attachPlain(new Spatial3D(_, transform))
}

// Creation helpers for code that holds a GameContext. Only one overload of a
// name may declare default arguments, hence the explicit pair.
extension (context: GameContext) {
  def spawn3D(name: String)(using Scope): GameObject3D =
    context.world.spawn3D(name)

  def spawn3D(name: String, transform: Transform3D)(using Scope): GameObject3D =
    context.world.spawn3D(name, transform)
}
