#pragma once
#include <stdbool.h>
#include <stddef.h>

typedef struct VoiceRecording VoiceRecording;

#pragma clang assume_nonnull begin
// The caller owns returned strings. The callback borrows its text only until it returns.
char * _Nullable voice_languages(void);
char * _Nullable voice_guess(const char *tags);
char * _Nullable voice_files(const char *dir, const char *code);
bool voice_install(const char *dir, const char *name, const char *gz_path);
void voice_string_free(char *text);

VoiceRecording *voice_new(void);
void voice_push(VoiceRecording *recording, const float *samples, size_t count);
void voice_end(VoiceRecording *recording);
void voice_discard(VoiceRecording *recording);
char * _Nullable voice_write(VoiceRecording *recording, const char *dir, const char *code,
                             void *context, void (*heard)(void *context, const char *text));
// Release only after the writer and microphone have both stopped using the handle.
void voice_free(VoiceRecording *recording);
#pragma clang assume_nonnull end
