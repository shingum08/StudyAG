#include "sb_core.h"
#include "whisper.h"

whisper_context * sb_init(const char * model_path) {
    whisper_context_params cparams = whisper_context_default_params();
    cparams.use_gpu = false;
    return whisper_init_from_file_with_params(model_path, cparams);
}

std::string sb_transcribe(whisper_context * ctx, int n_threads,
                          const float * samples, int n_samples,
                          const char * lang, int audio_ctx) {
    whisper_full_params p = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    p.print_realtime   = false;
    p.print_progress   = false;
    p.print_timestamps = false;
    p.print_special    = false;
    p.translate        = false;
    p.language         = lang;
    p.detect_language  = false;
    p.n_threads        = n_threads;
    p.no_context       = true;   // 앞 덩어리 글을 끌고 오지 않음 (반복 환각 방지)
    p.single_segment   = false;
    p.no_timestamps    = true;
    p.suppress_blank   = true;
    p.suppress_nst     = true;
    p.temperature_inc  = 0.0f;   // 재시도 없이 한 번만 (속도)
    p.audio_ctx        = audio_ctx;

    std::string out;
    if (whisper_full(ctx, p, samples, n_samples) != 0) {
        return "err\n";
    }
    const int lang_id = whisper_full_lang_id(ctx);
    const char * code = lang_id >= 0 ? whisper_lang_str(lang_id) : "?";
    out += code ? code : "?";
    out += "\n";

    const int n = whisper_full_n_segments(ctx);
    for (int i = 0; i < n; ++i) {
        if (whisper_full_get_segment_no_speech_prob(ctx, i) > 0.6f) continue; // 말 없는 구간
        const char * t = whisper_full_get_segment_text(ctx, i);
        if (t) out += t;
    }
    return out;
}

void sb_free(whisper_context * ctx) {
    if (ctx) whisper_free(ctx);
}

const char * sb_system_info() {
    return whisper_print_system_info();
}
