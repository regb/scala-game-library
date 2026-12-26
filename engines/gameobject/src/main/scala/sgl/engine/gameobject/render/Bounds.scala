package sgl.engine.gameobject.render

/** Boxes around meshes, to leave out what is not seen. A box is the least then
  * the greatest corner around the vertices, in the space of the mesh, and null
  * for a mesh without vertices.
  */
private[gameobject] object Bounds {
  /** The box of position/normal/UV vertices. */
  def of(vertices: Array[Float]): Array[Float] = {
    if(vertices.length < 8) return null
    val bounds = Array(vertices(0), vertices(1), vertices(2), vertices(0), vertices(1), vertices(2))
    var i = 8
    while(i + 2 < vertices.length) {
      var axis = 0
      while(axis < 3) {
        val value = vertices(i + axis)
        // A position that is not a number leaves the mesh without bounds.
        if(value.isNaN) return null
        if(value < bounds(axis)) bounds(axis) = value
        if(value > bounds(axis + 3)) bounds(axis + 3) = value
        axis += 1
      }
      i += 8
    }
    if(bounds.exists(v => v.isNaN || v.isInfinite)) null else bounds
  }

  /** Whether a box is all beyond one side of what `m` shows of its space:
    * the view of a camera, or the cube of a shadow map.
    */
  def outsideClip(m: Array[Float], bounds: Array[Float]): Boolean = {
    if(bounds == null) return false
    // A bit per side a corner is beyond: one shared by all eight corners has
    // the whole box beyond that side.
    var shared = 0x3f
    var corner = 0
    while(corner < 8 && shared != 0) {
      val x = bounds(if((corner & 1) == 0) 0 else 3)
      val y = bounds(if((corner & 2) == 0) 1 else 4)
      val z = bounds(if((corner & 4) == 0) 2 else 5)
      val cx = m(0) * x + m(4) * y + m(8) * z + m(12)
      val cy = m(1) * x + m(5) * y + m(9) * z + m(13)
      val cz = m(2) * x + m(6) * y + m(10) * z + m(14)
      val cw = m(3) * x + m(7) * y + m(11) * z + m(15)
      var beyond = 0
      if(cx < -cw) beyond |= 1
      if(cx > cw) beyond |= 2
      if(cy < -cw) beyond |= 4
      if(cy > cw) beyond |= 8
      if(cz < -cw) beyond |= 16
      if(cz > cw) beyond |= 32
      // A corner that is not a number is beyond nothing: the mesh is drawn.
      shared &= beyond
      corner += 1
    }
    shared != 0
  }
}
