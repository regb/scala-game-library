// Draws a green triangle over a red clear into an offscreen texture, and reads a pixel back.
// It tells whether a machine has a Metal device that compiles shaders and renders.
import Foundation
import Metal

guard let device = MTLCreateSystemDefaultDevice() else {
  print("no Metal device")
  exit(1)
}
print("device: \(device.name), headless: \(device.isHeadless), lowPower: \(device.isLowPower)")

let size = 64
let textureDescriptor = MTLTextureDescriptor.texture2DDescriptor(
  pixelFormat: .rgba8Unorm, width: size, height: size, mipmapped: false)
textureDescriptor.usage = [.renderTarget]
textureDescriptor.storageMode = .private
let target = device.makeTexture(descriptor: textureDescriptor)!

let source = """
#include <metal_stdlib>
using namespace metal;
struct Out { float4 position [[position]]; };
vertex Out vs(uint id [[vertex_id]]) {
  float2 p[3] = { float2(-1.0, -1.0), float2(3.0, -1.0), float2(-1.0, 3.0) };
  Out o;
  o.position = float4(p[id], 0.0, 1.0);
  return o;
}
fragment float4 fs() { return float4(0.0, 1.0, 0.0, 1.0); }
"""
let library = try! device.makeLibrary(source: source, options: nil)
let pipelineDescriptor = MTLRenderPipelineDescriptor()
pipelineDescriptor.vertexFunction = library.makeFunction(name: "vs")
pipelineDescriptor.fragmentFunction = library.makeFunction(name: "fs")
pipelineDescriptor.colorAttachments[0].pixelFormat = .rgba8Unorm
let pipeline = try! device.makeRenderPipelineState(descriptor: pipelineDescriptor)

let pass = MTLRenderPassDescriptor()
pass.colorAttachments[0].texture = target
pass.colorAttachments[0].loadAction = .clear
pass.colorAttachments[0].clearColor = MTLClearColor(red: 1, green: 0, blue: 0, alpha: 1)
pass.colorAttachments[0].storeAction = .store

let queue = device.makeCommandQueue()!
let commands = queue.makeCommandBuffer()!
let encoder = commands.makeRenderCommandEncoder(descriptor: pass)!
encoder.setRenderPipelineState(pipeline)
encoder.drawPrimitives(type: .triangle, vertexStart: 0, vertexCount: 3)
encoder.endEncoding()

let buffer = device.makeBuffer(length: size * size * 4, options: .storageModeShared)!
let blit = commands.makeBlitCommandEncoder()!
blit.copy(
  from: target, sourceSlice: 0, sourceLevel: 0,
  sourceOrigin: MTLOrigin(x: 0, y: 0, z: 0), sourceSize: MTLSize(width: size, height: size, depth: 1),
  to: buffer, destinationOffset: 0, destinationBytesPerRow: size * 4, destinationBytesPerImage: size * size * 4)
blit.endEncoding()
commands.commit()
commands.waitUntilCompleted()
if let error = commands.error {
  print("render failed: \(error)")
  exit(1)
}

let pixels = buffer.contents().bindMemory(to: UInt8.self, capacity: size * size * 4)
let middle = (size / 2 * size + size / 2) * 4
print("pixel in the middle: \(pixels[middle]) \(pixels[middle + 1]) \(pixels[middle + 2]) \(pixels[middle + 3])")
exit(pixels[middle] == 0 && pixels[middle + 1] == 255 ? 0 : 1)
