// libpukeyds.so: draws live pieces of the game's picture on the second screen.
// GPL-3.0, same as the rest of PukeyDS.
//
// libgamenative_drm.so looks up the ASurfaceTransaction calls it shows frames with through dlsym.
// hook() points that one import at find_symbol() below, so each frame handed to the top screen is
// also kept here and drawn to the bottom one. The top screen's path is left as it was.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <elf.h>
#include <jni.h>
#include <link.h>
#include <poll.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdint.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "PukeyDS", __VA_ARGS__)
#define MAX_PIECES 16
// source x y w h, target x y w h (all 0..1), soft edge (0..0.5 of the height),
// kind: 0 picture, 1 main button, 2 small button, 3 the same for a greyed label (source is the label in the game's own button)
#define PIECE 10
#define PROBE_W 640  // exactly half the game's picture, so every thin line is seen
#define PROBE_H 360
#define SMALL_W 160
#define SMALL_H 90
#define CACHE 6

typedef struct ASurfaceControl ASurfaceControl;
typedef struct ASurfaceTransaction ASurfaceTransaction;

static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t wake = PTHREAD_COND_INITIALIZER;
static ASurfaceControl *game_layer, *pointer_layer;
static AHardwareBuffer *frame;  // newest frame, one reference held
static int frame_fence = -1;
static ANativeWindow *window;
static unsigned window_id, frame_id, layout_id;
static float pieces[MAX_PIECES * PIECE];
static int piece_count;
static unsigned char probe[PROBE_W * PROBE_H * 4];
static bool probe_ready, thread_started;

static ASurfaceControl *(*real_create)(ANativeWindow *, const char *);
static void (*real_set_visibility)(ASurfaceTransaction *, ASurfaceControl *, int8_t);
static void (*real_set_buffer)(ASurfaceTransaction *, ASurfaceControl *, AHardwareBuffer *, int);

static ASurfaceControl *my_create(ANativeWindow *parent, const char *name) {
    ASurfaceControl *sc = real_create(parent, name);
    if (name && !strcmp(name, "gndrm-scanout")) {
        pthread_mutex_lock(&lock);
        game_layer = sc;
        pthread_mutex_unlock(&lock);
    } else if (name && strstr(name, "cursor")) {
        pthread_mutex_lock(&lock);
        pointer_layer = sc;
        pthread_mutex_unlock(&lock);
    }
    return sc;
}

// With a bottom screen to touch, the mouse pointer is only in the way: the game moves it along with the controller.
static void my_set_visibility(ASurfaceTransaction *tx, ASurfaceControl *sc, int8_t visible) {
    pthread_mutex_lock(&lock);
    if (sc == pointer_layer && window) visible = 0;
    pthread_mutex_unlock(&lock);
    real_set_visibility(tx, sc, visible);
}

static void my_set_buffer(ASurfaceTransaction *tx, ASurfaceControl *sc, AHardwareBuffer *ahb, int fence) {
    pthread_mutex_lock(&lock);
    if (ahb && sc == game_layer) {
        AHardwareBuffer_acquire(ahb);
        if (frame) AHardwareBuffer_release(frame);
        if (frame_fence >= 0) close(frame_fence);
        frame = ahb;
        frame_fence = fence >= 0 ? dup(fence) : -1;
        frame_id++;
        if (window) pthread_cond_signal(&wake);
    }
    bool hide = sc == pointer_layer && window;
    pthread_mutex_unlock(&lock);
    real_set_buffer(tx, sc, ahb, fence);
    if (hide && real_set_visibility) real_set_visibility(tx, sc, 0);
}

static void *find_symbol(void *handle, const char *name) {
    void *real = dlsym(handle, name);
    if (!real || !name) return real;
    if (!strcmp(name, "ASurfaceControl_createFromWindow")) {
        real_create = real;
        return my_create;
    }
    if (!strcmp(name, "ASurfaceTransaction_setBuffer")) {
        real_set_buffer = real;
        return my_set_buffer;
    }
    if (!strcmp(name, "ASurfaceTransaction_setVisibility")) {
        real_set_visibility = real;
        return my_set_visibility;
    }
    return real;
}

static int hook_library(struct dl_phdr_info *info, size_t size, void *out) {
    if (!info->dlpi_name || !strstr(info->dlpi_name, "libgamenative_drm.so")) return 0;
    const ElfW(Dyn) *dyn = NULL;
    for (int i = 0; i < info->dlpi_phnum; i++)
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC)
            dyn = (const void *)(info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
    if (!dyn) return 1;
    const ElfW(Sym) *sym = NULL;
    const char *str = NULL;
    const ElfW(Rela) *rel[2] = {0};
    size_t len[2] = {0};
    for (; dyn->d_tag != DT_NULL; dyn++) {
        uintptr_t p = info->dlpi_addr + dyn->d_un.d_ptr;
        switch (dyn->d_tag) {
            case DT_SYMTAB: sym = (const void *)p; break;
            case DT_STRTAB: str = (const void *)p; break;
            case DT_JMPREL: rel[0] = (const void *)p; break;
            case DT_PLTRELSZ: len[0] = dyn->d_un.d_val; break;
            case DT_RELA: rel[1] = (const void *)p; break;
            case DT_RELASZ: len[1] = dyn->d_un.d_val; break;
        }
    }
    if (!sym || !str) return 1;
    size_t page = sysconf(_SC_PAGESIZE);
    for (int t = 0; t < 2; t++) {
        for (size_t i = 0; rel[t] && i < len[t] / sizeof(ElfW(Rela)); i++) {
            unsigned type = ELF64_R_TYPE(rel[t][i].r_info);
            if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT) continue;
            if (strcmp(str + sym[ELF64_R_SYM(rel[t][i].r_info)].st_name, "dlsym")) continue;
            void **slot = (void **)(info->dlpi_addr + rel[t][i].r_offset);
            void *start = (void *)((uintptr_t)slot & ~(page - 1));
            if (mprotect(start, page, PROT_READ | PROT_WRITE)) continue;
            *slot = find_symbol;
            mprotect(start, page, PROT_READ);
            ++*(int *)out;
        }
    }
    return 1;
}

// ------------------------------------------------------------------ drawing

static const char *VS =
    "#version 300 es\n"
    "uniform vec4 src,dst; out vec2 uv,at;\n"
    "void main(){ vec2 c=vec2(gl_VertexID&1,gl_VertexID>>1); at=c; uv=src.xy+c*src.zw;\n"
    " vec2 p=dst.xy+c*dst.zw; gl_Position=vec4(p.x*2.-1.,1.-p.y*2.,0,1); }\n";
static const char *FS =
    "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n"
    "precision highp float; uniform samplerExternalOES t; uniform vec4 soft; in vec2 uv,at; out vec4 o;\n"
    "void main(){ vec4 e=smoothstep(vec4(-1e-4),soft,vec4(at,1.-at)); float a=e.x*e.y*e.z*e.w;\n"
    " o=vec4(texture(t,uv).rgb*a,a); }\n";
// Background: the same picture, blurred and darkened. Made once at 64x36, then stretched over the screen.
static const char *BG =
    "#version 300 es\nprecision highp float; uniform sampler2D t; in vec2 uv; out vec4 o;\n"
    "void main(){ vec3 s=vec3(0); for(int y=-2;y<=2;y++) for(int x=-2;x<=2;x++) s+=texture(t,uv+vec2(x,y)*vec2(.025,.044)).rgb;\n"
    " o=vec4(s/25.*.32,1); }\n";
static const char *COPY =
    "#version 300 es\nprecision highp float; uniform sampler2D t; in vec2 uv; out vec4 o;\n"
    "void main(){ o=texture(t,uv); }\n";

// A button of our own with the game's label on it, so it is right in every language. The label is
// enlarged smoothly and then cut at a threshold, which keeps its edges sharp.
static const char *BTN =
    "#version 300 es\n#extension GL_OES_EGL_image_external_essl3 : require\n"
    "precision highp float; uniform samplerExternalOES t; uniform vec4 from,box; in vec2 at; out vec4 o;\n"
    "uniform float small;\n"
    "const vec2 S=vec2(1280.,720.);\n"
    "vec3 cubic(vec2 p){ p=p*S-.5; vec2 f=fract(p),i=p-f; vec2 a=(1.-f)*(1.-f)*(1.-f)/6.,b=(4.-6.*f*f+3.*f*f*f)/6.,"
    " d=f*f*f/6.,c=1.-a-b-d; vec2 g0=a+b,g1=c+d,h0=(i-.5+b/g0)/S,h1=(i+1.5+d/g1)/S;\n"
    " return g0.y*(g0.x*texture(t,h0).rgb+g1.x*texture(t,vec2(h1.x,h0.y)).rgb)"
    "+g1.y*(g0.x*texture(t,vec2(h0.x,h1.y)).rgb+g1.x*texture(t,h1).rgb); }\n"
    "float rnd(float n){ return fract(sin(n*91.7+from.y*57.)*437.5); }\n"
    "float tear(float y,float k){ float n=y*8.; return mix(rnd(floor(n)+k),rnd(floor(n)+1.+k),fract(n)); }\n"
    "void main(){ float h=box.w, px=1./box.w; vec2 p=vec2(at.x*box.z/box.w,at.y); float w=box.z/box.w;\n"
    " float l=.10*(1.-p.y)+.13*tear(p.y,0.), r=w-.10*p.y-.13*tear(p.y,40.);\n"
    " float d=min(min(p.x-l,r-p.x),min(p.y,1.-p.y)-.015); float a=smoothstep(0.,1.5*px,d);\n"
    " vec3 flat_=texture(t,from.xy+from.zw*vec2(.03,.5)).rgb; bool on=flat_.r>.55&&flat_.g<.45;\n"
    " vec2 lab=vec2(from.z*S.x/(from.w*S.y),1.)*.74; lab*=min(1.,(w-.7)/lab.x); vec2 q=(p-.5*vec2(w,1.))/lab+.5;\n"
    " vec3 c=cubic(from.xy+q*from.zw); bool in_=all(greaterThan(q,vec2(0)))&&all(lessThan(q,vec2(1)));\n"
    " vec3 bg=on?vec3(.878,.118,.329):vec3(.047,.031,.055), ink; float m;\n"
    " if(small>1.5){ float hi=max(c.r,max(c.g,c.b)),lo=min(c.r,min(c.g,c.b));" // dark on pink, or grey over a candle
    "  m=on?1.-smoothstep(.35,.60,c.r):smoothstep(0.,1.,(.10-hi+lo)/.05)*smoothstep(.2,.26,hi)*(1.-smoothstep(.42,.48,hi));"
    "  ink=on?vec3(1):vec3(.60,.55,.60); }\n"
    " else if(on){ m=smoothstep(.36,.50,c.g); ink=vec3(1); }\n"
    " else if(small>.5){ m=smoothstep(.46,.60,min(c.r,min(c.g,c.b))); ink=vec3(.973,.945,.925); }\n"
    " else { m=smoothstep(.20,.34,c.r); ink=mix(vec3(.35,.10,.18),vec3(1.,.27,.45),smoothstep(.3,.6,c.r)); }\n"
    " if(!in_||q.y<.1) m=0.;\n"
    " vec3 line=small>.5?vec3(.50,.89,.66):vec3(.878,.118,.329); float edge=on?0.:1.-smoothstep(.022,.022+1.5*px,d);\n"
    " o=vec4(mix(mix(bg,line,edge),ink,m)*a,a); }\n";

static GLuint shader(GLenum type, const char *text) {
    GLuint s = glCreateShader(type);
    GLint ok;
    glShaderSource(s, 1, &text, NULL);
    glCompileShader(s);
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[400] = "";
        glGetShaderInfoLog(s, sizeof log, NULL, log);
        LOG("shader: %s", log);
    }
    return s;
}

static GLuint program(const char *fs) {
    GLuint p = glCreateProgram();
    glAttachShader(p, shader(GL_VERTEX_SHADER, VS));
    glAttachShader(p, shader(GL_FRAGMENT_SHADER, fs));
    glLinkProgram(p);
    return p;
}

static struct { AHardwareBuffer *ahb; GLuint tex; unsigned used; } cache[CACHE];

static GLuint texture_for(EGLDisplay dpy, AHardwareBuffer *ahb, unsigned now) {
    static PFNEGLCREATEIMAGEKHRPROC create;
    static PFNEGLDESTROYIMAGEKHRPROC destroy;
    static PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC client;
    static PFNGLEGLIMAGETARGETTEXTURE2DOESPROC target;
    if (!create) {
        create = (void *)eglGetProcAddress("eglCreateImageKHR");
        destroy = (void *)eglGetProcAddress("eglDestroyImageKHR");
        client = (void *)eglGetProcAddress("eglGetNativeClientBufferANDROID");
        target = (void *)eglGetProcAddress("glEGLImageTargetTexture2DOES");
    }
    int old = 0;
    for (int i = 0; i < CACHE; i++) {
        if (cache[i].ahb == ahb) {
            cache[i].used = now;
            return cache[i].tex;
        }
        if (cache[i].used < cache[old].used) old = i;
    }
    EGLImageKHR img = create(dpy, EGL_NO_CONTEXT, EGL_NATIVE_BUFFER_ANDROID, client(ahb), NULL);
    if (!img) return 0;
    if (cache[old].ahb) {
        AHardwareBuffer_release(cache[old].ahb);
        glDeleteTextures(1, &cache[old].tex);
    }
    AHardwareBuffer_acquire(ahb);  // keeps the address from being reused while cached
    glGenTextures(1, &cache[old].tex);
    glBindTexture(GL_TEXTURE_EXTERNAL_OES, cache[old].tex);
    target(GL_TEXTURE_EXTERNAL_OES, img);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    destroy(dpy, img);
    cache[old].ahb = ahb;
    cache[old].used = now;
    return cache[old].tex;
}

static GLuint target(int w, int h, GLuint *tex) {
    GLuint fbo;
    glGenTextures(1, tex);
    glBindTexture(GL_TEXTURE_2D, *tex);
    glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, w, h);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, *tex, 0);
    return fbo;
}

static void *draw_loop(void *unused) {
    pthread_setname_np(pthread_self(), "PukeyBottom");
    EGLDisplay dpy = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    eglInitialize(dpy, NULL, NULL);
    EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                     EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
    EGLConfig cfg;
    EGLint n = 0;
    eglChooseConfig(dpy, want, &cfg, 1, &n);
    EGLContext ctx = eglCreateContext(dpy, cfg, EGL_NO_CONTEXT, (EGLint[]){EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE});
    EGLSurface idle = eglCreatePbufferSurface(dpy, cfg, (EGLint[]){EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE});
    if (!n || !ctx || !eglMakeCurrent(dpy, idle, idle, ctx)) {
        LOG("no OpenGL for the bottom screen: %x", eglGetError());
        return NULL;
    }
    GLuint pic = program(FS), bg = program(BG), copy = program(COPY), btn = program(BTN), small, sharp;
    GLint p_src = glGetUniformLocation(pic, "src"), p_dst = glGetUniformLocation(pic, "dst");
    GLint p_soft = glGetUniformLocation(pic, "soft");
    GLint b_src = glGetUniformLocation(bg, "src"), b_dst = glGetUniformLocation(bg, "dst");
    GLint c_src = glGetUniformLocation(copy, "src"), c_dst = glGetUniformLocation(copy, "dst");
    GLint n_src = glGetUniformLocation(btn, "src"), n_dst = glGetUniformLocation(btn, "dst");
    GLint n_from = glGetUniformLocation(btn, "from"), n_box = glGetUniformLocation(btn, "box");
    GLint n_small = glGetUniformLocation(btn, "small");
    GLuint probe_fbo = target(PROBE_W, PROBE_H, &sharp);
    GLuint blurred, fbo = target(SMALL_W, SMALL_H, &small), blur_fbo = target(64, 36, &blurred);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);

    EGLSurface surf = EGL_NO_SURFACE;
    unsigned seen_window = 0, seen_frame = 0, seen_layout = 0;
    for (;;) {
        pthread_mutex_lock(&lock);
        while (seen_window == window_id && (!window || !frame || (seen_frame == frame_id && seen_layout == layout_id)))
            pthread_cond_wait(&wake, &lock);
        if (seen_window != window_id) {
            eglMakeCurrent(dpy, idle, idle, ctx);
            if (surf) eglDestroySurface(dpy, surf);
            surf = window ? eglCreateWindowSurface(dpy, cfg, window, NULL) : EGL_NO_SURFACE;
            if (surf) eglMakeCurrent(dpy, surf, surf, ctx);
            seen_window = window_id;
            seen_layout = layout_id - 1;
            LOG("bottom screen %s", surf ? "on" : "off");
            pthread_cond_broadcast(&wake);  // nativeSetSurface may be waiting to let go of the old window
        }
        if (!surf || !frame) {
            pthread_mutex_unlock(&lock);
            continue;
        }
        AHardwareBuffer *now = frame;
        AHardwareBuffer_acquire(now);
        int fence = frame_fence, count = piece_count;
        frame_fence = -1;
        float q[MAX_PIECES * PIECE];
        memcpy(q, pieces, sizeof q);
        seen_frame = frame_id;
        seen_layout = layout_id;
        pthread_mutex_unlock(&lock);

        if (fence >= 0) {
            struct pollfd wait = {fence, POLLIN, 0};
            poll(&wait, 1, 100);
            close(fence);
        }
        GLuint tex = texture_for(dpy, now, seen_frame);
        AHardwareBuffer_release(now);
        if (!tex) continue;

        glBindTexture(GL_TEXTURE_EXTERNAL_OES, tex);
        glUseProgram(pic);
        glDisable(GL_BLEND);
        glBindFramebuffer(GL_FRAMEBUFFER, fbo);
        glViewport(0, 0, SMALL_W, SMALL_H);
        glUniform4f(p_src, 0, 1, 1, -1);  // row 0 of the small copy is the top of the picture
        glUniform4f(p_dst, 0, 0, 1, 1);
        glUniform4f(p_soft, 0, 0, 0, 0);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        static unsigned turn;
        if (turn++ % 4 == 0) {
            static unsigned char px[sizeof probe];
            glBindFramebuffer(GL_FRAMEBUFFER, probe_fbo);
            glViewport(0, 0, PROBE_W, PROBE_H);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glReadPixels(0, 0, PROBE_W, PROBE_H, GL_RGBA, GL_UNSIGNED_BYTE, px);
            pthread_mutex_lock(&lock);
            memcpy(probe, px, sizeof px);
            probe_ready = true;
            pthread_mutex_unlock(&lock);
        }

        EGLint w = 1, h = 1;
        eglQuerySurface(dpy, surf, EGL_WIDTH, &w);
        eglQuerySurface(dpy, surf, EGL_HEIGHT, &h);
        glBindFramebuffer(GL_FRAMEBUFFER, blur_fbo);
        glViewport(0, 0, 64, 36);
        glUseProgram(bg);
        glBindTexture(GL_TEXTURE_2D, small);
        glUniform4f(b_src, 0, 1, 1, -1);
        glUniform4f(b_dst, 0, 0, 1, 1);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, w, h);
        glUseProgram(copy);
        glBindTexture(GL_TEXTURE_2D, blurred);
        float cut = (float)w / h * 9 / 16;
        if (cut > 1) cut = 1;
        glUniform4f(c_src, (1 - cut) / 2, 0, cut, 1);
        glUniform4f(c_dst, 0, 0, 1, 1);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glUseProgram(pic);
        glEnable(GL_BLEND);
        for (float *p = q; p < q + count * PIECE; p += PIECE) {
            if (p[9] > .5f) {
                glUseProgram(btn);
                glUniform4f(n_src, 0, 0, 1, 1);
                glUniform4fv(n_dst, 1, p + 4);
                glUniform4fv(n_from, 1, p);
                glUniform4f(n_box, p[4] * w, p[5] * h, p[6] * w, p[7] * h);
                glUniform1f(n_small, p[9] - 1);
                glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
                glUseProgram(pic);
                continue;
            }
            glUniform4fv(p_src, 1, p);
            glUniform4fv(p_dst, 1, p + 4);
            float sy = p[8], sx = sy * (p[7] * h) / (p[6] * w);
            // No fade where a piece runs off the screen.
            glUniform4f(p_soft, p[4] > .001f ? sx : 0, p[5] > .001f ? sy : 0, p[4] + p[6] < .999f ? sx : 0,
                        p[5] + p[7] < .995f ? sy : 0);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        }
        eglSwapBuffers(dpy, surf);
    }
}

// ---------------------------------------------------------------------- JNI

JNIEXPORT jboolean JNICALL Java_app_gamenative_pukey_BottomPicture_nativeHook(JNIEnv *env, jclass c) {
    int hooked = 0;
    dl_iterate_phdr(hook_library, &hooked);
    LOG("frame hook: %d", hooked);
    return hooked > 0;
}

JNIEXPORT void JNICALL Java_app_gamenative_pukey_BottomPicture_nativeSetSurface(JNIEnv *env, jclass c, jobject surface) {
    ANativeWindow *next = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    pthread_mutex_lock(&lock);
    ANativeWindow *old = window;
    window = next;
    window_id++;
    if (!thread_started) {
        pthread_t t;
        thread_started = !pthread_create(&t, NULL, draw_loop, NULL);
    }
    pthread_cond_broadcast(&wake);
    pthread_mutex_unlock(&lock);
    if (old) ANativeWindow_release(old);  // EGL keeps its own reference until it has switched
}

JNIEXPORT void JNICALL Java_app_gamenative_pukey_BottomPicture_nativeSetPieces(JNIEnv *env, jclass c, jfloatArray a) {
    int n = (*env)->GetArrayLength(env, a) / PIECE;
    if (n > MAX_PIECES) n = MAX_PIECES;
    pthread_mutex_lock(&lock);
    (*env)->GetFloatArrayRegion(env, a, 0, n * PIECE, pieces);
    piece_count = n;
    layout_id++;
    pthread_cond_broadcast(&wake);
    pthread_mutex_unlock(&lock);
}

JNIEXPORT jboolean JNICALL Java_app_gamenative_pukey_BottomPicture_nativeProbe(JNIEnv *env, jclass c, jbyteArray out) {
    pthread_mutex_lock(&lock);
    bool ok = probe_ready && (*env)->GetArrayLength(env, out) == (jsize)sizeof probe;
    probe_ready = false;
    if (ok) (*env)->SetByteArrayRegion(env, out, 0, sizeof probe, (jbyte *)probe);
    pthread_mutex_unlock(&lock);
    return ok;
}
