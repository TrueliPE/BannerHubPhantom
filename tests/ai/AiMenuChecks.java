package com.phantom.ai;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.res.XmlResourceParser;
import android.os.Handler;
import android.os.Looper;
import android.util.Xml;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Exercises the real sidebar row and production binding, without launching native Wine. */
public final class AiMenuChecks {
    private static final class MenuActivity extends Activity {
        Intent launched;
        int launches;
        MenuActivity(Context base) { attachBaseContext(base); }
        @Override public Object getSystemService(String name) {
            return Context.WINDOW_SERVICE.equals(name)
                    ? getBaseContext().getSystemService(name) : super.getSystemService(name);
        }
        @Override public void startActivity(Intent intent) { launched = intent; launches++; }
    }

    public static int run(Context context) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        Throwable[] failure = {null};
        int[] checks = {0};
        new Handler(Looper.getMainLooper()).post(() -> {
            try { checks[0] = exercise(context); }
            catch (Throwable error) { failure[0] = error; }
            finally { done.countDown(); }
        });
        if (!done.await(20, TimeUnit.SECONDS)) throw new AssertionError("Sidebar menu timed out");
        if (failure[0] != null) throw new AssertionError("Sidebar menu", failure[0]);
        return checks[0];
    }

    private static int exercise(Context base) throws Exception {
        MenuActivity activity = new MenuActivity(base);
        activity.setIntent(new Intent().putExtra("gameId", "menu-game").putExtra("gameName", "Menu Game"));
        Context resources = new ContextWrapper(activity) {
            @Override public String getPackageName() { return "com.phantom.bannerhub"; }
        };
        int layout = resources.getResources().getIdentifier("winemu_sidebar_controls_fragment", "layout", resources.getPackageName());
        if (layout == 0) throw new AssertionError("Missing native sidebar resource");
        View row = null;
        XmlResourceParser parser = resources.getResources().getLayout(layout);
        try {
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.getEventType() == org.xmlpull.v1.XmlPullParser.START_TAG
                        && "ai.gameMenu".equals(parser.getAttributeValue("http://schemas.android.com/apk/res/android", "tag"))) {
                    row = (View) Class.forName("com.xj.winemu.view.SidebarClickItemView")
                            .getConstructor(Context.class, android.util.AttributeSet.class)
                            .newInstance(resources, Xml.asAttributeSet(parser));
                    break;
                }
            }
        } finally { parser.close(); }
        if (row == null) throw new AssertionError("Missing Phantom AI native menu row");
        LinearLayout root = new LinearLayout(resources); root.addView(row);
        Class.forName("com.phantom.ai.PhantomAiGameMenu").getMethod("bind", View.class).invoke(null, root);
        clickUntilLaunch(row, activity);
        if (activity.launched == null || activity.launches != 1) throw new AssertionError("Native menu must launch AI once");
        Intent launch = activity.launched;
        if (!"com.phantom.ai.PhantomAiActivity".equals(launch.getComponent().getClassName()))
            throw new AssertionError("Wrong menu destination");
        if (!"menu-game".equals(launch.getStringExtra("com.phantom.ai.GAME_ID"))
                || !"Menu Game".equals(launch.getStringExtra("com.phantom.ai.GAME_NAME")))
            throw new AssertionError("Menu lost game identity");
        if (root.getChildCount() != 1) throw new AssertionError("Menu binding must not add overlay controls");
        Class.forName("com.phantom.ai.PhantomAiGameMenu").getMethod("bind", View.class).invoke(null, root);
        activity.launched = null;
        clickUntilLaunch(row, activity);
        if (activity.launches != 2) throw new AssertionError("Rebinding must not duplicate listeners");
        return 6;
    }

    private static void clickUntilLaunch(View view, MenuActivity activity) {
        if (activity.launched != null) return;
        if (view.isClickable()) view.performClick();
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount() && activity.launched == null; i++)
                clickUntilLaunch(group.getChildAt(i), activity);
        }
    }
}
