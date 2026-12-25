#import <AppKit/AppKit.h>
#import <QuartzCore/CAMetalLayer.h>

#include "sgl_metal.h"

@interface SGLEvent : NSObject {
 @public
  int values[4];
  float amounts[2];
  NSString *text;
}
@end
@implementation SGLEvent
@end

@interface SGLView : NSView <NSTextInputClient>
@end

@interface SGLWindowDelegate : NSObject <NSApplicationDelegate, NSWindowDelegate>
@end

static NSWindow *gWindow;
static SGLView *gView;
static SGLWindowDelegate *gDelegate;
static NSCursor *gCursor;
static BOOL gHighDpi;
static NSMutableArray<SGLEvent *> *gEvents;
static char *gEventText;
static char *gPastedText;

static SGLEvent *SGLQueue(int type, int a, int b, int c) {
  SGLEvent *event = [SGLEvent new];
  event->values[0] = type;
  event->values[1] = a;
  event->values[2] = b;
  event->values[3] = c;
  [gEvents addObject:event];
  return event;
}

float sgl_window_scale(void) {
  @autoreleasepool {
    return gHighDpi && gWindow != nil ? (float)gWindow.backingScaleFactor : 1;
  }
}

int sgl_window_width(void) {
  @autoreleasepool {
    return (int)round(gView.bounds.size.width * sgl_window_scale());
  }
}

int sgl_window_height(void) {
  @autoreleasepool {
    return (int)round(gView.bounds.size.height * sgl_window_scale());
  }
}

// Nothing covers a window.
void sgl_window_safe_area(int *insets) { memset(insets, 0, 4 * sizeof(int)); }

static void SGLResized(void) {
  int width = sgl_window_width();
  int height = sgl_window_height();
  sgl_metal_resize(width, height);
  // Only the last size matters while an edge is dragged.
  if(gEvents.lastObject != nil && gEvents.lastObject->values[0] == SGL_EVENT_RESIZED) [gEvents removeLastObject];
  SGLQueue(SGL_EVENT_RESIZED, width, height, 0);
}

@implementation SGLView {
  // What an input method is composing.
  NSString *_marked;
}

- (CALayer *)makeBackingLayer {
  CAMetalLayer *layer = [CAMetalLayer layer];
  // Without high_dpi a pixel covers a square of them on a Retina display.
  layer.magnificationFilter = kCAFilterNearest;
  return layer;
}

- (BOOL)isFlipped {
  return YES;
}

- (BOOL)acceptsFirstResponder {
  return YES;
}

- (BOOL)acceptsFirstMouse:(NSEvent *)event {
  return YES;
}

- (void)resetCursorRects {
  [self addCursorRect:self.bounds cursor:gCursor ?: NSCursor.arrowCursor];
}

- (void)updateTrackingAreas {
  [super updateTrackingAreas];
  if(self.trackingAreas.count > 0) return;
  NSTrackingAreaOptions options = NSTrackingMouseMoved | NSTrackingActiveInKeyWindow | NSTrackingInVisibleRect;
  [self addTrackingArea:[[NSTrackingArea alloc] initWithRect:NSZeroRect options:options owner:self userInfo:nil]];
}

// The mouse.

- (void)queueMouse:(int)type event:(NSEvent *)event {
  BOOL right = event.type == NSEventTypeRightMouseDown || event.type == NSEventTypeRightMouseUp;
  int button = right ? 1 : type == SGL_EVENT_MOUSE_MOVED ? 0 : (int)event.buttonNumber;
  NSPoint point = [self convertPoint:event.locationInWindow fromView:nil];
  CGFloat scale = sgl_window_scale();
  SGLQueue(type, (int)floor(point.x * scale), (int)floor(point.y * scale), button);
}

- (void)mouseMoved:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_MOVED event:event];
}
- (void)mouseDragged:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_MOVED event:event];
}
- (void)rightMouseDragged:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_MOVED event:event];
}
- (void)otherMouseDragged:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_MOVED event:event];
}
- (void)mouseDown:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_DOWN event:event];
}
- (void)rightMouseDown:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_DOWN event:event];
}
- (void)otherMouseDown:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_DOWN event:event];
}
- (void)mouseUp:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_UP event:event];
}
- (void)rightMouseUp:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_UP event:event];
}
- (void)otherMouseUp:(NSEvent *)event {
  [self queueMouse:SGL_EVENT_MOUSE_UP event:event];
}

- (void)scrollWheel:(NSEvent *)event {
  BOOL pixels = event.hasPreciseScrollingDeltas;
  float scale = pixels ? sgl_window_scale() : 1;
  if(event.scrollingDeltaX == 0 && event.scrollingDeltaY == 0) return;
  SGLEvent *queued = SGLQueue(SGL_EVENT_SCROLLED, pixels, 0, 0);
  // AppKit counts up and to the left.
  queued->amounts[0] = 0 - (float)event.scrollingDeltaX * scale;
  queued->amounts[1] = 0 - (float)event.scrollingDeltaY * scale;
}

// The keyboard.

- (void)keyDown:(NSEvent *)event {
  NSString *character = [event charactersByApplyingModifiers:0];
  SGLQueue(event.isARepeat ? SGL_EVENT_KEY_REPEATED : SGL_EVENT_KEY_DOWN, event.keyCode, character.length > 0 ? [character characterAtIndex:0] : 0, 0);
  // Has the text input system call insertText, with what several keys compose.
  [self interpretKeyEvents:@[ event ]];
}

- (void)keyUp:(NSEvent *)event {
  NSString *character = [event charactersByApplyingModifiers:0];
  SGLQueue(SGL_EVENT_KEY_UP, event.keyCode, character.length > 0 ? [character characterAtIndex:0] : 0, 0);
}

- (void)flagsChanged:(NSEvent *)event {
  // Which of the two is pressed is only in the part of the flags that comes
  // from the device: NX_DEVICELSHIFTKEYMASK and the like.
  static const struct {
    unsigned short key;
    NSUInteger mask;
  } modifiers[] = {{56, 0x2}, {60, 0x4}, {59, 0x1}, {62, 0x2000}, {58, 0x20}, {61, 0x40}, {55, 0x8}, {54, 0x10}};
  for(size_t i = 0; i < sizeof(modifiers) / sizeof(modifiers[0]); i++) {
    if(modifiers[i].key == event.keyCode)
      SGLQueue(event.modifierFlags & modifiers[i].mask ? SGL_EVENT_KEY_DOWN : SGL_EVENT_KEY_UP, event.keyCode, 0, 0);
  }
}

- (void)insertText:(id)string replacementRange:(NSRange)range {
  NSString *text = [string isKindOfClass:[NSAttributedString class]] ? [string string] : string;
  _marked = nil;
  // Keys such as the arrows are characters for AppKit.
  if(text.length == 0 || ([text characterAtIndex:0] >= 0xF700 && [text characterAtIndex:0] <= 0xF8FF)) return;
  SGLQueue(SGL_EVENT_TEXT, 0, 0, 0)->text = [text copy];
}

// Otherwise the system beeps for keys that are not text.
- (void)doCommandBySelector:(SEL)selector {
}

- (void)setMarkedText:(id)string selectedRange:(NSRange)selected replacementRange:(NSRange)range {
  NSString *text = [string isKindOfClass:[NSAttributedString class]] ? [string string] : string;
  _marked = text.length > 0 ? [text copy] : nil;
}
- (void)unmarkText {
  _marked = nil;
}
- (BOOL)hasMarkedText {
  return _marked != nil;
}
- (NSRange)markedRange {
  return _marked == nil ? NSMakeRange(NSNotFound, 0) : NSMakeRange(0, _marked.length);
}
- (NSRange)selectedRange {
  return NSMakeRange(NSNotFound, 0);
}
- (NSAttributedString *)attributedSubstringForProposedRange:(NSRange)range actualRange:(NSRangePointer)actual {
  return nil;
}
- (NSArray<NSAttributedStringKey> *)validAttributesForMarkedText {
  return @[];
}
- (NSUInteger)characterIndexForPoint:(NSPoint)point {
  return NSNotFound;
}
- (NSRect)firstRectForCharacterRange:(NSRange)range actualRange:(NSRangePointer)actual {
  // Where the window of an input method goes: the game does not say where it writes.
  NSRect bottom = NSMakeRect(0, self.bounds.size.height, 0, 0);
  return [self.window convertRectToScreen:[self convertRect:bottom toView:nil]];
}

@end

@implementation SGLWindowDelegate

- (BOOL)windowShouldClose:(NSWindow *)window {
  // The game says whether it closes.
  SGLQueue(SGL_EVENT_CLOSE, 0, 0, 0);
  return NO;
}

- (NSApplicationTerminateReply)applicationShouldTerminate:(NSApplication *)application {
  SGLQueue(SGL_EVENT_CLOSE, 0, 0, 0);
  return NSTerminateCancel;
}

- (void)windowDidResize:(NSNotification *)notification {
  SGLResized();
}

- (void)windowDidChangeBackingProperties:(NSNotification *)notification {
  if(gHighDpi) SGLResized();
}

- (void)windowDidChangeOcclusionState:(NSNotification *)notification {
  sgl_metal_set_visible((gWindow.occlusionState & NSWindowOcclusionStateVisible) != 0);
}

- (void)windowDidBecomeKey:(NSNotification *)notification {
  SGLQueue(SGL_EVENT_FOCUSED, 1, 0, 0);
}

- (void)windowDidResignKey:(NSNotification *)notification {
  SGLQueue(SGL_EVENT_FOCUSED, 0, 0, 0);
}

@end

static NSMenu *SGLMenu(NSString *name) {
  NSMenu *app = [NSMenu new];
  [app addItemWithTitle:[@"Hide " stringByAppendingString:name] action:@selector(hide:) keyEquivalent:@"h"];
  [app addItem:NSMenuItem.separatorItem];
  [app addItemWithTitle:[@"Quit " stringByAppendingString:name] action:@selector(terminate:) keyEquivalent:@"q"];
  NSMenuItem *item = [NSMenuItem new];
  item.submenu = app;
  NSMenu *menu = [NSMenu new];
  [menu addItem:item];
  return menu;
}

int sgl_window_open(int width, int height, const char *title, int resizable, int high_dpi) {
  @autoreleasepool {
    NSString *name = @(title);
    gHighDpi = high_dpi != 0;
    gEvents = [NSMutableArray array];
    gDelegate = [SGLWindowDelegate new];
    // A key that is held repeats, instead of offering accents.
    [NSUserDefaults.standardUserDefaults registerDefaults:@{@"ApplePressAndHoldEnabled" : @NO}];

    [NSApplication sharedApplication];
    // A program that is not in a bundle would have no menu and no focus.
    [NSApp setActivationPolicy:NSApplicationActivationPolicyRegular];
    NSApp.delegate = gDelegate;
    NSApp.mainMenu = SGLMenu(name);
    [NSApp finishLaunching];

    NSWindowStyleMask style = NSWindowStyleMaskTitled | NSWindowStyleMaskClosable | NSWindowStyleMaskMiniaturizable;
    if(resizable) style |= NSWindowStyleMaskResizable;
    gWindow = [[NSWindow alloc] initWithContentRect:NSMakeRect(0, 0, width, height) styleMask:style backing:NSBackingStoreBuffered defer:NO];
    if(gWindow == nil) return 0;
    gWindow.releasedWhenClosed = NO;
    gWindow.title = name;
    gWindow.delegate = gDelegate;
    gView = [[SGLView alloc] initWithFrame:NSMakeRect(0, 0, width, height)];
    gView.wantsLayer = YES;
    gWindow.contentView = gView;
    [gWindow makeFirstResponder:gView];
    [gWindow center];

    sgl_metal_set_layer((__bridge void *)gView.layer);
    [gWindow makeKeyAndOrderFront:nil];
    [NSApp activateIgnoringOtherApps:YES];
    sgl_metal_resize(sgl_window_width(), sgl_window_height());
    sgl_metal_set_visible((gWindow.occlusionState & NSWindowOcclusionStateVisible) != 0);
    return 1;
  }
}

void sgl_window_close(void) {
  @autoreleasepool {
    gWindow.delegate = nil;
    NSApp.delegate = nil;
    [gWindow close];
    gWindow = nil;
    gView = nil;
    gDelegate = nil;
    gEvents = nil;
  }
}

void sgl_window_poll(void) {
  @autoreleasepool {
    while(YES) {
      NSEvent *event = [NSApp nextEventMatchingMask:NSEventMaskAny untilDate:nil inMode:NSDefaultRunLoopMode dequeue:YES];
      if(event == nil) break;
      // AppKit does not tell windows of keys released while Command is pressed.
      if(event.type == NSEventTypeKeyUp && event.modifierFlags & NSEventModifierFlagCommand) [gWindow sendEvent:event];
      else [NSApp sendEvent:event];
    }
  }
}

int sgl_window_next_event(int *values, float *amounts) {
  @autoreleasepool {
    SGLEvent *event = gEvents.firstObject;
    if(event == nil) return 0;
    [gEvents removeObjectAtIndex:0];
    memcpy(values, event->values, sizeof(event->values));
    memcpy(amounts, event->amounts, sizeof(event->amounts));
    free(gEventText);
    gEventText = event->text == nil ? NULL : strdup(event->text.UTF8String);
    return 1;
  }
}

const char *sgl_window_event_text(void) { return gEventText == NULL ? "" : gEventText; }

void sgl_window_set_title(const char *title) {
  @autoreleasepool {
    gWindow.title = @(title);
  }
}

void sgl_window_set_cursor(int cursor) {
  @autoreleasepool {
    switch(cursor) {
      case 1: gCursor = NSCursor.IBeamCursor; break;
      case 2: gCursor = NSCursor.pointingHandCursor; break;
      case 3: gCursor = NSCursor.crosshairCursor; break;
      // There is no cursor with four arrows.
      case 4: gCursor = NSCursor.openHandCursor; break;
      case 5: gCursor = NSCursor.resizeLeftRightCursor; break;
      case 6: gCursor = NSCursor.resizeUpDownCursor; break;
      default: gCursor = NSCursor.arrowCursor;
    }
    [gWindow invalidateCursorRectsForView:gView];
  }
}

void sgl_window_copy_text(const char *text) {
  @autoreleasepool {
    [NSPasteboard.generalPasteboard clearContents];
    [NSPasteboard.generalPasteboard setString:@(text) forType:NSPasteboardTypeString];
  }
}

const char *sgl_window_paste_text(void) {
  @autoreleasepool {
    NSString *text = [NSPasteboard.generalPasteboard stringForType:NSPasteboardTypeString];
    free(gPastedText);
    gPastedText = text == nil ? NULL : strdup(text.UTF8String);
    return gPastedText;
  }
}

int sgl_open_url(const char *address) {
  @autoreleasepool {
    NSURL *url = [NSURL URLWithString:@(address)];
    return url != nil && [NSWorkspace.sharedWorkspace openURL:url];
  }
}
