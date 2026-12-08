package com.phantom.ai;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

/** Bounded, non-streaming OpenAI-compatible chat completions transport. */
public final class PhantomAiClient {
    static final int MAX_REQUEST_BYTES = 196608;
    static final int MAX_RESPONSE_BYTES = 262144;
    private static final ScheduledThreadPoolExecutor DEADLINES = new ScheduledThreadPoolExecutor(1,
            new ThreadFactory() {
                @Override public Thread newThread(Runnable task) {
                    Thread thread = new Thread(task, "PhantomAiDeadline");
                    thread.setDaemon(true);
                    return thread;
                }
            });
    static { DEADLINES.setRemoveOnCancelPolicy(true); }

    /** Explicit per-instance test seam; never changes URL validation or production TLS. */
    public interface ConnectionFactory {
        HttpURLConnection open(URL url) throws Exception;
    }

    private final ConnectionFactory connections;

    public PhantomAiClient() {
        this(new ConnectionFactory() {
            @Override public HttpURLConnection open(URL url) throws Exception {
                Object connection = url.openConnection();
                if (!(connection instanceof HttpsURLConnection)) {
                    throw new Exception("An HTTPS connection is required.");
                }
                return (HttpsURLConnection) connection;
            }
        });
    }

    // Only the Android instrumentation fixture uses an injected connection factory.
    PhantomAiClient(ConnectionFactory connections) {
        if (connections == null) throw new IllegalArgumentException("Missing transport.");
        this.connections = connections;
    }

    JSONObject complete(PhantomAiSettings.Value config, String apiKey, JSONArray messages,
            JSONArray tools, PhantomAiSession.Cancellation cancellation) throws Exception {
        cancellation.throwIfCancelled();
        URL url = PhantomAiSettings.completionUrl(config.endpoint);
        JSONObject request = new JSONObject().put("model", PhantomAiSettings.validateModel(config.model))
                .put("messages", messages).put("stream", false).put("max_tokens", 2048);
        if (tools.length() != 0) request.put("tools", tools).put("tool_choice", "auto");
        byte[] body = request.toString().getBytes(StandardCharsets.UTF_8);
        if (body.length > MAX_REQUEST_BYTES) throw new Exception("Conversation is too large. Start a new chat.");
        HttpURLConnection connection = null;
        ScheduledFuture<?> deadline = null;
        try {
            connection = connections.open(url);
            cancellation.attach(connection);
            deadline = DEADLINES.schedule(new Runnable() {
                @Override public void run() { cancellation.expire(); }
            }, 60, TimeUnit.SECONDS);
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setUseCaches(false);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Cache-Control", "no-store");
            connection.setRequestProperty("Authorization", "Bearer " + apiKey);
            connection.setFixedLengthStreamingMode(body.length);
            cancellation.throwIfCancelled();
            try (OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }
            cancellation.throwIfCancelled();
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) throw new Exception(httpError(status));
            long declared = connection.getContentLengthLong();
            if (declared > MAX_RESPONSE_BYTES) throw new Exception("AI response exceeded the size limit.");
            String encoding = connection.getContentEncoding();
            if (encoding != null && !"identity".equalsIgnoreCase(encoding)) {
                throw new Exception("Unsupported AI response encoding.");
            }
            String json;
            try (InputStream input = connection.getInputStream();
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[4096];
                int count;
                while ((count = input.read(chunk)) != -1) {
                    cancellation.throwIfCancelled();
                    if (bytes.size() + count > MAX_RESPONSE_BYTES) {
                        throw new Exception("AI response exceeded the size limit.");
                    }
                    bytes.write(chunk, 0, count);
                }
                cancellation.throwIfCancelled();
                json = bytes.toString("UTF-8");
            }
            try {
                checkJsonNesting(json);
                JSONObject root = new JSONObject(json);
                JSONArray choices = root.getJSONArray("choices");
                if (choices.length() == 0) throw new Exception();
                JSONObject choice = choices.getJSONObject(0);
                if ("length".equals(choice.optString("finish_reason"))) {
                    throw new Exception("truncated");
                }
                return choice.getJSONObject("message");
            } catch (Exception malformed) {
                throw new Exception("Invalid or truncated AI response. Try a shorter request.");
            } catch (StackOverflowError malformed) {
                throw new Exception("Invalid or truncated AI response. Try a shorter request.");
            }
        } catch (Exception failure) {
            cancellation.throwIfCancelled();
            // Only our fixed messages leave this transport; never expose TLS/network/body details.
            String message = failure.getMessage();
            if (isSafeError(message)) throw new Exception(message);
            throw new Exception("Cannot reach the AI provider securely. Check the endpoint and connection.");
        } finally {
            if (deadline != null) deadline.cancel(false);
            cancellation.detach(connection);
            if (connection != null) connection.disconnect();
        }
    }

    static void checkJsonNesting(String json) throws Exception {
        int depth = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int i = 0; i < json.length(); i++) {
            char ch = json.charAt(i);
            if (quoted) {
                if (escaped) escaped = false;
                else if (ch == '\\') escaped = true;
                else if (ch == '"') quoted = false;
            } else if (ch == '"') quoted = true;
            else if (ch == '{' || ch == '[') {
                if (++depth > 24) throw new Exception("JSON nesting limit.");
            } else if (ch == '}' || ch == ']') depth--;
        }
    }

    private static boolean isSafeError(String message) {
        return message != null && (message.equals("AI response exceeded the size limit.")
                || message.equals("Unsupported AI response encoding.")
                || message.equals("Invalid or truncated AI response. Try a shorter request.")
                || message.equals("AI provider rejected the API key (HTTP 401/403).")
                || message.equals("AI provider rate limit reached (HTTP 429). Try later.")
                || message.equals("AI provider redirects are not followed. Enter the final HTTPS endpoint.")
                || message.equals("AI provider is temporarily unavailable (HTTP 5xx).")
                || message.equals("AI provider rejected the request. Check the endpoint and model."));
    }

    private static String httpError(int status) {
        if (status >= 300 && status < 400) {
            return "AI provider redirects are not followed. Enter the final HTTPS endpoint.";
        }
        if (status == 401 || status == 403) return "AI provider rejected the API key (HTTP 401/403).";
        if (status == 429) return "AI provider rate limit reached (HTTP 429). Try later.";
        if (status >= 500 && status < 600) return "AI provider is temporarily unavailable (HTTP 5xx).";
        return "AI provider rejected the request. Check the endpoint and model.";
    }
}
