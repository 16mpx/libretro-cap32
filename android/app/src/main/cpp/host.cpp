// Runs the CPC core: video to a Surface, sound to AAudio, keys from the UI.
// A process hosts the core once in its life, because the core keeps global state.
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <jni.h>

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdarg>
#include <cstring>
#include <deque>
#include <functional>
#include <future>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

#include "libretro.h"
#include "screen.h"

#define LOG(prio, ...) __android_log_print(prio, "cpchost", __VA_ARGS__)

namespace {

constexpr int KEY_HOLD_FRAMES = 3;  // the emulated machine needs time to see each key change
constexpr int MODIFIER_FRAMES = 2;  // and has to see SHIFT and CONTROL change before the next key

struct Core {
    decltype(&retro_init) init;
    decltype(&retro_deinit) deinit;
    decltype(&retro_run) run;
    decltype(&retro_reset) reset;
    decltype(&retro_load_game) load_game;
    decltype(&retro_unload_game) unload_game;
    decltype(&retro_get_system_av_info) get_av_info;
    decltype(&retro_set_environment) set_environment;
    decltype(&retro_set_video_refresh) set_video;
    decltype(&retro_set_audio_sample) set_audio;
    decltype(&retro_set_audio_sample_batch) set_audio_batch;
    decltype(&retro_set_input_poll) set_poll;
    decltype(&retro_set_input_state) set_state;
    decltype(&retro_set_controller_port_device) set_controller;
    void (*set_keyboard_hook)(void (*hook)());
    void (*press_key)(uint8_t cpc_key, bool down);
    void (*reset_to_basic)();
    void (*save_disk)();
    decltype(&retro_serialize_size) state_size;
    decltype(&retro_serialize) save_state;
    decltype(&retro_unserialize) load_state;
    decltype(&retro_get_memory_data) memory;
    decltype(&retro_get_memory_size) memory_size;
} core;

constexpr unsigned CPC_KEYS = 0x1000;  // codes from here on are keys of the CPC, the others are libretro's
constexpr unsigned CPC_SHIFT = CPC_KEYS + 0x25, CPC_CONTROL = CPC_KEYS + 0x27;
struct KeyEvent { unsigned code; bool down; };

std::thread emu;
std::atomic<bool> running{false}, paused{false}, fast_forward{false}, keyboard_wanted{false};
std::atomic<float> fast_ratio{0};  // how many times the real speed, 0 for as fast as it goes
struct Pad {
    std::atomic<unsigned> buttons{0};
    std::atomic<int> stick[4];  // left x, left y, right x, right y
} pads[2];
std::atomic<float> aspect{4.0f / 3.0f};
std::atomic<long> frames{0};
std::mutex pause_mutex;
std::condition_variable pause_cv;

std::mutex screen_mutex;  // guards the screen and the latest picture
Screen screen;
std::vector<uint32_t> last_frame;
int last_w = 0, last_h = 0;
std::chrono::steady_clock::time_point last_drawn;
std::atomic<bool> drive_light{false};

std::mutex key_mutex;  // guards the queue
std::deque<KeyEvent> key_queue;
std::unordered_map<unsigned, long> key_changed_at;
long modifier_changed_at = -MODIFIER_FRAMES;
retro_keyboard_event_t key_callback = nullptr;
bool key_state[RETROK_LAST];

std::string system_dir, save_dir, content_path;

struct Option {
    std::string key, category, title, info, fallback;
    std::vector<std::pair<std::string, std::string>> values;  // value, label
    bool visible = true;
};
// `options` belongs to the emulation thread once it runs. Everything the UI reads is
// guarded by option_mutex, and changes from the UI arrive as tasks.
std::mutex option_mutex;
std::unordered_map<std::string, std::string> options;
std::vector<Option> option_list;
std::vector<std::pair<std::string, std::string>> option_categories;
bool options_changed = false;
retro_core_options_update_display_callback_t update_display = nullptr;

retro_disk_control_ext_callback disks{};
constexpr unsigned MAX_IMAGES = 20;  // DC_MAX_SIZE in the core
std::unordered_map<std::string, unsigned> image_slots;  // images added while running
std::string message;  // latest message from the core, guarded by option_mutex

std::mutex task_mutex;
std::deque<std::function<void()>> tasks;  // run between frames
std::vector<std::pair<unsigned, uint8_t>> held;  // bytes of the memory that are set before every frame
std::vector<int16_t> audio_frame;
AAudioStream *audio = nullptr;
int audio_rate = 0;

void core_log(enum retro_log_level level, const char *fmt, ...) {
    if (level == RETRO_LOG_DEBUG) return;
    va_list args;
    va_start(args, fmt);
    __android_log_vprint(level == RETRO_LOG_ERROR ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, "cpc", fmt, args);
    va_end(args);
}

void set_aspect(const retro_game_geometry &g) {
    if (g.aspect_ratio > 0) aspect = g.aspect_ratio;
    else if (g.base_height) aspect = float(g.base_width) / g.base_height;
}

void read_options(const retro_core_options_v2 *def) {
    std::lock_guard<std::mutex> lock(option_mutex);
    option_categories.clear();
    option_list.clear();
    for (auto *c = def->categories; c && c->key; c++) option_categories.emplace_back(c->key, c->desc);
    for (auto *d = def->definitions; d->key; d++) {
        Option o;
        o.key = d->key;
        o.category = d->category_key ? d->category_key : "";
        o.title = d->desc_categorized ? d->desc_categorized : d->desc ? d->desc : d->key;
        if (const char *info = d->info_categorized ? d->info_categorized : d->info) o.info = info;
        for (auto *v = d->values; v->value; v++) o.values.emplace_back(v->value, v->label ? v->label : v->value);
        if (o.values.empty()) continue;
        o.fallback = d->default_value ? d->default_value : o.values[0].first;
        options.emplace(o.key, o.fallback);
        option_list.push_back(std::move(o));
    }
}

bool environment(unsigned cmd, void *data) {
    switch (cmd) {
        case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION:
            *static_cast<unsigned *>(data) = 2;
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2:
            read_options(static_cast<retro_core_options_v2 *>(data));
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_V2_INTL:
            read_options(static_cast<retro_core_options_v2_intl *>(data)->us);
            return true;
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_DISPLAY: {
            auto *d = static_cast<retro_core_option_display *>(data);
            std::lock_guard<std::mutex> lock(option_mutex);
            for (Option &o : option_list) if (o.key == d->key) o.visible = d->visible;
            return true;
        }
        case RETRO_ENVIRONMENT_SET_CORE_OPTIONS_UPDATE_DISPLAY_CALLBACK:
            update_display = static_cast<retro_core_options_update_display_callback *>(data)->callback;
            return true;
        case RETRO_ENVIRONMENT_SET_VARIABLE: {
            if (!data) return true;
            auto *v = static_cast<retro_variable *>(data);
            std::lock_guard<std::mutex> lock(option_mutex);
            options[v->key] = v->value;
            options_changed = true;
            return true;
        }
        case RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION:
            *static_cast<unsigned *>(data) = 1;
            return true;
        case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
            disks = *static_cast<retro_disk_control_ext_callback *>(data);
            return true;
        case RETRO_ENVIRONMENT_SET_MESSAGE: {
            std::lock_guard<std::mutex> lock(option_mutex);
            message = static_cast<retro_message *>(data)->msg;
            if (message.find("Options updated") != std::string::npos) message.clear();  // the settings show it
            return true;
        }
        case RETRO_ENVIRONMENT_GET_LED_INTERFACE:
            static_cast<retro_led_interface *>(data)->set_led_state = [](int led, int state) {
                if (led == 1) drive_light = state != 0;
            };
            return true;
        case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS:
            return true;
        case RETRO_ENVIRONMENT_GET_FASTFORWARDING:
            *static_cast<bool *>(data) = fast_forward;
            return true;
        case RETRO_ENVIRONMENT_SET_FASTFORWARDING_OVERRIDE:
            if (auto *o = static_cast<retro_fastforwarding_override *>(data)) {
                fast_ratio = o->fastforward && o->ratio > 0 ? o->ratio : 0;
                fast_forward = o->fastforward;
            }
            return true;
        case RETRO_ENVIRONMENT_GET_LOG_INTERFACE:
            static_cast<retro_log_callback *>(data)->log = core_log;
            return true;
        case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY:
            *static_cast<const char **>(data) = system_dir.c_str();
            return true;
        case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY:
            *static_cast<const char **>(data) = save_dir.c_str();
            return true;
        case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT:
            return *static_cast<retro_pixel_format *>(data) == RETRO_PIXEL_FORMAT_XRGB8888;
        case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            return true;
        case RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK:
            key_callback = static_cast<retro_keyboard_callback *>(data)->callback;
            return true;
        case RETRO_ENVIRONMENT_GET_VARIABLE: {
            auto *v = static_cast<retro_variable *>(data);
            auto it = options.find(v->key);
            v->value = it == options.end() ? nullptr : it->second.c_str();
            return v->value != nullptr;
        }
        case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE:
            *static_cast<bool *>(data) = options_changed;
            options_changed = false;
            return true;
        case RETRO_ENVIRONMENT_SET_GEOMETRY:
            set_aspect(*static_cast<retro_game_geometry *>(data));
            return true;
        case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO:
            set_aspect(static_cast<retro_system_av_info *>(data)->geometry);
            return true;
        case RETRO_ENVIRONMENT_SHUTDOWN:
            running = false;
            return true;
        default:
            return false;
    }
}

void video_refresh(const void *data, unsigned w, unsigned h, size_t pitch) {
    if (!data || !w || !h) return;
    std::lock_guard<std::mutex> lock(screen_mutex);
    last_frame.resize(size_t(w) * h);
    last_w = int(w);
    last_h = int(h);
    for (unsigned y = 0; y < h; y++)
        memcpy(&last_frame[size_t(y) * w], static_cast<const char *>(data) + y * pitch, size_t(w) * 4);
    auto now = std::chrono::steady_clock::now();
    if (fast_forward && now - last_drawn < std::chrono::milliseconds(16)) return;  // more than anyone can see
    last_drawn = now;
    screen.draw(last_frame.data(), last_w, last_h);
}

size_t audio_batch(const int16_t *data, size_t count) {
    audio_frame.insert(audio_frame.end(), data, data + count * 2);
    return count;
}

void audio_sample(int16_t left, int16_t right) {
    audio_frame.push_back(left);
    audio_frame.push_back(right);
}

void input_poll() {
    std::lock_guard<std::mutex> lock(key_mutex);
    while (!key_queue.empty()) {
        KeyEvent e = key_queue.front();
        auto last = key_changed_at.find(e.code);
        if (last != key_changed_at.end() && frames - last->second < KEY_HOLD_FRAMES) break;
        bool modifier = e.code == CPC_SHIFT || e.code == CPC_CONTROL;
        if (e.code >= CPC_KEYS && e.down && !modifier && frames - modifier_changed_at < MODIFIER_FRAMES) break;
        key_queue.pop_front();
        if (e.code >= CPC_KEYS) {
            if (modifier) modifier_changed_at = frames;
            key_changed_at[e.code] = frames;
            core.press_key(uint8_t(e.code - CPC_KEYS), e.down);
            continue;
        }
        if (key_state[e.code] == e.down) continue;
        key_state[e.code] = e.down;
        key_changed_at[e.code] = frames;
        if (key_callback) key_callback(e.down, e.code, 0, 0);
    }
}

int16_t input_state(unsigned port, unsigned device, unsigned index, unsigned id) {
    switch (device & RETRO_DEVICE_MASK) {
        case RETRO_DEVICE_KEYBOARD:
            return id < RETROK_LAST && key_state[id];
        case RETRO_DEVICE_JOYPAD:
            if (port > 1) return 0;
            if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return int16_t(pads[port].buttons);
            return id < 16 && (pads[port].buttons >> id & 1);
        case RETRO_DEVICE_ANALOG:
            return port < 2 && index < 2 && id < 2 ? int16_t(pads[port].stick[index * 2 + id]) : 0;
        default:
            return 0;
    }
}

void run_tasks() {
    for (;;) {
        std::function<void()> task;
        {
            std::lock_guard<std::mutex> lock(task_mutex);
            if (tasks.empty()) return;
            task = std::move(tasks.front());
            tasks.pop_front();
        }
        task();
    }
}

bool have_tasks() {
    std::lock_guard<std::mutex> lock(task_mutex);
    return !tasks.empty();
}

void post(std::function<void()> task) {
    {
        std::lock_guard<std::mutex> lock(task_mutex);
        tasks.push_back(std::move(task));
    }
    { std::lock_guard<std::mutex> lock(pause_mutex); }  // so that a paused loop can't miss it
    pause_cv.notify_all();
}

// Writes bytes into the CPC's memory: its 64 KB, then those of the extra banks.
void write_memory(const std::vector<std::pair<unsigned, uint8_t>> &bytes) {
    auto *ram = static_cast<uint8_t *>(core.memory(RETRO_MEMORY_SYSTEM_RAM));
    size_t size = ram ? core.memory_size(RETRO_MEMORY_SYSTEM_RAM) : 0;
    for (const auto &b : bytes) if (b.first < size) ram[b.first] = b.second;
}

// Runs a task between frames and waits for its answer.
bool ask(std::function<bool()> task) {
    if (!running) return false;
    auto done = std::make_shared<std::promise<bool>>();
    auto result = done->get_future();
    post([done, task = std::move(task)] { done->set_value(task()); });
    return result.wait_for(std::chrono::seconds(3)) == std::future_status::ready && result.get();
}

void close_audio() {
    if (audio) AAudioStream_close(audio);
    audio = nullptr;
}

void open_audio() {
    AAudioStreamBuilder *b;
    if (AAudio_createStreamBuilder(&b) != AAUDIO_OK) return;
    AAudioStreamBuilder_setFormat(b, AAUDIO_FORMAT_PCM_I16);
    AAudioStreamBuilder_setChannelCount(b, 2);
    AAudioStreamBuilder_setSampleRate(b, audio_rate);
    AAudioStreamBuilder_setUsage(b, AAUDIO_USAGE_GAME);
    AAudioStreamBuilder_setBufferCapacityInFrames(b, audio_rate / 8);
    if (AAudioStreamBuilder_openStream(b, &audio) == AAUDIO_OK) {
        AAudioStream_setBufferSizeInFrames(audio, audio_rate / 20);  // 50 ms
        AAudioStream_requestStart(audio);
    } else {
        audio = nullptr;
    }
    AAudioStreamBuilder_delete(b);
}

// Writing blocks while the buffer is full, which keeps the emulation at its real speed.
bool play_audio() {
    if (!audio || audio_frame.empty()) return false;
    int total = int(audio_frame.size() / 2), done = 0;
    while (done < total) {
        aaudio_result_t n = AAudioStream_write(audio, audio_frame.data() + done * 2, total - done, 200000000);
        if (n <= 0) {  // output device changed or stalled
            close_audio();
            return false;
        }
        done += n;
    }
    return true;
}

void emu_loop() {
    core.set_environment(environment);
    core.set_video(video_refresh);
    core.set_audio(audio_sample);
    core.set_audio_batch(audio_batch);
    core.set_poll(input_poll);
    core.set_state(input_state);
    core.init();
    core.set_keyboard_hook([] { keyboard_wanted = true; });
    retro_game_info game{};
    game.path = content_path.c_str();
    if (!core.load_game(content_path.empty() ? nullptr : &game)) {
        LOG(ANDROID_LOG_ERROR, "core failed to start");
        running = false;
        core.deinit();
        return;
    }
    core.set_controller(0, RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_JOYPAD, 1));  // "Amstrad Joystick"
    core.set_controller(1, RETRO_DEVICE_SUBCLASS(RETRO_DEVICE_JOYPAD, 1));
    retro_system_av_info info{};
    core.get_av_info(&info);
    set_aspect(info.geometry);
    audio_rate = int(info.timing.sample_rate);
    double fps = info.timing.fps > 1 ? info.timing.fps : 50;
    LOG(ANDROID_LOG_INFO, "started: %.3f fps, %d Hz", fps, audio_rate);

    using clock = std::chrono::steady_clock;
    auto frame_time = std::chrono::duration_cast<clock::duration>(std::chrono::duration<double>(1 / fps));
    auto next = clock::now();
    long last_open = -1000;
    while (running) {
        if (paused) {
            close_audio();
            {
                std::unique_lock<std::mutex> lock(pause_mutex);
                pause_cv.wait(lock, [] { return !paused || !running || have_tasks(); });
            }
            // Menus stay open while the machine is paused, and what they change must still happen
            if (running && paused && have_tasks()) {
                run_tasks();
                if (options_changed) {  // the core reads its options at the start of a frame
                    core.run();
                    frames++;
                }
                audio_frame.clear();
            }
            next = clock::now();
            last_open = -1000;
            continue;
        }
        if (!audio && frames - last_open > 50) {
            last_open = frames;
            open_audio();
        }
        run_tasks();
        write_memory(held);
        audio_frame.clear();
        core.run();
        frames++;
        next += frame_time;
        float ratio = fast_ratio;
        if (fast_forward && ratio > 0) {
            next += std::chrono::duration_cast<clock::duration>(frame_time * (1 / ratio - 1));
            if (next < clock::now()) next = clock::now();
            std::this_thread::sleep_until(next);
        } else if (fast_forward) next = clock::now();
        else if (play_audio()) next = clock::now();
        else std::this_thread::sleep_until(next);
    }
    close_audio();
    core.unload_game();
    core.deinit();
}

template <typename T> bool load(void *lib, T &fn, const char *name) {
    fn = reinterpret_cast<T>(dlsym(lib, name));
    return fn != nullptr;
}

std::string str(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string r(c);
    env->ReleaseStringUTFChars(s, c);
    return r;
}

}  // namespace

#define JNI(ret, name) extern "C" JNIEXPORT ret JNICALL Java_dev_cpchobby_emulator_Host_##name

JNI(jboolean, start)(JNIEnv *env, jobject, jstring library, jstring system, jstring save, jstring content) {
    if (running || emu.joinable()) return false;
    void *lib = dlopen(str(env, library).c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!lib) {
        LOG(ANDROID_LOG_ERROR, "%s", dlerror());
        return false;
    }
    bool ok = load(lib, core.init, "retro_init") && load(lib, core.deinit, "retro_deinit") &&
              load(lib, core.run, "retro_run") && load(lib, core.reset, "retro_reset") &&
              load(lib, core.load_game, "retro_load_game") &&
              load(lib, core.unload_game, "retro_unload_game") &&
              load(lib, core.get_av_info, "retro_get_system_av_info") &&
              load(lib, core.set_environment, "retro_set_environment") &&
              load(lib, core.set_video, "retro_set_video_refresh") &&
              load(lib, core.set_audio, "retro_set_audio_sample") &&
              load(lib, core.set_audio_batch, "retro_set_audio_sample_batch") &&
              load(lib, core.set_poll, "retro_set_input_poll") &&
              load(lib, core.set_state, "retro_set_input_state") &&
              load(lib, core.set_controller, "retro_set_controller_port_device") &&
              load(lib, core.set_keyboard_hook, "retro_set_keyboard_hook") &&
              load(lib, core.press_key, "retro_press_key") &&
              load(lib, core.reset_to_basic, "retro_reset_to_basic") &&
              load(lib, core.save_disk, "retro_save_disk") &&
              load(lib, core.state_size, "retro_serialize_size") &&
              load(lib, core.save_state, "retro_serialize") &&
              load(lib, core.load_state, "retro_unserialize") &&
              load(lib, core.memory, "retro_get_memory_data") &&
              load(lib, core.memory_size, "retro_get_memory_size");
    if (!ok) return false;
    system_dir = str(env, system);
    save_dir = str(env, save);
    if (content) content_path = str(env, content);
    options["cap32_gfx_colors"] = "24bit";  // the core defaults to 16-bit colour
    options_changed = false;
    running = true;
    emu = std::thread(emu_loop);
    return true;
}

JNI(void, stop)(JNIEnv *, jobject) {
    {
        std::lock_guard<std::mutex> lock(pause_mutex);
        running = false;
    }
    pause_cv.notify_all();
    if (emu.joinable()) emu.join();
}

JNI(void, setPaused)(JNIEnv *, jobject, jboolean value) {
    {
        std::lock_guard<std::mutex> lock(pause_mutex);
        paused = value;
    }
    pause_cv.notify_all();
}

JNI(void, setSurface)(JNIEnv *env, jobject, jobject surface) {
    std::lock_guard<std::mutex> lock(screen_mutex);
    screen.set_window(surface ? ANativeWindow_fromSurface(env, surface) : nullptr);
}

// Shows the latest picture again, for when the machine is paused.
JNI(void, redraw)(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(screen_mutex);
    if (last_frame.empty()) return;
    // A window only takes on a new size with the second picture
    for (int i = 0; i < 2; i++) screen.draw(last_frame.data(), last_w, last_h);
}

JNI(jboolean, setFilter)(JNIEnv *env, jobject, jstring source, jboolean linear) {
    std::lock_guard<std::mutex> lock(screen_mutex);
    return screen.set_filter(source ? str(env, source) : "", linear);
}

JNI(void, key)(JNIEnv *, jobject, jint code, jboolean down) {
    if (code <= 0 || code >= RETROK_LAST) return;
    std::lock_guard<std::mutex> lock(key_mutex);
    key_queue.push_back({unsigned(code), bool(down)});
}

JNI(void, reset)(JNIEnv *, jobject) { post([] { core.reset(); }); }

JNI(void, resetToBasic)(JNIEnv *, jobject) { post([] { core.reset_to_basic(); }); }

// A key of the CPC: its line in the keyboard matrix times 16, plus its bit.
JNI(void, cpcKey)(JNIEnv *, jobject, jint code, jboolean down) {
    std::lock_guard<std::mutex> lock(key_mutex);
    key_queue.push_back({CPC_KEYS + (unsigned(code) & 0xff), bool(down)});
}

// Whether a controller asked to show or hide the keyboard since the last call.
JNI(jboolean, takeKeyboardWish)(JNIEnv *, jobject) { return keyboard_wanted.exchange(false); }

// Writes what a game saved on its disk, which the core otherwise does when the disk comes out.
JNI(void, saveDisk)(JNIEnv *, jobject) { ask([] { core.save_disk(); return true; }); }

JNI(void, setPad)(JNIEnv *, jobject, jint player, jint buttons, jint lx, jint ly, jint rx, jint ry) {
    if (player < 0 || player > 1) return;
    pads[player].buttons = unsigned(buttons);
    const int values[] = {lx, ly, rx, ry};
    for (int i = 0; i < 4; i++) pads[player].stick[i] = values[i];
}

JNI(void, setFastForward)(JNIEnv *, jobject, jboolean value) {
    fast_ratio = 0;
    fast_forward = value;
}
JNI(jboolean, isFastForward)(JNIEnv *, jobject) { return fast_forward; }

JNI(void, setOption)(JNIEnv *env, jobject, jstring key, jstring value) {
    auto apply = [k = str(env, key), v = str(env, value)] {
        {
            std::lock_guard<std::mutex> lock(option_mutex);
            options[k] = v;
            options_changed = true;
        }
        if (update_display) update_display();
    };
    if (running) post(apply);
    else apply();
}

// One record per option: category, key, title, info, current, default, then value and label pairs.
JNI(jobjectArray, options)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(option_mutex);
    std::vector<std::string> records;
    for (const auto &c : option_categories) {
        for (const Option &o : option_list) {
            if (o.category != c.first || !o.visible) continue;
            std::string r = c.second + '\x1f' + o.key + '\x1f' + o.title + '\x1f' + o.info + '\x1f' +
                            options[o.key] + '\x1f' + o.fallback;
            for (const auto &v : o.values) r += '\x1f' + v.first + '\x1f' + v.second;
            records.push_back(std::move(r));
        }
    }
    jobjectArray out = env->NewObjectArray(records.size(), env->FindClass("java/lang/String"), nullptr);
    for (size_t i = 0; i < records.size(); i++) {
        jstring s = env->NewStringUTF(records[i].c_str());
        env->SetObjectArrayElement(out, i, s);
        env->DeleteLocalRef(s);
    }
    return out;
}

JNI(jboolean, saveState)(JNIEnv *env, jobject, jstring path) {
    return ask([path = str(env, path)] {
        std::vector<char> data(core.state_size());
        if (data.empty() || !core.save_state(data.data(), data.size())) return false;
        std::string temp = path + ".tmp";
        FILE *f = fopen(temp.c_str(), "wb");
        if (!f) return false;
        bool ok = fwrite(data.data(), 1, data.size(), f) == data.size();
        ok = fclose(f) == 0 && ok;
        return ok && rename(temp.c_str(), path.c_str()) == 0;
    });
}

JNI(jboolean, loadState)(JNIEnv *env, jobject, jstring path) {
    return ask([path = str(env, path)] {
        FILE *f = fopen(path.c_str(), "rb");
        if (!f) return false;
        std::vector<char> data;
        char part[65536];
        for (size_t n; (n = fread(part, 1, sizeof part, f)) > 0;) data.insert(data.end(), part, part + n);
        fclose(f);
        return !data.empty() && core.load_state(data.data(), data.size());
    });
}

// Puts a disk or tape image in the drive, adding it to the core's list when it is new there.
JNI(jboolean, insertImage)(JNIEnv *env, jobject, jstring path) {
    return ask([path = str(env, path)] {
        if (!disks.set_eject_state || !disks.get_image_path) return false;
        unsigned count = disks.get_num_images(), index = 0;
        char known[4096];
        auto slot = image_slots.find(path);
        if (slot != image_slots.end()) index = slot->second;
        else while (index < count && !(disks.get_image_path(index, known, sizeof known) && path == known)) index++;
        disks.set_eject_state(true);
        if (index >= count) {
            if (count < MAX_IMAGES) {
                if (!disks.add_image_index()) return false;
                index = count++;
            } else {  // the list is full: reuse its last place
                index = count - 1;
                for (auto it = image_slots.begin(); it != image_slots.end();)
                    it = it->second == index ? image_slots.erase(it) : std::next(it);
            }
            retro_game_info info{};
            info.path = path.c_str();
            if (!disks.replace_image_index(index, &info) || disks.get_num_images() != count) return false;
            image_slots[path] = index;
        }
        return disks.set_image_index(index) && disks.set_eject_state(false);
    });
}

JNI(jboolean, eject)(JNIEnv *, jobject) {
    return ask([] { return disks.set_eject_state && disks.set_eject_state(true); });
}

// The path of the image in the drive, or null when the drive is empty.
JNI(jstring, insertedImage)(JNIEnv *env, jobject) {
    auto path = std::make_shared<std::string>();
    ask([path] {
        char text[4096] = "";
        if (disks.get_eject_state && !disks.get_eject_state() && disks.get_image_path &&
            disks.get_image_path(disks.get_image_index(), text, sizeof text)) *path = text;
        return true;
    });
    return path->empty() ? nullptr : env->NewStringUTF(path->c_str());
}

// A copy of the CPC's memory: its 64 KB, then those of the extra banks.
JNI(jbyteArray, memory)(JNIEnv *env, jobject) {
    auto copy = std::make_shared<std::vector<jbyte>>();
    bool ok = ask([copy] {
        auto *ram = static_cast<jbyte *>(core.memory(RETRO_MEMORY_SYSTEM_RAM));
        if (ram) copy->assign(ram, ram + core.memory_size(RETRO_MEMORY_SYSTEM_RAM));
        return !copy->empty();
    });
    if (!ok) return nullptr;
    jbyteArray array = env->NewByteArray(jsize(copy->size()));
    if (array) env->SetByteArrayRegion(array, 0, jsize(copy->size()), copy->data());
    return array;
}

std::vector<std::pair<unsigned, uint8_t>> pairs(JNIEnv *env, jintArray array) {
    std::vector<jint> flat(env->GetArrayLength(array));
    env->GetIntArrayRegion(array, 0, jsize(flat.size()), flat.data());
    std::vector<std::pair<unsigned, uint8_t>> out;
    for (size_t i = 0; i + 1 < flat.size(); i += 2) out.emplace_back(unsigned(flat[i]), uint8_t(flat[i + 1]));
    return out;
}

JNI(jboolean, poke)(JNIEnv *env, jobject, jintArray bytes) {
    return ask([list = pairs(env, bytes)] { write_memory(list); return true; });
}

JNI(jboolean, hold)(JNIEnv *env, jobject, jintArray bytes) {
    return ask([list = pairs(env, bytes)] { held = list; write_memory(held); return true; });
}

JNI(jboolean, driveLight)(JNIEnv *, jobject) { return drive_light; }

// The latest picture: width, height, then ARGB pixels. Null before the first frame.
JNI(jintArray, picture)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(screen_mutex);
    if (last_frame.empty()) return nullptr;
    std::vector<jint> out(last_frame.size() + 2);
    out[0] = last_w;
    out[1] = last_h;
    for (size_t i = 0; i < last_frame.size(); i++) out[i + 2] = jint(last_frame[i] | 0xff000000u);
    jintArray array = env->NewIntArray(jsize(out.size()));
    env->SetIntArrayRegion(array, 0, jsize(out.size()), out.data());
    return array;
}

JNI(jstring, takeMessage)(JNIEnv *env, jobject) {
    std::lock_guard<std::mutex> lock(option_mutex);
    if (message.empty()) return nullptr;
    jstring s = env->NewStringUTF(message.c_str());
    message.clear();
    return s;
}

JNI(jfloat, aspect)(JNIEnv *, jobject) { return aspect; }
JNI(jboolean, isRunning)(JNIEnv *, jobject) { return running; }
