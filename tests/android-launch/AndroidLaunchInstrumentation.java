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
import java.lang.reflect.Proxy;
import java.util.Collections;

/** Runs the APK's real DEX classes on Android, without the native GameHub Application. */
public final class AndroidLaunchInstrumentation extends Instrumentation {
    private static final String STRATEGY =
            "com.xj.landscape.launcher.launcher.strategy.InstalledAppLaunchStrategy";
    private int passed;
    private Method launch;

    private static final class RecordingApplication extends Application {
        Intent started;
        int starts;
        RecordingApplication(Context context) { attachBaseContext(context); }
        @Override public void startActivity(Intent intent) {
            started = intent;
            starts++;
            super.startActivity(intent);
        }
    }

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
            // Initialize only utilcode's application reference; native GameHub startup is excluded.
            RecordingApplication application = new RecordingApplication(context);
            Class<?> utils = Class.forName("com.blankj.utilcode.util.Utils");
            for (Field field : utils.getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) && field.getType() == Application.class) {
                    field.setAccessible(true);
                    field.set(null, application);
                }
            }
            int aiPassed = 0;
            for (String check : new String[] {"AiEngineChecks", "AiToolsChecks", "AiMenuChecks"}) {
                aiPassed += (Integer) Class.forName("com.phantom.ai." + check)
                        .getMethod("run", Context.class).invoke(null, context);
            }
            Activity aiActivity = launchAi(context);
            waitForIdleSync();
            final int[] uiChecks = new int[1];
            final Throwable[] aiUiError = new Throwable[1];
            runOnMainSync(() -> {
                try {
                    uiChecks[0] = (Integer) Class.forName("com.phantom.ai.AiToolsChecks")
                            .getMethod("exerciseUi", Activity.class).invoke(null, aiActivity);
                } catch (Throwable error) { aiUiError[0] = error; }
            });
            if (aiUiError[0] != null) throw new AssertionError("Assistant UI", aiUiError[0]);
            aiPassed += uiChecks[0];
            waitForIdleSync();
            runOnMainSync(() -> {
                try {
                    uiChecks[0] = (Integer) Class.forName("com.phantom.ai.AiToolsChecks")
                            .getMethod("exerciseProviderClosed", Activity.class).invoke(null, aiActivity);
                } catch (Throwable error) { aiUiError[0] = error; }
            });
            if (aiUiError[0] != null) throw new AssertionError("Provider dialog dismissal", aiUiError[0]);
            aiPassed += uiChecks[0];
            aiPassed += (Integer) Class.forName("com.phantom.ai.AiToolsChecks")
                    .getMethod("exerciseApproval", Activity.class).invoke(null, aiActivity);
            aiPassed += aiCheck(aiActivity, "exerciseHistoryPrepare");
            runOnMainSync(aiActivity::finish);
            waitForIdleSync();
            Activity restoredAi = launchAi(context);
            aiPassed += aiCheck(restoredAi, "exerciseHistoryRestored");
            runOnMainSync(restoredAi::finish);
            waitForIdleSync();
            Activity clearedAi = launchAi(context);
            aiPassed += aiCheck(clearedAi, "exerciseHistoryCleared");
            waitForIdleSync();
            getUiAutomation().waitForIdle(1000, 10000);
            android.graphics.Bitmap aiScreenshot = getUiAutomation().takeScreenshot();
            if (aiScreenshot == null) throw new AssertionError("Missing assistant screenshot");
            try (java.io.FileOutputStream file = new java.io.FileOutputStream(
                    new java.io.File(context.getCacheDir(), "ai-assistant.png"))) {
                if (!aiScreenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, file))
                    throw new AssertionError("Assistant screenshot encoding");
            } finally { aiScreenshot.recycle(); }
            runOnMainSync(clearedAi::finish);
            int maliPassed = 0;
            for (String check : new String[] {"MaliRuntimeChecks", "MaliSettingsChecks"}) {
                maliPassed += (Integer) Class.forName("com.phantom.mali." + check)
                        .getMethod("run", Context.class).invoke(null, context);
            }
            Activity maliActivity = startActivitySync(new Intent(context, FixtureActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            final Throwable[] fixtureError = new Throwable[1];
            runOnMainSync(() -> {
                try {
                    Class.forName("com.phantom.mali.MaliSettingsChecks")
                            .getMethod("showFixture", Activity.class).invoke(null, maliActivity);
                } catch (Throwable error) { fixtureError[0] = error; }
            });
            if (fixtureError[0] != null) throw new AssertionError("Mali controls fixture", fixtureError[0]);
            waitForIdleSync();
            getUiAutomation().waitForIdle(1000, 10000);
            android.graphics.Bitmap screenshot = getUiAutomation().takeScreenshot();
            if (screenshot == null) throw new AssertionError("Missing Mali controls screenshot");
            try (java.io.FileOutputStream file = new java.io.FileOutputStream(
                    new java.io.File(context.getCacheDir(), "mali-controls.png"))) {
                if (!screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, file))
                    throw new AssertionError("Mali screenshot encoding");
            } finally { screenshot.recycle(); }
            runOnMainSync(maliActivity::finish);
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

            // Execute the same entry called by MyGamesView$launchGame$1, not just its strategy.
            Class<?> tableClass = Class.forName("com.xj.common.data.table.GameLibraryTable");
            Class<?> helperClass = Class.forName("com.xj.landscape.launcher.ui.main.me.GameAppLauncherHelper");
            Class<?> activityClass = Class.forName("androidx.appcompat.app.AppCompatActivity");
            Class<?> function1 = Class.forName("kotlin.jvm.functions.Function1");
            Class<?> function2 = Class.forName("kotlin.jvm.functions.Function2");
            Object helper = helperClass.getField("a").get(null);
            Method homeLaunch = helperClass.getMethod("w", activityClass, tableClass, function2, function1, function1);
            Object callback = Proxy.newProxyInstance(function1.getClassLoader(), new Class<?>[] {function1},
                    (proxy, method, args) -> { throw new AssertionError("Imported launch invoked server/DB callback"); });
            Object fetch = Proxy.newProxyInstance(function2.getClassLoader(), new Class<?>[] {function2},
                    (proxy, method, args) -> { throw new AssertionError("Imported launch fetched server startup params"); });
            Object[] homeActivity = new Object[1];
            runOnMainSync(() -> {
                try { homeActivity[0] = activityClass.getConstructor().newInstance(); }
                catch (Exception error) { throw new RuntimeException(error); }
            });
            Constructor<?> tableConstructor = tableClass.getConstructor(long.class, String.class, int.class,
                    String.class, Integer.class, String.class, String.class, String.class,
                    java.sql.Date.class, boolean.class, int.class);
            Class<?> gameTypeClass = Class.forName("com.xj.common.service.bean.GameType");
            int importedType = (Integer) gameTypeClass.getMethod("getValue")
                    .invoke(gameTypeClass.getField("MOBILE_INSTALL_APP").get(null));
            for (String data : new String[] {"{\"name\":\"Regression\"}",
                    "{\"name\":\"Regression\",\"game_startup_params\":[],\"curStartupParams\":{\"start_type\":1501}}"}) {
                for (String pkg : new String[] {"com.android.settings", "com.phantom.missing.regression",
                        context.getPackageName()}) {
                    Object table = tableConstructor.newInstance(1L, "regression", 1502, pkg, -1,
                            "", "mobile_install_regression", data, null, false, importedType);
                    int previousStarts = application.starts;
                    runOnMainSync(() -> {
                        try { homeLaunch.invoke(helper, homeActivity[0], table, fetch, callback, callback); }
                        catch (Exception error) { throw new RuntimeException(error); }
                    });
                    boolean installed = pkg.equals("com.android.settings");
                    expect("home launch count: " + pkg, application.starts == previousStarts + (installed ? 1 : 0));
                    if (installed) {
                        expect("home resolves saved package", application.started.getComponent().getPackageName().equals(pkg));
                        expect("home new task flag", (application.started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
                    }
                }
            }
            // Leave the final successful home launch visible for the runner's screenshot/dumpsys checks.
            Object homeTable = tableConstructor.newInstance(1L, "regression", 1502, "com.android.settings", -1,
                    "", "mobile_install_regression", "{\"name\":\"Regression\"}", null, false, importedType);
            runOnMainSync(() -> {
                try { homeLaunch.invoke(helper, homeActivity[0], homeTable, fetch, callback, callback); }
                catch (Exception error) { throw new RuntimeException(error); }
            });
            activity.finish();
            output.putString("stream", "PHANTOM_LAUNCH_TESTS_OK: " + passed + " assertions\n"
                    + "PHANTOM_MALI_TESTS_OK: " + maliPassed + " assertions\n"
                    + "PHANTOM_AI_TESTS_OK: " + aiPassed + " assertions\n");
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            output.putString("stream", android.util.Log.getStackTraceString(error));
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private Activity launchAi(Context context) {
        return startActivitySync(new Intent().setClassName(context, "com.phantom.ai.PhantomAiActivity")
                .putExtra("com.phantom.ai.GAME_ID", "ai_regression")
                .putExtra("com.phantom.ai.GAME_NAME", "The Witcher 3: Wild Hunt — Complete Edition")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private int aiCheck(Activity activity, String method) throws Exception {
        waitForIdleSync();
        int[] count = {0}; Throwable[] failure = {null};
        runOnMainSync(() -> {
            try {
                if (activity.getResources().getConfiguration().orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE)
                    throw new AssertionError("Assistant must open in landscape");
                count[0] = (Integer) Class.forName("com.phantom.ai.AiToolsChecks")
                        .getMethod(method, Activity.class).invoke(null, activity);
            } catch (Throwable error) { failure[0] = error; }
        });
        if (failure[0] != null) throw new AssertionError(method, failure[0]);
        return count[0];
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
