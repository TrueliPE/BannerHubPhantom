package com.phantom.mali;

import android.content.Context;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;

/** Android instrumentation companion; all production classes are loaded from the built APK DEX. */
public final class MaliRuntimeChecks {
    private static int passed;

    private MaliRuntimeChecks() {}

    private static void expect(String name, boolean value) {
        if (!value) throw new AssertionError(name);
        passed++;
    }

    private static void checkRendererContext(Class<?> gpu) throws Exception {
        EGLDisplay display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version = new int[2];
        expect("fixture EGL initialized", EGL14.eglInitialize(display, version, 0, version, 1));
        EGLConfig[] configs = new EGLConfig[1];
        int[] count = new int[1];
        expect("fixture EGL pbuffer available", EGL14.eglChooseConfig(display,
                new int[] {EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE},
                0, configs, 0, 1, count, 0) && count[0] > 0);
        EGLContext context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
                new int[] {EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE}, 0);
        EGLSurface surface = EGL14.eglCreatePbufferSurface(display, configs[0],
                new int[] {EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE}, 0);
        try {
            expect("fixture context current", EGL14.eglMakeCurrent(display, surface, surface, context));
            String original = GLES20.glGetString(GLES20.GL_RENDERER);
            Method query = gpu.getDeclaredMethod("queryRenderer");
            query.setAccessible(true);
            String queried = (String) query.invoke(null);
            expect("renderer query returns device renderer", original != null && original.equals(queried));
            expect("borrowed display restored", display.equals(EGL14.eglGetCurrentDisplay()));
            expect("borrowed context restored", context.equals(EGL14.eglGetCurrentContext()));
            expect("borrowed draw surface restored", surface.equals(EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)));
            expect("borrowed read surface restored", surface.equals(EGL14.eglGetCurrentSurface(EGL14.EGL_READ)));
            expect("borrowed context still usable", original.equals(GLES20.glGetString(GLES20.GL_RENDERER)));
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            EGL14.eglDestroySurface(display, surface);
            EGL14.eglDestroyContext(display, context);
        }
    }

    private static Object allocate(Class<?> type) throws Exception {
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field field = unsafeType.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        return unsafeType.getMethod("allocateInstance", Class.class).invoke(field.get(null), type);
    }

    private static void checkExport(Object selected, Class<?> envType,
            Constructor<?> envConstructor, int safe, int strong, int nan, int rounding) throws Exception {
        Class<?> configType = Class.forName("com.winemu.openapi.Config");
        Class<?> boxType = Class.forName("com.winemu.core.trans_layer.Box64Config");
        Object config = allocate(configType);
        Object box = boxType.getConstructor().newInstance();
        configType.getField("j").set(config, box);
        Class<?> serviceType = Class.forName("com.xj.winemu.service.WinEmuServiceImpl");
        // M is the actual launch mapper; bypass only the constructor's native MMKV setup.
        serviceType.getMethod("M", configType, selected.getClass()).invoke(allocate(serviceType), config, selected);
        LinkedHashMap<String, String> exported = new LinkedHashMap<>();
        Object env = envConstructor.newInstance(exported);
        boxType.getMethod("export", envType).invoke(box, env);
        expect("real mapped safeflags export", Integer.toString(safe).equals(exported.get("BOX64_DYNAREC_SAFEFLAGS")));
        expect("real mapped strongmem export", Integer.toString(strong).equals(exported.get("BOX64_DYNAREC_STRONGMEM")));
        expect("real mapped fastnan export", Integer.toString(nan).equals(exported.get("BOX64_DYNAREC_FASTNAN")));
        expect("real mapped fastround export", Integer.toString(rounding).equals(exported.get("BOX64_DYNAREC_FASTROUND")));
    }

    private static void checkPresetDefaults(Field renderer, Class<?> envType,
            Constructor<?> envConstructor) throws Exception {
        Class<?> operationsType = Class.forName("com.xj.winemu.settings.PcGameSettingOperations");
        String gameId = "phantom_mali_consumer_regression";
        Object operations = operationsType.getConstructor(String.class).newInstance(gameId);
        Object sp = operationsType.getMethod("c0").invoke(operations);
        android.content.SharedPreferences preferences = null;
        for (Field field : sp.getClass().getDeclaredFields()) {
            if (android.content.SharedPreferences.class.isAssignableFrom(field.getType())) {
                field.setAccessible(true);
                preferences = (android.content.SharedPreferences) field.get(sp);
                break;
            }
        }
        if (preferences == null) throw new AssertionError("SPUtils backing preferences unavailable");
        Class<?> entity = Class.forName("com.xj.winemu.bean.PcSettingItemEntity");
        Object companion = entity.getField("Companion").get(null);
        int kind = (Integer) companion.getClass().getMethod("getCONTENT_TYPE_USER_APPLYING_BOX_TP_CONFIG").invoke(companion);
        Class<?> helperType = Class.forName("com.xj.winemu.settings.PcGameSettingDataHelper");
        String key = (String) helperType.getMethod("z", int.class, String.class)
                .invoke(helperType.getField("a").get(null), kind, gameId);
        boolean existed = preferences.contains(key);
        String original = preferences.getString(key, null);
        try {
            preferences.edit().remove(key).commit();
            java.util.Map<String, ?> before = new java.util.HashMap<>(preferences.getAll());
            Object selected = operationsType.getMethod("k").invoke(operations);
            expect("absent game gets conservative preset", selected != null);
            expect("preset remains in memory", before.equals(preferences.getAll()));
            expect("remote cannot override active in-memory preset", (Boolean) selected.getClass().getMethod("isUserApply").invoke(selected));
            checkExport(selected, envType, envConstructor, 2, 1, 0, 0);
            Object reopened = operationsType.getConstructor(String.class).newInstance(gameId);
            checkExport(operationsType.getMethod("k").invoke(reopened), envType, envConstructor, 2, 1, 0, 0);
            expect("reopening does not persist a fake user choice", before.equals(preferences.getAll()));

            // Explicit baseline values must remain explicit, just like custom values.
            for (int[] values : new int[][] {{1, 0, 1, 1}, {0, 3, 0, 1}}) {
                String json = "{\"id\":\"saved\",\"name\":\"User choice\",\"_isUserApply\":true,\"SafeFlags\":" + values[0]
                        + ",\"StrongMem\":" + values[1] + ",\"FastNan\":" + values[2] + ",\"FastRound\":" + values[3] + "}";
                preferences.edit().putString(key, json).commit();
                Object saved = operationsType.getMethod("k").invoke(operations);
                checkExport(saved, envType, envConstructor, values[0], values[1], values[2], values[3]);
                checkExport(operationsType.getMethod("k").invoke(reopened), envType, envConstructor,
                        values[0], values[1], values[2], values[3]);
                expect("saved user preset unchanged after reopen", json.equals(preferences.getString(key, null)));
            }
            preferences.edit().remove(key).commit();
            renderer.set(null, "Adreno (TM) 740");
            expect("Adreno absent setting has no Mali preset", operationsType.getMethod("k").invoke(operations) == null);
            renderer.set(null, "");
            expect("unknown renderer has no Mali preset", operationsType.getMethod("k").invoke(operations) == null);
        } finally {
            renderer.set(null, "Mali-G710");
            if (existed) preferences.edit().putString(key, original).commit();
            else preferences.edit().remove(key).commit();
        }
    }

    public static int run(Context context) throws Exception {
        passed = 0;
        Class<?> gpu = Class.forName("com.phantom.mali.PhantomMaliGpu");
        Class<?> runtime = Class.forName("com.phantom.mali.PhantomMaliRuntime");
        Method classify = gpu.getDeclaredMethod("isMaliRenderer", String.class);
        checkRendererContext(gpu);
        classify.setAccessible(true);
        for (String renderer : new String[] {"Mali-G710", "ARM Mali-T880", "Immortalis-G720",
                "ANGLE (ARM, Mali-G715, OpenGL ES 3.2)"}) {
            expect("confirmed renderer " + renderer, (Boolean) classify.invoke(null, renderer));
        }
        for (String renderer : new String[] {null, "", "ARM", "Exynos 2200", "MediaTek Dimensity",
                "Adreno (TM) 740", "Samsung Xclipse 920", "Google SwiftShader", "notmali-G710",
                "MaliEmulator"}) {
            expect("unconfirmed renderer " + renderer, !(Boolean) classify.invoke(null, renderer));
        }

        Field cachedRenderer = gpu.getDeclaredField("renderer");
        cachedRenderer.setAccessible(true);
        Object previous = cachedRenderer.get(null);
        Method isMali = gpu.getMethod("isMali", Context.class);
        Method finish = runtime.getMethod("finishEnvironment", Context.class, Object.class);
        Method async = runtime.getMethod("defaultDxvkAsync", Context.class);
        Method system = runtime.getMethod("useSystemDriver", Context.class);
        Class<?> envType = Class.forName("com.winemu.core.utils.EnvVars");
        Constructor<?> envConstructor = envType.getConstructor(LinkedHashMap.class);
        try {
            cachedRenderer.set(null, "Mali-G710");
            expect("cached confirmed renderer", (Boolean) isMali.invoke(null, context));
            expect("Mali uses upstream system branch", (Boolean) system.invoke(null, context));
            expect("portable DXVK default", "0".equals(async.invoke(null, context)));

            LinkedHashMap<String, String> map = new LinkedHashMap<>();
            map.put("BOX64_DYNAREC_FASTNAN", "1");
            map.put("BOX64_DYNAREC_SAFEFLAGS", "0");
            Object env = envConstructor.newInstance(map);
            checkPresetDefaults(cachedRenderer, envType, envConstructor);

            LinkedHashMap<String, String> exported = new LinkedHashMap<>();
            Object exportedEnv = envConstructor.newInstance(exported);
            LinkedHashMap<String, String> overrides = new LinkedHashMap<>();
            overrides.put("BOX64_DYNAREC_STRONGMEM", "0");
            overrides.put("BOX64_DYNAREC_SAFEFLAGS", "0");
            overrides.put("DXVK_ASYNC", "1");
            overrides.put("TU_DEBUG", "sysmem");
            Object userEnv = envConstructor.newInstance(overrides);
            envType.getMethod("e", envType).invoke(exportedEnv, userEnv);
            finish.invoke(null, context, exportedEnv);
            expect("real merge preserves user ordering", "0".equals(exported.get("BOX64_DYNAREC_STRONGMEM")));
            expect("real merge preserves user flags", "0".equals(exported.get("BOX64_DYNAREC_SAFEFLAGS")));
            expect("real merge preserves user DXVK", "1".equals(exported.get("DXVK_ASYNC")));
            expect("real merge cannot re-enable Turnip debug", !exported.containsKey("TU_DEBUG"));
            map.put("BOX64_DYNAREC_STRONGMEM", "3");
            map.put("DXVK_ASYNC", "1");
            map.put("WINEMU_CPU_AFFINITY", "240");
            map.put("GALLIUM_DRIVER", "zink");
            map.put("TU_DEBUG", "sysmem,noconform");
            map.put("FD_DEV_ID", "740");
            map.put("FREEDRENO_DEBUG", "all");
            map.put("WINEMU_REPLACED_DRIVER", "/components/gpu/unlabelled-custom-driver");
            map.put("GAMESCOPE_DRIVER_PATH", "libvulkan_freedreno.so");
            map.put("VK_DRIVER_FILES", "/gpu/turnip.json:/gpu/mali.json");
            map.put("VK_ICD_FILENAMES", "/gpu/adreno.json");
            map.put("VK_ADD_DRIVER_FILES", "/gpu/vendor.json");
            map.put("LD_PRELOAD", "libvfs.so libTurnip.so:libuser.so");
            map.put("LD_LIBRARY_PATH", "/system/lib64:/components/freedreno:/usr/lib");
            map.put("DXVK_FILTER_DEVICE_NAME", "Adreno");
            map.put("DXVK_CONFIG_FILE", "/games/custom-dxvk.conf");
            map.put("CUSTOM_OPTION", "turnip is mentioned in unrelated user text");
            finish.invoke(null, context, env);
            expect("selected Box64 survives final policy", "3".equals(map.get("BOX64_DYNAREC_STRONGMEM")));
            expect("explicit user async survives", "1".equals(map.get("DXVK_ASYNC")));
            expect("affinity is not guessed", "240".equals(map.get("WINEMU_CPU_AFFINITY")));
            expect("zink remains enabled", "zink".equals(map.get("GALLIUM_DRIVER")));
            expect("Turnip debug removed", !map.containsKey("TU_DEBUG"));
            expect("Freedreno debug removed", !map.containsKey("FD_DEV_ID") && !map.containsKey("FREEDRENO_DEBUG"));
            expect("Adreno replacement blocked", !map.containsKey("WINEMU_REPLACED_DRIVER"));
            expect("Turnip shared driver blocked", !map.containsKey("GAMESCOPE_DRIVER_PATH"));
            expect("safe ICD retained", "/gpu/mali.json".equals(map.get("VK_DRIVER_FILES")));
            expect("only unsafe ICD removed", !map.containsKey("VK_ICD_FILENAMES"));
            expect("custom additional ICD retained", "/gpu/vendor.json".equals(map.get("VK_ADD_DRIVER_FILES")));
            expect("only unsafe preload removed", "libvfs.so:libuser.so".equals(map.get("LD_PRELOAD")));
            expect("system library paths retained", "/system/lib64:/usr/lib".equals(map.get("LD_LIBRARY_PATH")));
            expect("wrong GPU filter removed", !map.containsKey("DXVK_FILTER_DEVICE_NAME"));
            expect("custom DXVK config retained", "/games/custom-dxvk.conf".equals(map.get("DXVK_CONFIG_FILE")));
            expect("unrelated settings retained", map.containsKey("CUSTOM_OPTION"));
            LinkedHashMap<String, String> once = new LinkedHashMap<>(map);
            finish.invoke(null, context, env);
            expect("final sanitizer idempotent", once.equals(map));
            map.put("GAMESCOPE_DRIVER_PATH", "/system/lib64/libvulkan.so");
            finish.invoke(null, context, env);
            expect("safe explicit system path retained", "/system/lib64/libvulkan.so".equals(map.get("GAMESCOPE_DRIVER_PATH")));

            for (String renderer : new String[] {"Adreno (TM) 740", "", "Google SwiftShader"}) {
                cachedRenderer.set(null, renderer);
                LinkedHashMap<String, String> untouched = new LinkedHashMap<>();
                untouched.put("TU_DEBUG", "sysmem");
                untouched.put("GAMESCOPE_DRIVER_PATH", "libvulkan_freedreno.so");
                Object other = envConstructor.newInstance(untouched);
                LinkedHashMap<String, String> before = new LinkedHashMap<>(untouched);
                finish.invoke(null, context, other);
                expect("non-Mali environment unchanged " + renderer, before.equals(untouched));
                expect("non-Mali async unchanged " + renderer, "1".equals(async.invoke(null, context)));
                expect("non-Mali selection unchanged " + renderer, !(Boolean) system.invoke(null, context));
            }
        } finally {
            cachedRenderer.set(null, previous);
        }
        return passed;
    }
}
