#import <CoreGraphics/CoreGraphics.h>
#import <CoreText/CoreText.h>
#import <Foundation/Foundation.h>

#include "sgl_metal.h"

@interface SGLFont : NSObject {
 @public
  CGFontRef file;
  // The font at the size that was last asked for.
  CTFontRef sized;
  int size;
}
@end

@implementation SGLFont
- (void)dealloc {
  if(sized != NULL) CFRelease(sized);
  CGFontRelease(file);
}
@end

void *sgl_font_open(const uint8_t *file, int length) {
  @autoreleasepool {
    CFDataRef data = CFDataCreate(NULL, file, length);
    CGDataProviderRef provider = CGDataProviderCreateWithCFData(data);
    CGFontRef font = CGFontCreateWithDataProvider(provider);
    CGDataProviderRelease(provider);
    CFRelease(data);
    if(font == NULL) return NULL;
    SGLFont *result = [SGLFont new];
    result->file = font;
    return (void *)CFBridgingRetain(result);
  }
}

void sgl_font_close(void *font) {
  if(font != NULL) CFRelease(font);
}

static BOOL SGLGlyph(SGLFont *font, int codePoint, int pixelSize, CGGlyph *glyph) {
  if(font->sized == NULL || font->size != pixelSize) {
    if(font->sized != NULL) CFRelease(font->sized);
    font->sized = CTFontCreateWithGraphicsFont(font->file, pixelSize, NULL, NULL);
    font->size = pixelSize;
  }
  UniChar characters[2];
  CGGlyph glyphs[2] = {0, 0};
  CFIndex count = CFStringGetSurrogatePairForLongCharacter((UTF32Char)codePoint, characters) ? 2 : 1;
  if(count == 1) characters[0] = (UniChar)codePoint;
  if(!CTFontGetGlyphsForCharacters(font->sized, characters, glyphs, count)) return NO;
  *glyph = glyphs[0];
  return YES;
}

int sgl_font_measure(void *handle, int codePoint, int pixelSize, int *box) {
  @autoreleasepool {
    SGLFont *font = (__bridge SGLFont *)handle;
    CGGlyph glyph;
    if(!SGLGlyph(font, codePoint, pixelSize, &glyph)) return 0;
    CGRect bounds = CTFontGetBoundingRectsForGlyphs(font->sized, kCTFontOrientationHorizontal, &glyph, NULL, 1);
    if(CGRectIsEmpty(bounds)) return 0;
    // Core Text counts up from the baseline.
    CGRect pixels = CGRectIntegral(bounds);
    box[0] = (int)CGRectGetWidth(pixels);
    box[1] = (int)CGRectGetHeight(pixels);
    box[2] = (int)CGRectGetMinX(pixels);
    box[3] = -(int)CGRectGetMaxY(pixels);
    return 1;
  }
}

void sgl_font_draw(void *handle, int codePoint, int pixelSize, const int *box, uint8_t *alpha) {
  @autoreleasepool {
    SGLFont *font = (__bridge SGLFont *)handle;
    CGGlyph glyph;
    if(!SGLGlyph(font, codePoint, pixelSize, &glyph)) return;
    size_t width = (size_t)box[0];
    size_t height = (size_t)box[1];
    memset(alpha, 0, width * height);
    CGContextRef context = CGBitmapContextCreate(alpha, width, height, 8, width, NULL, (CGBitmapInfo)kCGImageAlphaOnly);
    if(context == NULL) return;
    // Only how much of each pixel is covered, without making strokes bolder.
    CGContextSetShouldAntialias(context, true);
    CGContextSetShouldSmoothFonts(context, false);
    CGContextSetShouldSubpixelQuantizeFonts(context, false);
    CGContextSetGrayFillColor(context, 0, 1);
    CGPoint origin = CGPointMake(-box[2], box[1] + box[3]);
    CTFontDrawGlyphs(font->sized, &glyph, &origin, 1, context);
    CGContextRelease(context);
  }
}
