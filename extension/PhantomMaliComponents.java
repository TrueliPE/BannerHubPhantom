package com.phantom.mali;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;

import java.lang.reflect.Method;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Mali restrictions describe known component identities, not GPU capability guesses. */
public final class PhantomMaliComponents {
    public static final String EXPLANATION =
            "Mali GPU detected. Adreno/Turnip drivers and this GameScope AI Frame Generation "
            + "integration are unavailable on Mali. The system driver and generic DXVK/VKD3D "
            + "remain selectable; game compatibility still depends on the device driver.";
    public static final String FRAMEGEN_EXPLANATION =
            "AI Frame Generation is unavailable on Mali in this GameScope integration. "
            + "It remains off even if an older configuration enabled it. "
            + "Your preset and quality values are preserved.";

    private static final Pattern INCOMPATIBLE = Pattern.compile(
            "(?<![a-z0-9])(?:turnip|freedreno|adreno[a-z0-9]*|frame[ _-]?(?:gen(?:eration)?|interpolation))(?![a-z0-9])");
    private static final String[] IDENTITY_KEYS = {
            "name", "displayName", "title", "fileName", "libraryName", "versionName", "version"
    };
    private static final String[] DIALOG_IDENTITY_GETTERS = {
            "getTitle", "getDisplayName", "getFileName", "getVersion"
    };
    private static final String[] ENV_IDENTITY_GETTERS = {
            "getName", "getDisplayName", "getFileName", "getVersion"
    };

    private PhantomMaliComponents() {}

    /** Match explicit identities only; descriptions may discuss unsupported hardware. */
    public static boolean isIncompatible(String identity) {
        return identity != null && INCOMPATIBLE.matcher(identity.toLowerCase(Locale.ROOT)).find();
    }

    public static boolean isIncompatibleSelection(Object value) {
        if (!(value instanceof String)) return false;
        String raw = ((String) value).trim();
        if (!raw.startsWith("{")) return isIncompatible(raw);
        try {
            return isIncompatibleJson(new JSONObject(raw));
        } catch (org.json.JSONException e) {
            return false;
        }
    }

    public static boolean isIncompatibleJson(JSONObject component) {
        for (String key : IDENTITY_KEYS) {
            if (isIncompatible(component.optString(key, ""))) return true;
        }
        return false;
    }

    public static boolean isGraphicsSetting(String key) {
        return "pc_ls_GPU_DRIVER_".equals(key) || "pc_ls_DXVK".equals(key)
                || "pc_ls_VK3k".equals(key);
    }

    public static boolean isGraphicsType(String type) {
        return "GPU".equals(type) || "DXVK".equals(type) || "VKD3D".equals(type);
    }

    /** Called after local components are appended, covering both server and local rows. */
    public static void filter(Context context, List<?> items, int contentType) {
        if (items == null || (contentType != 10 && contentType != 12 && contentType != 13)
                || !PhantomMaliGpu.isMali(context)) return;
        boolean removed = false;
        for (Iterator<?> it = items.iterator(); it.hasNext();) {
            Object item = it.next();
            if (isIncompatibleEntity(item, DIALOG_IDENTITY_GETTERS)
                    || isIncompatibleEntity(optionalGetter(item, "getEnvLayerEntity"), ENV_IDENTITY_GETTERS)) {
                it.remove();
                removed = true;
            } else if (contentType == 10) {
                Object id = optionalGetter(item, "getId");
                if (id instanceof Integer && ((Integer) id) == -1) {
                    try {
                        item.getClass().getMethod("setDesc", String.class).invoke(item, EXPLANATION);
                    } catch (ReflectiveOperationException e) {
                        Log.w("PhantomMali", "Cannot annotate system driver row", e);
                    }
                }
            }
        }
        if (removed) {
            new Handler(Looper.getMainLooper()).post(() ->
                    Toast.makeText(context, EXPLANATION, Toast.LENGTH_LONG).show());
        }
    }

    private static boolean isIncompatibleEntity(Object entity, String[] getters) {
        if (entity == null) return false;
        for (String getter : getters) {
            Object value = optionalGetter(entity, getter);
            if (value instanceof String && isIncompatible((String) value)) return true;
        }
        return false;
    }

    private static Object optionalGetter(Object entity, String name) {
        if (entity == null) return null;
        try {
            Method getter = entity.getClass().getMethod(name);
            return getter.invoke(entity);
        } catch (NoSuchMethodException e) {
            return null; // Base-app entities expose different subsets of identity fields.
        } catch (ReflectiveOperationException e) {
            Log.w("PhantomMali", "Cannot read component " + name, e);
            return null;
        }
    }
}
