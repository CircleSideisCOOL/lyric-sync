#include <jni.h>
#include <string>
#include <vector>
#include <algorithm>
#include <cstring>
#include "whisper.h"

static bool isSpecialToken(const char* text) {
    if (!text || text[0] == '\0') return true;
    size_t len = std::strlen(text);
    return (text[0] == '[' && text[len - 1] == ']') ||
           (text[0] == '<' && text[len - 1] == '>');
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_circleside_lyricsync_WhisperEngine_transcribeWords(
        JNIEnv* env,
        jobject /* thiz */,
        jstring modelPathJ,
        jfloatArray pcmSamplesJ,
        jstring langJ,
        jint numThreads) {

    const char* modelPath = env->GetStringUTFChars(modelPathJ, nullptr);
    const char* lang = env->GetStringUTFChars(langJ, nullptr);
    jfloat* pcm = env->GetFloatArrayElements(pcmSamplesJ, nullptr);
    jsize nSamples = env->GetArrayLength(pcmSamplesJ);

    whisper_context_params cparams = whisper_context_default_params();
    whisper_context* ctx = whisper_init_from_file_with_params(modelPath, cparams);

    std::string out;
    if (!ctx) {
        out = "ERROR:Failed to load model";
    } else {
        whisper_full_params params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.print_progress = false;
        params.print_special = false;
        params.print_realtime = false;
        params.print_timestamps = false;
        params.translate = false;
        params.token_timestamps = true;
        params.language = (lang && std::strlen(lang) > 0) ? lang : "auto";
        params.n_threads = std::max(1, std::min(4, (int)numThreads));

        if (whisper_full(ctx, params, pcm, nSamples) != 0) {
            out = "ERROR:Whisper inference failed";
        } else {
            const int nSeg = whisper_full_n_segments(ctx);
            struct WordItem { long startMs; long endMs; std::string text; };
            std::vector<WordItem> words;

            for (int i = 0; i < nSeg; ++i) {
                const int nTok = whisper_full_n_tokens(ctx, i);
                for (int j = 0; j < nTok; ++j) {
                    whisper_token_data d = whisper_full_get_token_data(ctx, i, j);
                    if (d.id >= whisper_token_eot(ctx)) continue;
                    const char* raw = whisper_full_get_token_text(ctx, i, j);
                    if (isSpecialToken(raw)) continue;

                    std::string tok(raw);
                    long t0 = d.t0 * 10L;
                    long t1 = d.t1 * 10L;
                    if (t1 < t0) t1 = t0 + 100L;

                    bool startsNew = (!tok.empty() && tok[0] == ' ') || words.empty();
                    // Trim leading spaces
                    while (!tok.empty() && tok[0] == ' ') tok.erase(tok.begin());
                    if (tok.empty()) continue;

                    if (startsNew) {
                        words.push_back({t0, t1, tok});
                    } else {
                        words.back().text += tok;
                        words.back().endMs = std::max(words.back().endMs, t1);
                    }
                }
            }

            for (const auto& w : words) {
                out += std::to_string(w.startMs) + "|" + std::to_string(w.endMs) + "|" + w.text + "\n";
            }
        }
        whisper_free(ctx);
    }

    env->ReleaseFloatArrayElements(pcmSamplesJ, pcm, JNI_ABORT);
    env->ReleaseStringUTFChars(modelPathJ, modelPath);
    env->ReleaseStringUTFChars(langJ, lang);
    return env->NewStringUTF(out.c_str());
}
