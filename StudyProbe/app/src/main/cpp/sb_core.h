#pragma once
#include <string>

struct whisper_context;

// 모델 파일을 읽어 Whisper 컨텍스트를 만든다. 실패하면 nullptr.
whisper_context * sb_init(const char * model_path);

// 16kHz 모노 float 오디오 한 덩어리를 받아쓴다.
// lang: "auto", "ko", "en" 등. audio_ctx: 0이면 기본(30초 창), 양수면 그만큼 줄여 빠르게.
// 반환: 첫 줄은 감지된 언어 코드, 둘째 줄부터 받아쓴 글.
std::string sb_transcribe(whisper_context * ctx, int n_threads,
                          const float * samples, int n_samples,
                          const char * lang, int audio_ctx);

void sb_free(whisper_context * ctx);

const char * sb_system_info();
