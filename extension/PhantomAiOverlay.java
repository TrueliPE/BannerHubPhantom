package com.phantom.ai;

import android.app.Activity;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;

/** In-window Wine entry: no overlay permission, services or process-global current game. */
public final class PhantomAiOverlay {
    private static final String TAG = "com.phantom.ai.WineOverlay";
    private PhantomAiOverlay() { }

    public static void attach(Activity activity) {
        if (activity == null || activity.isFinishing()
                || !"com.xj.winemu.WineActivity".equals(activity.getClass().getName())) return;
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout) || content.findViewWithTag(TAG) != null) return;
        FrameLayout root = (FrameLayout) content;
        TextView pill = new TextView(activity); pill.setTag(TAG); pill.setText("AI");
        pill.setContentDescription("Open Phantom AI for the current Wine game"); pill.setTextSize(16);
        pill.setTextColor(0xffffffff); pill.setGravity(Gravity.CENTER); pill.setBackgroundColor(0xe6304776);
        int size = dp(activity, 48);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(size, size, Gravity.END | Gravity.CENTER_VERTICAL);
        params.setMargins(dp(activity, 8), 0, dp(activity, 8), 0);
        pill.setOnClickListener(v -> {
            Game game = resolve(activity);
            if (game == null) {
                Toast.makeText(activity, "The current Wine game is not ready. Open AI from the game's settings instead.", Toast.LENGTH_LONG).show();
                return;
            }
            PhantomAiActivity.launchBound(activity, game.id, game.name, game.prefix);
        });
        root.addView(pill, params);
    }

    public static void detach(Activity activity) {
        if (activity == null) return;
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        View pill = content.findViewWithTag(TAG);
        if (pill != null && pill.getParent() instanceof ViewGroup) ((ViewGroup) pill.getParent()).removeView(pill);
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
    private static int dp(Activity activity, int value) { return Math.round(value * activity.getResources().getDisplayMetrics().density); }
}
