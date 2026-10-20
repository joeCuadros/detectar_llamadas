#include <jni.h>
#include "whisper.h"
#include "ggml-backend.h"
#include <android/log.h>
#include <asm/hwcap.h>
#include <dlfcn.h>
#include <sys/auxv.h>
#include <filesystem>
#include <cstdlib>
#include <stdexcept>
#include <algorithm>
#include <atomic>
#include <cmath>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include <thread>

namespace {
struct Engine {
    whisper_context *ctx;
    std::mutex mutex;
    std::atomic<jlong> cancel_through{0};
    std::atomic<jlong> abort_observed_job{0};
    explicit Engine(whisper_context *value) : ctx(value) {}
    ~Engine() { if (ctx) whisper_free(ctx); }
};
struct Cancellation {
    Engine *engine;
    jlong job_id;
    bool requested() const { return job_id > 0 && engine->cancel_through.load(std::memory_order_acquire) >= job_id; }
};
bool abort_cancelled_job(void *data) {
    const auto *c = static_cast<Cancellation *>(data);
    if (!c->requested()) return false;
    c->engine->abort_observed_job.store(c->job_id,std::memory_order_release);
    return true;
}
void cancelled(JNIEnv *env) {
    jclass klass = env->FindClass("com/app/dectectarllamadas/asr/WhisperInferenceCancelledException");
    if (klass) env->ThrowNew(klass,"Whisper job cancelled before publication");
}
std::mutex registry_mutex;
std::unordered_map<jlong, std::shared_ptr<Engine>> engines;
std::atomic<jlong> next_handle{1};
void fail(JNIEnv *env, const char *type, const char *message) {
    jclass klass = env->FindClass(type);
    if (klass) env->ThrowNew(klass, message);
}
std::shared_ptr<Engine> lookup(JNIEnv *env, jlong handle) {
    std::lock_guard<std::mutex> lock(registry_mutex);
    const auto found = engines.find(handle);
    if (found == engines.end()) {
        fail(env, "java/lang/IllegalStateException", "Whisper handle is closed or invalid");
        return {};
    }
    return found->second;
}
// Never print transcripts or other private data through the global Whisper logger.
void quiet_log(enum ggml_log_level, const char *, void *) {}
constexpr bool advanced_cpu_allowed(unsigned long caps) {
    constexpr auto required = HWCAP_FPHP | HWCAP_ASIMDHP | HWCAP_ASIMDDP;
    return (caps & required) == required;
}
static_assert(!advanced_cpu_allowed(HWCAP_FPHP | HWCAP_ASIMDDP));
static_assert(!advanced_cpu_allowed(HWCAP_ASIMDHP | HWCAP_ASIMDDP));
static_assert(!advanced_cpu_allowed(HWCAP_FPHP | HWCAP_ASIMDHP));
static_assert(advanced_cpu_allowed(HWCAP_FPHP | HWCAP_ASIMDHP | HWCAP_ASIMDDP));

// Registry/module lifetime is process-wide: never unload a backend used by an engine.
void load_cpu_backend() {
    static std::once_flag loaded;
    std::call_once(loaded, [] {
        Dl_info own_library{};
        if (!dladdr(reinterpret_cast<const void *>(&load_cpu_backend), &own_library) ||
            !own_library.dli_fname) {
            throw std::runtime_error("Cannot locate trusted native library directory");
        }
        const auto directory = std::filesystem::path(own_library.dli_fname).parent_path();
        if (!directory.is_absolute() || !std::filesystem::is_directory(directory) ||
            directory.string().find("!") != std::string::npos) {
            throw std::runtime_error("Native libraries must be extracted before loading CPU modules");
        }
        const auto baseline = directory / "libggml-cpu-android_armv8.0_1.so";
        if (!std::filesystem::is_regular_file(baseline)) {
            throw std::runtime_error("Portable CPU backend is missing from APK");
        }
        const auto caps = getauxval(AT_HWCAP);
        const auto caps2 = getauxval(AT_HWCAP2);
        const bool advanced = advanced_cpu_allowed(caps);
        // Upstream otherwise loads this extra path even with an explicit directory.
        // Refuse overrides rather than mutate the process environment or execute them.
        if (const auto override_path = std::getenv("GGML_BACKEND_PATH");
            override_path && *override_path) {
            throw std::runtime_error("External CPU backend overrides are not permitted");
        }
        // Upstream FP16 scoring checks scalar FPHP, not vector ASIMDHP. Guard both
        // before any advanced module can be selected/executed on heterogeneous phones.
        if (advanced) ggml_backend_load_all_from_path(directory.c_str());
        if (!ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU)) {
            ggml_backend_load(baseline.c_str());
        }
        auto cpu = ggml_backend_reg_by_name("CPU");
        if (!cpu || !ggml_backend_dev_by_type(GGML_BACKEND_DEVICE_TYPE_CPU)) {
            throw std::runtime_error("Cannot register a safe CPU backend");
        }
        __android_log_print(ANDROID_LOG_INFO, "WHISPER_CPU",
                            "backend=CPU advanced=%d hwcap=%lx hwcap2=%lx",
                            advanced ? 1 : 0, caps, caps2);
        auto features = reinterpret_cast<ggml_backend_get_features_t>(
                ggml_backend_reg_get_proc_address(cpu, "ggml_backend_get_features"));
        if (features) {
            for (auto feature = features(cpu); feature && feature->name; ++feature) {
                // Compile-time backend metadata only; never model paths or audio/text.
                __android_log_print(ANDROID_LOG_INFO, "WHISPER_CPU", "feature=%s value=%s",
                                    feature->name, feature->value ? feature->value : "");
            }
        }
    });
}
// Decoder budget for one window, proportional to its real duration (~6 tokens/s of Spanish speech).
// Pinned v1.7.6 checks max_tokens per decode pass ("max tokens per segment"): reaching it completes
// the decoder. With no_timestamps one pass covers the whole window, so this bounds the beam-search
// hallucination loop that otherwise runs to n_text_ctx/2-4=220 steps (59.7 s observed on device).
// With timestamps each seek pass gets the same cap; the caller rejects implausibly long retries.
constexpr int token_budget(int real_frames) {
    return std::clamp((real_frames * 6 + 99) / 100, 16, 224);
}
static_assert(token_budget(1) == 16 && token_budget(500) == 30 && token_budget(3000) == 180);

// NewStringUTF consumes modified UTF-8; construct through Java's UTF-8 decoder instead.
jstring utf8_string(JNIEnv *env, const std::string &text) {
    auto bytes = env->NewByteArray(static_cast<jsize>(text.size()));
    if (!bytes) return nullptr;
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(text.size()),
                           reinterpret_cast<const jbyte *>(text.data()));
    auto charset = env->NewStringUTF("UTF-8");
    auto klass = env->FindClass("java/lang/String");
    auto constructor = klass ? env->GetMethodID(klass, "<init>", "([BLjava/lang/String;)V") : nullptr;
    auto result = constructor ? static_cast<jstring>(env->NewObject(klass, constructor, bytes, charset)) : nullptr;
    env->DeleteLocalRef(bytes);
    env->DeleteLocalRef(charset);
    if (klass) env->DeleteLocalRef(klass);
    return result;
}
}

static jlong open_model(JNIEnv *env, jstring path, bool benchmark_flash_attn) {
    if (!path) { fail(env, "java/lang/IllegalArgumentException", "Missing model path"); return 0; }
    const char *chars = env->GetStringUTFChars(path, nullptr);
    if (!chars) return 0;
    std::string filename(chars);
    env->ReleaseStringUTFChars(path, chars);
    try {
        whisper_log_set(quiet_log, nullptr);
        ggml_log_set(quiet_log, nullptr);
        load_cpu_backend();
        auto params = whisper_context_default_params();
        params.use_gpu = false;
        // Explicit CPU benchmark option only. Never retry with a different graph
        // after initialization failure: that would mislabel the comparison.
        params.flash_attn = benchmark_flash_attn;
        auto *ctx = whisper_init_from_file_with_params(filename.c_str(), params);
        if (!ctx) { fail(env, "java/lang/IllegalStateException",
            benchmark_flash_attn ? "Cannot initialize benchmark CPU flash attention model" : "Cannot load Whisper model"); return 0; }
        std::unique_ptr<whisper_context, decltype(&whisper_free)> guard(ctx, whisper_free);
        auto engine = std::make_shared<Engine>(ctx);
        guard.release();
        if (whisper_model_n_mels(ctx) != 80 || !whisper_is_multilingual(ctx)) {
            fail(env, "java/lang/IllegalArgumentException", "Expected multilingual Whisper model with 80 mel bands");
            return 0;
        }
        const jlong handle = next_handle.fetch_add(1);
        std::lock_guard<std::mutex> lock(registry_mutex);
        engines.emplace(handle, std::move(engine));
        return handle;
    } catch (const std::exception &) {
        fail(env, "java/lang/IllegalStateException", "Whisper initialization failed"); return 0;
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_open(JNIEnv *env, jobject, jstring path) {
    return open_model(env,path,false); // Production default remains unchanged.
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_openBenchmark(
        JNIEnv *env, jobject, jstring path, jboolean flash_attn) {
    return open_model(env,path,flash_attn == JNI_TRUE);
}

static jobject transcribe_mel_result(
        JNIEnv *env, jlong handle, jfloatArray mel, jint padded_frames, jint real_frames, bool detailed,
        int decoder_beam = 5, int benchmark_threads = 0, int benchmark_audio_ctx = 0,
        int production_threads = 0, jlong job_id = 0, bool timestamps = false) {
    if (decoder_beam != 1 && decoder_beam != 3 && decoder_beam != 5) {
        fail(env,"java/lang/IllegalArgumentException","Decoder beam must be 1, 3 or 5"); return nullptr;
    }
    if (!mel || padded_frames != 3000 || real_frames < 1 || real_frames > 3000 ||
        env->GetArrayLength(mel) != 80 * padded_frames) {
        fail(env, "java/lang/IllegalArgumentException", "Expected 80x3000 mel and 1..3000 real frames"); return nullptr;
    }
    // Tuned entry point is benchmark-only. A shorter encoder context can change
    // quality; never silently clip source frames (upstream seek uses 2*audio_ctx).
    if (benchmark_threads < 0 || benchmark_threads > 8 ||
        benchmark_audio_ctx < 0 || benchmark_audio_ctx > 1500 ||
        (benchmark_audio_ctx > 0 && 2 * benchmark_audio_ctx < real_frames)) {
        fail(env, "java/lang/IllegalArgumentException", "Invalid benchmark threads or audio context coverage"); return nullptr;
    }
    auto engine = lookup(env, handle);
    if (!engine) return nullptr;
    Cancellation cancellation{engine.get(),job_id};
    if (cancellation.requested()) { cancelled(env); return nullptr; }
    try {
        std::vector<float> data(80 * padded_frames);
        env->GetFloatArrayRegion(mel, 0, static_cast<jsize>(data.size()), data.data());
        if (env->ExceptionCheck()) return nullptr;
        if (!std::all_of(data.begin(), data.end(), [](float x) { return std::isfinite(x); })) {
            fail(env, "java/lang/IllegalArgumentException", "Mel contains NaN or infinity"); return nullptr;
        }
        std::lock_guard<std::mutex> lock(engine->mutex);
        if (cancellation.requested()) { cancelled(env); return nullptr; }
        if (!engine->ctx) { fail(env, "java/lang/IllegalStateException", "Whisper handle is closed"); return nullptr; }
        if (whisper_set_mel(engine->ctx, data.data(), padded_frames, 80) != 0) {
            fail(env, "java/lang/IllegalStateException", "Whisper rejected external mel"); return nullptr;
        }
        auto params = whisper_full_default_params(decoder_beam == 1 ? WHISPER_SAMPLING_GREEDY : WHISPER_SAMPLING_BEAM_SEARCH);
        params.n_threads = std::max(1u, std::min(4u, std::thread::hardware_concurrency()));
        if (benchmark_threads > 0) params.n_threads = benchmark_threads;
        if (production_threads > 0) params.n_threads = production_threads;
        params.audio_ctx = benchmark_audio_ctx; // 0 preserves production/default context.
        params.language = "es";
        params.translate = false;
        params.detect_language = false;
        params.no_context = true;
        params.no_timestamps = !timestamps; // Timestamps only for the under-transcription retry.
        params.token_timestamps = false;
        params.print_special = false;
        params.print_progress = false;
        params.print_realtime = false;
        params.print_timestamps = false;
        params.vad = false;
        params.duration_ms = real_frames * 10;
        params.beam_search.beam_size = decoder_beam;
        if (decoder_beam == 1) params.greedy.best_of = 1;
        params.beam_search.patience = -1.0f;
        params.temperature = 0.0f;
        params.temperature_inc = 0.0f;
        params.suppress_nst = true;
        // Production paths only; offline benchmarks keep upstream's uncapped decode.
        if (production_threads > 0) params.max_tokens = token_budget(real_frames);
        if (job_id > 0) {
            params.abort_callback = abort_cancelled_job;
            params.abort_callback_user_data = &cancellation;
        }
        // Reset profiling only for the explicit tuned benchmark. Production
        // diagnostics/lifecycle and decoding parameters remain untouched.
        if (benchmark_threads > 0) whisper_reset_timings(engine->ctx);
        // n_samples=0 explicitly preserves the supplied mel: no PCM frontend runs.
        const int inference_status = whisper_full(engine->ctx, params, nullptr, 0);
        // An abort may leave partial upstream segments. Never expose them.
        if (cancellation.requested()) { cancelled(env); return nullptr; }
        if (inference_status != 0) {
            fail(env, "java/lang/IllegalStateException", "Whisper inference failed"); return nullptr;
        }
        std::string result;
        const int segments = whisper_full_n_segments(engine->ctx);
        int text_count = 0;
        double log_sum = 0.0;
        const auto eot = whisper_token_eot(engine->ctx);
        for (int i = 0; i < segments; ++i) {
            result += whisper_full_get_segment_text(engine->ctx, i);
            if (!detailed) continue;
            for (int t = 0; t < whisper_full_n_tokens(engine->ctx,i); ++t) {
                const auto token = whisper_full_get_token_data(engine->ctx,i,t);
                // Special and timestamp IDs start at eot; exclude invalid plog.
                if (token.id >= 0 && token.id < eot && std::isfinite(token.plog)) {
                    ++text_count; log_sum += token.plog;
                }
            }
        }
        auto text = utf8_string(env,result);
        if (!detailed || !text || env->ExceptionCheck()) return text;
        auto double_class = env->FindClass("java/lang/Double");
        auto double_ctor = double_class ? env->GetMethodID(double_class,"<init>","(D)V") : nullptr;
        auto result_class = env->FindClass("com/app/dectectarllamadas/asr/WhisperResult");
        auto result_ctor = result_class ? env->GetMethodID(result_class,"<init>",
            "(Ljava/lang/String;ILjava/lang/Double;Ljava/lang/Double;)V") : nullptr;
        if (!double_ctor || !result_ctor || env->ExceptionCheck()) return nullptr;
        auto mean = text_count > 0 ? env->NewObject(double_class,double_ctor,log_sum/text_count) : nullptr;
        // v1.7.6 reads an unfilled/stale SOT logit row for this multi-token
        // prompt. Do not misrepresent that value as acoustic evidence. This
        // only changes OUR returned metadata, never upstream decode/skip logic.
        jobject no_speech = nullptr;
        auto output = env->NewObject(result_class,result_ctor,text,text_count,mean,no_speech);
        env->DeleteLocalRef(text); env->DeleteLocalRef(double_class); env->DeleteLocalRef(result_class);
        if (mean) env->DeleteLocalRef(mean);
        if (no_speech) env->DeleteLocalRef(no_speech);
        return output;
    } catch (const std::exception &) {
        fail(env, "java/lang/IllegalStateException", "Whisper inference allocation or runtime failure"); return nullptr;
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_transcribeMel(
        JNIEnv *env, jobject, jlong handle, jfloatArray mel, jint padded_frames, jint real_frames) {
    return static_cast<jstring>(transcribe_mel_result(env,handle,mel,padded_frames,real_frames,false));
}
extern "C" JNIEXPORT jobject JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_transcribeMelDetailed(
        JNIEnv *env, jobject, jlong handle, jfloatArray mel, jint padded_frames, jint real_frames) {
    return transcribe_mel_result(env,handle,mel,padded_frames,real_frames,true);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_cpuThreadCapacity(JNIEnv *, jobject) {
    return static_cast<jint>(std::max(1u,std::min(8u,std::thread::hardware_concurrency())));
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_transcribeMelConfigured(
        JNIEnv *env, jobject, jlong handle, jfloatArray mel, jint padded_frames,
        jint real_frames, jint threads) {
    const auto capacity = std::max(1u,std::min(8u,std::thread::hardware_concurrency()));
    if (threads < 1 || static_cast<unsigned>(threads) > capacity) {
        fail(env,"java/lang/IllegalArgumentException","Production threads exceed safe hardware capacity"); return nullptr;
    }
    // Explicit production path: no benchmark context/beam or timing reset.
    return transcribe_mel_result(env,handle,mel,padded_frames,real_frames,true,5,0,0,threads);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_transcribeMelCancelable(
        JNIEnv *env, jobject, jlong handle, jfloatArray mel, jint padded_frames,
        jint real_frames, jint threads, jlong job_id, jboolean timestamps) {
    const auto capacity = std::max(1u,std::min(8u,std::thread::hardware_concurrency()));
    if (job_id < 1 || threads < 1 || static_cast<unsigned>(threads) > capacity) {
        fail(env,"java/lang/IllegalArgumentException","Invalid cancellable production job/thread count"); return nullptr;
    }
    return transcribe_mel_result(env,handle,mel,padded_frames,real_frames,true,5,0,0,threads,job_id,
        timestamps == JNI_TRUE);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_cancelThrough(
        JNIEnv *, jobject, jlong handle, jlong job_id) {
    if (job_id < 1) return JNI_FALSE;
    std::shared_ptr<Engine> engine;
    { // Never take the inference mutex; cancellation must interrupt its owner.
        std::lock_guard<std::mutex> lock(registry_mutex);
        const auto found = engines.find(handle);
        if (found == engines.end()) return JNI_FALSE; // Closed handles are harmless.
        engine = found->second;
    }
    auto previous = engine->cancel_through.load(std::memory_order_relaxed);
    while (previous < job_id && !engine->cancel_through.compare_exchange_weak(
        previous,job_id,std::memory_order_release,std::memory_order_relaxed)) {}
    return JNI_TRUE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_lastAbortObservedJob(JNIEnv *env, jobject, jlong handle) {
    const auto engine = lookup(env,handle);
    return engine ? engine->abort_observed_job.load(std::memory_order_acquire) : 0;
}
extern "C" JNIEXPORT jobject JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_transcribeMelBenchmark(
        JNIEnv *env, jobject, jlong handle, jfloatArray mel, jint padded_frames, jint real_frames, jint decoder_beam) {
    return transcribe_mel_result(env,handle,mel,padded_frames,real_frames,true,decoder_beam);
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_transcribeMelBenchmarkTuned(
        JNIEnv *env, jobject, jlong handle, jfloatArray mel, jint padded_frames, jint real_frames,
        jint decoder_beam, jint threads, jint audio_ctx) {
    if (threads < 1 || threads > 8) {
        fail(env, "java/lang/IllegalArgumentException", "Benchmark threads must be 1..8"); return nullptr;
    }
    return transcribe_mel_result(env,handle,mel,padded_frames,real_frames,true,decoder_beam,threads,audio_ctx);
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_benchmarkTimings(JNIEnv *env, jobject, jlong handle) {
    auto engine = lookup(env,handle);
    if (!engine) return nullptr;
    std::lock_guard<std::mutex> lock(engine->mutex);
    if (!engine->ctx) { fail(env,"java/lang/IllegalStateException","Whisper handle is closed"); return nullptr; }
    // Pinned v1.7.6 allocates this structure with new; caller must own/delete it.
    // Values are averages per operation/call, not additive stage totals.
    try {
        std::unique_ptr<whisper_timings> timings(whisper_get_timings(engine->ctx));
        if (!timings) { fail(env,"java/lang/IllegalStateException","Whisper timings unavailable"); return nullptr; }
        const jdouble data[] = { timings->sample_ms,timings->encode_ms,timings->decode_ms,
                                timings->batchd_ms,timings->prompt_ms };
        auto output = env->NewDoubleArray(5);
        if (output) env->SetDoubleArrayRegion(output,0,5,data);
        return output;
    } catch (const std::exception &) {
        fail(env,"java/lang/IllegalStateException","Whisper benchmark timing allocation failed"); return nullptr;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_app_dectectarllamadas_asr_WhisperNative_close(JNIEnv *, jobject, jlong handle) {
    std::shared_ptr<Engine> engine;
    {
        std::lock_guard<std::mutex> lock(registry_mutex);
        const auto found = engines.find(handle);
        if (found == engines.end()) return; // Idempotent close.
        engine = found->second;
        engines.erase(found);
    }
    std::lock_guard<std::mutex> lock(engine->mutex);
    if (engine->ctx) { whisper_free(engine->ctx); engine->ctx = nullptr; }
}
