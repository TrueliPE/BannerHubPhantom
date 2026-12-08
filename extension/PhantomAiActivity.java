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
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** SDK-only chat using the same navy surface and background as the native Wine sidebar. */
public final class PhantomAiActivity extends Activity implements PhantomAiSession.Listener {
    static final String EXTRA_GAME_ID = "com.phantom.ai.GAME_ID";
    static final String EXTRA_GAME_NAME = "com.phantom.ai.GAME_NAME";
    static final String EXTRA_PREFIX = "com.phantom.ai.WINE_PREFIX";
    private static final int MAX_CHAT_CHARS = 36000;
    private static final int BG = 0xFF101B2E;
    private static final int SURFACE = 0xFF192A42;
    private static final int ACCENT = 0xFF92BFFF;
    private static final int WHITE = 0xFFF3F5F8;
    private static final int MUTED = 0xFFA1ADBE;
    private static final int DIVIDER = 0xFF2B3B51;
    private PhantomAiSession session;
    private LinearLayout messages;
    private ScrollView scroll;
    private EditText input;
    private Button send, cancel, settings;
    private TextView status, emptyHint;
    private CheckBox consent;
    private AlertDialog reviewDialog;
    private AlertDialog settingsDialog;
    private String gameId, gameName;
    private boolean stopped;
    private int chatChars;
    private boolean russian, historyLoadFailed;
    private String historyError;
    private int conversationGeneration;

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
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        russian = "ru".equals(getResources().getConfiguration().locale.getLanguage());
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        gameId = getIntent().getStringExtra(EXTRA_GAME_ID);
        if (!PhantomAiTools.validGameId(gameId)) gameId = "";
        gameName = getIntent().getStringExtra(EXTRA_GAME_NAME);
        if (gameName == null) gameName = "";
        gameName = clip(gameName, 180);
        buildUi();
        session = new PhantomAiSession(this, gameId, gameName, new PhantomAiTools(this, gameId, verifiedPrefix(), approval()));
        restoreHistory();
        onBusy(false);
    }

    private String gameLabel() { return gameName.trim().isEmpty() ? tr("No game selected", "Игра не выбрана") : gameName; }

    private File verifiedPrefix() {
        try {
            String path = getIntent().getStringExtra(EXTRA_PREFIX);
            return path != null && PhantomAiTools.confined(getFilesDir(), new File(path)) ? new File(path) : null;
        } catch (Exception ignored) { return null; }
    }

    private void buildUi() {
        LinearLayout root = column(); root.setTag("ai.root");
        int background = getResources().getIdentifier("comm_gradient_background", "drawable", getPackageName());
        if (background != 0) root.setBackgroundResource(background);
        else root.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{BG, SURFACE}));
        LinearLayout toolbar = new LinearLayout(this); toolbar.setTag("ai.toolbar");
        toolbar.setGravity(Gravity.CENTER_VERTICAL); toolbar.setPadding(dp(4), 0, dp(8), 0); toolbar.setBackgroundColor(BG);
        Button back = button("←", "ai.back"); back.setContentDescription(tr("Back to game", "Назад к игре"));
        back.setOnClickListener(v -> finish()); toolbar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(48)));
        LinearLayout heading = column(); heading.setPadding(dp(4), 0, dp(8), 0);
        TextView title = text("Phantom AI", 16); title.setTypeface(Typeface.DEFAULT, Typeface.BOLD); heading.addView(title);
        TextView game = text(gameLabel(), 11); game.setTag("ai.gameName"); game.setTextColor(MUTED);
        game.setSingleLine(true); game.setEllipsize(android.text.TextUtils.TruncateAt.END); heading.addView(game);
        toolbar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        Button clear = button(tr("New chat", "Новый чат"), "ai.newChat");
        clear.setContentDescription(tr("New chat: delete this game's saved conversation", "Новый чат: удалить сохранённую переписку этой игры"));
        clear.setOnClickListener(v -> newChat()); toolbar.addView(clear);
        settings = button(tr("Provider", "Провайдер"), "ai.settings");
        settings.setOnClickListener(v -> showSettings()); toolbar.addView(settings);
        root.addView(toolbar, new LinearLayout.LayoutParams(-1, dp(48)));
        scroll = new ScrollView(this); scroll.setTag("ai.messagesScroll"); scroll.setFillViewport(true);
        scroll.setClipToPadding(false); scroll.setPadding(dp(20), 0, dp(20), 0);
        LinearLayout transcript = column();
        emptyHint = text(tr("Describe the problem with your game.", "Опишите проблему с игрой."), 14);
        emptyHint.setTextColor(MUTED); emptyHint.setGravity(Gravity.CENTER); emptyHint.setPadding(0, dp(24), 0, dp(24));
        emptyHint.setTag("ai.empty"); transcript.addView(emptyHint);
        messages = column(); messages.setTag("ai.messages"); messages.setPadding(0, dp(8), 0, dp(8)); transcript.addView(messages);
        scroll.addView(transcript, new ScrollView.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout footer = column(); footer.setPadding(dp(16), 0, dp(16), dp(6)); footer.setBackgroundColor(BG);
        status = text("", 11); status.setTag("ai.status"); status.setTextColor(MUTED);
        status.setSingleLine(true); status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setOnClickListener(v -> { if (historyError != null) toast(historyError); }); footer.addView(status);
        consent = new CheckBox(this); consent.setTag("ai.consent"); consent.setTextColor(MUTED);
        consent.setTextSize(11); consent.setMinHeight(dp(36)); consent.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        consent.setText(tr("Share messages, device details, game settings and logs with the provider.",
                "Разрешаю отправлять провайдеру сообщения, данные устройства, настройки игры и логи."));
        footer.addView(consent);
        LinearLayout composer = new LinearLayout(this); composer.setTag("ai.composer"); composer.setGravity(Gravity.CENTER_VERTICAL);
        input = new EditText(this); input.setTag("ai.input"); input.setTextColor(WHITE); input.setHintTextColor(MUTED); input.setTextSize(14);
        input.setHint(tr("Message…", "Сообщение…")); input.setMinLines(1); input.setMaxLines(3);
        input.setPadding(dp(12), dp(8), dp(12), dp(8)); input.setBackground(panelDrawable(SURFACE, DIVIDER, 6));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6000)}); input.setSaveEnabled(false);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI | android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN);
        input.setOnEditorActionListener((v, action, event) -> { if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) { sendMessage(); return true; } return false; });
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        send = button(tr("Send", "Отправить"), "ai.send"); send.setTextColor(ACCENT);
        send.setOnClickListener(v -> sendMessage()); composer.addView(send);
        cancel = button(tr("Cancel", "Отмена"), "ai.cancel"); cancel.setEnabled(false); cancel.setVisibility(View.GONE);
        cancel.setOnClickListener(v -> { session.cancel(); dismissReview(); status.setText(historyError != null ? historyError : tr("Cancelled. No pending changes approved.", "Отменено. Изменения не подтверждены.")); });
        composer.addView(cancel); footer.addView(composer); root.addView(footer); setContentView(root);
    }

    private void restoreHistory() {
        try {
            JSONArray saved = PhantomAiHistory.loadDisplay(this, gameId);
            for (int i = 0; i < saved.length(); i++) {
                JSONObject row = saved.getJSONObject(i);
                renderMessage(row.getString("role"), row.getString("content"));
            }
        } catch (Exception error) {
            historyLoadFailed = true;
            storageError(tr("Cannot read saved chat. Nothing was overwritten. Reopen to retry, or use New chat to delete it.",
                    "Не удалось прочитать чат. Данные не перезаписаны. Откройте снова или удалите их кнопкой «Новый чат»."));
        }
    }

    private void newChat() {
        conversationGeneration++;
        session.close(); dismissReview();
        try {
            PhantomAiHistory.clear(this, gameId);
            messages.removeAllViews(); chatChars = 0; emptyHint.setVisibility(View.VISIBLE);
            historyLoadFailed = false; historyError = null; input.setText(""); consent.setChecked(false);
        } catch (Exception error) {
            storageError(tr("Could not delete saved chat. The conversation has been kept.", "Не удалось удалить чат. Переписка сохранена."));
        }
        session = new PhantomAiSession(this, gameId, gameName, new PhantomAiTools(this, gameId, verifiedPrefix(), approval()));
        onBusy(false);
    }

    private void storageError(String message) {
        historyError = message; status.setText(message); toast(message);
    }


    private void sendMessage() {
        if (historyLoadFailed) { toast(historyError); return; }
        if (!consent.isChecked()) { toast(tr("Allow provider data sharing before sending.", "Разрешите передачу данных провайдеру перед отправкой.")); return; }
        String message = input.getText().toString().trim();
        if (message.isEmpty()) return;
        if (session.send(message, this)) {
            addMessage("You", PhantomAiTools.redact(message)); input.setText("");
        }
    }

    private void refreshStatus() {
        try {
            PhantomAiSettings.Value value = PhantomAiSettings.load(this);
            status.setText(historyError != null ? historyError : value.hasKey ? value.model
                    + (gameId.isEmpty() ? tr(" · No game selected", " · Игра не выбрана") : tr(" · Game tools available", " · Инструменты игры доступны"))
                    : tr("Choose a provider to start", "Выберите провайдера, чтобы начать"));
        } catch (Exception error) { status.setText(historyError != null ? historyError : tr("Provider settings unavailable", "Настройки провайдера недоступны")); }
    }

    private void showSettings() {
        final PhantomAiSettings.Value value;
        try { value = PhantomAiSettings.load(this); }
        catch (Exception error) { toast(tr("Cannot read encrypted provider settings.", "Не удалось прочитать защищённые настройки провайдера.")); return; }
        LinearLayout form = column(); form.setPadding(dp(18), dp(8), dp(18), dp(8));
        form.addView(newLabel(tr("OpenAI-compatible HTTPS URL. Your key is sent only here. Changing provider deletes the old key unless replaced.",
                "HTTPS-адрес совместимого с OpenAI API. Ключ отправляется только сюда. При смене провайдера прежний ключ удаляется, если не введён новый.")));
        EditText endpoint = field("ai.provider.url", tr("HTTPS URL", "HTTPS-адрес"), value.endpoint, 2048, false); form.addView(endpoint);
        EditText model = field("ai.provider.model", tr("Model", "Модель"), value.model, 128, false); form.addView(model);
        EditText key = field("ai.provider.key", value.hasKey ? tr("Saved key · blank keeps it", "Ключ сохранён · пустое поле оставит его") : tr("API key", "API-ключ"), "", 4096, true); form.addView(key);
        form.addView(newLabel(tr("The key is encrypted with Android Keystore AES-GCM and is never displayed, exported or included in tools. No telemetry. Chat is saved locally for each game after closing this screen; New chat deletes it. Provider changes keep the visible chat but do not send the old model context to the new provider. Sharing consent is required each time you reopen. Messages and requested device details, game settings and log excerpts go to your chosen provider; review sensitive text and never paste keys. Replies and logs are untrusted. No commands are executed; each proposed settings change requires a separate confirmation.",
                "Ключ защищён Android Keystore AES-GCM: не отображается, не экспортируется и не включается в инструменты. Телеметрии нет. Переписка сохраняется на устройстве отдельно для каждой игры; «Новый чат» удаляет её. Смена провайдера сохраняет видимый чат, но не передаёт ему прежний контекст модели. При каждом открытии требуется новое согласие. Сообщения и запрошенные данные устройства, настройки игры и фрагменты логов отправляются выбранному провайдеру: проверьте чувствительный текст и не вставляйте ключи. Ответы и логи не являются доверенными инструкциями. Команды не выполняются; каждое изменение настроек подтверждается отдельно.")));
        ScrollView holder = new ScrollView(this); holder.addView(form);
        settingsDialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("AI provider", "Провайдер ИИ")).setView(holder)
                .setPositiveButton(tr("Save", "Сохранить"), null).setNegativeButton(tr("Cancel", "Отмена"), (d, w) -> key.setText(""))
                .setNeutralButton(tr("Delete key", "Удалить ключ"), null).create();
        settingsDialog.setOnDismissListener(d -> key.setText(""));
        settingsDialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        settingsDialog.setOnShowListener(d -> {
            settingsDialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                try {
                    session.cancel(); dismissReview();
                    PhantomAiSettings.save(this, endpoint.getText().toString().trim(), model.getText().toString().trim(), key.getText().toString());
                    resetProviderSession(); key.setText(""); settingsDialog.dismiss(); refreshStatus(); toast(tr("Provider settings saved.", "Настройки провайдера сохранены."));
                } catch (Exception error) { toast(tr("Could not save. Check the HTTPS URL, model and key.", "Не удалось сохранить. Проверьте HTTPS-адрес, модель и ключ.")); }
            });
            settingsDialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                try {
                    session.cancel(); dismissReview(); PhantomAiSettings.clearKey(this); key.setText("");
                    resetProviderSession(); settingsDialog.dismiss(); refreshStatus(); toast(tr("Saved API key deleted.", "Сохранённый API-ключ удалён."));
                } catch (Exception error) { toast(tr("Could not delete saved key.", "Не удалось удалить ключ.")); }
            });
        });
        // Secure before the window is made visible; the key must never enter screenshots.
        settingsDialog.show();
    }

    private EditText field(String tag, String hint, String value, int limit, boolean secret) {
        EditText edit = new EditText(this);
        edit.setTag(tag); edit.setPadding(dp(10), dp(10), dp(10), dp(10));
        edit.setHint(hint); edit.setSingleLine(true);
        edit.setInputType(secret ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD
                : "ai.provider.url".equals(tag) ? InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(limit)}); edit.setSaveEnabled(false); edit.setText(value);
        edit.setTextColor(WHITE); edit.setHintTextColor(MUTED); edit.setBackground(panelDrawable(SURFACE, DIVIDER, 8));
        if (android.os.Build.VERSION.SDK_INT >= 26) edit.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        return edit;
    }


    private void resetProviderSession() {
        conversationGeneration++;
        session.close();
        session = new PhantomAiSession(this, gameId, gameName,
                new PhantomAiTools(this, gameId, verifiedPrefix(), approval()));
        consent.setChecked(false); onBusy(false);
    }

    private PhantomAiTools.Approval approval() {
        final int owner = conversationGeneration;
        return new PhantomAiTools.Approval() {
            @Override public boolean approve(PhantomAiTools.Proposal proposal, PhantomAiSession.Cancellation cancellation) throws Exception {
                return review(proposal, cancellation);
            }
            @Override public void completed(boolean applied, String message) {
                runOnUiThread(() -> { if (!stopped && !isFinishing() && owner == conversationGeneration) addMessage(applied ? "Settings saved" : "Settings not saved", message); });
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
            reviewDialog = new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert).setTitle(tr("Review game settings · ", "Изменения настроек · ") + gameLabel()).setView(holder)
                    .setPositiveButton(tr("Confirm these changes", "Подтвердить эти изменения"), (d, w) -> {
                        if (!stopped && !cancellation.isCancelled() && SystemClock.elapsedRealtime() < deadline) approved.set(true);
                        answer.countDown();
                    }).setNegativeButton(tr("Reject", "Отклонить"), (d, w) -> answer.countDown()).create();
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
        String safe = renderMessage(role, content);
        if (historyLoadFailed) return;
        try { PhantomAiHistory.appendDisplay(this, gameId, role, safe); }
        catch (Exception error) { storageError(tr("Chat could not be saved. Keep this screen open to retain these messages.",
                "Чат не удалось сохранить. Не закрывайте экран, чтобы не потерять эти сообщения.")); }
    }

    private String renderMessage(String role, String content) {
        String safe = clip(PhantomAiTools.redact(content), 12000);
        while (messages.getChildCount() >= 24 || chatChars + safe.length() > MAX_CHAT_CHARS) {
            if (messages.getChildCount() == 0) break;
            ViewGroup old = (ViewGroup) messages.getChildAt(0);
            chatChars -= ((TextView) old.getChildAt(1)).getText().length(); messages.removeViewAt(0);
        }
        LinearLayout row = new LinearLayout(this); row.setTag("ai.message." + role.toLowerCase(java.util.Locale.ROOT));
        row.setGravity(Gravity.TOP); row.setPadding(0, dp(10), 0, dp(12));
        TextView speaker = text(roleLabel(role), 11); speaker.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        speaker.setTextColor("You".equals(role) ? ACCENT : MUTED); speaker.setPadding(0, dp(3), dp(12), 0);
        row.addView(speaker, new LinearLayout.LayoutParams(dp(84), -2));
        TextView body = text(safe, 14); body.setTag("ai.message.body"); body.setTextIsSelectable(true); body.setLineSpacing(dp(2), 1);
        row.addView(body, new LinearLayout.LayoutParams(0, -2, 1));
        messages.addView(row); emptyHint.setVisibility(View.GONE); chatChars += safe.length(); scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        return safe;
    }

    private String roleLabel(String role) {
        if ("You".equals(role) || "user".equals(role)) return tr("You", "Вы");
        if ("Assistant".equals(role) || "assistant".equals(role)) return "Phantom AI";
        if ("Error".equals(role)) return tr("Error", "Ошибка");
        if ("Settings saved".equals(role)) return tr("Settings saved", "Сохранено");
        if ("Settings not saved".equals(role)) return tr("Not saved", "Не сохранено");
        return role;
    }

    @Override public void onReply(String message) { if (!stopped) addMessage("Assistant", message); }
    @Override public void onError(String message) { if (!stopped) { addMessage("Error", message); status.setText(historyError != null ? historyError : message); } }
    @Override public void onBusy(boolean busy) {
        if (isFinishing()) return;
        send.setEnabled(!busy && !historyLoadFailed); send.setVisibility(busy ? View.GONE : View.VISIBLE);
        cancel.setEnabled(busy); cancel.setVisibility(busy ? View.VISIBLE : View.GONE); settings.setEnabled(!busy);
        if (busy) status.setText(historyError != null ? historyError : tr("Waiting for provider / settings approval…", "Ожидание ответа / подтверждения настроек…")); else refreshStatus();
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
        button.setTextSize(12); button.setAllCaps(false); button.setMinHeight(dp(40)); button.setMinimumHeight(dp(40));
        button.setMinWidth(0); button.setMinimumWidth(0);
        button.setPadding(dp(10), 0, dp(10), 0); button.setBackground(buttonDrawable()); return button;
    }
    private GradientDrawable panelDrawable(int color, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable(); shape.setColor(color); shape.setCornerRadius(dp(radius)); shape.setStroke(dp(1), stroke); return shape;
    }
    private StateListDrawable buttonDrawable() {
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled}, panelDrawable(BG, BG, 4));
        states.addState(new int[]{android.R.attr.state_focused}, panelDrawable(SURFACE, ACCENT, 4));
        states.addState(new int[]{android.R.attr.state_pressed}, panelDrawable(DIVIDER, DIVIDER, 4));
        states.addState(new int[]{}, panelDrawable(BG, BG, 4)); return states;
    }
    private String tr(String english, String russianText) { return russian ? russianText : english; }
    private void toast(String value) { Toast.makeText(this, value, Toast.LENGTH_LONG).show(); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private static String clip(String text, int limit) { return text.length() > limit ? text.substring(0, limit) + "\n[truncated]" : text; }
}
