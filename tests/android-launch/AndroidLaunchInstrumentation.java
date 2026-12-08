package com.phantom.launchtest;

import android.app.Activity;
import android.app.Application;
import android.app.Instrumentation;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Bundle;
import android.widget.TextView;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;

/** Runs the APK's real DEX classes on Android, without the native GameHub Application. */
public final class AndroidLaunchInstrumentation extends Instrumentation {
    private static final String STRATEGY =
            "com.xj.landscape.launcher.launcher.strategy.InstalledAppLaunchStrategy";
    private int passed;
    private Method launch;

    @Override public void onCreate(Bundle args) { super.onCreate(args); start(); }

    private void expect(String name, boolean condition) {
        if (!condition) throw new AssertionError(name);
        passed++;
    }

    private void result(String name, Object value, String kind) {
        expect(name, value.getClass().getSimpleName().equals(kind));
    }

    private Object launch(Context context, String pkg) throws Exception {
        return launch.invoke(null, context, pkg);
    }

    @Override public void onStart() {
        Bundle output = new Bundle();
        try {
            Context context = getTargetContext();
            Class<?> strategy = Class.forName(STRATEGY);
            launch = strategy.getMethod("launch", Context.class, String.class);
            result("null package", launch(context, null), "Failure");
            result("empty package", launch(context, ""), "Failure");
            result("removed package", launch(context, "com.phantom.missing.regression"), "Failure");
            result("installed package without launcher", launch(context, context.getPackageName()), "Failure");

            for (boolean denied : new boolean[] {false, true}) {
                Context failing = new ContextWrapper(context) {
                    @Override public void startActivity(Intent intent) {
                        if (denied) throw new SecurityException("launch denied regression");
                        throw new ActivityNotFoundException("uninstalled during launch regression");
                    }
                };
                Object failure = launch(failing, "com.android.settings");
                result("startActivity failure", failure, "Failure");
                Exception cause = (Exception) failure.getClass().getMethod("a").invoke(failure);
                expect("original launch exception retained", denied
                        ? cause instanceof SecurityException : cause instanceof ActivityNotFoundException);
            }

            // Exercise the public AppLauncher API used by the other existing strategies.
            Class<?> launcherClass = Class.forName("com.xj.landscape.launcher.launcher.AppLauncher");
            Object launcher = launcherClass.getField("a").get(null);
            Method publicLaunch = launcherClass.getMethod("v", Context.class, String.class);
            result("caller API null", publicLaunch.invoke(launcher, context, null), "Failure");
            final Intent[] started = new Intent[1];
            Context recording = new ContextWrapper(context) {
                @Override public void startActivity(Intent intent) {
                    started[0] = intent;
                    super.startActivity(intent);
                }
            };
            result("application context launch", publicLaunch.invoke(launcher, recording, "com.android.settings"), "Success");
            expect("new task flag", (started[0].getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
            expect("resolved package", started[0].getComponent().getPackageName().equals("com.android.settings"));

            Activity activity = startActivitySync(new Intent(context, FixtureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            result("activity context launch", publicLaunch.invoke(launcher, activity, "com.android.settings"), "Success");

            // Initialize only utilcode's application reference; native GameHub startup is excluded.
            Class<?> utils = Class.forName("com.blankj.utilcode.util.Utils");
            for (Field field : utils.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && field.getType() == Application.class) {
                    field.setAccessible(true);
                    field.set(null, context.getApplicationContext());
                }
            }
            Class<?> paramsClass = Class.forName("com.xj.common.service.bean.GameStartupParams");
            Class<?> configClass = Class.forName("com.xj.launch.strategy.api.LauncherConfig");
            Constructor<?> constructor = null;
            for (Constructor<?> candidate : configClass.getConstructors()) {
                if (candidate.getParameterTypes().length == 12) constructor = candidate;
            }
            if (constructor == null) throw new AssertionError("LauncherConfig constructor");
            Object config = constructor.newInstance(1502, paramsClass.getConstructor().newInstance(),
                    "com.android.settings", "mobile_install_regression", "",
                    Collections.emptyList(), Collections.emptyList(), null, null, null, null, false);
            Class<?> selected = (Class<?>) launcherClass.getMethod("g", int.class).invoke(launcher, 1502);
            final Object[] strategyResult = new Object[1];
            runOnMainSync(() -> {
                try {
                    strategyResult[0] = selected.getMethod("a", configClass)
                            .invoke(selected.getConstructor().newInstance(), config);
                } catch (Exception error) { throw new RuntimeException(error); }
            });
            result("imported type 1502 without a controller", strategyResult[0], "Success");
            activity.finish();
            output.putString("stream", "PHANTOM_LAUNCH_TESTS_OK: " + passed + " assertions\n");
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            output.putString("stream", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    public static final class FixtureActivity extends Activity {
        @Override public void onCreate(Bundle state) {
            super.onCreate(state);
            TextView text = new TextView(this);
            text.setText("Phantom Android launch regression fixture");
            setContentView(text);
        }
    }
}
