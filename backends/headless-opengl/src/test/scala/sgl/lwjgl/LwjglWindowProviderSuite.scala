package sgl.lwjgl

import org.scalatest.funsuite.AnyFunSuite

class LwjglWindowProviderSuite extends AnyFunSuite {
  import LwjglWindowProvider.pointerPixel

  test("a pointer is in the pixels of the framebuffer, on a display that is scaled or not") {
    // Not scaled: the coordinates of the window are pixels.
    assert(pointerPixel(0.0, 800, 800) == 0)
    assert(pointerPixel(399.6, 800, 800) == 399)
    // A Retina screen: two pixels to a coordinate.
    assert(pointerPixel(0.0, 800, 1600) == 0)
    assert(pointerPixel(399.5, 800, 1600) == 799)
    assert(pointerPixel(799.9, 800, 1600) == 1599)
    // A scale that is not whole.
    assert(pointerPixel(100.0, 800, 1200) == 150)
    // Outside of the window, while a button is held.
    assert(pointerPixel(-0.5, 800, 1600) == -1)
    // A window whose size is not known yet.
    assert(pointerPixel(12.7, 0, 1600) == 12)
  }
}
