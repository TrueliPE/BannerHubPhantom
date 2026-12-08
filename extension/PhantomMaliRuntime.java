package com.phantom.mali;

import android.content.Context;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;

/** Launch-only policy: never persists over a game's chosen settings. */
public final class PhantomMaliRuntime {
    private static volatile Field envMapField;

    private PhantomMaliRuntime() {}


    /** Upstream unconditionally enables an optional DXVK fork feature. User env merges later. */
    public static String defaultDxvkAsync(Context context) {
        return PhantomMaliGpu.isMali(context) ? "0" : "1";
    }

    /** All upstream replacement-driver branches use Turnip or the Adreno replacement interface. */
    public static boolean useSystemDriver(Context context) {
        return PhantomMaliGpu.isMali(context);
    }

    /** Called after Config.envVars merges, so stale imported env cannot re-enable Adreno paths. */
    public static void finishEnvironment(Context context, Object envVars) {
        if (!PhantomMaliGpu.isMali(context)) return;
        Map<String, String> env = environment(envVars);
        Iterator<Map.Entry<String, String>> entries = env.entrySet().iterator();
        while (entries.hasNext()) {
            Map.Entry<String, String> entry = entries.next();
            String key = entry.getKey();
            String value = entry.getValue();
            if (key.startsWith("TU_") || key.startsWith("FD_")
                    || key.startsWith("FREEDRENO_") || key.equals("WINEMU_REPLACED_DRIVER")) {
                entries.remove();
            } else if (key.equals("VK_ICD_FILENAMES") || key.equals("VK_DRIVER_FILES")
                    || key.equals("VK_ADD_DRIVER_FILES") || key.equals("LD_LIBRARY_PATH")
                    || key.equals("LD_PRELOAD")) {
                String filtered = filterDriverPaths(value, key.equals("LD_PRELOAD"));
                if (filtered != value) {
                    if (filtered.isEmpty()) entries.remove();
                    else entry.setValue(filtered);
                }
            } else if ((key.equals("GAMESCOPE_DRIVER_PATH")
                    || key.equals("MESA_LOADER_DRIVER_OVERRIDE") || key.equals("GALLIUM_DRIVER")
                    || key.equals("DXVK_FILTER_DEVICE_NAME") || key.equals("VKD3D_FILTER_DEVICE_NAME"))
                    && isAdreno(value)) {
                entries.remove();
            }
        }
    }


    private static boolean isAdreno(String value) {
        if (value == null) return false;
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.contains("turnip") || lower.contains("freedreno") || lower.contains("adreno");
    }

    private static String filterDriverPaths(String value, boolean allowWhitespace) {
        if (!isAdreno(value)) return value;
        // Allocate only for an incompatible override; preserve unrelated search/preload entries.
        StringBuilder result = new StringBuilder(value.length());
        int start = 0;
        for (int i = 0; i <= value.length(); i++) {
            if (i != value.length() && value.charAt(i) != ':'
                    && !(allowWhitespace && Character.isWhitespace(value.charAt(i)))) continue;
            if (i > start) {
                String path = value.substring(start, i);
                if (!isAdreno(path)) {
                    if (result.length() != 0) result.append(':');
                    result.append(path);
                }
            }
            start = i + 1;
        }
        return result.toString();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> environment(Object envVars) {
        // Extensions compile against android.jar only. EnvVars owns one mutable Map;
        // find it by its type rather than depending on an obfuscated field name.
        Field field = envMapField;
        if (field == null || field.getDeclaringClass() != envVars.getClass()) {
            field = null;
            for (Field candidate : envVars.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(candidate.getModifiers())
                        && Map.class.isAssignableFrom(candidate.getType())) {
                    if (field != null) throw new IllegalStateException("Ambiguous EnvVars map");
                    field = candidate;
                }
            }
            if (field == null) throw new IllegalStateException("EnvVars map unavailable");
            field.setAccessible(true);
            envMapField = field;
        }
        try {
            return (Map<String, String>) field.get(envVars);
        } catch (IllegalAccessException error) {
            // A confirmed-Mali launch must not silently continue with an unsafe driver override.
            throw new IllegalStateException("Cannot apply Mali environment policy", error);
        }
    }
}
