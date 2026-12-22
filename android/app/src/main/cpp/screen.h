// Draws the machine's picture on a window, through a filter in RetroArch's single-file GLSL format.
#pragma once
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>

#include <cstdint>
#include <string>
#include <utility>
#include <vector>

// Not thread-safe, but any thread may call it in turn: the context is only current during a call.
class Screen {
public:
    void set_window(ANativeWindow *w);
    // An empty source stands for plain scaling. When a filter does not compile, the old one stays.
    bool set_filter(const std::string &source, bool linear);
    // Pixels are 0x00RRGGBB, without gaps between the lines.
    void draw(const uint32_t *pixels, int w, int h);

private:
    bool open();
    void close();
    bool begin(EGLSurface target);
    void end();
    GLuint build(const std::string &source, std::vector<std::pair<std::string, float>> &parameters);
    void use(GLuint next, const std::vector<std::pair<std::string, float>> &parameters);

    ANativeWindow *window = nullptr;
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE, nowhere = EGL_NO_SURFACE;
    GLuint program = 0, texture = 0;
    int texture_w = 0, texture_h = 0, frame = 0;
    std::string filter;
    bool filter_linear = true;
};
