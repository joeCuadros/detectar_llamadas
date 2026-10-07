// Local CPU benchmark, pinned whisper.cpp 1.7.6. Never logs transcript text.
#include "whisper.h"
#include "ggml.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <memory>
#include <sstream>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>
#include <sys/resource.h>
#include <unistd.h>

using Clock = std::chrono::steady_clock;
static void quiet(ggml_log_level,const char *,void *) {}
static std::string quote(const std::string &s) {
    std::ostringstream out; out << '"';
    for(unsigned char c:s) {
        switch(c) {
            case '"': out << "\\\""; break; case '\\': out << "\\\\"; break;
            case '\n': out << "\\n"; break; case '\r': out << "\\r"; break; case '\t': out << "\\t"; break;
            default: if(c<32) out << "\\u" << std::hex << std::setw(4) << std::setfill('0') << unsigned(c) << std::dec;
                else out << c;
        }
    }
    out << '"'; return out.str();
}
static int integer(const char *s) {
    size_t consumed=0; int result=std::stoi(s,&consumed);
    if(consumed!=std::strlen(s)) throw std::runtime_error("invalid_integer");
    return result;
}
static double millis(Clock::time_point a,Clock::time_point b) {
    return std::chrono::duration<double,std::milli>(b-a).count();
}
static long peak_rss_kib() { rusage r{}; return getrusage(RUSAGE_SELF,&r)==0 ? r.ru_maxrss : -1; }
static long rss_kib() {
    std::ifstream f("/proc/self/statm"); long size=0,resident=0;
    return f >> size >> resident ? resident*sysconf(_SC_PAGESIZE)/1024 : -1;
}
static void publish(const std::filesystem::path &path,const std::string &json) {
    auto part=path; part += ".part";
    std::ofstream f(part,std::ios::binary|std::ios::trunc);
    if(!f) throw std::runtime_error("output_open_failed");
    f << json << '\n'; f.close();
    if(!f) throw std::runtime_error("output_write_failed");
    std::filesystem::rename(part,path);
}
int main(int argc,char **argv) {
    if(argc<7 || argc>10) { std::cerr << "Usage: asr_host_probe MODEL MEL_F32 BANDS REAL_FRAMES BEAM OUTPUT_JSON [AUDIO_CTX] [THREADS] [FLASH_ATTN]\n"; return 2; }
    // Optional experiment overrides; 0 keeps the production default (full 1500 context, auto threads, no flash attention).
    int ctx_override=0,threads_override=0,flash_override=0;
    std::string error;
    int bands=0,frames=0,beam=0,model_bands=0,audio_ctx=0,audio_state=0,audio_layers=0,text_ctx=0,text_state=0,text_layers=0;
    bool multilingual=false,compatible=false;
    double load_ms=0,infer_ms=0,log_sum=0;
    int count=0,segments=0;
    long loaded_rss=-1;
    std::string text;
    try {
        bands=integer(argv[3]); frames=integer(argv[4]); beam=integer(argv[5]);
        if(argc>=8) ctx_override=integer(argv[7]);
        if(argc>=9) threads_override=integer(argv[8]);
        if(argc>=10) flash_override=integer(argv[9]);
        // whisper.cpp seeks by 2*audio_ctx frames: a reduced context must still cover every real frame.
        if(ctx_override<0 || ctx_override>1500 || (ctx_override>0 && 2*ctx_override<frames) ||
            threads_override<0 || (flash_override!=0 && flash_override!=1))
            throw std::runtime_error("invalid_override");
        if((bands!=80 && bands!=128) || frames<1 || frames>3000 || (beam!=1 && beam!=3 && beam!=5))
            throw std::runtime_error("invalid_bands_frames_or_beam");
        std::ifstream file(argv[2],std::ios::binary|std::ios::ate);
        if(!file || file.tellg()!=bands*3000*4) throw std::runtime_error("mel_size_mismatch");
        file.seekg(0); std::vector<unsigned char> bytes(bands*3000*4);
        file.read(reinterpret_cast<char *>(bytes.data()),bytes.size());
        if(!file || file.gcount()!=static_cast<std::streamsize>(bytes.size())) throw std::runtime_error("mel_partial_read");
        std::vector<float> mel(bands*3000);
        static_assert(sizeof(float)==4,"float32 required");
        for(size_t i=0;i<mel.size();++i) {
            uint32_t bits=uint32_t(bytes[4*i]) | uint32_t(bytes[4*i+1])<<8 |
                uint32_t(bytes[4*i+2])<<16 | uint32_t(bytes[4*i+3])<<24;
            std::memcpy(&mel[i],&bits,4);
            if(!std::isfinite(mel[i])) throw std::runtime_error("mel_nonfinite");
        }
        whisper_log_set(quiet,nullptr); ggml_log_set(quiet,nullptr);
        auto cp=whisper_context_default_params(); cp.use_gpu=false; cp.flash_attn=flash_override==1;
        auto start=Clock::now();
        std::unique_ptr<whisper_context,decltype(&whisper_free)> ctx(whisper_init_from_file_with_params(argv[1],cp),whisper_free);
        auto loaded=Clock::now(); load_ms=millis(start,loaded); loaded_rss=rss_kib();
        if(!ctx) throw std::runtime_error("model_load_failed");
        model_bands=whisper_model_n_mels(ctx.get()); multilingual=whisper_is_multilingual(ctx.get());
        audio_ctx=whisper_model_n_audio_ctx(ctx.get()); audio_state=whisper_model_n_audio_state(ctx.get()); audio_layers=whisper_model_n_audio_layer(ctx.get());
        text_ctx=whisper_model_n_text_ctx(ctx.get()); text_state=whisper_model_n_text_state(ctx.get()); text_layers=whisper_model_n_text_layer(ctx.get());
        compatible=model_bands==bands && multilingual;
        if(!compatible) throw std::runtime_error("model_mel_or_language_incompatible");
        auto p=whisper_full_default_params(beam==1 ? WHISPER_SAMPLING_GREEDY : WHISPER_SAMPLING_BEAM_SEARCH);
        p.n_threads=std::max(1u,std::min(4u,std::thread::hardware_concurrency()));
        if(threads_override>0) p.n_threads=threads_override;
        p.language="es"; p.translate=false; p.detect_language=false; p.no_context=true;
        p.no_timestamps=true; p.token_timestamps=false; p.print_special=false; p.print_progress=false;
        p.print_realtime=false; p.print_timestamps=false; p.vad=false; p.duration_ms=frames*10;
        p.audio_ctx=ctx_override; p.temperature=0; p.temperature_inc=0; p.suppress_nst=true;
        p.beam_search.beam_size=beam; p.beam_search.patience=-1.0f;
        if(beam==1) p.greedy.best_of=1;
        auto begin=Clock::now();
        if(whisper_set_mel(ctx.get(),mel.data(),3000,bands)!=0) throw std::runtime_error("mel_rejected");
        if(whisper_full(ctx.get(),p,nullptr,0)!=0) throw std::runtime_error("inference_failed");
        infer_ms=millis(begin,Clock::now());
        segments=whisper_full_n_segments(ctx.get()); const auto eot=whisper_token_eot(ctx.get());
        for(int s=0;s<segments;++s) {
            text+=whisper_full_get_segment_text(ctx.get(),s);
            for(int t=0;t<whisper_full_n_tokens(ctx.get(),s);++t) {
                auto token=whisper_full_get_token_data(ctx.get(),s,t);
                if(token.id>=0 && token.id<eot && std::isfinite(token.plog)) { ++count; log_sum+=token.plog; }
            }
        }
    } catch(const std::exception &e) { error=e.what(); }
    try {
        std::ostringstream j; j << std::setprecision(12) << std::boolalpha;
        j << "{\"schema_version\":1,\"whisper_version\":\"1.7.6\",\"status\":" << quote(error.empty()?"ok":"error")
          << ",\"error\":" << (error.empty()?"null":quote(error)) << ",\"model\":" << quote(std::filesystem::path(argv[1]).filename().string())
          << ",\"mel_file\":" << quote(std::filesystem::path(argv[2]).filename().string())
          << ",\"input_bands\":" << bands << ",\"real_frames\":" << frames << ",\"padded_frames\":3000,\"decoder_beam\":" << beam
          << ",\"model_bands\":" << model_bands << ",\"multilingual\":" << multilingual << ",\"mel_compatible\":" << compatible
          << ",\"model_audio_ctx\":" << audio_ctx << ",\"model_audio_state\":" << audio_state << ",\"model_audio_layers\":" << audio_layers
          << ",\"model_text_ctx\":" << text_ctx << ",\"model_text_state\":" << text_state << ",\"model_text_layers\":" << text_layers
          << ",\"load_ms\":" << load_ms << ",\"inference_ms\":" << infer_ms << ",\"loaded_rss_kib\":" << loaded_rss
          << ",\"peak_rss_kib\":" << peak_rss_kib() << ",\"segments\":" << segments << ",\"text_token_count\":" << count
          << ",\"mean_text_logprob\":";
        if(count) j << log_sum/count; else j << "null";
        j << ",\"no_speech_prob_max\":null,\"no_speech_available\":false,\"quality_source\":\"text_token_plog_only_no_speech_unavailable_whisper_cpp_1_7_6_multitoken_prompt_logits\"";
        j << ",\"quality_calibrated\":false,\"language\":\"es\",\"suppress_nst\":true,\"temperature\":0,\"temperature_inc\":0,\"no_context\":true,\"audio_ctx_override\":" << ctx_override << ",\"threads_override\":" << threads_override << ",\"flash_attn\":" << flash_override << ",\"cpu_only\":true,\"text\":" << quote(text) << '}';
        publish(argv[6],j.str());
        std::cout << "status=" << (error.empty()?"ok":"error") << " inference_ms=" << infer_ms << "\n";
    } catch(const std::exception &) { std::cerr << "output_publish_failed\n"; return 3; }
    return error.empty()?0:1;
}
