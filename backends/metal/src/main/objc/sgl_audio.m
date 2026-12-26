#import <AVFoundation/AVFoundation.h>
#import <Foundation/Foundation.h>

#include "sgl_metal.h"

// The samples of a sound as a WAV file in memory. A player is made from it for
// each time it is played, which so does not decode anything.
@interface SGLSound : NSObject
@property(nonatomic, strong) NSData *samples;
@property(nonatomic, assign) uint32_t sampleRate;
@property(nonatomic, assign) uint16_t channels;
@end

@implementation SGLSound

- (NSData *)file {
  enum { HEADER = 44, SAMPLE = 2 };
  uint32_t length = (uint32_t)self.samples.length;
  struct __attribute__((packed)) {
    char riff[4];
    uint32_t riffLength;
    char wave[4];
    char fmt[4];
    uint32_t fmtLength;
    uint16_t pcm;
    uint16_t channels;
    uint32_t sampleRate;
    uint32_t byteRate;
    uint16_t frameBytes;
    uint16_t sampleBits;
    char data[4];
    uint32_t dataLength;
  } header = {
      {'R', 'I', 'F', 'F'}, length + HEADER - 8,
      {'W', 'A', 'V', 'E'},
      {'f', 'm', 't', ' '}, 16,
      1, self.channels, self.sampleRate, self.sampleRate * self.channels * SAMPLE, (uint16_t)(self.channels * SAMPLE), SAMPLE * 8,
      {'d', 'a', 't', 'a'}, length,
  };
  _Static_assert(sizeof(header) == HEADER, "The header of a WAV file");
  NSMutableData *file = [NSMutableData dataWithCapacity:HEADER + length];
  [file appendBytes:&header length:HEADER];
  [file appendData:self.samples];
  return file;
}

@end

@interface SGLLoadedSound : NSObject
@property(nonatomic, strong) SGLSound *sound;
@property(nonatomic, strong) NSData *file;
@end
@implementation SGLLoadedSound
@end

static void *SGLLoaded(SGLSound *sound) {
  SGLLoadedSound *loaded = [SGLLoadedSound new];
  loaded.sound = sound;
  loaded.file = [sound file];
  return (void *)CFBridgingRetain(loaded);
}

void *sgl_audio_load_sound(const char *path) {
  @autoreleasepool {
    NSURL *url = [NSURL fileURLWithPath:@(path)];
    AVAudioFile *file = [[AVAudioFile alloc] initForReading:url commonFormat:AVAudioPCMFormatInt16 interleaved:YES error:NULL];
    if(file == nil) return NULL;
    AVAudioFormat *format = file.processingFormat;
    AVAudioPCMBuffer *buffer = [[AVAudioPCMBuffer alloc] initWithPCMFormat:format frameCapacity:16 * 1024];
    NSMutableData *samples = [NSMutableData data];
    // The length of a compressed file is only known once it is read.
    while([file readIntoBuffer:buffer error:NULL] && buffer.frameLength > 0)
      [samples appendBytes:buffer.int16ChannelData[0] length:buffer.frameLength * format.channelCount * sizeof(int16_t)];
    if(samples.length == 0) return NULL;

    SGLSound *sound = [SGLSound new];
    sound.samples = samples;
    sound.sampleRate = (uint32_t)format.sampleRate;
    sound.channels = (uint16_t)format.channelCount;
    return SGLLoaded(sound);
  }
}

void *sgl_audio_sound_at_rate(void *handle, float rate) {
  @autoreleasepool {
    if(rate == 1) return (void *)CFRetain(handle);
    SGLSound *original = ((__bridge SGLLoadedSound *)handle).sound;
    SGLSound *sound = [SGLSound new];
    sound.samples = original.samples;
    sound.channels = original.channels;
    sound.sampleRate = (uint32_t)((float)original.sampleRate * rate);
    return SGLLoaded(sound);
  }
}

void sgl_audio_delete_sound(void *sound) {
  if(sound != NULL) CFRelease(sound);
}

static void *SGLPrepared(AVAudioPlayer *player) {
  if(player == nil) return NULL;
  // It fails without anything to play on, where the game goes on in silence.
  [player prepareToPlay];
  return (void *)CFBridgingRetain(player);
}

void *sgl_audio_sound_player(void *sound) {
  @autoreleasepool {
    NSData *file = ((__bridge SGLLoadedSound *)sound).file;
    return SGLPrepared([[AVAudioPlayer alloc] initWithData:file fileTypeHint:AVFileTypeWAVE error:NULL]);
  }
}

void *sgl_audio_file_player(const char *path) {
  @autoreleasepool {
    return SGLPrepared([[AVAudioPlayer alloc] initWithContentsOfURL:[NSURL fileURLWithPath:@(path)] error:NULL]);
  }
}

void sgl_audio_delete_player(void *handle) {
  if(handle == NULL) return;
  @autoreleasepool {
    AVAudioPlayer *player = CFBridgingRelease(handle);
    [player stop];
  }
}

int sgl_audio_play(void *player) {
  @autoreleasepool {
    return [(__bridge AVAudioPlayer *)player play];
  }
}

void sgl_audio_pause(void *player) {
  @autoreleasepool {
    [(__bridge AVAudioPlayer *)player pause];
  }
}

void sgl_audio_stop(void *handle) {
  @autoreleasepool {
    AVAudioPlayer *player = (__bridge AVAudioPlayer *)handle;
    [player stop];
    player.currentTime = 0;
  }
}

int sgl_audio_is_playing(void *player) {
  @autoreleasepool {
    return ((__bridge AVAudioPlayer *)player).playing;
  }
}

void sgl_audio_set_volume(void *player, float volume) {
  @autoreleasepool {
    ((__bridge AVAudioPlayer *)player).volume = volume;
  }
}

void sgl_audio_set_loops(void *player, int loops) {
  @autoreleasepool {
    ((__bridge AVAudioPlayer *)player).numberOfLoops = loops;
  }
}
