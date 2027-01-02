// What the Metal backend calls from Scala, in sgl/metal/MetalBridge.scala.
//
// Everything is to be called from the main thread. A pointer returned as void *
// is an object that belongs to the caller, until it is given to the function
// that deletes it, which for textures, meshes and shapes is sgl_metal_delete().
#ifndef SGL_METAL_H
#define SGL_METAL_H

#include <stdint.h>

// The device and the frames, in sgl_metal.m.

// Prepares Metal. Returns 0 when it cannot, and sgl_metal_error() says why.
int sgl_metal_start(void);
void sgl_metal_stop(void);
// Why the last call that failed did.
const char *sgl_metal_error(void);

// Draws to a CAMetalLayer from now on. Without a layer, frames are drawn to a
// texture and can only be read back.
void sgl_metal_set_layer(void *layer);
// Whether the layer is on the screen. When it is not, frames are drawn to a
// texture, as waiting for the screen would block.
void sgl_metal_set_visible(int visible);
// The size of the frames in pixels, from the next one on.
void sgl_metal_resize(int width, int height);

// Starts a frame, cleared to black. A frame that will be read back has to say so.
int sgl_metal_begin_frame(int readable);
// Ends it and shows it. With a buffer, which has to have width * height * 4
// bytes, waits for it and writes its pixels there, as RGBA from the top left.
// Returns 0 if it fails.
int sgl_metal_end_frame(uint8_t *rgba, int length);

int sgl_metal_max_texture_size(void);

// How a texture is read: its pixels blended rather than the nearest one taken,
// from smaller versions of it where it is drawn small, and again and again
// beyond its edges rather than their last pixels.
enum { SGL_LINEAR = 1, SGL_MIPMAPS = 2, SGL_REPEAT = 4, SGL_TEXTURE_KINDS = 8 };

// A texture of RGBA pixels, or a transparent one without any.
void *sgl_metal_create_texture(int width, int height, const uint8_t *rgba, int flags);
// A texture from an image file. Its width and height are written to size.
void *sgl_metal_load_texture(const uint8_t *file, int length, int flags, int *size);
void sgl_metal_update_texture(void *texture, int x, int y, int width, int height, const uint8_t *rgba);
// What was drawn already keeps what it needs of it.
void sgl_metal_delete(void *object);

// Shapes, in sgl_metal.m, for whatever was begun last. Nothing happens outside a
// frame.

// Begins drawing the canvas on the screen. A vertex has 9 floats: the position
// from -1 to 1, the position in the texture, the color, and the slot of the
// texture, 0 for none.
void sgl_metal_canvas_begin(void);
// Triangles to draw next.
void sgl_metal_vertices(const float *vertices, int length);
// The texture of a slot, counted from 1.
void sgl_metal_texture(int slot, void *texture);
void sgl_metal_draw(int first, int count);
// Limits what is drawn from now on, in pixels from the top left.
void sgl_metal_clip(int left, int top, int right, int bottom);

// The glyphs of a font file, in sgl_font.m.

void *sgl_font_open(const uint8_t *file, int length);
void sgl_font_close(void *font);
// The size of a glyph and where it is from the start of the baseline, down and
// to the right: width, height, left and top. Returns 0 if there is nothing to draw.
int sgl_font_measure(void *font, int code_point, int pixel_size, int *box);
// Writes how much of each pixel of that box is covered.
void sgl_font_draw(void *font, int code_point, int pixel_size, const int *box, uint8_t *alpha);

// Sounds and music, in sgl_audio.m.

// A sound is decoded once, and played by as many players as needed.
void *sgl_audio_load_sound(const char *path);
// The same sound, that much faster and higher.
void *sgl_audio_sound_at_rate(void *sound, float rate);
void sgl_audio_delete_sound(void *sound);
void *sgl_audio_sound_player(void *sound);
// A player of a file that is decoded as it plays.
void *sgl_audio_file_player(const char *path);
void sgl_audio_delete_player(void *player);
// Starts from where it was paused, or from the start.
int sgl_audio_play(void *player);
void sgl_audio_pause(void *player);
void sgl_audio_stop(void *player);
int sgl_audio_is_playing(void *player);
void sgl_audio_set_volume(void *player, float volume);
// How many more times to play, -1 for as long as it is not stopped.
void sgl_audio_set_loops(void *player, int loops);

// Writes a line to the log of the system, which is also the terminal of a program
// started from one. In sgl_metal.m.
void sgl_log(const char *line);

// Opens a page in the browser, in sgl_window.m or sgl_ios.m.
int sgl_open_url(const char *url);

// The window: of macOS in sgl_window.m, and the screen of iOS in sgl_ios.m.

int sgl_window_width(void);
int sgl_window_height(void);
// How many pixels there are for a point.
float sgl_window_scale(void);
// What the edges of the screen hide, in pixels: left, top, right and bottom.
void sgl_window_safe_area(int *insets);
void sgl_window_set_title(const char *title);
// In the order of sgl.MouseCursor.
void sgl_window_set_cursor(int cursor);
void sgl_window_copy_text(const char *text);
// The text on the clipboard, or NULL, until the next call.
const char *sgl_window_paste_text(void);

// Only on macOS, where the game asks for what happened.

enum {
  SGL_EVENT_KEY_DOWN = 1,  // code of the key, character it types without modifiers
  SGL_EVENT_KEY_UP = 2,
  SGL_EVENT_KEY_REPEATED = 3,
  SGL_EVENT_TEXT = 4,         // sgl_window_event_text()
  SGL_EVENT_MOUSE_MOVED = 5,  // x, y
  SGL_EVENT_MOUSE_DOWN = 6,   // x, y, button
  SGL_EVENT_MOUSE_UP = 7,
  SGL_EVENT_SCROLLED = 8,  // whether in pixels, and the amounts
  SGL_EVENT_RESIZED = 9,   // width, height
  SGL_EVENT_FOCUSED = 10,  // whether it is
  SGL_EVENT_CLOSE = 11,
};

// Opens a window and draws in it. With high_dpi it has all the pixels of a
// Retina display, and otherwise one for each point.
int sgl_window_open(int width, int height, const char *title, int resizable, int high_dpi);
void sgl_window_close(void);
// Takes what happened from the system.
void sgl_window_poll(void);
// The next event: its type and three numbers in values, and two in amounts.
// Returns 0 when there is none left.
int sgl_window_next_event(int *values, float *amounts);
// The text of the last event, until the next one is taken.
const char *sgl_window_event_text(void);

// Only on iOS, where the system tells the game of what happens.

// Has frames drawn on the screen from now on, that many a second, or as many as
// the screen has with 0.
void sgl_ios_attach(int fps);

// The folder of the files that the app writes, which players do not see.
const char *sgl_ios_data_directory(void);

// These are in Scala, in sgl/metal/MetalIOSApp.scala.

enum { SGL_TOUCH_DOWN = 0, SGL_TOUCH_MOVED = 1, SGL_TOUCH_UP = 2, SGL_TOUCH_CANCELLED = 3 };

// Starts the runtime of Scala, before anything else. Returns 0 when it did.
int ScalaNativeInit(void);
// Creates the game. In the Scala that sgl_ios_app generates.
void sgl_ios_create(void);
void sgl_ios_frame(void);
void sgl_ios_resized(int width, int height);
void sgl_ios_touch(int type, int x, int y, int pointer);
// Whether the game has the attention of the player.
void sgl_ios_set_active(int active);
// Whether something else, such as a call, has taken the audio.
void sgl_ios_set_audio_interrupted(int interrupted);
void sgl_ios_dispose(void);

#endif
