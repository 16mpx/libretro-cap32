#include "screen.h"

#include <android/log.h>

#include <cstdio>
#include <cstdlib>
#include <sstream>

#define LOG(...) __android_log_print(ANDROID_LOG_WARN, "vicehost", __VA_ARGS__)

namespace {

const char PLAIN[] = R"(
#if defined(VERTEX)
attribute vec4 VertexCoord;
attribute vec4 TexCoord;
varying vec2 at;
void main() { gl_Position = VertexCoord; at = TexCoord.xy; }
#else
varying vec2 at;
uniform sampler2D Texture;
void main() { gl_FragColor = vec4(texture2D(Texture, at).rgb, 1.0); }
#endif
)";

GLuint compile(GLenum type, const std::string &text) {
    GLuint shader = glCreateShader(type);
    const char *source = text.c_str();
    glShaderSource(shader, 1, &source, nullptr);
    glCompileShader(shader);
    GLint ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (ok) return shader;
    char log[1000] = "";
    glGetShaderInfoLog(shader, sizeof log, nullptr, log);
    LOG("filter: %s", log);
    glDeleteShader(shader);
    return 0;
}

}  // namespace

bool Screen::open() {
    if (context != EGL_NO_CONTEXT) return true;
    display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(display, nullptr, nullptr)) return false;
    const EGLint wanted[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                             EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
    EGLint count = 0;
    if (!eglChooseConfig(display, wanted, &config, 1, &count) || !count) return false;
    const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
    const EGLint size[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    nowhere = eglCreatePbufferSurface(display, config, size);
    if (!begin(nowhere)) {
        LOG("no OpenGL: %x", eglGetError());
        close();
        return false;
    }
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    // The machine's pixels lie in memory as blue, green, red
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_R, GL_BLUE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_B, GL_RED);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_SWIZZLE_A, GL_ONE);
    texture_w = texture_h = 0;
    std::vector<std::pair<std::string, float>> parameters;
    GLuint next = build(filter.empty() ? PLAIN : filter, parameters);
    use(next, parameters);
    end();
    return true;
}

void Screen::close() {
    if (display == EGL_NO_DISPLAY) return;
    end();
    if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
    if (nowhere != EGL_NO_SURFACE) eglDestroySurface(display, nowhere);
    if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context);  // takes the texture and program along
    surface = nowhere = EGL_NO_SURFACE;
    context = EGL_NO_CONTEXT;
    program = texture = 0;
}

bool Screen::begin(EGLSurface target) {
    return target != EGL_NO_SURFACE && eglMakeCurrent(display, target, target, context);
}

void Screen::end() { eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT); }

void Screen::set_window(ANativeWindow *w) {
    if (surface != EGL_NO_SURFACE) eglDestroySurface(display, surface);
    surface = EGL_NO_SURFACE;
    if (window) ANativeWindow_release(window);
    window = w;
}

GLuint Screen::build(const std::string &source, std::vector<std::pair<std::string, float>> &parameters) {
    std::istringstream lines(source);
    std::string line, body;
    int version = 100;
    while (std::getline(lines, line)) {
        for (char &c : line) if ((c & 0x80) || c == '\r') c = ' ';
        char name[128];
        float value;
        int n;
        if (sscanf(line.c_str(), " # version %d", &n) == 1) {
            version = n;
            line.clear();
        } else if (sscanf(line.c_str(), " # pragma parameter %127s \"%*[^\"]\" %f", name, &value) == 2) {
            parameters.emplace_back(name, value);
            line.clear();
        }
        body += line + '\n';
    }
    // Filters written for desktop OpenGL 3 match OpenGL ES 3, older ones OpenGL ES 2
    std::string head = version >= 130 ? "#version 300 es\n" : "#version 100\n";
    head += "#define PARAMETER_UNIFORM\n";
    GLuint vertex = compile(GL_VERTEX_SHADER, head + "#define VERTEX\n" + body);
    GLuint fragment = vertex ? compile(GL_FRAGMENT_SHADER,
        head + "#define FRAGMENT\nprecision highp float;\n" + body) : 0;
    GLuint made = 0;
    if (fragment) {
        made = glCreateProgram();
        glAttachShader(made, vertex);
        glAttachShader(made, fragment);
        glLinkProgram(made);
        GLint ok = 0;
        glGetProgramiv(made, GL_LINK_STATUS, &ok);
        if (!ok) {
            char log[1000] = "";
            glGetProgramInfoLog(made, sizeof log, nullptr, log);
            LOG("filter: %s", log);
            glDeleteProgram(made);
            made = 0;
        }
    }
    glDeleteShader(vertex);
    glDeleteShader(fragment);
    return made;
}

void Screen::use(GLuint next, const std::vector<std::pair<std::string, float>> &parameters) {
    if (program) glDeleteProgram(program);
    program = next;
    glUseProgram(program);
    for (const auto &p : parameters) glUniform1f(glGetUniformLocation(program, p.first.c_str()), p.second);
    const GLfloat same[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    glUniformMatrix4fv(glGetUniformLocation(program, "MVPMatrix"), 1, GL_FALSE, same);
    glUniform1i(glGetUniformLocation(program, "FrameDirection"), 1);
    GLint mode = filter_linear ? GL_LINEAR : GL_NEAREST;
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, mode);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, mode);
}

bool Screen::set_filter(const std::string &source, bool linear) {
    if (!open() || !begin(nowhere)) return false;
    std::vector<std::pair<std::string, float>> parameters;
    GLuint next = build(source.empty() ? PLAIN : source, parameters);
    if (next) {
        filter = source;
        filter_linear = linear;
        use(next, parameters);
    }
    end();
    return next != 0;
}

void Screen::draw(const uint32_t *pixels, int w, int h) {
    if (!window || !open()) return;
    if (surface == EGL_NO_SURFACE) surface = eglCreateWindowSurface(display, config, window, nullptr);
    if (!begin(surface)) return;
    eglSwapInterval(display, 0);  // the sound sets the pace, not the display
    EGLint out_w = 0, out_h = 0;
    eglQuerySurface(display, surface, EGL_WIDTH, &out_w);
    eglQuerySurface(display, surface, EGL_HEIGHT, &out_h);

    if (w != texture_w || h != texture_h) {
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
        texture_w = w;
        texture_h = h;
    } else {
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    }
    glUniform2f(glGetUniformLocation(program, "TextureSize"), GLfloat(w), GLfloat(h));
    glUniform2f(glGetUniformLocation(program, "InputSize"), GLfloat(w), GLfloat(h));
    glUniform2f(glGetUniformLocation(program, "OutputSize"), GLfloat(out_w), GLfloat(out_h));
    glUniform1i(glGetUniformLocation(program, "FrameCount"), frame = (frame + 1) & 0x3fff);
    static const GLfloat corners[] = {-1, -1, 1, -1, -1, 1, 1, 1}, places[] = {0, 1, 1, 1, 0, 0, 1, 0};
    auto attribute = [this](const char *name, const GLfloat *values) {
        GLint index = glGetAttribLocation(program, name);
        if (index < 0) return;
        glEnableVertexAttribArray(GLuint(index));
        glVertexAttribPointer(GLuint(index), 2, GL_FLOAT, GL_FALSE, 0, values);
    };
    for (GLuint i = 0; i < 4; i++) glDisableVertexAttribArray(i);  // another filter may number them differently
    attribute("VertexCoord", corners);
    attribute("TexCoord", places);
    glViewport(0, 0, out_w, out_h);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    if (!eglSwapBuffers(display, surface) && eglGetError() == EGL_CONTEXT_LOST) close();
    else end();
}
