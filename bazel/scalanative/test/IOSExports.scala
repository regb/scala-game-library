package sgl.examples.ios

import scala.scalanative.unsafe.*

object IOSExports {
  @exported("sgl_add")
  def add(left: CInt, right: CInt): CInt = left + right
}
