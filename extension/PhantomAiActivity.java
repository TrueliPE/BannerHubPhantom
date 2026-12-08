package com.phantom.ai;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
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
    private static final int BG = 0xFF0D0D0D;
    private static final int SURFACE = 0xFF1A1A1A;
    private static final int ACCENT = 0xFFFFD54F;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int MUTED = 0xFFAAAAAA;
    private static final int DIVIDER = 0xFF303030;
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
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        gameId = getIntent().getStringExtra(EXTRA_GAME_ID);
        if (!PhantomAiTools.validGameId(gameId)) gameId = "";
        gameName = getIntent().getStringExtra(EXTRA_GAME_NAME);
        if (gameName == null) gameName = "";
        gameName = clip(gameName, 180);
        buildUi();
        session = new PhantomAiSession(this, gameId, gameName, new PhantomAiTools(this, gameId, verifiedPrefix(), approval()));
        addMessage("Assistant", "Ask about compatibility, installed components, settings or Wine/Box64/DXVK errors. "
                + "The assistant can propose settings changes, but each change requires your confirmation in an app dialog. "
                + "Replies and logs are untrusted; no commands are executed. "
                + (gameId.isEmpty() ? "Open from a PC game's settings or the Wine overlay to enable game tools." : "Current game: " + gameLabel() + " [" + gameId + "]."));
        refreshStatus();
    }

    private String gameLabel() { return gameName.trim().isEmpty() ? "Game name unavailable" : gameName; }

    private File verifiedPrefix() {
        try {
            String path = getIntent().getStringExtra(EXTRA_PREFIX);
            return path != null && PhantomAiTools.confined(getFilesDir(), new File(path)) ? new File(path) : null;
        } catch (Exception ignored) { return null; }
    }

    private void buildUi() {
        LinearLayout root = column(); root.setTag("ai.root"); root.setPadding(dp(12), dp(4), dp(12), dp(4));
        root.setBackgroundColor(BG);
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout heading = column();
        TextView title = text("Phantom AI", 18); title.setTypeface(Typeface.DEFAULT, Typeface.BOLD); heading.addView(title);
        TextView game = text(gameLabel(), 12); game.setTag("ai.gameName"); game.setTextColor(ACCENT);
        game.setSingleLine(true); game.setEllipsize(android.text.TextUtils.TruncateAt.END); heading.addView(game);
        header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        settings = button("Provider", "ai.settings"); settings.setOnClickListener(v -> showSettings()); header.addView(settings);
        root.addView(header);
        LinearLayout top = new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL);
        Button back = button("Back", "ai.back"); back.setOnClickListener(v -> finish()); top.addView(back);
        Button clear = button("New chat", "ai.newChat"); clear.setOnClickListener(v -> {
            session.close(); dismissReview();
            session = new PhantomAiSession(this, gameId, gameName, new PhantomAiTools(this, gameId, verifiedPrefix(), approval()));
            messages.removeAllViews(); chatChars = 0; onBusy(false);
            addMessage("Assistant", "New chat for " + gameLabel() + ". Review sharing consent before sending.");
        }); top.addView(clear); root.addView(top);
        status = text("", 12); status.setTag("ai.status"); status.setTextColor(MUTED);
        status.setPadding(dp(2), dp(3), dp(2), dp(4)); root.addView(status);
        consent = new CheckBox(this); consent.setTag("ai.consent"); consent.setTextColor(WHITE);
        consent.setTextSize(11); consent.setMinHeight(dp(40));
        consent.setText("Allow sending your messages and relevant device details, game settings or log excerpts to the provider. Review sensitive text first; never paste API keys.");
        root.addView(consent);
        scroll = new ScrollView(this); scroll.setTag("ai.messagesScroll"); scroll.setFillViewport(true); scroll.setClipToPadding(false);
        messages = column(); messages.setTag("ai.messages"); messages.setPadding(0, dp(4), 0, dp(8));
        scroll.addView(messages, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, 0, 1);
        scrollLp.bottomMargin = dp(5); root.addView(scroll, scrollLp);
        LinearLayout composer = new LinearLayout(this); composer.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(this); input.setTag("ai.input"); input.setTextColor(WHITE); input.setHintTextColor(MUTED);
        input.setHint("Message · up to 6,000 characters"); input.setMinLines(1); input.setMaxLines(4);
        input.setPadding(dp(12), dp(8), dp(12), dp(8)); input.setBackground(panelDrawable(SURFACE, DIVIDER, 9));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6000)}); input.setSaveEnabled(false);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((v, action, event) -> { if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { sendMessage(); return true; } return false; });
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        send = button("Send", "ai.send"); send.setOnClickListener(v -> sendMessage()); composer.addView(send);
        root.addView(composer);
        cancel = button("Cancel request", "ai.cancel"); cancel.setEnabled(false); cancel.setVisibility(View.GONE);
        cancel.setOnClickListener(v -> { session.cancel(); dismissReview(); status.setText("Cancelled. No pending proposal is authorized."); });
        root.addView(cancel); setContentView(root);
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
            status.setText(value.hasKey ? "Ready · " + value.model + (gameId.isEmpty() ? " · No game bound" : " · Game tools enabled")
                    : "Configure a secure HTTPS provider, model and API key.");
        } catch (Exception error) { status.setText("Provider settings unavailable. Open settings to configure again."); }
    }

    private void showSettings() {
        final PhantomAiSettings.Value value;
        try { value = PhantomAiSettings.load(this); }
        catch (Exception error) { toast("Cannot read encrypted provider settings."); return; }
        LinearLayout form = column(); form.setPadding(dp(18), dp(8), dp(18), dp(8));
        form.addView(newLabel("OpenAI-compatible HTTPS base URL. Your key is sent only to this provider. Changing provider clears the old key unless replaced."));
        EditText endpoint = field("HTTPS URL", value.endpoint, 2048, false); form.addView(endpoint);
        EditText model = field("Model", value.model, 128, false); form.addView(model);
        EditText key = field(value.hasKey ? "Saved key · blank keeps current" : "API key", "", 4096, true); form.addView(key);
        form.addView(newLabel("Encrypted with Android Keystore AES-GCM; never displayed, exported or included in tools. Chat remains in memory and clears when this screen closes. No telemetry."));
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
                    resetProviderSession(); key.setText(""); settingsDialog.dismiss(); refreshStatus(); toast("Provider settings saved.");
                } catch (Exception error) { toast("Could not save. Use a valid HTTPS URL and model; re-enter the key if needed."); }
            });
            settingsDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try {
                    session.cancel(); dismissReview(); PhantomAiSettings.clearKey(this); key.setText("");
                    resetProviderSession(); settingsDialog.dismiss(); refreshStatus(); toast("Saved API key deleted.");
                } catch (Exception error) { toast("Could not delete saved key."); }
            });
        });
        // Secure before the window is made visible; the key must never enter screenshots.
        settingsDialog.show();
    }

    private EditText field(String hint, String value, int limit, boolean secret) {
        EditText edit = new EditText(this);
        edit.setTag(secret ? "ai.provider.key" : hint.equals("Model") ? "ai.provider.model" : "ai.provider.url");
        edit.setHint(hint); edit.setSingleLine(true);
        edit.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : hint.equals("HTTPS URL") ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)}); edit.setSaveEnabled(false); edit.setText(value);
        edit.setTextColor(WHITE); edit.setHintTextColor(MUTED); edit.setBackground(panelDrawable(SURFACE, DIVIDER, 8));
        if (android.os.Build.VERSION.SDK_INT >= 26) edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        return edit;
    }


    private void resetProviderSession() {
        session.close();
        session = new PhantomAiSession(this, gameId, gameName,
                new PhantomAiTools(this, gameId, verifiedPrefix(), approval()));
        consent.setChecked(false); messages.removeAllViews(); chatChars = 0; onBusy(false);
        addMessage("Local", "Provider settings changed for " + gameLabel() + ". A new conversation has started; review sharing consent before sending.");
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
            TextView diff = text(proposal.diff, 14); diff.setTag("ai.review.diff"); diff.setTextIsSelectable(true);
            diff.setPadding(dp(16), dp(12), dp(16), dp(12)); diff.setTypeface(Typeface.MONOSPACE);
            ScrollView holder = new ScrollView(this); holder.addView(diff);
            reviewDialog = new AlertDialog.Builder(this).setTitle("Review game settings · " + gameLabel()).setView(holder)
                    .setPositiveButton("Confirm these changes", (d, w) -> {
                        if (!stopped && !cancellation.isCancelled() && SystemClock.elapsedRealtime() < deadline) approved.set(true);
                        answer.countDown();
                    }).setNegativeButton("Reject", (d, w) -> answer.countDown()).create();
            reviewDialog.setOnDismissListener(d -> answer.countDown()); reviewDialog.setCanceledOnTouchOutside(false);
            reviewDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE); reviewDialog.show(); ownedDialog[0] = reviewDialog;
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
                if (dialog != null) { dialog.dismiss(); if (reviewDialog == dialog) reviewDialog = null; }
            });
        }
    }

    private void dismissReview() { if (reviewDialog != null) { reviewDialog.dismiss(); reviewDialog = null; } }

    private void addMessage(String role, String content) {
        String safe = clip(content, 12000);
        while (messages.getChildCount() >= 24 || chatChars + safe.length() > MAX_CHAT_CHARS) {
            if (messages.getChildCount() == 0) break;
            View old = messages.getChildAt(0);
            if (old instanceof ViewGroup && ((ViewGroup) old).getChildCount() > 1
                    && ((ViewGroup) old).getChildAt(1) instanceof TextView)
                chatChars -= ((TextView) ((ViewGroup) old).getChildAt(1)).getText().length();
            messages.removeViewAt(0);
        }
        LinearLayout card = column(); card.setTag("ai.message." + role.toLowerCase(java.util.Locale.ROOT));
        card.setPadding(dp(12), dp(9), dp(12), dp(10));
        card.setBackground(panelDrawable("You".equals(role) ? 0xFF242424 : SURFACE, "You".equals(role) ? ACCENT : DIVIDER, 10));
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2); cardLp.bottomMargin = dp(8); card.setLayoutParams(cardLp);
        TextView speaker = text(role, 12); speaker.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        speaker.setTextColor("You".equals(role) ? ACCENT : MUTED); card.addView(speaker);
        TextView body = text(safe, 15); body.setTag("ai.message.body"); body.setTextIsSelectable(true);
        body.setPadding(0, dp(4), 0, 0); card.addView(body);
        messages.addView(card); chatChars += safe.length(); scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    @Override public void onReply(String message) { if (!stopped) addMessage("Assistant", message); }
    @Override public void onError(String message) { if (!stopped) { addMessage("Error", message); status.setText(message); } }
    @Override public void onBusy(boolean busy) {
        if (isFinishing()) return;
        send.setEnabled(!busy); cancel.setEnabled(busy); cancel.setVisibility(busy ? View.VISIBLE : View.GONE); settings.setEnabled(!busy);
        if (busy) status.setText("Requesting provider / waiting for tool approval…"); else refreshStatus();
    }
    @Override protected void onStart() { super.onStart(); stopped = false; }
    @Override protected void onStop() {
        stopped = true; if (session != null) session.cancel(); dismissReview();
        if (settingsDialog != null) settingsDialog.dismiss(); super.onStop();
    }
    @Override protected void onDestroy() { if (session != null) session.close(); super.onDestroy(); }
    private TextView text(String value, int size) { TextView view = new TextView(this); view.setText(value); view.setTextSize(size); view.setTextColor(WHITE); return view; }
    private TextView newLabel(String value) { TextView view = text(value, 13); view.setPadding(0, dp(8), 0, dp(8)); return view; }
    private LinearLayout column() { LinearLayout layout = new LinearLayout(this); layout.setOrientation(LinearLayout.VERTICAL); return layout; }
    private Button button(String label, String tag) {
        Button button = new Button(this); button.setText(label); button.setTag(tag); button.setTextColor(WHITE);
        button.setTextSize(13); button.setAllCaps(false); button.setMinHeight(dp(48));
        button.setPadding(dp(8), 0, dp(8), 0); button.setBackground(buttonDrawable()); return button;
    }
    private GradientDrawable panelDrawable(int color, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(radius)); shape.setStroke(dp(1), stroke); return shape;
    }
    private StateListDrawable buttonDrawable() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, panelDrawable(0xFF303030, ACCENT, 9));
        states.addState(new int[]{android.R.attr.state_pressed}, panelDrawable(0xFF303030, ACCENT, 9));
        states.addState(new int[]{}, panelDrawable(SURFACE, DIVIDER, 9)); return states;
    }
    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static String clip(String text, int limit) { return text.length() > limit ? text.substring(0, limit) + "\n[truncated]" : text; }
}
