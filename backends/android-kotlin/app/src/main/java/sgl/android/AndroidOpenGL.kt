package sgl.android

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20.*
import android.opengl.GLES30
import android.opengl.GLES30.glBindVertexArray
import android.opengl.GLES30.glDeleteVertexArrays
import android.opengl.GLES30.glGenVertexArrays
import java.nio.ByteBuffer
import java.nio.ByteOrder
import sgl.GlyphRasterizer
import sgl.proxy.OpenGLProxy
import sgl.proxy.ProxyDepthTarget
import sgl.proxy.ProxyTexture
import sgl.util.DefaultLoader
import sgl.util.Loader

internal class AndroidOpenGL(
    private val context: Context,
    private val enqueue: (Runnable) -> Unit,
) : OpenGLProxy {
    override fun dispatch(task: Runnable) = enqueue(task)

    private inline fun query(read: (IntArray) -> Unit) = IntArray(1).also(read)[0]
    private fun generate(gen: (Int, IntArray, Int) -> Unit) = query { gen(1, it, 0) }
    override fun maxTextureSize() = query { glGetIntegerv(GL_MAX_TEXTURE_SIZE, it, 0) }
    override fun maxTextureUnits() = query { glGetIntegerv(GL_MAX_TEXTURE_IMAGE_UNITS, it, 0) }

    override fun viewport(x: Int, y: Int, width: Int, height: Int) = glViewport(x, y, width, height)
    override fun enable(capability: Int) = glEnable(capability)
    override fun disable(capability: Int) = glDisable(capability)
    override fun cullFace(mode: Int) = glCullFace(mode)
    override fun blendFunc(source: Int, destination: Int) = glBlendFunc(source, destination)
    override fun blendFuncSeparate(sourceRGB: Int, destinationRGB: Int, sourceAlpha: Int, destinationAlpha: Int) = glBlendFuncSeparate(sourceRGB, destinationRGB, sourceAlpha, destinationAlpha)
    override fun depthMask(write: Boolean) = glDepthMask(write)
    override fun scissor(x: Int, y: Int, width: Int, height: Int) = glScissor(x, y, width, height)
    override fun clearColor(red: Float, green: Float, blue: Float, alpha: Float) = glClearColor(red, green, blue, alpha)
    override fun clear(mask: Int) = glClear(mask)
    override fun createShader(shaderType: Int) = glCreateShader(shaderType)
    override fun shaderSource(shader: Int, source: String) = glShaderSource(shader, source)
    override fun compileShader(shader: Int) = glCompileShader(shader)
    override fun getShaderParameter(shader: Int, parameter: Int) = query { glGetShaderiv(shader, parameter, it, 0) }
    override fun getShaderInfoLog(shader: Int) = glGetShaderInfoLog(shader)
    override fun deleteShader(shader: Int) = glDeleteShader(shader)
    override fun createProgram() = glCreateProgram()
    override fun attachShader(program: Int, shader: Int) = glAttachShader(program, shader)
    override fun linkProgram(program: Int) = glLinkProgram(program)
    override fun getProgramParameter(program: Int, parameter: Int) = query { glGetProgramiv(program, parameter, it, 0) }
    override fun getProgramInfoLog(program: Int) = glGetProgramInfoLog(program)
    override fun useProgram(program: Int) = glUseProgram(program)
    override fun deleteProgram(program: Int) = glDeleteProgram(program)
    override fun genVertexArray() = generate(::glGenVertexArrays)
    override fun bindVertexArray(vertexArray: Int) = glBindVertexArray(vertexArray)
    override fun deleteVertexArray(vertexArray: Int) = glDeleteVertexArrays(1, intArrayOf(vertexArray), 0)
    override fun genBuffer() = generate(::glGenBuffers)
    override fun bindBuffer(target: Int, buffer: Int) = glBindBuffer(target, buffer)
    override fun deleteBuffer(buffer: Int) = glDeleteBuffers(1, intArrayOf(buffer), 0)
    override fun getAttribLocation(program: Int, name: String) = glGetAttribLocation(program, name)
    override fun getUniformLocation(program: Int, name: String) = glGetUniformLocation(program, name)
    override fun uniformMatrix4fv(location: Int, transpose: Boolean, value: FloatArray) = glUniformMatrix4fv(location, 1, transpose, value, 0)
    override fun uniform1i(location: Int, value: Int) = glUniform1i(location, value)
    override fun uniform1f(location: Int, value: Float) = glUniform1f(location, value)
    override fun enableVertexAttribArray(index: Int) = glEnableVertexAttribArray(index)
    override fun vertexAttribPointer(index: Int, size: Int, dataType: Int, normalized: Boolean, stride: Int, offset: Long) = glVertexAttribPointer(index, size, dataType, normalized, stride, Math.toIntExact(offset))
    override fun genTexture() = generate(::glGenTextures)
    override fun activeTexture(texture: Int) = glActiveTexture(texture)
    override fun bindTexture(target: Int, texture: Int) = glBindTexture(target, texture)
    override fun deleteTexture(texture: Int) = glDeleteTextures(1, intArrayOf(texture), 0)
    override fun texParameteri(target: Int, parameter: Int, value: Int) = glTexParameteri(target, parameter, value)
    override fun createRenderTexture(width: Int, height: Int) = upload(width, height, null, GL_LINEAR)
    override fun bindFramebuffer(framebuffer: Int) = glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
    override fun deleteFramebuffer(framebuffer: Int) = glDeleteFramebuffers(1, intArrayOf(framebuffer), 0)
    override fun drawArrays(mode: Int, first: Int, count: Int) = glDrawArrays(mode, first, count)
    override fun drawElements(mode: Int, count: Int, dataType: Int, offset: Long) = glDrawElements(mode, count, dataType, Math.toIntExact(offset))

    // glBufferData copies synchronously. Reuse staging memory across batches.
    private var staging = ByteBuffer.allocateDirect(0)
    private fun buffer(bytes: Int): ByteBuffer {
        if (bytes > staging.capacity()) {
            staging = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())
        }
        staging.clear()
        return staging
    }

    override fun bufferDataFloat(target: Int, data: FloatArray, length: Int, usage: Int) {
        require(length in 0..data.size)
        val bytes = length * 4
        val floats = buffer(bytes).asFloatBuffer()
        floats.put(data, 0, length)
        floats.rewind()
        glBufferData(target, bytes, floats, usage)
    }

    override fun bufferDataShort(target: Int, data: ShortArray, usage: Int) {
        val shorts = buffer(data.size * 2).asShortBuffer()
        shorts.put(data)
        shorts.rewind()
        glBufferData(target, data.size * 2, shorts, usage)
    }

    private fun pixels(width: Int, height: Int, rgba: ByteArray): ByteBuffer {
        require(width > 0 && height > 0 && width.toLong() * height * 4 == rgba.size.toLong())
        return ByteBuffer.wrap(rgba)
    }

    override fun texSubImage2D(target: Int, x: Int, y: Int, width: Int, height: Int, rgba: ByteArray) {
        glTexSubImage2D(target, 0, x, y, width, height, GL_RGBA, GL_UNSIGNED_BYTE, pixels(width, height, rgba))
    }

    override fun createTexture(width: Int, height: Int, rgba: ByteArray) =
        upload(width, height, pixels(width, height, rgba), GL_NEAREST)

    private fun upload(width: Int, height: Int, data: ByteBuffer?, sampling: Int): Int {
        require(width > 0 && height > 0)
        val id = newTexture(sampling)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, data)
        return id
    }

    private fun newTexture(sampling: Int): Int {
        val id = genTexture()
        bindTexture(GL_TEXTURE_2D, id)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, sampling)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, sampling)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        return id
    }

    override fun createDepthTarget(width: Int, height: Int): ProxyDepthTarget {
        require(width > 0 && height > 0)
        val texture = newTexture(GL_NEAREST)
        try {
            glTexImage2D(GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, width, height, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, null)
            bindTexture(GL_TEXTURE_2D, 0)
            return ProxyDepthTarget(framebuffer(texture, GL_DEPTH_ATTACHMENT), texture)
        } catch (error: Throwable) {
            deleteTexture(texture)
            throw error
        }
    }

    override fun genFramebuffer(texture: Int): Int = framebuffer(texture, GL_COLOR_ATTACHMENT0)

    private fun framebuffer(texture: Int, attachment: Int): Int {
        val id = generate(::glGenFramebuffers)
        bindFramebuffer(id)
        glFramebufferTexture2D(GL_FRAMEBUFFER, attachment, GL_TEXTURE_2D, texture, 0)
        if (attachment == GL_DEPTH_ATTACHMENT) {
            GLES30.glDrawBuffers(1, intArrayOf(GL_NONE), 0)
            GLES30.glReadBuffer(GL_NONE)
        }
        val status = glCheckFramebufferStatus(GL_FRAMEBUFFER)
        bindFramebuffer(0)
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            deleteFramebuffer(id)
            error("Incomplete framebuffer: $status")
        }
        return id
    }

    override fun loadTexture(path: String, sampling: Int, mipmaps: Boolean): Loader<ProxyTexture> =
        loadBitmap(sampling, mipmaps) { options ->
            context.assets.open(path).use {
                requireNotNull(BitmapFactory.decodeStream(it, null, options)) { "Invalid texture $path" }
            }
        }

    override fun loadEncodedTexture(encoded: ByteArray, sampling: Int, mipmaps: Boolean): Loader<ProxyTexture> =
        loadBitmap(sampling, mipmaps) { options ->
            requireNotNull(BitmapFactory.decodeByteArray(encoded, 0, encoded.size, options)) { "Invalid encoded texture" }
        }

    private fun loadBitmap(
        sampling: Int, mipmaps: Boolean, decode: (BitmapFactory.Options) -> android.graphics.Bitmap,
    ): Loader<ProxyTexture> {
        val result = DefaultLoader<ProxyTexture>()
        AndroidAsync.execute {
            try {
                // SGL selects the density. Keep atlas pixels exact and straight-alpha.
                val options = BitmapFactory.Options().apply {
                    inScaled = false
                    inPremultiplied = false
                    inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                }
                val bitmap = decode(options)
                val width = bitmap.width
                val height = bitmap.height
                val data = ByteBuffer.allocateDirect(width * height * 4)
                try {
                    check(bitmap.rowBytes == width * 4)
                    bitmap.copyPixelsToBuffer(data)
                    data.rewind()
                } finally {
                    bitmap.recycle()
                }
                dispatch {
                    try {
                        val id = upload(width, height, data, sampling)
                        if (mipmaps) glGenerateMipmap(GL_TEXTURE_2D)
                        result.success(ProxyTexture(id, width, height))
                    } catch (error: Throwable) {
                        result.failure(error)
                    }
                }
            } catch (error: Throwable) {
                result.failure(error)
            }
        }
        return result.loader()
    }

    override fun loadRasterizer(bytes: ByteArray): Loader<GlyphRasterizer> =
        AndroidAsync.loader { AndroidGlyphRasterizer(context, bytes) }
}
