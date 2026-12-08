package com.phantom.mali;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Runs production DEX and real sidebar widgets; Android SDK is the only compile dependency. */
public final class MaliSettingsChecks {
    private static final String COMPONENTS = "com.phantom.mali.PhantomMaliComponents";
    private static final String SETTINGS = "com.xj.winemu.sidebar.BhFrameGenSettings";
    private static final String WRITER = "com.xj.winemu.sidebar.BhFrameGenWriter";
    private static final String WIRING = "com.xj.winemu.sidebar.BhFrameGenWiring";
    private static final String EXPORTER = "app.revanced.extension.gamehub.BhSettingsExporter";
    private static int passed;

    private MaliSettingsChecks() {}

    private static void expect(String name, boolean condition) {
        if (!condition) throw new AssertionError(name);
        passed++;
    }

    private static Field rendererField() throws Exception {
        Field field = Class.forName("com.phantom.mali.PhantomMaliGpu").getDeclaredField("renderer");
        field.setAccessible(true);
        return field;
    }

    private interface MainAction { void run() throws Exception; }

    private static void onMain(MainAction action) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
            return;
        }
        CountDownLatch finished = new CountDownLatch(1);
        Throwable[] failure = {null};
        new Handler(Looper.getMainLooper()).post(() -> {
            try { action.run(); }
            catch (Throwable error) { failure[0] = error; }
            finally { finished.countDown(); }
        });
        if (!finished.await(20, TimeUnit.SECONDS)) throw new AssertionError("UI action timed out");
        if (failure[0] != null) throw new AssertionError("UI action failed", failure[0]);
    }

    public static int run(Context context) throws Exception {
        passed = 0;
        Field renderer = rendererField();
        Object previousRenderer = renderer.get(null);
        SharedPreferences preferences = context.getSharedPreferences("bh_framegen", 0);
        Map<String, ?> previousPreferences = preferences.getAll();
        File control = new File(context.getCacheDir(), "mali-settings-control.bin");
        try {
            renderer.set(null, "Mali-G710");
            Class<?> components = Class.forName(COMPONENTS);
            Method incompatible = components.getMethod("isIncompatible", String.class);
            for (String identity : new String[] {"Turnip-25.1", "Adreno 740 driver", "libvulkan_freedreno.so",
                    "DXVK-FrameGen", "DXVK Frame Generation", "frame-interpolation"}) {
                expect("explicit incompatible identity " + identity,
                        (Boolean) incompatible.invoke(null, identity));
            }
            for (String identity : new String[] {"DXVK-2.4", "VKD3D-Proton-2.12", "System driver",
                    "Wine-9.2", "Box64-0.3.4", "GameScopeVK"}) {
                expect("generic identity retained " + identity,
                        !(Boolean) incompatible.invoke(null, identity));
            }
            onMain(() -> checkDropdowns(context, renderer));
            checkFrameGen(context, renderer, preferences, control);
            onMain(() -> checkImporter(context, renderer));
            renderer.set(null, "Mali-G710");
            onMain(() -> {
                View fixture = createMaliControlsFixture(context);
                assertMaliControls(fixture);
                Class.forName(WIRING).getMethod("bind", View.class).invoke(null, fixture);
                assertMaliControls(fixture);
            });
        } finally {
            renderer.set(null, previousRenderer);
            restore(preferences, previousPreferences);
            control.delete();
        }
        return passed;
    }

    private static Object row(String title, int id) throws Exception {
        Class<?> type = Class.forName("com.xj.winemu.bean.DialogSettingListItemEntity");
        Object row = type.getConstructor().newInstance();
        type.getMethod("setTitle", String.class).invoke(row, title);
        type.getMethod("setId", int.class).invoke(row, id);
        return row;
    }

    private static void checkDropdowns(Context context, Field renderer) throws Exception {
        Method filter = Class.forName(COMPONENTS).getMethod("filter", Context.class, List.class, int.class);
        Object system = row("System driver", -1);
        Object turnip = row("Turnip-25.1", 42);
        Object dxvk = row("DXVK-2.4", 43);
        dxvk.getClass().getMethod("setDesc", String.class)
                .invoke(dxvk, "Generic build; Adreno and Mali compatibility depends on driver capabilities");
        Object framegen = row("DXVK-FrameGen", 44);
        List<Object> drivers = new ArrayList<>();
        drivers.add(system);
        drivers.add(turnip);
        filter.invoke(null, context, drivers, 10);
        expect("Mali removes Turnip and retains system driver", drivers.size() == 1 && drivers.get(0) == system);
        Object description = system.getClass().getMethod("getDesc").invoke(system);
        expect("system driver explains Mali restriction", description instanceof String
                && ((String) description).contains("Mali") && ((String) description).contains("DXVK"));
        List<Object> translations = new ArrayList<>();
        translations.add(dxvk);
        translations.add(framegen);
        filter.invoke(null, context, translations, 12);
        expect("generic DXVK retained despite description mentioning Adreno",
                translations.size() == 1 && translations.get(0) == dxvk);
        Object filenameOnly = row("Custom driver", 45);
        filenameOnly.getClass().getMethod("setFileName", String.class)
                .invoke(filenameOnly, "libvulkan_freedreno.so");
        Class<?> envType = Class.forName("com.xj.winemu.api.bean.EnvLayerEntity");
        Object env = envType.getConstructor(String.class, String.class, long.class, int.class,
                String.class, String.class, String.class, String.class, int.class, String.class,
                int.class, String.class, String.class,
                Class.forName("com.xj.common.download.bean.SubData"), envType, String.class, String.class,
                int.class).newInstance(null, "", 0L, 99, "", null, "Custom driver", "driver.tzst", 10,
                        "Turnip-25.1", 1, "", null, null, null, null, null, 0);
        Object nested = row("Custom local driver", 46);
        nested.getClass().getMethod("setEnvLayerEntity", envType).invoke(nested, env);
        List<Object> indirect = new ArrayList<>();
        indirect.add(filenameOnly);
        indirect.add(nested);
        indirect.add(system);
        filter.invoke(null, context, indirect, 10);
        expect("filename and nested EnvLayer version identities filtered",
                indirect.size() == 1 && indirect.get(0) == system);
        List<Object> unrelated = new ArrayList<>();
        unrelated.add(turnip);
        filter.invoke(null, context, unrelated, 94);
        expect("non graphics component types untouched", unrelated.size() == 1);
        for (String value : new String[] {"Adreno (TM) 740", ""}) {
            renderer.set(null, value);
            List<Object> original = new ArrayList<>();
            original.add(turnip);
            original.add(framegen);
            filter.invoke(null, context, original, 10);
            expect("non Mali dropdown preserved " + value, original.size() == 2);
        }
        renderer.set(null, "Mali-G710");
    }

    private static void checkFrameGen(Context context, Field renderer, SharedPreferences prefs,
            File control) throws Exception {
        prefs.edit().clear().putBoolean("enabled", true).putString("preset", "BOOST")
                .putFloat("flowScale", 0.8f).putInt("model", 1).commit();
        Class<?> settings = Class.forName(SETTINGS);
        Class<?> writer = Class.forName(WRITER);
        Method load = settings.getMethod("load", Context.class);
        Field enabled = settings.getField("enabled");
        Object loaded = load.invoke(null, context);
        expect("saved enabled masked on Mali", !enabled.getBoolean(loaded));
        expect("saved FrameGen quality preserved", settings.getField("flowScale").getFloat(loaded) == 0.8f
                && settings.getField("model").getInt(loaded) == 1
                && "BOOST".equals(settings.getField("preset").get(loaded).toString()));
        expect("loading does not overwrite saved user enable preference", prefs.getBoolean("enabled", false));
        byte[] bytes = new byte[] {17, 18, 1, 19, 0, 0, 0, 0, 0, 0};
        try (FileOutputStream out = new FileOutputStream(control)) { out.write(bytes); }
        enabled.setBoolean(loaded, true); // A caller cannot bypass the runtime guard with a stale settings object.
        writer.getMethod("write", String.class, settings).invoke(null, control.getAbsolutePath(), loaded);
        byte[] current = readControl(control);
        expect("full writer cannot enable FrameGen on Mali", current[2] == 0);
        expect("writer preserves unrelated control bytes", current[0] == 17 && current[1] == 18 && current[3] == 19);
        writer.getMethod("writeEnabled", String.class, boolean.class).invoke(null, control.getAbsolutePath(), true);
        expect("direct enabled writer cannot bypass Mali", readControl(control)[2] == 0);
        settings.getMethod("save", Context.class).invoke(loaded, context);
        expect("saving cannot persist enabled Mali FrameGen", !prefs.getBoolean("enabled", true)
                && prefs.getFloat("flowScale", 0f) == 0.8f && prefs.getInt("model", 0) == 1);
        for (String value : new String[] {"Adreno (TM) 740", ""}) {
            renderer.set(null, value);
            prefs.edit().putBoolean("enabled", true).commit();
            expect("non Mali saved FrameGen remains enabled " + value,
                    enabled.getBoolean(load.invoke(null, context)));
            writer.getMethod("writeEnabled", String.class, boolean.class).invoke(null, control.getAbsolutePath(), true);
            expect("non Mali enabled write preserved " + value, readControl(control)[2] == 1);
        }
        renderer.set(null, "Mali-G710");
    }

    private static byte[] readControl(File file) throws Exception {
        byte[] bytes = new byte[10];
        try (FileInputStream in = new FileInputStream(file)) {
            int offset = 0;
            while (offset < bytes.length) {
                int n = in.read(bytes, offset, bytes.length - offset);
                if (n < 0) throw new AssertionError("short gamescope control file");
                offset += n;
            }
        }
        return bytes;
    }

    private static void checkImporter(Context context, Field renderer) throws Exception {
        String gameId = "phantom_mali_settings_regression";
        SharedPreferences prefs = context.getSharedPreferences("pc_g_setting" + gameId, 0);
        Map<String, ?> original = prefs.getAll();
        File file = new File(context.getCacheDir(), "mali-settings-import.json");
        Class<?> exporter = Class.forName(EXPORTER);
        Method apply = exporter.getDeclaredMethod("applyConfig", Context.class, String.class, String.class, File.class);
        apply.setAccessible(true);
        Method missing = exporter.getDeclaredMethod("findMissingComponents", Context.class, JSONArray.class);
        missing.setAccessible(true);
        String system = new JSONObject().put("name", "System driver").put("id", -1).toString();
        String turnip = new JSONObject().put("name", "Turnip-regression").toString();
        String generic = new JSONObject().put("name", "DXVK-2.4").toString();
        String framegen = new JSONObject().put("name", "VKD3D-FrameGen").toString();
        JSONObject imported = new JSONObject().put("settings", new JSONObject()
                .put("pc_ls_GPU_DRIVER_", turnip).put("pc_ls_DXVK", generic)
                .put("pc_ls_VK3k", framegen).put("pc_ls_boot_option", "custom")
                .put("user_quality", 3));
        try {
            try (FileOutputStream out = new FileOutputStream(file)) { out.write(imported.toString().getBytes("UTF-8")); }
            prefs.edit().clear().putString("pc_ls_GPU_DRIVER_", system)
                    .putString("pc_ls_VK3k", "existing-vkd3d").commit();
            apply.invoke(null, context, gameId, "Regression", file);
            expect("Mali import keeps previous driver instead of Turnip",
                    system.equals(prefs.getString("pc_ls_GPU_DRIVER_", "")));
            expect("Mali import retains generic DXVK", generic.equals(prefs.getString("pc_ls_DXVK", "")));
            expect("Mali import ignores explicit FrameGen selection",
                    "existing-vkd3d".equals(prefs.getString("pc_ls_VK3k", "")));
            expect("Mali import keeps custom unrelated settings", "custom".equals(prefs.getString("pc_ls_boot_option", ""))
                    && prefs.getInt("user_quality", 0) == 3);
            JSONArray components = new JSONArray()
                    .put(new JSONObject().put("name", "Turnip-phantom-regression").put("type", "GPU").put("url", "https://invalid.test/turnip"))
                    .put(new JSONObject().put("name", "DXVK-phantom-regression").put("type", "DXVK").put("url", "https://invalid.test/dxvk"))
                    .put(new JSONObject().put("name", "VKD3D-FrameGen-phantom-regression").put("type", "VKD3D").put("url", "https://invalid.test/fg"))
                    .put(new JSONObject().put("name", "Box64-phantom-regression").put("type", "Box64").put("url", "https://invalid.test/box64"));
            List<?> required = (List<?>) missing.invoke(null, context, components);
            expect("Mali missing downloads preserve generic DXVK and Box64 only", required.size() == 2
                    && "DXVK-phantom-regression".equals(((String[]) required.get(0))[0])
                    && "Box64-phantom-regression".equals(((String[]) required.get(1))[0]));
            for (String value : new String[] {"Adreno (TM) 740", ""}) {
                renderer.set(null, value);
                apply.invoke(null, context, gameId, "Regression", file);
                expect("non Mali imports retain graphics selections " + value,
                        turnip.equals(prefs.getString("pc_ls_GPU_DRIVER_", ""))
                                && framegen.equals(prefs.getString("pc_ls_VK3k", "")));
                expect("non Mali downloads not vendor filtered " + value,
                        ((List<?>) missing.invoke(null, context, components)).size() == 4);
            }
        } finally {
            renderer.set(null, "Mali-G710");
            restore(prefs, original);
            file.delete();
        }
    }

    /** Requires the built APK's resources.arsc + res entries in the instrumentation APK. */
    private static Context resourceContext(Context context) {
        return new ContextWrapper(context) {
            @Override public String getPackageName() { return "com.phantom.bannerhub"; }
        };
    }

    public static View createMaliControlsFixture(Context context) throws Exception {
        Context themed = resourceContext(context);
        LinearLayout root = new LinearLayout(themed);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(32, 48, 32, 32);
        root.setBackgroundColor(Color.rgb(25, 25, 30));
        TextView title = new TextView(themed);
        title.setText("Mali compatibility — AI Frame Generation");
        title.setTextColor(Color.WHITE);
        title.setTextSize(22);
        root.addView(title);
        LinearLayout row = new LinearLayout(themed);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setId(resourceId(themed, "frame_gen_container"));
        root.addView(row, new LinearLayout.LayoutParams(-1, 112));
        View switchView = createProductionSwitch(themed);
        switchView.setId(resourceId(themed, "switch_frame_gen"));
        row.addView(switchView, new LinearLayout.LayoutParams(0, -1, 1f));
        ImageButton gear = new ImageButton(themed);
        gear.setId(resourceId(themed, "btn_frame_gen_settings"));
        gear.setImageResource(android.R.drawable.ic_menu_preferences);
        row.addView(gear, new LinearLayout.LayoutParams(96, 96));
        Class.forName(WIRING).getMethod("bind", View.class).invoke(null, root);
        return root;
    }

    private static View createProductionSwitch(Context context) throws Exception {
        int layout = context.getResources().getIdentifier("winemu_sidebar_controls_fragment", "layout",
                context.getPackageName());
        if (layout == 0) throw new AssertionError("Missing production sidebar layout");
        android.content.res.XmlResourceParser parser = context.getResources().getLayout(layout);
        try {
            int type;
            while ((type = parser.next()) != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (type == org.xmlpull.v1.XmlPullParser.START_TAG
                        && parser.getAttributeResourceValue("http://schemas.android.com/apk/res/android", "id", 0)
                                == resourceId(context, "switch_frame_gen")) {
                    return (View) Class.forName("com.xj.winemu.view.SidebarSwitchItemView")
                            .getConstructor(Context.class, android.util.AttributeSet.class)
                            .newInstance(context, android.util.Xml.asAttributeSet(parser));
                }
            }
            throw new AssertionError("Production sidebar has no FrameGen switch");
        } finally {
            parser.close();
        }
    }

    private static int resourceId(Context context, String name) {
        int id = context.getResources().getIdentifier(name, "id", context.getPackageName());
        if (id == 0) throw new AssertionError("Missing production resource: " + name);
        return id;
    }

    private static int explanationCount(View view) {
        int count = "phantom_mali_framegen_explanation".equals(view.getTag()) ? 1 : 0;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) count += explanationCount(group.getChildAt(i));
        }
        return count;
    }

    private static void assertMaliControls(View root) {
        Context context = root.getContext();
        View toggle = root.findViewById(resourceId(context, "switch_frame_gen"));
        View gear = root.findViewById(resourceId(context, "btn_frame_gen_settings"));
        expect("real sidebar FrameGen switch disabled", !toggle.isEnabled() && !toggle.hasOnClickListeners());
        expect("real sidebar gear hidden", gear.getVisibility() == View.GONE && !gear.hasOnClickListeners());
        TextView explanation = root.findViewWithTag("phantom_mali_framegen_explanation");
        expect("Mali explanation visible once", explanation != null && explanation.getVisibility() == View.VISIBLE
                && explanation.getText().toString().contains("unavailable on Mali") && explanationCount(root) == 1);
    }

    /** Call on the Activity main thread, set the real widget fixture, then capture UiAutomation screenshot. */
    public static void showFixture(Activity activity) throws Exception {
        Field renderer = rendererField();
        Object previous = renderer.get(null);
        try {
            renderer.set(null, "Mali-G710");
            View fixture = createMaliControlsFixture(activity);
            assertMaliControls(fixture);
            activity.setContentView(fixture);
        } finally {
            renderer.set(null, previous);
        }
    }

    private static void restore(SharedPreferences preferences, Map<String, ?> previous) {
        SharedPreferences.Editor editor = preferences.edit().clear();
        for (Map.Entry<String, ?> item : previous.entrySet()) {
            String key = item.getKey();
            Object value = item.getValue();
            if (value instanceof String) editor.putString(key, (String) value);
            else if (value instanceof Boolean) editor.putBoolean(key, (Boolean) value);
            else if (value instanceof Integer) editor.putInt(key, (Integer) value);
            else if (value instanceof Long) editor.putLong(key, (Long) value);
            else if (value instanceof Float) editor.putFloat(key, (Float) value);
            else if (value instanceof java.util.Set) {
                @SuppressWarnings("unchecked") java.util.Set<String> values = (java.util.Set<String>) value;
                editor.putStringSet(key, values);
            }
        }
        editor.commit();
    }
}
