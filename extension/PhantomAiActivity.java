package com.phantom.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Native SDK-only UI; no dependency on the base application's Application or resource IDs. */
public final class PhantomAiActivity extends Activity implements PhantomAiSession.Listener {
    static final String EXTRA_GAME_ID = "com.phantom.ai.GAME_ID";
    static final String EXTRA_GAME_NAME = "com.phantom.ai.GAME_NAME";
    static final String EXTRA_PREFIX = "com.phantom.ai.WINE_PREFIX";
    private static final int MAX_CHAT_CHARS = 36000;
    private PhantomAiSession session;
    private LinearLayout messages;
    private ScrollView scroll;
    private EditText input;
    private Button send, cancel, settings;
    private TextView status;
    private CheckBox consent;
    private AlertDialog reviewDialog;
    private AlertDialog settingsDialog;
    private String gameId, gameName;
    private boolean stopped;
    private int chatChars;

    public static void launch(Context context, String gameId, String gameName) {
        launchBound(context, gameId, gameName, null);
    }

    static void launchBound(Context context, String gameId, String gameName, File prefix) {
        Intent intent = new Intent(context, PhantomAiActivity.class);
        intent.putExtra(EXTRA_GAME_ID, PhantomAiTools.validGameId(gameId) ? gameId : "");
        intent.putExtra(EXTRA_GAME_NAME, gameName == null ? "" : clip(gameName, 180));
        if (prefix != null) intent.putExtra(EXTRA_PREFIX, prefix.getAbsolutePath());
        if (!(context instanceof Activity)) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        gameId = getIntent().getStringExtra(EXTRA_GAME_ID);
        if (!PhantomAiTools.validGameId(gameId)) gameId = "";
        gameName = getIntent().getStringExtra(EXTRA_GAME_NAME);
        if (gameName == null || gameName.isEmpty()) gameName = gameId.isEmpty() ? "No game selected" : gameId;
        gameName = clip(gameName, 180);
        File prefix = null;
        String prefixPath = getIntent().getStringExtra(EXTRA_PREFIX);
        try {
            if (prefixPath != null && PhantomAiTools.confined(getFilesDir(), new File(prefixPath))) prefix = new File(prefixPath);
        } catch (Exception ignored) { /* Unverified paths never become log roots. */ }
        buildUi();
        session = new PhantomAiSession(this, gameId, new PhantomAiTools(this, gameId, prefix, approval()));
        addMessage("Assistant", "Ask about compatibility, installed components, settings or Wine/Box64/DXVK errors. "
                + "The assistant can propose settings changes, but each change requires your confirmation in an app dialog. "
                + "Replies and logs are untrusted; no commands are executed. "
                + (gameId.isEmpty() ? "Open from a PC game's settings or the Wine overlay to enable game tools." : "Current game: " + gameName + " [" + gameId + "]."));
        refreshStatus();
    }

    private void buildUi() {
        LinearLayout root = column(); root.setPadding(dp(14), dp(10), dp(14), dp(10));
        root.setBackgroundColor(0xff131722);
        TextView title = text("Phantom AI · " + gameName, 19); title.setTypeface(null, Typeface.BOLD); root.addView(title);
        LinearLayout top = new LinearLayout(this);
        Button back = button("Back"); back.setOnClickListener(v -> finish()); top.addView(back);
        settings = button("Provider settings"); settings.setOnClickListener(v -> showSettings());
        Button clear = button("New chat"); clear.setOnClickListener(v -> {
            session.close();
            File prefix = null;
            try {
                String path = getIntent().getStringExtra(EXTRA_PREFIX);
                if (path != null && PhantomAiTools.confined(getFilesDir(), new File(path))) prefix = new File(path);
            } catch (Exception ignored) { }
            dismissReview();
            session = new PhantomAiSession(this, gameId, new PhantomAiTools(this, gameId, prefix, approval()));
            messages.removeAllViews(); chatChars = 0; onBusy(false); refreshStatus();
        }); top.addView(clear); root.addView(top); root.addView(settings);
        status = text("", 12); root.addView(status);
        consent = new CheckBox(this); consent.setTextColor(0xffeeeeee);
        consent.setText("Send this chat and requested device/game settings/log excerpts to my configured provider. Never send API keys in chat.");
        root.addView(consent);
        scroll = new ScrollView(this); messages = column(); scroll.addView(messages);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        input = new EditText(this); input.setTextColor(0xffeeeeee); input.setHintTextColor(0xffaaaaaa);
        input.setHint("Message (up to 6000 characters)"); input.setMinLines(2); input.setMaxLines(4);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6000)}); input.setSaveEnabled(false); root.addView(input);
        LinearLayout actions = new LinearLayout(this);
        send = button("Send"); send.setOnClickListener(v -> sendMessage()); actions.addView(send);
        cancel = button("Cancel request"); cancel.setEnabled(false); cancel.setOnClickListener(v -> {
            session.cancel(); dismissReview(); status.setText("Cancelled. No pending proposal is authorized.");
        }); actions.addView(cancel); root.addView(actions); setContentView(root);
    }

    private void sendMessage() {
        if (!consent.isChecked()) { toast("Allow provider data sharing before sending."); return; }
        String message = input.getText().toString().trim();
        if (message.isEmpty()) return;
        if (session.send(message, this)) {
            addMessage("You", PhantomAiTools.redact(message)); input.setText("");
        }
    }

    private void refreshStatus() {
        try {
            PhantomAiSettings.Value value = PhantomAiSettings.load(this);
            status.setText(value.hasKey ? "Ready · " + value.model + (gameId.isEmpty() ? " · No game bound" : " · Game-bound tools")
                    : "Set an HTTPS provider URL, model and API key in Provider settings.");
        } catch (Exception error) { status.setText("Provider settings unavailable. Open settings to configure again."); }
    }

    private void showSettings() {
        final PhantomAiSettings.Value value;
        try { value = PhantomAiSettings.load(this); }
        catch (Exception error) { toast("Cannot read encrypted provider settings."); return; }
        LinearLayout form = column(); form.setPadding(dp(20), dp(8), dp(20), dp(8));
        form.addView(newLabel("OpenAI-compatible HTTPS base URL (e.g. https://api.openai.com/v1). Your key is sent only to this provider. Changing provider clears the old key unless you enter a replacement."));
        EditText endpoint = field("HTTPS URL", value.endpoint, 2048, false); form.addView(endpoint);
        EditText model = field("Model", value.model, 128, false); form.addView(model);
        EditText key = field(value.hasKey ? "API key stored; leave blank to retain" : "API key", "", 4096, true); form.addView(key);
        form.addView(newLabel("Key encrypted by AndroidKeyStore AES-GCM. Never shown, exported or included in tools. Chat history stays in memory and is cleared when this screen closes. No telemetry."));
        ScrollView holder = new ScrollView(this); holder.addView(form);
        settingsDialog = new AlertDialog.Builder(this).setTitle("AI provider settings").setView(holder)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", (d, w) -> key.setText(""))
                .setNeutralButton("Delete saved key", null).create();
        settingsDialog.setOnDismissListener(d -> key.setText(""));
        settingsDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        settingsDialog.setOnShowListener(d -> {
            settingsDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    session.cancel(); dismissReview();
                    PhantomAiSettings.save(this, endpoint.getText().toString().trim(), model.getText().toString().trim(), key.getText().toString());
                    resetProviderSession();
                    key.setText(""); settingsDialog.dismiss(); refreshStatus(); toast("Provider settings saved.");
                } catch (Exception error) { toast("Could not save. Use a valid HTTPS URL and model; re-enter the key if needed."); }
            });
            settingsDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try {
                    session.cancel(); dismissReview(); PhantomAiSettings.clearKey(this); key.setText("");
                    resetProviderSession();
                    settingsDialog.dismiss(); refreshStatus(); toast("Saved API key deleted.");
                } catch (Exception error) { toast("Could not delete saved key."); }
            });
        }); settingsDialog.show();
    }

    private EditText field(String hint, String value, int limit, boolean secret) {
        EditText edit = new EditText(this); edit.setHint(hint); edit.setSingleLine(true);
        edit.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)});
        edit.setSaveEnabled(false); edit.setText(value);
        if (android.os.Build.VERSION.SDK_INT >= 26) edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        return edit;
    }

    private void resetProviderSession() {
        session.close();
        File prefix = null;
        try {
            String path = getIntent().getStringExtra(EXTRA_PREFIX);
            if (path != null && PhantomAiTools.confined(getFilesDir(), new File(path))) prefix = new File(path);
        } catch (Exception ignored) { }
        session = new PhantomAiSession(this, gameId, new PhantomAiTools(this, gameId, prefix, approval()));
        consent.setChecked(false); messages.removeAllViews(); chatChars = 0; onBusy(false);
        addMessage("Local", "Provider settings changed. A new conversation has started; review data-sharing consent before sending.");
    }

    private PhantomAiTools.Approval approval() {
        return new PhantomAiTools.Approval() {
            @Override public boolean approve(PhantomAiTools.Proposal proposal, PhantomAiSession.Cancellation cancellation) throws Exception {
                return review(proposal, cancellation);
            }
            @Override public void completed(boolean applied, String message) {
                runOnUiThread(() -> { if (!isFinishing()) addMessage(applied ? "Settings saved" : "Settings not saved", message); });
            }
        };
    }

    private boolean review(PhantomAiTools.Proposal proposal, PhantomAiSession.Cancellation cancellation) throws Exception {
        CountDownLatch answer = new CountDownLatch(1); AtomicBoolean approved = new AtomicBoolean(false);
        long deadline = SystemClock.elapsedRealtime() + 120000;
        final AlertDialog[] ownedDialog = new AlertDialog[1];
        runOnUiThread(() -> {
            if (stopped || isFinishing() || cancellation.isCancelled()) { answer.countDown(); return; }
            TextView diff = new TextView(this); diff.setText(proposal.diff); diff.setTextIsSelectable(true);
            diff.setPadding(dp(16), dp(12), dp(16), dp(12)); diff.setTypeface(Typeface.MONOSPACE);
            ScrollView holder = new ScrollView(this); holder.addView(diff);
            reviewDialog = new AlertDialog.Builder(this).setTitle("Review game settings · " + gameName).setView(holder)
                    .setPositiveButton("Confirm these changes", (d, w) -> {
                        if (!stopped && !cancellation.isCancelled() && SystemClock.elapsedRealtime() < deadline) approved.set(true);
                        answer.countDown();
                    }).setNegativeButton("Reject", (d, w) -> answer.countDown()).create();
            reviewDialog.setOnDismissListener(d -> answer.countDown()); reviewDialog.setCanceledOnTouchOutside(false);
            reviewDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            reviewDialog.show();
            ownedDialog[0] = reviewDialog;
        });
        try {
            while (!answer.await(100, TimeUnit.MILLISECONDS)) {
                cancellation.throwIfCancelled();
                if (SystemClock.elapsedRealtime() >= deadline) return false;
            }
            cancellation.throwIfCancelled(); return approved.get() && SystemClock.elapsedRealtime() < deadline;
        } finally {
            runOnUiThread(() -> {
                AlertDialog dialog = ownedDialog[0];
                if (dialog != null) {
                    dialog.dismiss();
                    if (reviewDialog == dialog) reviewDialog = null;
                }
            });
        }
    }

    private void dismissReview() { if (reviewDialog != null) { reviewDialog.dismiss(); reviewDialog = null; } }

    private void addMessage(String role, String content) {
        String safe = clip(content, 12000);
        while (messages.getChildCount() >= 24 || chatChars + safe.length() > MAX_CHAT_CHARS) {
            if (messages.getChildCount() == 0) break;
            TextView old = (TextView) messages.getChildAt(0); chatChars -= old.getText().length(); messages.removeViewAt(0);
        }
        TextView view = text(role + "\n" + safe, 15); view.setTextIsSelectable(true); view.setPadding(0, dp(8), 0, dp(10));
        messages.addView(view); chatChars += view.getText().length(); scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override public void onReply(String message) { if (!stopped) addMessage("Assistant", message); }
    @Override public void onError(String message) { if (!stopped) { addMessage("Error", message); status.setText(message); } }
    @Override public void onBusy(boolean busy) {
        if (isFinishing()) return;
        send.setEnabled(!busy); cancel.setEnabled(busy); settings.setEnabled(!busy);
        if (busy) status.setText("Requesting provider / waiting for tools…"); else refreshStatus();
    }
    @Override protected void onStart() { super.onStart(); stopped = false; }
    @Override protected void onStop() {
        stopped = true; if (session != null) session.cancel(); dismissReview();
        if (settingsDialog != null) settingsDialog.dismiss(); super.onStop();
    }
    @Override protected void onDestroy() { if (session != null) session.close(); super.onDestroy(); }
    private TextView text(String value, int size) { TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(0xffeeeeee); return view; }
    private TextView newLabel(String value) { TextView view = new TextView(this); view.setText(value); view.setPadding(0, dp(8), 0, dp(8)); return view; }
    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }
    private Button button(String label) { Button button = new Button(this); button.setText(label); return button; }
    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static String clip(String text, int limit) { return text.length() > limit ? text.substring(0, limit) + "\n[truncated]" : text; }
}
