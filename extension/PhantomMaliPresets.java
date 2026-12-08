package com.phantom.mali;

import java.lang.reflect.Constructor;

/** Supplies a launch-time preset only when the game's actual Box64 preference is absent. */
public final class PhantomMaliPresets {
    private PhantomMaliPresets() {}

    public static Object box64WhenUnset(Object operations) {
        if (!PhantomMaliGpu.isMali(null)) return null;
        try {
            Class<?> operationType = operations.getClass();
            String gameId = (String) operationType.getField("a").get(operations);
            ClassLoader loader = operationType.getClassLoader();
            Class<?> entity = Class.forName("com.xj.winemu.bean.PcSettingItemEntity", true, loader);
            Object companion = entity.getField("Companion").get(null);
            int kind = (Integer) companion.getClass()
                    .getMethod("getCONTENT_TYPE_USER_APPLYING_BOX_TP_CONFIG").invoke(companion);
            Class<?> helperType = Class.forName("com.xj.winemu.settings.PcGameSettingDataHelper", true, loader);
            Object helper = helperType.getField("a").get(null);
            String key = (String) helperType.getMethod("z", int.class, String.class)
                    .invoke(helper, kind, gameId);
            Object preferences = operationType.getMethod("c0").invoke(operations);
            if ((Boolean) preferences.getClass().getMethod("c", String.class).invoke(preferences, key)) {
                // Even an explicitly selected baseline preset or empty saved value belongs to the user.
                return null;
            }
            Class<?> translatorType = Class.forName("com.xj.winemu.bean.Box64TranslatorConfig", true, loader);
            Object preset = newDefaultTranslator(translatorType);
            translatorType.getMethod("setStrongMem", int.class).invoke(preset, 1);
            translatorType.getMethod("setSafeFlags", int.class).invoke(preset, 2);
            translatorType.getMethod("setFastNan", int.class).invoke(preset, 0);
            translatorType.getMethod("setFastRound", int.class).invoke(preset, 0);
            // In-memory only: upstream must not replace this with a remote recommendation.
            translatorType.getMethod("set_isUserApply", boolean.class).invoke(preset, true);
            return preset;
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Cannot create Mali Box64 defaults", error);
        }
    }

    private static Object newDefaultTranslator(Class<?> type) throws ReflectiveOperationException {
        for (Constructor<?> constructor : type.getConstructors()) {
            Class<?>[] types = constructor.getParameterTypes();
            if (types.length != 31 || !types[30].getName().equals("kotlin.jvm.internal.DefaultConstructorMarker")) continue;
            Object[] args = new Object[31];
            args[0] = "phantom_mali_conservative";
            args[1] = "Mali — Conservative defaults";
            for (int i = 2; i < 30; i++) {
                if (types[i] == boolean.class) args[i] = false;
                else if (types[i] == int.class) args[i] = 0;
            }
            // Apply the DTO's own defaults to every optional field; never zero unrelated tuning.
            args[29] = 0x1fffffff;
            return constructor.newInstance(args);
        }
        throw new NoSuchMethodException("Box64TranslatorConfig default constructor");
    }
}
