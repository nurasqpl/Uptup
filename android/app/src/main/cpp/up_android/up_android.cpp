// up_android: the JNI library of the Up port. The Kotlin app (org.ps2recomp.upandroid.NativeBridge) loads it; the runtime and PCSX2's GS
// (pcsx2gs_bridge) run in the same process. Decision and scope: android/PORT_STATUS.md, "JNI and boot".
//
// Implemented: disc (read from the file descriptor the app gives), boot and run, window (ANativeWindow) and presentation through the
// GS, pad buttons and axes, vibration, audio (AAudio, 48 kHz stereo), save and load state while the game runs, the Vulkan resources
// folder for the GS. Everything else in NativeBridge is a stub that does nothing and says so once in the log (see the "stub" notes).

#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <aaudio/AAudio.h>
#include <jni.h>
#include <pthread.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstdarg>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <functional>
#include <iterator>
#include <mutex>
#include <span>
#include <memory>
#include <string>
#include <system_error>
#include <thread>
#include <vector>

#include "pcsx2gs/glue/gs_bridge.h"
#include "stretch.hpp"  // host/stretch.cpp: the sound of a game slower than real time, at its own pitch
#include "ps2/disc.hpp"
#include "ps2/ee_live.hpp"
#include "ps2/os.hpp"
#include "ps2/state_request.hpp"
#include "ps2/system.hpp"
#include "ps2/vu_live.hpp"

// The runtime's generated code (register_generated_code, register_generated_vu) is made per game and linked in by the APK build. Without
// it the app runs the game with the live recompiler only; the weak default keeps the library linkable.
// A flag the weak defaults set: this library has no generated code for the game, and the log says so (start_runtime_locked).
bool g_generated_code_missing = false;
// C++ linkage, like the generated table.cpp and host/main.cpp declare them: with extern "C" the weak default has another symbol
// name (register_generated_code), the generated one is _Z23register_generated_codev, so the default was always called and the
// game's table was never used (found on the device: "this library has no generated code", with the table in the library).
__attribute__((weak)) void register_generated_code() { g_generated_code_missing = true; }
__attribute__((weak)) void register_generated_vu() { g_generated_code_missing = true; }

namespace {

constexpr const char *kTag = "up_android";
constexpr std::uint32_t kAudioRate = 48000;
constexpr std::int64_t kAudioWriteTimeoutNs = 50'000'000;
constexpr std::size_t kGameStackBytes = std::size_t{64} << 20;

// To logcat (tag up_android).
__attribute__((format(printf, 1, 2))) void logf(const char *format, ...) {
    char line[1024];
    va_list args;
    va_start(args, format);
    std::vsnprintf(line, sizeof line, format, args);
    va_end(args);
    __android_log_print(ANDROID_LOG_INFO, kTag, "%s", line);
}

// The runtime writes its messages with fprintf to stderr, and an app's stderr is not in logcat: a pipe takes stderr, and a thread
// writes each line to logcat with the tag "ps2" (the in-app OS LOGCAT button shows it).
void start_stderr_to_logcat() {
    static bool started = false;
    if (started) return;
    started = true;
    int fds[2];
    if (pipe(fds) != 0) return;
    if (dup2(fds[1], STDERR_FILENO) < 0) return;
    std::thread([fd = fds[0]] {
        char buf[1024];
        std::string pending;
        ssize_t n = 0;
        while ((n = read(fd, buf, sizeof buf)) > 0) {
            pending.append(buf, static_cast<std::size_t>(n));
            std::size_t cut = 0;
            while ((cut = pending.find('\n')) != std::string::npos) {
                __android_log_write(ANDROID_LOG_INFO, "ps2", pending.substr(0, cut).c_str());
                pending.erase(0, cut + 1);
            }
        }
    }).detach();
}

// The stub notes: each stub logs once, so the log shows which functions the app called that this library does not do yet.
void stub(const char *name) {
    static std::mutex m;
    static std::vector<std::string> seen;
    std::lock_guard<std::mutex> lock(m);
    if (std::find(seen.begin(), seen.end(), name) != seen.end()) return;
    seen.emplace_back(name);
    logf("[up_android] %s: not implemented in this library yet (see android/PORT_STATUS.md)", name);
}

struct State {
    std::mutex mutex;  // the window, the cache folder, the disc, the program name
    int disc_fd = -1;  // the descriptor the app gave (a dup of it is read by the runtime for the whole session)
    std::string cache_dir;
    std::string program;   // the boot program as the disc names it (argv[0] of the game)
    std::string boot_name; // its file name in the cache folder
    ANativeWindow *window = nullptr;
    bool started = false;  // the game thread and the threads of the runtime are running

    // The sound goes through host/stretch.cpp, the same SoundPipe the desktop build uses: the emulation thread pushes
    // what the sound chip made, the writer thread pulls what the card plays, and when the phone runs slower than real
    // time the pipe plays the sound slower (same pitch) instead of leaving gaps. Pushing straight into AAudio blocked the
    // emulation for up to 50 ms per 32-sample block, which on a phone at 12 fps starved the card into silence.
    std::mutex audio_mutex;
    AAudioStream *audio = nullptr;
    std::atomic<bool> muted{false};
    std::atomic<float> volume{1.0f};
    std::unique_ptr<ps2sound::SoundPipe> pipe;  // created in start_audio, before the emulation starts
    std::vector<std::int16_t> card_block;       // the writer's scratch, in the card's rate
    double rate_pos = 0.0, last_push_time = 0.0;
    std::atomic<int> card_rate{0};
    std::atomic<bool> audio_stop{false};
    std::thread audio_thread;

    // Where the vector programs this build has no compiled version for are written, when the app names a folder
    // (setVectorProgramFolder). The runtime records them (PS2_VU_RECORD / PS2_VU0_RECORD, vu_micro.cpp), the app copies
    // them out, and the next build compiles them in from seeds/<game>/vu1 - that is what closes the AOT gap on a phone,
    // which has no C++ compiler to close it at run time the way the desktop build does.
    std::string vu_record_dir;

    std::atomic<bool> spike_logging{false};
    std::atomic<float> scale{1.0f};  // the internal resolution multiplier of the GS (setResolutionScale)
    std::atomic<int> download_mode{0};  // PCSX2's Hardware Download Mode (setDownloadMode): 0 = exact, 4 = no read-backs
};

State g;

// Save and load state run on the emulation thread at a frame boundary; the callback is a plain function pointer, so one waiter is kept.
struct StateWait {
    std::mutex m;
    std::condition_variable cv;
    bool done = false;
    bool ok = false;
};
StateWait g_state_wait;
std::mutex g_state_op_mutex;

void on_state_done(bool, bool success) {
    std::lock_guard<std::mutex> lock(g_state_wait.m);
    g_state_wait.ok = success;
    g_state_wait.done = true;
    g_state_wait.cv.notify_all();
}

bool state_operation(bool loading, const std::string &path) {
    std::lock_guard<std::mutex> op(g_state_op_mutex);
    {
        std::lock_guard<std::mutex> lock(g_state_wait.m);
        g_state_wait.done = false;
        g_state_wait.ok = false;
    }
    if (!ps2::request_state_operation(loading, path.c_str(), on_state_done)) {
        logf("[state] cannot queue %s of %s", loading ? "load" : "save", path.c_str());
        return false;
    }
    std::unique_lock<std::mutex> lock(g_state_wait.m);
    if (!g_state_wait.cv.wait_for(lock, std::chrono::seconds(15), [] { return g_state_wait.done; })) {
        logf("[state] %s of %s did not finish in 15 s (the game is not running?)", loading ? "load" : "save", path.c_str());
        return false;
    }
    return g_state_wait.ok;
}

std::string to_std(JNIEnv *env, jstring value) {
    if (!value) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string out(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return out;
}

// NativeBridge.ProgressListener.onNativeProgress(percent, stage, log); the listener may be absent.
void report(JNIEnv *env, jobject listener, int percent, const char *stage, const std::string &line) {
    if (!listener) return;
    jclass cls = env->GetObjectClass(listener);
    jmethodID method = cls ? env->GetMethodID(cls, "onNativeProgress", "(ILjava/lang/String;Ljava/lang/String;)V") : nullptr;
    if (!method) {
        env->ExceptionClear();
        return;
    }
    jstring jstage = env->NewStringUTF(stage);
    jstring jline = env->NewStringUTF(line.c_str());
    env->CallVoidMethod(listener, method, static_cast<jint>(percent), jstage, jline);
    if (env->ExceptionCheck()) env->ExceptionClear();
    env->DeleteLocalRef(jstage);
    env->DeleteLocalRef(jline);
}

// "cdrom0:\SLUS_215.03;1" -> "SLUS_215.03"
std::string file_name_of(std::string program) {
    const auto cut = program.find_last_of("\\/:");
    if (cut != std::string::npos) program = program.substr(cut + 1);
    const auto semi = program.find(';');
    if (semi != std::string::npos) program = program.substr(0, semi);
    return program;
}

// The boot file of a cached disc: BOOT2 of SYSTEM.CNF (a folder import), else the name and program that boot.txt holds (an ISO read).
bool read_boot_name(const std::string &dir, std::string &name, std::string &program) {
    auto trim = [](const std::string &s) -> std::string {
        const auto first = s.find_first_not_of(" \t\r\n");
        if (first == std::string::npos) return std::string();
        const auto last = s.find_last_not_of(" \t\r\n");
        return s.substr(first, last - first + 1);
    };
    std::ifstream cnf(dir + "/SYSTEM.CNF", std::ios::binary);
    std::string line;
    while (cnf && std::getline(cnf, line)) {
        line = trim(line);
        if (line.compare(0, 5, "BOOT2") != 0) continue;
        const auto eq = line.find('=');
        if (eq == std::string::npos) continue;
        const std::string value = trim(line.substr(eq + 1));
        const std::string file = file_name_of(value);
        if (file.empty()) continue;
        name = file;
        program = value;
        return true;
    }
    std::ifstream info(dir + "/boot.txt");
    std::string first_line;
    std::string second_line;
    if (info && std::getline(info, first_line)) {
        name = trim(first_line);
        program = std::getline(info, second_line) ? trim(second_line) : name;
        return !name.empty();
    }
    return false;
}

// The disc is read with pread on a dup of the descriptor: the runtime asks for sectors on its own threads.
bool open_disc(int fd) {
    const int copy = dup(fd);
    if (copy < 0) return false;
    const off_t size = lseek(copy, 0, SEEK_END);
    if (size <= 0) {
        close(copy);
        return false;
    }
    auto reader = [copy](std::uint64_t offset, void *out, std::size_t size_wanted) -> std::size_t {
        std::size_t done = 0;
        auto *bytes = static_cast<std::uint8_t *>(out);
        while (done < size_wanted) {
            const ssize_t n = pread(copy, bytes + done, size_wanted - done, static_cast<off_t>(offset + done));
            if (n <= 0) break;
            done += static_cast<std::size_t>(n);
        }
        return done;
    };
    if (!ps2::disc::open("disc", static_cast<std::uint64_t>(size), reader)) {
        close(copy);
        return false;
    }
    if (g.disc_fd >= 0) close(g.disc_fd);
    g.disc_fd = copy;
    return true;
}

double audio_seconds() {
    using clock = std::chrono::steady_clock;
    static const clock::time_point start = clock::now();
    return std::chrono::duration<double>(clock::now() - start).count();
}

// Volume and mute only: the channel volumes (bgm, sfx, voice) cannot be told apart in the runtime's own mix.
// Runs on the emulation thread and never waits for the card: the pipe takes the frames and returns.
void audio_sink(const std::int16_t *samples, std::size_t frames) {
    if (!g.pipe) return;
    // The gain is applied by the writer, on the block that is about to play (see the overlay below): applying it here
    // would cost a copy of every 32-frame batch on the emulation thread.
    const double now = audio_seconds();
    g.pipe->push(samples, frames, now);
    // The speed of the game from the sound itself, the way the Android port this app came from measures it: no frame
    // timing needed, so it keeps working when the frames are long and uneven, which is exactly the case on a phone.
    g.pipe->note_sound(frames, now);
    g.last_push_time = now;
}

// The writer thread: the only caller of AAudioStream_write. It asks the pipe for exactly as many frames as the card
// takes, so a game slower than real time is stretched instead of leaving silence.
void audio_writer() {
    std::vector<std::int16_t> block;
    for (;;) {
        if (g.audio_stop.load()) break;
        AAudioStream *stream = nullptr;
        {
            std::lock_guard<std::mutex> lock(g.audio_mutex);
            stream = g.audio;
        }
        if (!stream || !g.pipe) {
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
            continue;
        }
        // A block of about 10 ms of the card: small enough for a short delay, big enough that the loop is cheap.
        const std::size_t want = 480;
        const int card = g.card_rate.load();
        const bool resample = card > 0 && card != static_cast<int>(kAudioRate);
        const std::size_t from_pipe = resample ? static_cast<std::size_t>(want * (static_cast<double>(kAudioRate) / card)) + 2 : want;
        block.assign(from_pipe * 2, 0);
        g.pipe->render(block.data(), from_pipe, audio_seconds());
        const std::size_t out_frames = want;
        if (resample) {
            // Nearest sample: the rates are close (44.1 against 48) and this is a small block. The pipe always produces
            // 48 kHz, and a card at another rate must be fed at its own or the game plays fast and high.
            const double step = static_cast<double>(kAudioRate) / static_cast<double>(card);
            std::size_t written = 0;
            std::vector<std::int16_t> resampled(from_pipe * 2);
            while (g.rate_pos < static_cast<double>(from_pipe) && written < out_frames) {
                const std::size_t i = static_cast<std::size_t>(g.rate_pos);
                resampled[written * 2] = block[i * 2];
                resampled[written * 2 + 1] = block[i * 2 + 1];
                ++written;
                g.rate_pos += step;
            }
            g.rate_pos -= static_cast<double>(from_pipe);
            if (g.rate_pos < 0.0) g.rate_pos = 0.0;
            for (std::size_t i = 0; i < written * 2; ++i) block[i] = resampled[i];
        }
        const float gain = g.muted.load() ? 0.0f : g.volume.load();
        if (gain != 1.0f)
            for (std::size_t i = 0; i < out_frames * 2; ++i)
                block[i] = static_cast<std::int16_t>(std::clamp(block[i] * gain, -32768.0f, 32767.0f));
        std::size_t done = 0;
        while (done < out_frames) {
            const aaudio_result_t n = AAudioStream_write(stream, block.data() + done * 2,
                                                         static_cast<int32_t>(out_frames - done), kAudioWriteTimeoutNs);
            if (n <= 0) break;  // the card is not taking anything (a device change, or a stream that stopped)
            done += static_cast<std::size_t>(n);
        }
        if (done == 0) std::this_thread::sleep_for(std::chrono::milliseconds(2));
    }
}

void start_audio() {
    AAudioStreamBuilder *builder = nullptr;
    if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK) {
        logf("[audio] AAudio is not available: no sound");
        return;
    }
    AAudioStreamBuilder_setDirection(builder, AAUDIO_DIRECTION_OUTPUT);
    AAudioStreamBuilder_setSampleRate(builder, static_cast<int32_t>(kAudioRate));
    AAudioStreamBuilder_setChannelCount(builder, 2);
    AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setSharingMode(builder, AAUDIO_SHARING_MODE_SHARED);
    AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
    // A small block keeps the delay short; the buffer is big because this port runs slower than the PS2 did and a long
    // frame must not leave the card with nothing to play (starvation is heard as a click, or as nothing at all).
    AAudioStreamBuilder_setFramesPerDataCallback(builder, 1024);
    AAudioStreamBuilder_setBufferCapacityInFrames(builder, 8192);
    AAudioStream *stream = nullptr;
    const aaudio_result_t opened = AAudioStreamBuilder_openStream(builder, &stream);
    AAudioStreamBuilder_delete(builder);
    if (opened != AAUDIO_OK) {
        logf("[audio] cannot open the output stream (%d): no sound", static_cast<int>(opened));
        return;
    }
    // The card decides the rate, not the request: a phone that cannot give 48 kHz hands back 44.1, and a stream fed at
    // the wrong rate plays the game at the wrong speed. The writer sees card_rate and resamples.
    const int card = static_cast<int>(AAudioStream_getSampleRate(stream));
    const aaudio_result_t started = AAudioStream_requestStart(stream);
    if (started != AAUDIO_OK) {
        logf("[audio] the output stream opened but did not start (%d): no sound", static_cast<int>(started));
        AAudioStream_close(stream);
        return;
    }
    logf("[audio] the card gives %d Hz, %d channels, a buffer of %d frames%s", card,
         static_cast<int>(AAudioStream_getChannelCount(stream)),
         static_cast<int>(AAudioStream_getBufferSizeInFrames(stream)),
         card == static_cast<int>(kAudioRate) ? "" : " (the runtime mixes at 48000, so the writer resamples)");
    g.pipe = std::make_unique<ps2sound::SoundPipe>();
    {
        std::lock_guard<std::mutex> lock(g.audio_mutex);
        g.audio = stream;
        g.rate_pos = 0.0;
        g.card_rate.store(card);
        g.audio_stop.store(false);
    }
    g.audio_thread = std::thread(audio_writer);
    // Once a second: what the game made and what the card got, and the speed the pipe is playing the sound at. A game at
    // 12 fps wants a tempo of ~0.2: that is the sound of a slow game being played slow, at its own pitch, not silence.
    std::thread([] {
        std::uint64_t pushed = 0, played = 0, dropped = 0, silence = 0, dry = 0;
        while (!g.audio_stop.load() && g.pipe) {
            std::this_thread::sleep_for(std::chrono::seconds(1));
            const ps2sound::PipeStats st = g.pipe->stats();
            logf("[audio] sound in this second: %llu frames made, %llu played, %llu dropped, %llu silence (%llu dry), tempo %.2f",
                 static_cast<unsigned long long>(st.pushed - pushed), static_cast<unsigned long long>(st.played - played),
                 static_cast<unsigned long long>(st.dropped - dropped), static_cast<unsigned long long>(st.silence - silence),
                 static_cast<unsigned long long>(st.dry - dry), g.pipe->tempo());
            pushed = st.pushed;
            played = st.played;
            dropped = st.dropped;
            silence = st.silence;
            dry = st.dry;
        }
    }).detach();
}

// Pictures go to the window; the runtime decides what a picture is (the GS draws it, the presentation waits for the emulation).
void present_loop() {
    const std::function<void(const std::uint32_t *, std::uint32_t, std::uint32_t)> none;
    const std::function<void()> nothing;
    for (;;) {
        if (ps2::render_pending(true, none, nothing, 8.0) == ps2::Rendered::idle) ps2::wait_render_work(4);
    }
}

// The emulation thread: the same chain as host/main.cpp (load the disc's ELF, the live compilers, boot, run).
void *game_main(void *) {
    std::vector<std::uint8_t> elf;
    const std::string path = g.cache_dir + "/" + g.boot_name;
    std::ifstream in(path, std::ios::binary);
    if (!in) {
        logf("[boot] %s is missing: the disc was not read", path.c_str());
        return nullptr;
    }
    elf.assign(std::istreambuf_iterator<char>(in), std::istreambuf_iterator<char>());
    logf("[boot] %s, %zu bytes", g.program.c_str(), elf.size());
    if (!ps2::disc::is_open()) logf("[boot] no disc is open: the game cannot read its files (the disc is opened before the game starts)");

    const std::string vu_cache = g.cache_dir + "/vu1-live";
    const std::string ee_cache = g.cache_dir + "/ee-live";
    if (ps2::os::env("PS2_VU_LIVE") != "0") ps2::vu::live::start(vu_cache);
    if (ps2::os::env("PS2_EE_LIVE") != "0") ps2::ee::live::start(elf, ee_cache, g.cache_dir);

    std::uint32_t entry = 0;
    if (!ps2::load_elf(elf, entry)) {
        logf("[boot] cannot load %s", g.program.c_str());
        return nullptr;
    }
    std::vector<std::uint8_t>().swap(elf);
    ps2::boot(entry, {g.program});
    const int result = ps2::run();
    ps2::flush_memory_card();
    // The game's own loop only ends when something stops it (a halt, or the app going away): say why, and how far it got.
    if (ps2::halted()) logf("[run] the game stopped: %s", ps2::halt_reason().c_str());
    logf("[run] the game ended with %d, %llu frames drawn", result, static_cast<unsigned long long>(ps2::frames_run()));
    return nullptr;
}

// The runtime's threads, the audio, the game's options. Called once, before the window is attached (as host/main.cpp does it).
// Called with g.mutex held.
void start_runtime_locked() {
    start_stderr_to_logcat();
    if (ps2::os::env("PS2_GS_BACKEND").empty()) ps2::os::set_env("PS2_GS_BACKEND", "pcsx2");
    // Wait for vsync when the PCSX2 GS presents (GSVSyncMode::FIFO). Without it the GS presents every frame as fast as
    // the emulation produces it, faster than the display consumes; the SurfaceView buffer pool starves and Android's
    // BLASTBufferQueue floods "Can not acquire next buffer (WTC=false), ret=2", which surfaces as toggling
    // stutter/freeze. PCSX2 documents FIFO vsync as required on Android to prevent exactly this thrashing
    // (GS/Renderers/Vulkan/VKSwapChain.cpp: "Android SurfaceFlinger and BLASTBufferQueue require FIFO presentation
    // to prevent buffer starvation and NO_BUFFER_AVAILABLE thrashing"). The emulation already paces at 60 Hz, so FIFO
    // vsync locks the present rate to the display instead of overrunning it. Overridable with PS2_PCSX2_VSYNC=0.
    if (ps2::os::env("PS2_PCSX2_VSYNC").empty()) ps2::os::set_env("PS2_PCSX2_VSYNC", "1");
    // Which core the emulation got: thread_tune pins it to a fast one (runtime/src/system.cpp), and on a phone that is
    // worth knowing in the log - a wrong choice there is a third of the speed, and nothing else would show it.
    if (ps2::os::env("PS2_CORES").empty()) ps2::os::set_env("PS2_CORES", "1");
    ps2::g_options.game_dir = g.cache_dir;
    ps2::g_options.program_path = g.cache_dir + "/" + g.boot_name;
    ps2::g_options.memcard_path = g.cache_dir + "/memcard.ps2";

    ps2::init_graphics();
    ps2::start_render_thread();
    // Once per picture the game draws, on the emulation thread: the gaps between them are how fast the game runs, and
    // that is how much the sound pipe stretches the sound (host/stretch.cpp). Without it the tempo stays 1.0, the game
    // makes 25 000 frames a second while the card asks for 48 000, and the rest is silence.
    //
    // The wait is the other half, and the desktop build has it (host/window.cpp): while more sound is waiting than the
    // pace allows, the game is held. Without it a phone whose frames are fast enough now and then fills the queue with
    // seconds of sound, and the delay to the speaker grows without bound (the ring used to hide this by dropping).
    // Only the cadence, never a wait. The pipe needs the frame times to know how much to stretch the sound, but nothing
    // in this port may hold the emulation thread: it is the thread that draws every frame. An earlier version waited here
    // while the sound queue was full (the desktop build does that, and at 60 fps it costs nothing); on a phone it took
    // frames away - 11 fps became 7. Sound that runs out shows as `silence` in the [audio] line and is the pipe
    // controller's business, not a reason to stop the game.
    ps2::g_options.on_vblank = [] {
        if (g.pipe) g.pipe->frame(audio_seconds());
    };
    if (ps2::os::env("PS2_NO_VU_THREAD").empty()) {
        ps2::start_vu_thread();
        std::thread(ps2::run_vu_thread).detach();
    }
    register_generated_code();
    register_generated_vu();
    if (g_generated_code_missing) logf("[boot] this library has no generated code for the game: only the live compiler can run");
    start_audio();
    ps2::set_audio_sink(audio_sink);
}

// The emulation thread (64 MB stack, as the host's big stack) and the presentation loop. Called with g.mutex held, after the window.
void start_game_locked() {
    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, kGameStackBytes);
    pthread_t thread{};
    const int rc = pthread_create(&thread, &attr, game_main, nullptr);
    pthread_attr_destroy(&attr);
    if (rc != 0) {
        logf("[boot] cannot start the emulation thread (%d)", rc);
        return;
    }
    pthread_detach(thread);
    std::thread(present_loop).detach();
    g.started = true;
}

}  // namespace

extern "C" {

// ---- Disc ----

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_extractAndCacheIsoFromFd(JNIEnv *env, jobject, jint fd, jstring out_dir,
                                                                                      jobject progress) {
    const std::string dir = to_std(env, out_dir);
    report(env, progress, 12, "Reading the disc", "[ISO] Reading the disc through the file descriptor");
    {
        std::lock_guard<std::mutex> lock(g.mutex);
        if (!open_disc(fd)) {
            logf("[ISO] cannot read the disc from fd %d", static_cast<int>(fd));
            return JNI_FALSE;
        }
    }
    std::string program;
    std::string why;
    std::vector<std::uint8_t> elf;
    if (!ps2::disc::read_boot_elf(program, elf, why)) {
        logf("[ISO] %s", why.c_str());
        return JNI_FALSE;
    }
    const std::string name = file_name_of(program);
    std::error_code ec;
    std::filesystem::create_directories(dir, ec);
    {
        std::ofstream out(dir + "/" + name, std::ios::binary | std::ios::trunc);
        if (!out) return JNI_FALSE;
        out.write(reinterpret_cast<const char *>(elf.data()), static_cast<std::streamsize>(elf.size()));
    }
    {
        std::ofstream info(dir + "/boot.txt", std::ios::trunc);
        info << name << '\n' << program << '\n';
    }
    {
        std::lock_guard<std::mutex> lock(g.mutex);
        g.cache_dir = dir;
        g.boot_name = name;
        g.program = program;
    }
    report(env, progress, 70, "Disc read", "[ISO] " + program + ", " + std::to_string(elf.size()) + " bytes");
    logf("[ISO] %s extracted to %s (%zu bytes)", program.c_str(), dir.c_str(), elf.size());
    return JNI_TRUE;
}

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_openDiscFromFd(JNIEnv *, jobject, jint fd) {
    // The runtime reads the game's files from the disc while the game runs: an open disc is kept as it is.
    std::lock_guard<std::mutex> lock(g.mutex);
    if (ps2::disc::is_open()) return JNI_TRUE;
    if (!open_disc(fd)) {
        logf("[ISO] cannot open the disc from fd %d", static_cast<int>(fd));
        return JNI_FALSE;
    }
    logf("[ISO] the disc is open for this process (fd %d)", static_cast<int>(fd));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_buildAfsFastIndex(JNIEnv *, jobject, jstring) { stub("buildAfsFastIndex"); }

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_unpackImsArchive(JNIEnv *, jobject, jstring) {
    // The runtime reads the disc's own files (the IRX modules included), so nothing is unpacked here.
    stub("unpackImsArchive");
    return JNI_FALSE;
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setGameCacheDirectory(JNIEnv *env, jobject, jstring path) {
    const std::string dir = to_std(env, path);
    std::error_code ec;
    std::filesystem::create_directories(dir, ec);
    std::lock_guard<std::mutex> lock(g.mutex);
    g.cache_dir = dir;
    // The GS reads its shaders from <cache>/resources (the app copies them there) and writes its caches to <cache>/gs-cache.
    pcsx2gs_bridge::set_folders((dir + "/resources").c_str(), (dir + "/gs-cache").c_str());
}

// ---- Pad and vibration ----

// The button mask is the PS2 layout (Select 0x0001 ... Square 0x8000); the sticks are -1..1 with 0 in the middle.
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_updatePadState(JNIEnv *, jobject, jint mask, jfloat lx, jfloat ly, jfloat rx,
                                                                         jfloat ry) {
    auto axis = [](float v) -> std::uint8_t {
        const float clamped = std::clamp(v, -1.0f, 1.0f);
        return static_cast<std::uint8_t>(std::lround((clamped + 1.0f) * 127.5f));
    };
    ps2::set_pad_buttons(static_cast<std::uint16_t>(mask & 0xFFFF), 0);
    ps2::set_pad_axis(0, axis(rx), 0);  // right x
    ps2::set_pad_axis(1, axis(ry), 0);  // right y
    ps2::set_pad_axis(2, axis(lx), 0);  // left x
    ps2::set_pad_axis(3, axis(ly), 0);  // left y
}

JNIEXPORT jint JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getPadVibrationState(JNIEnv *, jobject) {
    return static_cast<jint>(ps2::pad_rumble(0));
}

// ---- Audio ----

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setAudioMuted(JNIEnv *, jobject, jboolean muted) {
    g.muted.store(muted == JNI_TRUE);
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setAudioVolume(JNIEnv *, jobject, jfloat volume) {
    g.volume.store(std::clamp(volume, 0.0f, 2.0f));
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setAudioConfig(JNIEnv *, jobject, jint, jint) { stub("setAudioConfig"); }

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setAudioChannelVolumes(JNIEnv *, jobject, jfloat master, jfloat, jfloat, jfloat) {
    // Only the master volume is applied: the per-channel volumes need the game's sound categories, which the runtime does not have.
    g.volume.store(std::clamp(master, 0.0f, 2.0f));
    stub("setAudioChannelVolumes (bgm, sfx, voice)");
}

// ---- Save states (the game's state at a frame boundary) ----

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_saveState(JNIEnv *env, jobject, jint slot, jstring dir) {
    const std::string folder = to_std(env, dir);
    std::error_code ec;
    std::filesystem::create_directories(folder, ec);
    const std::string path = folder + "/state" + std::to_string(slot) + ".ps2state";
    return state_operation(false, path) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_loadState(JNIEnv *env, jobject, jint slot, jstring dir) {
    const std::string path = to_std(env, dir) + "/state" + std::to_string(slot) + ".ps2state";
    if (!std::filesystem::exists(path)) return JNI_FALSE;
    return state_operation(true, path) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getStateInfo(JNIEnv *env, jobject, jint slot, jstring dir) {
    const std::string path = to_std(env, dir) + "/state" + std::to_string(slot) + ".ps2state";
    if (!std::filesystem::exists(path)) return nullptr;
    return env->NewStringUTF(("slot " + std::to_string(slot)).c_str());
}

// ---- Settings the library does not use yet ----

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setFpsMode(JNIEnv *, jobject, jint) {
    // The game draws its frames itself (the PS2's own timing); the setting names the rate the app aims at, and a rate
    // the game already keeps cannot be raised by the app. Say what the setting means instead of pretending to apply it.
    stub("setFpsMode (the picture's rate is the game's own; the app does not cap it)");
}
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setAspectRatio(JNIEnv *, jobject, jint idx) {
    // 0 = 16:9, 1 = 4:3, 2 = Stretch (full screen). Applied live on the next frame; the default (2) fills the phone.
    pcsx2gs_bridge::set_aspect_ratio(idx);
    logf("[gs] the aspect ratio setting is %d (16:9 / 4:3 / Full Screen)", idx);
}
// The display's refresh rate in Hz. Feeds the FIFO present throttle so it caps to the real display rate instead of a
// fixed 60 Hz, which on a high-refresh phone would skip frames the display could show. Re-applied whenever the rate
// changes (the app calls it on surface changes and from a display listener).
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setRefreshRate(JNIEnv *, jobject, jfloat rate) {
    pcsx2gs_bridge::set_refresh_rate(rate);
}
// SettingsRepository.resolutionIdx is 1-based (the dialog's list is offset by one: its first row, 0.75x, is index 1);
// 0 is never stored. Reading it as 0-based put every choice one step too high - "1.0x" drew at 2x, four times the
// pixels on a mid-range phone, and the frame rate fell from 9 to 5. The scale the GS gets is the choice itself.
// The list stops at 1.0x: 2x and above collapse the frame rate under GPU-heavy scenes and saturate the Surface buffer
// queue (ret=2), blanking the screen, so they are not offered (and the bridge caps the multiplier at 1x as a backstop).
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setResolutionScale(JNIEnv *, jobject, jint idx) {
    static const float kScales[] = {0.75f, 1.0f};  // index 1..2 -> 0.75x .. 1x
    const int clamped = idx < 1 ? 1 : (idx > 2 ? 2 : idx);
    g.scale.store(kScales[clamped - 1]);
    if (pcsx2gs_bridge::is_open()) {
        pcsx2gs_bridge::set_scale(kScales[clamped - 1]);
        logf("[gs] the internal resolution is now %.2fx (the setting: %d)", static_cast<double>(kScales[clamped - 1]), clamped);
    }
}
// PCSX2's Hardware Download Mode. A phone's GPU read-back is slow, and a game that reads the frame back every frame
// spends most of that frame on it; the modes trade exactness for speed. The port this app came from (God Hand) ships
// Disabled; here Enabled (exact) is the default until a game is known to be fine with less.
// 0 Enabled, 1 EnabledForceFull, 2 NoReadbacks, 3 Unsynchronized, 4 Disabled.
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setDownloadMode(JNIEnv *, jobject, jint mode) {
    const int clamped = mode < 0 ? 0 : (mode > 4 ? 4 : mode);
    g.download_mode.store(clamped);
    if (pcsx2gs_bridge::is_open()) {
        static const char *const kNames[] = {"Enabled", "EnabledForceFull", "NoReadbacks", "Unsynchronized", "Disabled"};
        pcsx2gs_bridge::set_download_mode(clamped);
        logf("[gs] the hardware download mode is now %s", kNames[clamped]);
    }
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setHudLayout(JNIEnv *, jobject, jint) { stub("setHudLayout"); }

// ---- HUD statistics ----
//
// The FPS overlay used to sit on the app's placeholder values (60.0 FPS), because getPerformanceStats was a stub that
// returned false. These are the real numbers: screenFps is the emulated PS2's frame rate over the last second (the
// frames the game drew, the same number as the runtime's [fps] line), and the game speed is that rate against the
// 59.94 Hz the console draws at, as a percentage.
namespace {
std::mutex g_stats_mutex;
std::uint64_t g_stats_last_frames = 0;
std::chrono::steady_clock::time_point g_stats_last_time = std::chrono::steady_clock::now();
float g_stats_fps = 0.0f;
float g_stats_worst_ms = 0.0f;
}

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getPerformanceStats(JNIEnv *env, jobject, jfloatArray frame,
                                                                                  jfloatArray history) {
    if (!frame || env->GetArrayLength(frame) < 6) return JNI_FALSE;
    float out[6] = {};
    {
        std::lock_guard<std::mutex> lock(g_stats_mutex);
        const std::uint64_t frames = ps2::frame_count();
        const auto now = std::chrono::steady_clock::now();
        const double seconds = std::chrono::duration<double>(now - g_stats_last_time).count();
        if (seconds >= 0.2) {
            g_stats_fps = static_cast<float>(static_cast<double>(frames - g_stats_last_frames) / seconds);
            // The worst frame of the window: the whole window at the measured rate is the honest reading when the app
            // cannot time each frame separately (the emulation and the presentation run on different threads).
            g_stats_worst_ms = g_stats_fps > 0.0f ? 1000.0f / g_stats_fps : 0.0f;
            g_stats_last_frames = frames;
            g_stats_last_time = now;
        }
        out[0] = g_stats_fps;                       // screen FPS: the frames the game drew
        out[1] = g_stats_fps > 0.0f ? 1000.0f / g_stats_fps : 0.0f;  // average frame time
        out[2] = g_stats_worst_ms;                  // worst frame time in the window
        out[3] = g_stats_fps;                       // game FPS (the emulated frame rate, no separate measurement)
        out[4] = std::min(100.0f, g_stats_fps / 59.94f * 100.0f);    // speed against the PS2's 59.94 Hz
        out[5] = static_cast<float>(frames);        // frames drawn since the game started (the overlay's "Presents")
    }
    env->SetFloatArrayRegion(frame, 0, 6, out);
    if (history && env->GetArrayLength(history) > 0) {
        // The detailed overlay's graph: one point, the current rate (a real per-frame history is not kept).
        const jfloat one = out[0];
        env->SetFloatArrayRegion(history, 0, 1, &one);
    }
    return JNI_TRUE;
}

JNIEXPORT jintArray JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getPerformanceThreadIds(JNIEnv *env, jobject) {
    return env->NewIntArray(0);
}

JNIEXPORT jlong JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getLastFrameWorkDurationNanos(JNIEnv *, jobject) { return 0; }

// ---- Frame spike log (diagnostics) ----

JNIEXPORT jstring JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getLastSpikeReport(JNIEnv *, jobject) { return nullptr; }

// The folder the vector programs this build lacks are recorded into, so that a run on the phone can hand them to the
// next build (they are copied to seeds/<game>/vu1). An empty path turns the recording off. The runtime reads the two
// switches once, at the first vector call, so this sets them before the game starts (the app calls it with the rest).
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setVectorProgramFolder(JNIEnv *env, jobject, jstring path) {
    const std::string dir = path ? to_std(env, path) : std::string();
    {
        std::lock_guard<std::mutex> lock(g.mutex);
        g.vu_record_dir = dir;
    }
    if (dir.empty()) {
        logf("[vu] the vector programs this build lacks are not recorded");
        return;
    }
    std::error_code ec;
    std::filesystem::create_directories(dir + "/vu1", ec);
    std::filesystem::create_directories(dir + "/vu0", ec);
    ps2::os::set_env("PS2_VU_RECORD", dir + "/vu1");
    ps2::os::set_env("PS2_VU0_RECORD", dir + "/vu0");
    // The count of the programs the build lacks, by key: the same keys the files above are named by, so the folder and
    // the log agree. Only while recording - on a build with everything compiled in it is 0 and costs nothing.
    ps2::os::set_env("PS2_VU_STATS", "1");
    // PS2_IOP_LOAD=1: the [load] line every 100 frames, the real time per frame the emulation thread spent in
    // each part (EE, VU0, kernel, IOP, SPU2, disc). One bool check per timer; the line is the first thing to
    // read when a frame is slow.
    ps2::os::set_env("PS2_IOP_LOAD", "1");
    logf("[vu] the vector programs this build lacks are recorded into %s", dir.c_str());
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_setSpikeLoggingEnabled(JNIEnv *, jobject, jboolean enabled) {
    g.spike_logging.store(enabled == JNI_TRUE);
}

JNIEXPORT jboolean JNICALL Java_org_ps2recomp_upandroid_NativeBridge_isSpikeLoggingEnabled(JNIEnv *, jobject) {
    return g.spike_logging.load() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getSessionSpikeLog(JNIEnv *, jobject) { return nullptr; }

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_clearSessionSpikeLog(JNIEnv *, jobject) {}

// ---- Surface, frame state, device ----

// The window: an ANativeWindow from the app's Surface. The first call starts the game; a later one (the app came back) attaches the new window.
JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_onSurfaceCreated(JNIEnv *env, jobject, jobject surface, jint width, jint height,
                                                                           jint renderer_idx, jint resScaleIdx, jint aspectIdx, jint fpsIdx) {
    ANativeWindow *window = ANativeWindow_fromSurface(env, surface);
    if (!window) {
        logf("[window] the surface has no native window");
        return;
    }
    std::lock_guard<std::mutex> lock(g.mutex);
    if (g.window) {
        ps2::detach_window();
        ANativeWindow_release(g.window);
    }
    g.window = window;
    // The aspect ratio the app chose (0 = 16:9, 1 = 4:3, 2 = Full Screen). Stored now; open() applies it, so the
    // first frame is framed full-screen instead of the GS's 4:3/3:2 letterbox.
    pcsx2gs_bridge::set_aspect_ratio(aspectIdx);
    ps2::WindowTarget target;
    target.kind = ps2::WindowTarget::Android;
    target.surface = window;
    target.width = static_cast<std::uint32_t>(width);
    target.height = static_cast<std::uint32_t>(height);
    // A folder import, or a start in a new process (the cache is there, the ISO is not read again): the boot file is named in the cache.
    if (g.boot_name.empty() && !g.cache_dir.empty()) {
        std::string name;
        std::string program;
        if (read_boot_name(g.cache_dir, name, program)) {
            g.boot_name = name;
            g.program = program;
        }
    }
    if (g.cache_dir.empty() || g.boot_name.empty()) {
        logf("[boot] no disc: choose the game first");
        return;
    }
    // The renderer the app chose: SettingsRepository.rendererIdx 0 = Vulkan, 1 = OpenGL ES ("Safe Compatibility").
    // read by the runtime's gs::init(), which runs once in start_runtime_locked().
    ps2::os::set_env("PS2_PCSX2_RENDERER", renderer_idx == 1 ? "opengl" : "vulkan");
    // The internal resolution: gs::init() reads it once, and a change while the game runs goes through set_scale below.
    // It is the one setting that buys real speed on a slow phone (0.75x draws 44% fewer pixels than 1x).
    {
        char text[32];
        std::snprintf(text, sizeof text, "%.2f", static_cast<double>(g.scale.load()));
        ps2::os::set_env("PS2_PCSX2_SCALE", text);
    }
    // The hardware download mode, read by gs::init()/attach() across the bridge before Kotlin can call the setter.
    {
        char text[16];
        std::snprintf(text, sizeof text, "%d", g.download_mode.load());
        ps2::os::set_env("PS2_PCSX2_DOWNLOAD", text);
    }
    logf("[gs] renderer from the app: %s", renderer_idx == 1 ? "OpenGL ES" : "Vulkan");
    if (!g.started) start_runtime_locked();
    if (!ps2::attach_window(target)) logf("[window] the GS could not attach the window (%dx%d)", width, height);
    if (!g.started) start_game_locked();
}

JNIEXPORT void JNICALL Java_org_ps2recomp_upandroid_NativeBridge_onSurfaceDestroyed(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g.mutex);
    if (!g.window) return;
    ps2::detach_window();
    ANativeWindow_release(g.window);
    g.window = nullptr;
}

// The vibration of pad 0 in bits 21-36 (the app reads them so); the duration in bits 37 and up is not sent yet.
JNIEXPORT jlong JNICALL Java_org_ps2recomp_upandroid_NativeBridge_pollFrameState(JNIEnv *, jobject, jboolean can_rumble) {
    if (can_rumble != JNI_TRUE) return 0;
    return static_cast<jlong>(ps2::pad_rumble(0)) << 21;
}

// Device tier 1 (low) to 3 (high). Fixed at 2 until it is measured on the device.
JNIEXPORT jint JNICALL Java_org_ps2recomp_upandroid_NativeBridge_getDeviceTier(JNIEnv *, jobject) { return 2; }

}  // extern "C"
