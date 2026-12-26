package sgl.metal

import scalanative.unsafe._

/** The Objective-C part of the backend: see sgl_metal.h for what each does. */
@extern
private[metal] object MetalBridge {
  def sgl_metal_start(): CInt = extern
  def sgl_metal_stop(): Unit = extern
  def sgl_metal_error(): CString = extern
  def sgl_metal_resize(width: CInt, height: CInt): Unit = extern
  // It waits for the screen.
  @blocking def sgl_metal_begin_frame(readable: CInt): CInt = extern
  @blocking def sgl_metal_end_frame(rgba: Ptr[Byte], length: CInt): CInt = extern
  def sgl_metal_max_texture_size(): CInt = extern
  def sgl_metal_create_texture(width: CInt, height: CInt, rgba: Ptr[Byte], flags: CInt): Ptr[Byte] = extern
  def sgl_metal_load_texture(file: Ptr[Byte], length: CInt, flags: CInt, size: Ptr[CInt]): Ptr[Byte] = extern
  def sgl_metal_update_texture(texture: Ptr[Byte], x: CInt, y: CInt, width: CInt, height: CInt, rgba: Ptr[Byte]): Unit = extern
  def sgl_metal_delete(resource: Ptr[Byte]): Unit = extern

  def sgl_metal_canvas_begin(): Unit = extern
  def sgl_metal_vertices(vertices: Ptr[CFloat], length: CInt): Unit = extern
  def sgl_metal_texture(slot: CInt, texture: Ptr[Byte]): Unit = extern
  def sgl_metal_draw(first: CInt, count: CInt): Unit = extern
  def sgl_metal_clip(left: CInt, top: CInt, right: CInt, bottom: CInt): Unit = extern

  def sgl_font_open(file: Ptr[Byte], length: CInt): Ptr[Byte] = extern
  def sgl_font_close(font: Ptr[Byte]): Unit = extern
  def sgl_font_measure(font: Ptr[Byte], codePoint: CInt, pixelSize: CInt, box: Ptr[CInt]): CInt = extern
  def sgl_font_draw(font: Ptr[Byte], codePoint: CInt, pixelSize: CInt, box: Ptr[CInt], alpha: Ptr[Byte]): Unit = extern

  def sgl_audio_load_sound(path: CString): Ptr[Byte] = extern
  def sgl_audio_sound_at_rate(sound: Ptr[Byte], rate: CFloat): Ptr[Byte] = extern
  def sgl_audio_delete_sound(sound: Ptr[Byte]): Unit = extern
  def sgl_audio_sound_player(sound: Ptr[Byte]): Ptr[Byte] = extern
  def sgl_audio_file_player(path: CString): Ptr[Byte] = extern
  def sgl_audio_delete_player(player: Ptr[Byte]): Unit = extern
  def sgl_audio_play(player: Ptr[Byte]): CInt = extern
  def sgl_audio_pause(player: Ptr[Byte]): Unit = extern
  def sgl_audio_stop(player: Ptr[Byte]): Unit = extern
  def sgl_audio_is_playing(player: Ptr[Byte]): CInt = extern
  def sgl_audio_set_volume(player: Ptr[Byte], volume: CFloat): Unit = extern
  def sgl_audio_set_loops(player: Ptr[Byte], loops: CInt): Unit = extern

  def sgl_log(line: CString): Unit = extern
  def sgl_open_url(url: CString): CInt = extern

  def sgl_window_open(width: CInt, height: CInt, title: CString, resizable: CInt, highDpi: CInt): CInt = extern
  def sgl_window_close(): Unit = extern
  def sgl_window_width(): CInt = extern
  def sgl_window_height(): CInt = extern
  def sgl_window_scale(): CFloat = extern
  def sgl_window_safe_area(insets: Ptr[CInt]): Unit = extern
  @blocking def sgl_window_poll(): Unit = extern
  def sgl_window_next_event(values: Ptr[CInt], amounts: Ptr[CFloat]): CInt = extern
  def sgl_window_event_text(): CString = extern
  def sgl_window_set_title(title: CString): Unit = extern
  def sgl_window_set_cursor(cursor: CInt): Unit = extern
  def sgl_window_copy_text(text: CString): Unit = extern
  def sgl_window_paste_text(): CString = extern
}

/** Texts between Scala and Objective-C, which are in UTF-8. */
private[metal] object MetalText {
  import java.nio.charset.StandardCharsets.UTF_8

  def apply(text: CString): String = fromCString(text, UTF_8)

  def withCString[A](text: String)(f: CString => A): A = Zone.acquire { implicit zone => f(toCString(text, UTF_8)) }

  def lastError: String = apply(MetalBridge.sgl_metal_error())
}
