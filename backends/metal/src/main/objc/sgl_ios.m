#import <AVFoundation/AVFoundation.h>
#import <QuartzCore/CADisplayLink.h>
#import <QuartzCore/CAMetalLayer.h>
#import <UIKit/UIKit.h>

#include "sgl_metal.h"

// The most touches that a game is told of at once.
enum { POINTERS = 10 };

@interface SGLView : UIView
@end

@interface SGLViewController : UIViewController
@end

@interface SGLSceneDelegate : UIResponder <UIWindowSceneDelegate>
@property(nonatomic, strong) UIWindow *window;
@end

@interface SGLAppDelegate : UIResponder <UIApplicationDelegate>
@end

static SGLView *gView;
static CADisplayLink *gDisplayLink;
static BOOL gCreated;
static BOOL gActive;
static char *gPastedText;

static CGFloat SGLScale(void) {
  UIScreen *screen = gView.window.windowScene.screen;
  // Not the scale, which has the display draw another number of pixels than it
  // has on some devices.
  return screen == nil ? 1 : screen.nativeScale;
}

float sgl_window_scale(void) {
  @autoreleasepool {
    return (float)SGLScale();
  }
}

int sgl_window_width(void) {
  @autoreleasepool {
    return (int)round(gView.bounds.size.width * SGLScale());
  }
}

int sgl_window_height(void) {
  @autoreleasepool {
    return (int)round(gView.bounds.size.height * SGLScale());
  }
}

void sgl_window_safe_area(int *insets) {
  @autoreleasepool {
    UIEdgeInsets area = gView.safeAreaInsets;
    CGFloat scale = SGLScale();
    insets[0] = (int)ceil(area.left * scale);
    insets[1] = (int)ceil(area.top * scale);
    insets[2] = (int)ceil(area.right * scale);
    insets[3] = (int)ceil(area.bottom * scale);
  }
}

// A phone shows neither.
void sgl_window_set_title(const char *title) {}
void sgl_window_set_cursor(int cursor) {}

void sgl_window_copy_text(const char *text) {
  @autoreleasepool {
    UIPasteboard.generalPasteboard.string = @(text);
  }
}

const char *sgl_window_paste_text(void) {
  @autoreleasepool {
    NSString *text = UIPasteboard.generalPasteboard.string;
    free(gPastedText);
    gPastedText = text == nil ? NULL : strdup(text.UTF8String);
    return gPastedText;
  }
}

int sgl_open_url(const char *address) {
  @autoreleasepool {
    NSURL *url = [NSURL URLWithString:@(address)];
    if(url == nil) return 0;
    [UIApplication.sharedApplication openURL:url options:@{} completionHandler:nil];
    return 1;
  }
}

void sgl_ios_attach(int fps) {
  @autoreleasepool {
    sgl_metal_set_layer((__bridge void *)gView.layer);
    sgl_metal_resize(sgl_window_width(), sgl_window_height());

    gDisplayLink = [CADisplayLink displayLinkWithTarget:gView selector:@selector(drawFrame)];
    float most = (float)gView.window.windowScene.screen.maximumFramesPerSecond;
    float rate = fps > 0 ? MIN((float)fps, most) : most;
    gDisplayLink.preferredFrameRateRange = CAFrameRateRangeMake(MIN(rate, 30), rate, rate);
    gDisplayLink.paused = !gActive;
    // Also while the system follows a gesture.
    [gDisplayLink addToRunLoop:NSRunLoop.mainRunLoop forMode:NSRunLoopCommonModes];
  }
}

const char *sgl_ios_data_directory(void) {
  static char *path;
  @autoreleasepool {
    if(path == NULL) {
      // A new app does not have it yet.
      NSError *error = nil;
      NSURL *url = [NSFileManager.defaultManager URLForDirectory:NSApplicationSupportDirectory
                                                        inDomain:NSUserDomainMask
                                               appropriateForURL:nil
                                                          create:YES
                                                           error:&error];
      if(url == nil) NSLog(@"There is no folder for the files of the app: %@", error);
      path = strdup(url == nil ? "." : url.fileSystemRepresentation);
    }
  }
  return path;
}

static void SGLSetActive(BOOL active) {
  gActive = active;
  // Nothing can be drawn in the background.
  gDisplayLink.paused = !active;
  if(gCreated) sgl_ios_set_active(active);
}

@implementation SGLView {
  // The touch that has each pointer.
  UITouch *_touches[POINTERS];
}

+ (Class)layerClass {
  return [CAMetalLayer class];
}

- (void)drawFrame {
  sgl_ios_frame();
}

- (void)layoutSubviews {
  [super layoutSubviews];
  if(!gCreated) return;
  int width = sgl_window_width();
  int height = sgl_window_height();
  sgl_metal_resize(width, height);
  sgl_ios_resized(width, height);
}

- (void)tell:(int)type of:(NSSet<UITouch *> *)touches {
  if(!gCreated) return;
  CGFloat scale = SGLScale();
  for(UITouch *touch in touches) {
    int pointer = 0;
    // A new touch takes the first that is free.
    UITouch *owner = type == SGL_TOUCH_DOWN ? nil : touch;
    while(pointer < POINTERS && _touches[pointer] != owner) pointer++;
    if(pointer == POINTERS) continue;
    BOOL over = type == SGL_TOUCH_UP || type == SGL_TOUCH_CANCELLED;
    _touches[pointer] = over ? nil : touch;
    CGPoint point = [touch locationInView:self];
    sgl_ios_touch(type, (int)floor(point.x * scale), (int)floor(point.y * scale), pointer);
  }
}

- (void)touchesBegan:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
  [self tell:SGL_TOUCH_DOWN of:touches];
}
- (void)touchesMoved:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
  [self tell:SGL_TOUCH_MOVED of:touches];
}
- (void)touchesEnded:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
  [self tell:SGL_TOUCH_UP of:touches];
}
- (void)touchesCancelled:(NSSet<UITouch *> *)touches withEvent:(UIEvent *)event {
  [self tell:SGL_TOUCH_CANCELLED of:touches];
}

@end

@implementation SGLViewController

- (void)loadView {
  gView = [SGLView new];
  gView.multipleTouchEnabled = YES;
  gView.backgroundColor = UIColor.blackColor;
  self.view = gView;
}

- (void)viewDidAppear:(BOOL)animated {
  [super viewDidAppear:animated];
  if(gCreated) return;
  // Only now are the size and the safe area known.
  sgl_ios_create();
  gCreated = YES;
}

- (BOOL)prefersStatusBarHidden {
  return YES;
}

- (BOOL)prefersHomeIndicatorAutoHidden {
  return YES;
}

@end

@implementation SGLSceneDelegate

- (void)scene:(UIScene *)scene willConnectToSession:(UISceneSession *)session options:(UISceneConnectionOptions *)options {
  self.window = [[UIWindow alloc] initWithWindowScene:(UIWindowScene *)scene];
  self.window.rootViewController = [SGLViewController new];
  [self.window makeKeyAndVisible];
}

- (void)sceneDidBecomeActive:(UIScene *)scene {
  SGLSetActive(YES);
}

- (void)sceneWillResignActive:(UIScene *)scene {
  SGLSetActive(NO);
}

@end

@implementation SGLAppDelegate

- (BOOL)application:(UIApplication *)application didFinishLaunchingWithOptions:(NSDictionary *)options {
  [NSNotificationCenter.defaultCenter addObserver:self
                                         selector:@selector(audioInterrupted:)
                                             name:AVAudioSessionInterruptionNotification
                                           object:nil];
  return YES;
}

- (void)audioInterrupted:(NSNotification *)notification {
  NSUInteger type = [notification.userInfo[AVAudioSessionInterruptionTypeKey] unsignedIntegerValue];
  // This one is only told when the app is back.
  NSNumber *reason = notification.userInfo[AVAudioSessionInterruptionReasonKey];
  if(reason != nil && reason.unsignedIntegerValue == AVAudioSessionInterruptionReasonAppWasSuspended) return;
  // It comes on another thread.
  dispatch_async(dispatch_get_main_queue(), ^{
    if(gCreated) sgl_ios_set_audio_interrupted(type == AVAudioSessionInterruptionTypeBegan);
  });
}

- (UISceneConfiguration *)application:(UIApplication *)application
    configurationForConnectingSceneSession:(UISceneSession *)session
                                   options:(UISceneConnectionOptions *)options {
  UISceneConfiguration *configuration = [[UISceneConfiguration alloc] initWithName:nil sessionRole:session.role];
  configuration.delegateClass = [SGLSceneDelegate class];
  return configuration;
}

- (void)applicationWillTerminate:(UIApplication *)application {
  if(!gCreated) return;
  gCreated = NO;
  [gDisplayLink invalidate];
  sgl_ios_dispose();
}

@end

int main(int argc, char *argv[]) {
  @autoreleasepool {
    // The assets are found from there.
    [NSFileManager.defaultManager changeCurrentDirectoryPath:NSBundle.mainBundle.resourcePath];
    if(ScalaNativeInit() != 0) return 1;
    return UIApplicationMain(argc, argv, nil, NSStringFromClass([SGLAppDelegate class]));
  }
}
