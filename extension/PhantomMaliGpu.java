package com.phantom.mali;

import android.content.Context;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.util.Log;
import java.util.Locale;

/** GPU identity comes from GL_RENDERER, never from the SoC, model or vendor alone. */
public final class PhantomMaliGpu {
    private static final String TAG = "PhantomMali";
    private static volatile String renderer;

    private PhantomMaliGpu() {}

    public static boolean isMali(Context context) {
        return isMaliRenderer(getRenderer(context));
    }

    public static String getRenderer(Context context) {
        String name = renderer;
        if (name == null) {
            synchronized (PhantomMaliGpu.class) {
                name = renderer;
                if (name == null) {
                    name = queryRenderer();
                    renderer = name;
                    Log.i(TAG, "GL renderer: " + (name.isEmpty() ? "unknown" : name));
                }
            }
        }
        return name;
    }

    static boolean isMaliRenderer(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return hasGpuToken(lower, "mali") || hasGpuToken(lower, "immortalis");
    }

    private static boolean hasGpuToken(String renderer, String token) {
        int start = -1;
        while ((start = renderer.indexOf(token, start + 1)) >= 0) {
            int end = start + token.length();
            if ((start == 0 || !Character.isLetterOrDigit(renderer.charAt(start - 1)))
                    && (end == renderer.length() || renderer.charAt(end) == '-'
                    || Character.isWhitespace(renderer.charAt(end)))) return true;
        }
        return false;
    }

    private static String queryRenderer() {
        EGLDisplay previousDisplay = EGL14.eglGetCurrentDisplay();
        EGLContext previousContext = EGL14.eglGetCurrentContext();
        EGLSurface previousDraw = EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW);
        EGLSurface previousRead = EGL14.eglGetCurrentSurface(EGL14.EGL_READ);
        int previousApi = EGL14.eglQueryAPI();
        EGLDisplay display = EGL14.EGL_NO_DISPLAY;
        EGLContext context = EGL14.EGL_NO_CONTEXT;
        EGLSurface surface = EGL14.EGL_NO_SURFACE;
        boolean madeCurrent = false;
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (display == EGL14.EGL_NO_DISPLAY) return "";
            int[] version = new int[2];
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return "";
            if (!EGL14.eglBindAPI(EGL14.EGL_OPENGL_ES_API)) return "";
            int[] attributes = {EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_NONE};
            EGLConfig[] configs = new EGLConfig[1];
            int[] count = new int[1];
            if (!EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0)
                    || count[0] == 0) return "";
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                    new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
            if (context == EGL14.EGL_NO_CONTEXT) return "";
            surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                    new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
            if (surface == EGL14.EGL_NO_SURFACE
                    || !EGL14.eglMakeCurrent(display, surface, surface, context)) return "";
            madeCurrent = true;
            String name = GLES20.glGetString(GLES20.GL_RENDERER);
            return name == null ? "" : name;
        } catch (RuntimeException | LinkageError error) {
            Log.w(TAG, "GPU renderer unavailable; leaving non-Mali behavior unchanged", error);
            return "";
        } finally {
            EGL14.eglBindAPI(previousApi);
            if (madeCurrent) {
                if (previousDisplay != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(previousDisplay, previousDraw, previousRead, previousContext);
                } else {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE,
                            EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                }
            }
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            // The default display belongs to the process, including other rendering threads.
            // eglTerminate here could invalidate their contexts; only our context/surface are owned.
        }
    }
}
