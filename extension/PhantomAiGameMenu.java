package com.phantom.ai;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.view.View;
import android.widget.Toast;
import java.lang.reflect.Proxy;
import java.io.File;

/** Binds the Phantom AI row inside BannerHub's existing Wine sidebar. */
public final class PhantomAiGameMenu {
    private PhantomAiGameMenu() { }

    public static void bind(View root) {
        if (root == null) return;
        View item = root.findViewWithTag("ai.gameMenu");
        if (item == null) return;
        Context context = root.getContext();
        while (context instanceof ContextWrapper && !(context instanceof Activity)) {
            Context base = ((ContextWrapper) context).getBaseContext();
            if (base == context) break;
            context = base;
        }
        if (!(context instanceof Activity)) return;
        Activity activity = (Activity) context;
        try {
            Class<?> function = Class.forName("kotlin.jvm.functions.Function0");
            Object action = Proxy.newProxyInstance(function.getClassLoader(), new Class<?>[]{function}, (proxy, method, args) -> {
                if ("invoke".equals(method.getName())) {
                    open(activity);
                    return Class.forName("kotlin.Unit").getField("a").get(null);
                }
                if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                if ("equals".equals(method.getName())) return proxy == args[0];
                return "Phantom AI menu action";
            });
            item.getClass().getMethod("setClickListener", function).invoke(item, action);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("Phantom AI sidebar binding failed", error);
        }
    }

    private static void open(Activity activity) {
        Game game = resolve(activity);
        if (game == null) {
            Toast.makeText(activity, "Open a game before using Phantom AI.", Toast.LENGTH_SHORT).show();
            return;
        }
        PhantomAiActivity.launchBound(activity, game.id, game.name, game.prefix);
    }

    private static Game resolve(Activity activity) {
        // Verified in WineActivity.H2(): u.e() is gameId, u.f() is gameName.
        // Y2() passes u.e() to PcGameSettingDataHelper.v(id). Do not use a global preference.
        String id = null, name = null;
        try {
            Object data = activity.getClass().getField("u").get(activity);
            if (data != null) {
                id = (String) data.getClass().getMethod("e").invoke(data);
                name = (String) data.getClass().getMethod("f").invoke(data);
            }
        } catch (ReflectiveOperationException | ClassCastException ignored) { }
        // The actual launch Intent's gameId is also used by existing Wine hooks.
        if (id == null || id.isEmpty()) {
            id = activity.getIntent().getStringExtra("gameId");
        }
        if (name == null || name.trim().isEmpty()) name = activity.getIntent().getStringExtra("gameName");
        if (!PhantomAiTools.validGameId(id)) return null;
        File prefix = null;
        try {
            // WineActivity.h.L().I() is Config.I(); EnvironmentController uses it as WINEPREFIX.
            Object bridge = activity.getClass().getField("h").get(activity);
            if (bridge != null) {
                Object config = bridge.getClass().getMethod("L").invoke(bridge);
                Object path = config.getClass().getMethod("I").invoke(config);
                if (path instanceof String && !((String) path).isEmpty()) {
                    File candidate = new File((String) path);
                    if (PhantomAiTools.confined(activity.getFilesDir(), candidate)) prefix = candidate;
                }
            }
        } catch (Exception ignored) { /* No verified prefix means app-private temporary logs only. */ }
        return new Game(id, name, prefix);
    }

    private static final class Game {
        final String id, name; final File prefix;
        Game(String id, String name, File prefix) { this.id = id; this.name = name; this.prefix = prefix; }
    }
}
