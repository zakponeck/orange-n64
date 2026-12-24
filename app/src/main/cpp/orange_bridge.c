// Orange N64 — puente libretro propio hacia Mupen64Plus (libretro, GPL-2.0+).
// Render HW: el nucleo dibuja con GLES3 en un FBO nuestro y lo presentamos
// en la Surface de Android con un quad a pantalla completa (4:3 centrado).
#include <jni.h>
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdbool.h>
#include <stdarg.h>
#include <pthread.h>
#include <time.h>
#include <unistd.h>
#include <android/log.h>
#include <android/native_window.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "OrangeN64", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "OrangeN64", __VA_ARGS__)

struct retro_game_info { const char* path; const void* data; size_t size; const char* meta; };
struct retro_game_geometry { unsigned base_width, base_height, max_width, max_height; float aspect_ratio; };
struct retro_system_timing { double fps; double sample_rate; };
struct retro_system_av_info { struct retro_game_geometry geometry; struct retro_system_timing timing; };
struct retro_variable { const char* key; const char* value; };
typedef void (*hw_reset_t)(void);
typedef uintptr_t (*hw_fb_t)(void);
typedef void* (*hw_proc_t)(const char*);
struct retro_hw_render_callback {
    unsigned context_type; hw_reset_t context_reset; hw_fb_t get_current_framebuffer;
    hw_proc_t get_proc_address; bool depth; bool stencil; bool bottom_left_origin;
    unsigned version_major; unsigned version_minor; bool cache_context;
    hw_reset_t context_destroy; bool debug_context;
};
struct retro_log_callback { void (*log)(unsigned, const char*, ...); };
struct retro_rumble_interface { bool (*set_rumble_state)(unsigned, unsigned, uint16_t); };

typedef bool (*env_t)(unsigned, void*);
typedef void (*video_t)(const void*, unsigned, unsigned, size_t);
typedef void (*audio_t)(int16_t, int16_t);
typedef size_t (*audio_batch_t)(const int16_t*, size_t);
typedef void (*poll_t)(void);
typedef int16_t (*state_t)(unsigned, unsigned, unsigned, unsigned);

static void* handle = NULL;
static struct {
    void (*set_environment)(env_t); void (*set_video_refresh)(video_t);
    void (*set_audio_sample)(audio_t); void (*set_audio_sample_batch)(audio_batch_t);
    void (*set_input_poll)(poll_t); void (*set_input_state)(state_t);
    void (*init)(void); void (*deinit)(void);
    void (*get_system_av_info)(struct retro_system_av_info*);
    void (*set_controller_port_device)(unsigned, unsigned);
    void (*reset)(void); void (*run)(void);
    size_t (*serialize_size)(void); bool (*serialize)(void*, size_t);
    bool (*unserialize)(const void*, size_t);
    bool (*load_game)(const struct retro_game_info*); void (*unload_game)(void);
    void* (*get_memory_data)(unsigned); size_t (*get_memory_size)(unsigned);
    void (*cheat_reset)(void); void (*cheat_set)(unsigned, bool, const char*);
} R;

static volatile int buttons[16];
static volatile int analog_x = 0, analog_y = 0;
static char system_dir[1024] = "", save_dir[1024] = "", core_path[1024] = "", rom_path[2048] = "";
static char res_value[32] = "640x480";
static int profile = 0; // 0 equilibrado, 1 rendimiento, 2 compatibilidad
static int frameskip = 0; // presentaciones a saltar (0-2)
static int res_w = 640, res_h = 480;
static double sample_rate = 44100, fps_target = 60.0;
static struct retro_hw_render_callback hw;
static int hw_set = 0;

#define AUDIO_CAP (65536 * 2)
static int16_t audio_buf[AUDIO_CAP];
static volatile size_t audio_head = 0, audio_tail = 0;
static pthread_mutex_t audio_lock = PTHREAD_MUTEX_INITIALIZER;

static void core_log(unsigned level, const char* fmt, ...) {
    char buf[1024]; va_list ap; va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap); va_end(ap);
    __android_log_print(level >= 3 ? ANDROID_LOG_ERROR : ANDROID_LOG_INFO, "Mupen64Plus", "%s", buf);
}
static bool rumble_cb(unsigned port, unsigned effect, uint16_t strength) {
    (void)port; (void)effect; (void)strength; return false; // sin vibracion: no fingir soporte
}
static uintptr_t fb_cb(void);
static void* proc_cb(const char* sym) {
    void* p = (void*)eglGetProcAddress(sym);
    if (!p) { void* g = dlopen("libGLESv3.so", RTLD_NOW); if (g) p = dlsym(g, sym); }
    return p;
}

static bool env_cb(unsigned cmd, void* data) {
    switch (cmd & 0xffff) {
        case 3: *(bool*)data = true; return true;                    // CAN_DUPE
        case 8: case 11: case 16: case 18: case 35: case 53: case 54: case 55:
            return true;                                             // accept sets
        case 9: case 30: *(const char**)data = system_dir; return true;
        case 31: *(const char**)data = save_dir; return true;
        case 10: return *(unsigned*)data <= 2;                       // PIXEL_FORMAT
        case 14: {                                                   // SET_HW_RENDER
            struct retro_hw_render_callback* cb = data;
            hw = *cb;
            cb->get_current_framebuffer = fb_cb;
            cb->get_proc_address = proc_cb;
            hw_set = 1;
            LOGI("HW render type=%u v%u.%u depth=%d stencil=%d blo=%d",
                 hw.context_type, hw.version_major, hw.version_minor, hw.depth, hw.stencil, hw.bottom_left_origin);
            return true;
        }
        case 15: {                                                   // GET_VARIABLE
            struct retro_variable* var = data; var->value = NULL;
            const char* k = var->key;
            if (!strcmp(k, "mupen64plus-rdp-plugin")) var->value = "gliden64";
            else if (!strcmp(k, "mupen64plus-rsp-plugin")) var->value = "hle";
            else if (!strcmp(k, "mupen64plus-cpucore")) var->value = "dynamic_recompiler";
            else if (!strcmp(k, "mupen64plus-43screensize")) var->value = res_value;
            else if (!strcmp(k, "mupen64plus-aspect")) var->value = "4:3";
            else if (!strcmp(k, "mupen64plus-alt-map")) var->value = "True";
            else if (!strcmp(k, "mupen64plus-ThreadedRenderer")) var->value = "False";
            else if (!strcmp(k, "mupen64plus-pak1")) var->value = "memory";
            else if (!strcmp(k, "mupen64plus-astick-deadzone")) var->value = "0";
            else if (!strcmp(k, "mupen64plus-astick-sensitivity")) var->value = "100";
            else if (!strcmp(k, "mupen64plus-EnableNativeResFactor")) var->value = "0";
            else if (!strcmp(k, "mupen64plus-BilinearMode") || !strcmp(k, "mupen64plus-bilinearMode")) var->value = profile == 2 ? "3point" : "standard";
            else if (!strcmp(k, "mupen64plus-EnableFBEmulation")) var->value = profile == 1 ? "False" : "True";
            else if (!strcmp(k, "mupen64plus-EnableCopyColorToRDRAM")) var->value = profile == 1 ? "Off" : profile == 2 ? "Sync" : "Async";
            else if (!strcmp(k, "mupen64plus-EnableCopyDepthToRDRAM")) var->value = profile == 1 ? "Off" : "Software";
            else if (!strcmp(k, "mupen64plus-EnableHWLighting")) var->value = profile == 2 ? "True" : "False";
            else if (!strcmp(k, "mupen64plus-EnableLODEmulation")) var->value = profile == 1 ? "False" : "True";
            else if (!strcmp(k, "mupen64plus-EnableShadersStorage")) var->value = "True";
            else if (!strcmp(k, "mupen64plus-CacheText")) var->value = "False";
            else if (!strcmp(k, "mupen64plus-EnableTextureCache")) var->value = "True";
            return var->value != NULL;
        }
        case 17: *(bool*)data = false; return true;                  // VARIABLE_UPDATE
        case 23: ((struct retro_rumble_interface*)data)->set_rumble_state = rumble_cb; return true;
        case 27: ((struct retro_log_callback*)data)->log = core_log; return true;
        case 32: case 37: return true;                               // AV_INFO / GEOMETRY
        case 39: *(unsigned*)data = 0; return true;                  // LANGUAGE
        case 51: *(bool*)data = true; return true;                   // INPUT_BITMASKS (experimental)
        case 56: *(unsigned*)data = 4; return true;                  // PREFERRED_HW_RENDER: OPENGLES3=4? (ver nota)
        default: return false;
    }
}

static volatile unsigned frame_w = 640, frame_h = 480;
static volatile int frame_ready = 0;
static void video_cb(const void* data, unsigned w, unsigned h, size_t pitch) {
    (void)pitch;
    if (data && w && h) { frame_w = w; frame_h = h; frame_ready = 1; }
    else if (w && h) { frame_w = w; frame_h = h; }
}
static void audio_push(int16_t l, int16_t r) {
    pthread_mutex_lock(&audio_lock);
    size_t next = (audio_head + 2) % AUDIO_CAP;
    if (next != audio_tail) { audio_buf[audio_head] = l; audio_buf[audio_head + 1] = r; audio_head = next; }
    pthread_mutex_unlock(&audio_lock);
}
static void audio_cb(int16_t l, int16_t r) { audio_push(l, r); }
static size_t audio_batch_cb(const int16_t* data, size_t frames) {
    pthread_mutex_lock(&audio_lock);
    for (size_t i = 0; i < frames; i++) {
        size_t next = (audio_head + 2) % AUDIO_CAP;
        if (next == audio_tail) break;
        audio_buf[audio_head] = data[i * 2]; audio_buf[audio_head + 1] = data[i * 2 + 1];
        audio_head = next;
    }
    pthread_mutex_unlock(&audio_lock);
    return frames;
}
static void poll_cb(void) {}
static int16_t state_cb(unsigned port, unsigned device, unsigned index, unsigned id) {
    if (port != 0) return 0;
    unsigned base = device & 0xff;
    if (base == 1) { // JOYPAD
        if (id == 256) { int16_t m = 0; for (int i = 0; i < 16; i++) if (buttons[i]) m |= (int16_t)(1 << i); return m; }
        return (id < 16 && buttons[id]) ? 1 : 0;
    }
    if (base == 5 && index == 0) { // ANALOG left
        if (id == 0) return (int16_t)analog_x;
        if (id == 1) return (int16_t)analog_y;
    }
    return 0;
}

// ---------- EGL / presentacion ----------
static ANativeWindow* window = NULL;
static ANativeWindow* pending_window = NULL;
static volatile int window_change = 0;
static pthread_mutex_t window_lock = PTHREAD_MUTEX_INITIALIZER;
static EGLDisplay display = EGL_NO_DISPLAY;
static EGLContext context = EGL_NO_CONTEXT;
static EGLSurface surface = EGL_NO_SURFACE;
static EGLSurface pbuffer = EGL_NO_SURFACE;
static EGLConfig egl_cfg = NULL;
static EGLint egl_fmt = 0;
static GLuint fbo = 0, fbo_tex = 0, fbo_depth = 0;
static GLuint quad_prog = 0;
static GLint quad_tex_loc = -1;
static int win_w = 0, win_h = 0;

static uintptr_t fb_cb(void) { return (uintptr_t)fbo; }

static const char* VS =
    "#version 300 es\nlayout(location=0) in vec2 p; out vec2 uv;\n"
    "void main(){ uv = vec2(p.x*0.5+0.5, p.y*0.5+0.5); gl_Position = vec4(p,0.,1.); }";
static const char* FS =
    "#version 300 es\nprecision mediump float; in vec2 uv; out vec4 c;\n"
    "uniform sampler2D t; void main(){ c = texture(t, uv); }";

static GLuint make_shader(GLenum type, const char* src) {
    GLuint s = glCreateShader(type); glShaderSource(s, 1, &src, NULL); glCompileShader(s);
    GLint ok = 0; glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) { char log[512]; glGetShaderInfoLog(s, sizeof(log), NULL, log); LOGE("shader: %s", log); }
    return s;
}
static int egl_init(void) {
    display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(display, NULL, NULL)) return 0;
    EGLint cfg_attrs[] = { EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
        EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
        EGL_DEPTH_SIZE, 24, EGL_STENCIL_SIZE, 8, EGL_NONE };
    EGLConfig cfg; EGLint n = 0;
    if (!eglChooseConfig(display, cfg_attrs, &cfg, 1, &n) || !n) {
        cfg_attrs[13] = 16; cfg_attrs[15] = 0;
        if (!eglChooseConfig(display, cfg_attrs, &cfg, 1, &n) || !n) return 0;
    }
    egl_cfg = cfg;
    eglGetConfigAttrib(display, cfg, EGL_NATIVE_VISUAL_ID, &egl_fmt);
    ANativeWindow_setBuffersGeometry(window, 0, 0, egl_fmt);
    EGLint ctx_attrs[] = { EGL_CONTEXT_MAJOR_VERSION, 3, EGL_NONE };
    context = eglCreateContext(display, cfg, EGL_NO_CONTEXT, ctx_attrs);
    if (context == EGL_NO_CONTEXT) return 0;
    surface = eglCreateWindowSurface(display, cfg, window, NULL);
    if (surface == EGL_NO_SURFACE) return 0;
    if (!eglMakeCurrent(display, surface, surface, context)) return 0;
    eglSwapInterval(display, 0); // el ritmo lo marca nuestro reloj, no el vsync
    {   // superficie minima para seguir dibujando en el FBO sin ventana (inicio/recientes)
        EGLint pb_attrs[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
        pbuffer = eglCreatePbufferSurface(display, cfg, pb_attrs);
    }
    eglQuerySurface(display, surface, EGL_WIDTH, &win_w);
    eglQuerySurface(display, surface, EGL_HEIGHT, &win_h);
    LOGI("EGL %dx%d GL %s", win_w, win_h, glGetString(GL_VERSION));
    // FBO del nucleo
    glGenTextures(1, &fbo_tex);
    glBindTexture(GL_TEXTURE_2D, fbo_tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, res_w, res_h, 0, GL_RGBA, GL_UNSIGNED_BYTE, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenRenderbuffers(1, &fbo_depth);
    glBindRenderbuffer(GL_RENDERBUFFER, fbo_depth);
    glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, res_w, res_h);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, fbo_tex, 0);
    glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, fbo_depth);
    GLenum st = glCheckFramebufferStatus(GL_FRAMEBUFFER);
    if (st != GL_FRAMEBUFFER_COMPLETE) LOGE("FBO incompleto %x", st);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    GLuint vs = make_shader(GL_VERTEX_SHADER, VS), fs = make_shader(GL_FRAGMENT_SHADER, FS);
    quad_prog = glCreateProgram(); glAttachShader(quad_prog, vs); glAttachShader(quad_prog, fs);
    glLinkProgram(quad_prog);
    quad_tex_loc = glGetUniformLocation(quad_prog, "t");
    glDeleteShader(vs); glDeleteShader(fs);
    return 1;
}
static void present(void) {
    if (!window || surface == EGL_NO_SURFACE) return;
    eglQuerySurface(display, surface, EGL_WIDTH, &win_w);
    eglQuerySurface(display, surface, EGL_HEIGHT, &win_h);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, win_w, win_h);
    glClearColor(0.05f, 0.02f, 0.01f, 1.f); glClear(GL_COLOR_BUFFER_BIT);
    // 4:3 centrado
    int vw = win_w, vh = win_w * 3 / 4;
    if (vh > win_h) { vh = win_h; vw = win_h * 4 / 3; }
    glViewport((win_w - vw) / 2, (win_h - vh) / 2, vw, vh);
    glDisable(GL_DEPTH_TEST); glDisable(GL_BLEND); glDisable(GL_SCISSOR_TEST);
    glUseProgram(quad_prog);
    glActiveTexture(GL_TEXTURE0); glBindTexture(GL_TEXTURE_2D, fbo_tex);
    glUniform1i(quad_tex_loc, 0);
    static const float quad[] = { -1,-1, 1,-1, -1,1, 1,1 };
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, quad);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray(0);
    if (!eglSwapBuffers(display, surface)) {
        // Ventana muerta (la destruyo Android): pasar al pbuffer hasta que llegue otra.
        LOGE("eglSwapBuffers fallo %x, desacoplando ventana", eglGetError());
        eglDestroySurface(display, surface); surface = EGL_NO_SURFACE;
        if (pbuffer != EGL_NO_SURFACE) eglMakeCurrent(display, pbuffer, pbuffer, context);
    }
}
// Acopla/desacopla la ventana en el hilo del emulador (dueno del contexto EGL).
static void process_window_change(void) {
    if (!window_change) return;
    pthread_mutex_lock(&window_lock);
    ANativeWindow* next = pending_window; pending_window = NULL; window_change = 0;
    pthread_mutex_unlock(&window_lock);
    if (surface != EGL_NO_SURFACE) { eglDestroySurface(display, surface); surface = EGL_NO_SURFACE; }
    if (window) { ANativeWindow_release(window); window = NULL; }
    window = next;
    if (window) {
        ANativeWindow_setBuffersGeometry(window, 0, 0, egl_fmt);
        surface = eglCreateWindowSurface(display, egl_cfg, window, NULL);
        if (surface != EGL_NO_SURFACE && eglMakeCurrent(display, surface, surface, context)) {
            eglSwapInterval(display, 0);
            eglQuerySurface(display, surface, EGL_WIDTH, &win_w);
            eglQuerySurface(display, surface, EGL_HEIGHT, &win_h);
            return;
        }
        LOGE("no se pudo crear la superficie EGL %x", eglGetError());
        if (surface != EGL_NO_SURFACE) { eglDestroySurface(display, surface); surface = EGL_NO_SURFACE; }
    }
    if (pbuffer != EGL_NO_SURFACE) eglMakeCurrent(display, pbuffer, pbuffer, context);
}
static void egl_shutdown(void) {
    if (display != EGL_NO_DISPLAY) {
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
        if (pbuffer != EGL_NO_SURFACE) eglDestroySurface(display, pbuffer);
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);
        eglTerminate(display);
    }
    display = EGL_NO_DISPLAY; context = EGL_NO_CONTEXT; surface = EGL_NO_SURFACE;
    pbuffer = EGL_NO_SURFACE; egl_cfg = NULL;
    fbo = fbo_tex = fbo_depth = quad_prog = 0; quad_tex_loc = -1;
}

// ---------- hilo emulador ----------
static pthread_t emu_thread;
static volatile int emu_running = 0, emu_paused = 0, emu_loaded = 0, emu_failed = 0;
static volatile int cmd_reset = 0;
static pthread_mutex_t state_lock = PTHREAD_MUTEX_INITIALIZER;
static uint8_t* pending_state = NULL; static size_t pending_state_size = 0;
static volatile int pending_done = 1, pending_result = 0;
static uint8_t* captured_state = NULL; static size_t captured_state_size = 0;
static volatile int capture_request = 0;
static char* pending_cheats = NULL; // lineas validadas en Java, una por truco
static int32_t* captured_pixels = NULL; static int captured_w = 0, captured_h = 0;
static volatile int pixel_request = 0;

#define SYM(name) do { R.name = dlsym(handle, "retro_" #name); if (!R.name) { LOGE("sin simbolo %s", #name); return NULL; } } while (0)

static void* emu_main(void* arg) {
    (void)arg;
    if (!egl_init()) { emu_failed = 1; return NULL; }
    handle = dlopen(core_path, RTLD_NOW | RTLD_LOCAL);
    if (!handle) { LOGE("dlopen: %s", dlerror()); emu_failed = 1; egl_shutdown(); return NULL; }
    memset(&R, 0, sizeof(R));
    SYM(set_environment); SYM(set_video_refresh); SYM(set_audio_sample);
    SYM(set_audio_sample_batch); SYM(set_input_poll); SYM(set_input_state);
    SYM(init); SYM(deinit); SYM(get_system_av_info); SYM(set_controller_port_device);
    SYM(reset); SYM(run); SYM(serialize_size); SYM(serialize); SYM(unserialize);
    SYM(load_game); SYM(unload_game); SYM(get_memory_data); SYM(get_memory_size);
    R.cheat_reset = dlsym(handle, "retro_cheat_reset");
    R.cheat_set = dlsym(handle, "retro_cheat_set");
    R.set_environment(env_cb); R.set_video_refresh(video_cb);
    R.set_audio_sample(audio_cb); R.set_audio_sample_batch(audio_batch_cb);
    R.set_input_poll(poll_cb); R.set_input_state(state_cb);
    R.init();
    // ROM completa en memoria (need_fullpath=false) + ruta
    FILE* f = fopen(rom_path, "rb");
    if (!f) { emu_failed = 1; R.deinit(); dlclose(handle); handle = NULL; egl_shutdown(); return NULL; }
    fseek(f, 0, SEEK_END); long len = ftell(f); fseek(f, 0, SEEK_SET);
    if (len <= 0 || len > 128L * 1024 * 1024) { fclose(f); emu_failed = 1; R.deinit(); dlclose(handle); handle = NULL; egl_shutdown(); return NULL; }
    uint8_t* rom = malloc((size_t)len);
    if (!rom || fread(rom, 1, len, f) != (size_t)len) { fclose(f); free(rom); emu_failed = 1; R.deinit(); dlclose(handle); handle = NULL; egl_shutdown(); return NULL; }
    fclose(f);
    struct retro_game_info info = { rom_path, rom, (size_t)len, NULL };
    bool ok = R.load_game(&info);
    free(rom);
    if (!ok) { LOGE("load_game fallo"); emu_failed = 1; R.deinit(); dlclose(handle); handle = NULL; egl_shutdown(); return NULL; }
    R.set_controller_port_device(0, 1);
    struct retro_system_av_info av; memset(&av, 0, sizeof(av));
    R.get_system_av_info(&av);
    if (av.timing.sample_rate > 8000) sample_rate = av.timing.sample_rate;
    if (av.timing.fps > 10) fps_target = av.timing.fps;
    LOGI("cargado fps=%.2f sr=%.0f geom=%ux%u max=%ux%u", av.timing.fps, av.timing.sample_rate,
         av.geometry.base_width, av.geometry.base_height, av.geometry.max_width, av.geometry.max_height);
    if (hw_set && hw.context_reset) hw.context_reset();
    emu_loaded = 1;
    struct timespec next; clock_gettime(CLOCK_MONOTONIC, &next);
    while (emu_running) {
        process_window_change();
        // Guardar/cargar estado funciona tambien en pausa (menu abierto).
        pthread_mutex_lock(&state_lock);
        if (pending_state) {
            pending_result = R.unserialize(pending_state, pending_state_size) ? 1 : 0;
            free(pending_state); pending_state = NULL; pending_done = 1;
        }
        if (capture_request) {
            capture_request = 0;
            size_t sz = R.serialize_size();
            free(captured_state); captured_state = NULL; captured_state_size = 0;
            if (sz && sz <= 64u * 1024 * 1024) {
                captured_state = malloc(sz);
                if (captured_state && R.serialize(captured_state, sz)) captured_state_size = sz;
                else { free(captured_state); captured_state = NULL; }
            }
        }
        pthread_mutex_unlock(&state_lock);
        // Trucos GameShark: solo en el hilo del nucleo, codigos ya validados.
        pthread_mutex_lock(&state_lock);
        char* cheats = pending_cheats; pending_cheats = NULL;
        pthread_mutex_unlock(&state_lock);
        if (cheats) {
            if (R.cheat_reset && R.cheat_set) {
                R.cheat_reset();
                unsigned idx = 0; char* save = NULL;
                for (char* line = strtok_r(cheats, "\n", &save); line && idx < 20;
                     line = strtok_r(NULL, "\n", &save))
                    if (line[0]) R.cheat_set(idx++, true, line);
                LOGI("trucos aplicados: %u", idx);
            }
            free(cheats);
        }
        // Captura del FBO (tambien en pausa: queda el ultimo fotograma).
        if (pixel_request) {
            pixel_request = 0;
            int w = res_w, h = res_h;
            uint8_t* raw = malloc((size_t)w * h * 4);
            int32_t* px = malloc((size_t)w * h * 4);
            if (raw && px) {
                glBindFramebuffer(GL_FRAMEBUFFER, fbo);
                glPixelStorei(GL_PACK_ALIGNMENT, 1);
                glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, raw);
                for (int y = 0; y < h; y++) {
                    const uint8_t* src = raw + (size_t)(h - 1 - y) * w * 4;
                    for (int x = 0; x < w; x++)
                        px[y * w + x] = (int32_t)(0xFF000000u | (src[x*4] << 16) | (src[x*4+1] << 8) | src[x*4+2]);
                }
                pthread_mutex_lock(&state_lock);
                free(captured_pixels); captured_pixels = px; captured_w = w; captured_h = h;
                pthread_mutex_unlock(&state_lock);
            } else free(px);
            free(raw);
        }
        if (emu_paused) { usleep(30000); clock_gettime(CLOCK_MONOTONIC, &next); continue; }
        if (cmd_reset) { cmd_reset = 0; R.reset(); }
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        R.run();
        // Frameskip: se salta la presentacion en pantalla de 1-2 de cada
        // (frameskip+1) fotogramas; la emulacion y el audio siguen completos.
        static int frame_count = 0;
        if (frameskip <= 0 || (frame_count++ % (frameskip + 1)) == 0) present();
        // ritmo ~60fps (o el del juego)
        long frame_ns = (long)(1e9 / fps_target);
        next.tv_nsec += frame_ns;
        while (next.tv_nsec >= 1000000000L) { next.tv_nsec -= 1000000000L; next.tv_sec++; }
        struct timespec now; clock_gettime(CLOCK_MONOTONIC, &now);
        long diff = (next.tv_sec - now.tv_sec) * 1000000000L + (next.tv_nsec - now.tv_nsec);
        if (diff > 0) { struct timespec sl = { diff / 1000000000L, diff % 1000000000L }; nanosleep(&sl, NULL); }
        else if (diff < -frame_ns) next = now; // tiron: no recuperar con rafaga rapida
    }
    if (hw_set && hw.context_destroy) hw.context_destroy();
    R.unload_game(); R.deinit(); dlclose(handle); handle = NULL;
    emu_loaded = 0;
    egl_shutdown();
    return NULL;
}

// ---------- JNI ----------
JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangen64_Native_start(
        JNIEnv* env, jclass cls, jobject surf, jstring core, jstring rom, jstring sys, jstring save, jint w, jint h, jint prof, jint fskip) {
    (void)cls;
    if (emu_running) return JNI_FALSE;
    const char* c = (*env)->GetStringUTFChars(env, core, NULL);
    const char* r = (*env)->GetStringUTFChars(env, rom, NULL);
    const char* s = (*env)->GetStringUTFChars(env, sys, NULL);
    const char* v = (*env)->GetStringUTFChars(env, save, NULL);
    snprintf(core_path, sizeof(core_path), "%s", c ? c : "");
    snprintf(rom_path, sizeof(rom_path), "%s", r ? r : "");
    snprintf(system_dir, sizeof(system_dir), "%s", s ? s : "");
    snprintf(save_dir, sizeof(save_dir), "%s", v ? v : "");
    (*env)->ReleaseStringUTFChars(env, core, c); (*env)->ReleaseStringUTFChars(env, rom, r);
    (*env)->ReleaseStringUTFChars(env, sys, s); (*env)->ReleaseStringUTFChars(env, save, v);
    res_w = w; res_h = h; snprintf(res_value, sizeof(res_value), "%dx%d", w, h);
    profile = prof < 0 ? 0 : prof > 2 ? 2 : prof;
    frameskip = fskip < 0 ? 0 : fskip > 2 ? 2 : fskip;
    window = ANativeWindow_fromSurface(env, surf);
    if (!window) return JNI_FALSE;
    memset((void*)buttons, 0, sizeof(buttons)); analog_x = analog_y = 0;
    sample_rate = 44100; fps_target = 60.0; cmd_reset = 0; capture_request = 0;
    pthread_mutex_lock(&audio_lock); audio_head = audio_tail = 0; pthread_mutex_unlock(&audio_lock);
    pthread_mutex_lock(&state_lock);
    free(pending_state); pending_state = NULL; pending_done = 1; pending_result = 0;
    free(captured_state); captured_state = NULL; captured_state_size = 0;
    free(pending_cheats); pending_cheats = NULL;
    free(captured_pixels); captured_pixels = NULL; captured_w = captured_h = 0; pixel_request = 0;
    pthread_mutex_unlock(&state_lock);
    pthread_mutex_lock(&window_lock);
    if (pending_window) { ANativeWindow_release(pending_window); pending_window = NULL; }
    window_change = 0;
    pthread_mutex_unlock(&window_lock);
    emu_failed = 0; emu_loaded = 0; emu_paused = 0; emu_running = 1; hw_set = 0;
    pthread_create(&emu_thread, NULL, emu_main, NULL);
    return JNI_TRUE;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_stop(JNIEnv* env, jclass cls) {
    (void)env; (void)cls;
    if (!emu_running) return;
    emu_running = 0; emu_paused = 0;
    pthread_join(emu_thread, NULL);
    if (window) { ANativeWindow_release(window); window = NULL; }
    pthread_mutex_lock(&window_lock);
    if (pending_window) { ANativeWindow_release(pending_window); pending_window = NULL; }
    window_change = 0;
    pthread_mutex_unlock(&window_lock);
    pthread_mutex_lock(&state_lock);
    free(pending_state); pending_state = NULL; pending_done = 1;
    free(captured_state); captured_state = NULL; captured_state_size = 0;
    free(pending_cheats); pending_cheats = NULL;
    free(captured_pixels); captured_pixels = NULL; captured_w = captured_h = 0; pixel_request = 0;
    capture_request = 0; cmd_reset = 0;
    pthread_mutex_unlock(&state_lock);
    memset((void*)buttons, 0, sizeof(buttons)); analog_x = analog_y = 0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_attachSurface(JNIEnv* env, jclass cls, jobject surf) {
    (void)cls;
    ANativeWindow* w = ANativeWindow_fromSurface(env, surf);
    if (!w) return;
    pthread_mutex_lock(&window_lock);
    if (pending_window) ANativeWindow_release(pending_window);
    pending_window = w; window_change = 1;
    pthread_mutex_unlock(&window_lock);
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_detachSurface(JNIEnv* env, jclass cls) {
    (void)env; (void)cls;
    pthread_mutex_lock(&window_lock);
    if (pending_window) { ANativeWindow_release(pending_window); pending_window = NULL; }
    window_change = 1;
    pthread_mutex_unlock(&window_lock);
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_clearInput(JNIEnv* env, jclass cls) {
    (void)env; (void)cls;
    memset((void*)buttons, 0, sizeof(buttons)); analog_x = analog_y = 0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_setPaused(JNIEnv* env, jclass cls, jboolean p) {
    (void)env; (void)cls; emu_paused = p ? 1 : 0;
}
JNIEXPORT jint JNICALL Java_com_zakponeck_orangen64_Native_status(JNIEnv* env, jclass cls) {
    (void)env; (void)cls;
    if (emu_failed) return -1;
    return emu_loaded ? 1 : 0;
}
JNIEXPORT jint JNICALL Java_com_zakponeck_orangen64_Native_sampleRate(JNIEnv* env, jclass cls) {
    (void)env; (void)cls; return (jint)sample_rate;
}
JNIEXPORT jint JNICALL Java_com_zakponeck_orangen64_Native_drainAudio(JNIEnv* env, jclass cls, jshortArray out) {
    (void)cls;
    jsize cap = (*env)->GetArrayLength(env, out) & ~1;
    int16_t tmp[8192]; int n = 0;
    pthread_mutex_lock(&audio_lock);
    while (audio_tail != audio_head && n < cap && n < 8192) {
        tmp[n++] = audio_buf[audio_tail];
        audio_tail = (audio_tail + 1) % AUDIO_CAP;
    }
    pthread_mutex_unlock(&audio_lock);
    if (n) (*env)->SetShortArrayRegion(env, out, 0, n, tmp);
    return n;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_setButton(JNIEnv* env, jclass cls, jint id, jboolean p) {
    (void)env; (void)cls; if (id >= 0 && id < 16) buttons[id] = p ? 1 : 0;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_setAnalog(JNIEnv* env, jclass cls, jint x, jint y) {
    (void)env; (void)cls;
    analog_x = x > 32767 ? 32767 : x < -32768 ? -32768 : x;
    analog_y = y > 32767 ? 32767 : y < -32768 ? -32768 : y;
}
JNIEXPORT void JNICALL Java_com_zakponeck_orangen64_Native_reset(JNIEnv* env, jclass cls) {
    (void)env; (void)cls; cmd_reset = 1;
}
JNIEXPORT jbyteArray JNICALL Java_com_zakponeck_orangen64_Native_serialize(JNIEnv* env, jclass cls) {
    (void)cls; if (!emu_loaded) return NULL;
    pthread_mutex_lock(&state_lock);
    free(captured_state); captured_state = NULL; captured_state_size = 0;
    capture_request = 1;
    pthread_mutex_unlock(&state_lock);
    int done = 0;
    for (int i = 0; i < 300 && emu_running; i++) {
        usleep(10000);
        pthread_mutex_lock(&state_lock);
        done = !capture_request;
        pthread_mutex_unlock(&state_lock);
        if (done) break;
    }
    if (!done) {
        pthread_mutex_lock(&state_lock); capture_request = 0; pthread_mutex_unlock(&state_lock);
        return NULL;
    }
    pthread_mutex_lock(&state_lock);
    jbyteArray out = NULL;
    if (captured_state && captured_state_size) {
        out = (*env)->NewByteArray(env, (jsize)captured_state_size);
        (*env)->SetByteArrayRegion(env, out, 0, (jsize)captured_state_size, (jbyte*)captured_state);
    }
    pthread_mutex_unlock(&state_lock);
    return out;
}
JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangen64_Native_unserialize(JNIEnv* env, jclass cls, jbyteArray data) {
    (void)cls; if (!emu_loaded || !data) return JNI_FALSE;
    jsize size = (*env)->GetArrayLength(env, data);
    if (size <= 0 || size > 64 * 1024 * 1024) return JNI_FALSE;
    uint8_t* buf = malloc(size); if (!buf) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte*)buf);
    pthread_mutex_lock(&state_lock);
    free(pending_state); pending_state = buf; pending_state_size = size;
    pending_done = 0; pending_result = 0;
    pthread_mutex_unlock(&state_lock);
    for (int i = 0; i < 300 && emu_running; i++) {
        usleep(10000);
        if (pending_done) return pending_result ? JNI_TRUE : JNI_FALSE;
    }
    pthread_mutex_lock(&state_lock);
    if (pending_state == buf) { free(pending_state); pending_state = NULL; }
    pending_done = 1;
    pthread_mutex_unlock(&state_lock);
    return JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_zakponeck_orangen64_Native_applyCheats(
        JNIEnv* env, jclass cls, jstring codes) {
    (void)cls; if (!emu_loaded || !codes) return JNI_FALSE;
    const char* c = (*env)->GetStringUTFChars(env, codes, NULL);
    if (!c) return JNI_FALSE;
    size_t len = strlen(c);
    if (len > 8192) { (*env)->ReleaseStringUTFChars(env, codes, c); return JNI_FALSE; }
    char* copy = malloc(len + 1);
    if (copy) memcpy(copy, c, len + 1);
    (*env)->ReleaseStringUTFChars(env, codes, c);
    if (!copy) return JNI_FALSE;
    pthread_mutex_lock(&state_lock);
    free(pending_cheats); pending_cheats = copy;
    pthread_mutex_unlock(&state_lock);
    return JNI_TRUE;
}
// Devuelve [ancho, alto, pixeles ARGB...] del ultimo fotograma, o NULL.
JNIEXPORT jintArray JNICALL Java_com_zakponeck_orangen64_Native_capturePixels(JNIEnv* env, jclass cls) {
    (void)cls; if (!emu_loaded) return NULL;
    pthread_mutex_lock(&state_lock);
    free(captured_pixels); captured_pixels = NULL; captured_w = captured_h = 0;
    pixel_request = 1;
    pthread_mutex_unlock(&state_lock);
    for (int i = 0; i < 200 && emu_running; i++) {
        usleep(10000);
        pthread_mutex_lock(&state_lock);
        int done = captured_pixels != NULL;
        pthread_mutex_unlock(&state_lock);
        if (done) break;
        if (i == 199) { pixel_request = 0; return NULL; }
    }
    pthread_mutex_lock(&state_lock);
    jintArray out = NULL;
    if (captured_pixels && captured_w > 0 && captured_h > 0) {
        jsize total = 2 + (jsize)captured_w * captured_h;
        out = (*env)->NewIntArray(env, total);
        if (out) {
            jint dims[2] = { captured_w, captured_h };
            (*env)->SetIntArrayRegion(env, out, 0, 2, dims);
            (*env)->SetIntArrayRegion(env, out, 2, total - 2, captured_pixels);
        }
    }
    pthread_mutex_unlock(&state_lock);
    return out;
}
