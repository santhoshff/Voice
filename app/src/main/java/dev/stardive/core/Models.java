package dev.stardive.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** OpenRouter's streaming chat completions, with the retry and fallback of the iOS app. */
public final class Models {
    private Models() {}

    private static final String OPENROUTER = "https://openrouter.ai/api/v1/chat/completions";

    /** A reply that held no usable action; worth asking the same model again. */
    static final class BadReply extends IOException {
        BadReply(String message) { super(message); }
    }

    /** DeepSeek V4.1 Flash, asked twice if it answers with nothing, then GPT-6.1 Terra. */
    public static ActionModel standard(String openRouterKey) {
        ActionModel fast = new Chat(openRouterKey, "deepseek/deepseek-v4.1-flash-1214",
                Arrays.asList("modal/fast", "fireworks/ultrafast", "particle-ai/us/fast"), 8000);
        ActionModel accurate = new Chat(openRouterKey, "openai/gpt-6.1-terra", Arrays.asList("openai/fast", "openai"), 15000);
        return fallback(retrying(fast), accurate);
    }

    static ActionModel retrying(final ActionModel model) {
        return new ActionModel() {
            @Override public void actions(ModelRequest r, Sink sink, Cancellation cancel) throws Exception {
                try { model.actions(r, sink, cancel); }
                catch (BadReply e) {
                    if (cancel.isCancelled()) throw e;
                    model.actions(r, sink, cancel);
                }
            }
        };
    }

    /** Uses {@code secondary} when {@code primary} fails before its first action. */
    static ActionModel fallback(final ActionModel primary, final ActionModel secondary) {
        return new ActionModel() {
            @Override public void actions(ModelRequest r, final Sink sink, Cancellation cancel) throws Exception {
                final boolean[] acted = {false};
                try {
                    primary.actions(r, new Sink() {
                        @Override public void action(Action a) { acted[0] = true; sink.action(a); }
                    }, cancel);
                } catch (Exception e) {
                    // Actions already emitted may have run, so a later failure propagates.
                    if (acted[0] || cancel.isCancelled()) throw e;
                    secondary.actions(r, sink, cancel);
                }
            }
        };
    }

    static final class Chat implements ActionModel {
        private final String key, model;
        private final List<String> providers;
        private final int timeoutMs;

        Chat(String key, String model, List<String> providers, int timeoutMs) {
            this.key = key; this.model = model; this.providers = providers; this.timeoutMs = timeoutMs;
        }

        String body(ModelRequest r) {
            Object content = ActionPrompt.userText(r);
            if (r.observation.jpeg != null) {
                content = Arrays.asList(Json.obj("type", "text", "text", content),
                        Json.obj("type", "image_url", "image_url", Json.obj("url",
                                "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(r.observation.jpeg))));
            }
            return Json.write(Json.obj("model", model, "stream", true, "max_tokens", 2000,
                    "provider", Json.obj("order", providers, "allow_fallbacks", false),
                    "messages", Arrays.asList(Json.obj("role", "system", "content", ActionPrompt.SYSTEM),
                            Json.obj("role", "user", "content", content))));
        }

        @Override public void actions(ModelRequest r, Sink sink, Cancellation cancel) throws Exception {
            final HttpURLConnection c = (HttpURLConnection) new URL(OPENROUTER).openConnection();
            cancel.onCancel(new Runnable() {
                @Override public void run() {
                    // disconnect() may block on the socket, so never on the caller's thread.
                    new Thread() { @Override public void run() { c.disconnect(); } }.start();
                }
            });
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setRequestProperty("Authorization", "Bearer " + key);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "text/event-stream");
            c.setDoOutput(true);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body(r).getBytes(StandardCharsets.UTF_8));
            }
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) {
                String why = status == 401 ? "OpenRouter rejected the API key"
                        : status == 402 ? "OpenRouter is out of credit"
                        : status == 429 ? "OpenRouter rate limit" : "OpenRouter HTTP " + status;
                c.disconnect();
                throw new IOException(why);
            }
            try (InputStream in = c.getInputStream()) {
                read(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), sink, cancel,
                        System.currentTimeMillis() + timeoutMs);
            }
        }

        /** Reads the event stream, emitting actions as their lines complete. */
        static void read(BufferedReader reader, ActionModel.Sink sink, Cancellation cancel, long deadline) throws IOException {
            ActionLine.Stream parser = new ActionLine.Stream();
            boolean any = false, complete = false, cutOff = false;
            String line;
            while ((line = reader.readLine()) != null) {
                if (cancel.isCancelled()) return;
                if (System.currentTimeMillis() > deadline) throw new IOException("The model timed out");
                if (!line.startsWith("data:")) continue;
                String payload = line.substring(5).trim();
                if (payload.equals("[DONE]")) { complete = true; break; }
                Object parsed;
                try { parsed = Json.parse(payload); }
                catch (RuntimeException e) { throw new BadReply("The model stream was not readable"); }
                if (!(parsed instanceof Map)) continue;
                Map<?, ?> chunk = (Map<?, ?>) parsed;
                if (chunk.get("error") != null) throw new IOException("The model endpoint reported an error");
                Object choices = chunk.get("choices");
                if (!(choices instanceof List)) continue;
                for (Object o : (List<?>) choices) {
                    Map<?, ?> choice = (Map<?, ?>) o;
                    Object reason = choice.get("finish_reason");
                    if (reason != null) { complete = true; cutOff = reason.equals("length"); }
                    Object delta = choice.get("delta");
                    if (!(delta instanceof Map)) continue;
                    Object text = ((Map<?, ?>) delta).get("content");
                    if (!(text instanceof String)) continue;
                    for (Action a : parser.feed((String) text)) { any = true; sink.action(a); }
                }
            }
            if (cancel.isCancelled()) return;
            if (!complete) throw new BadReply("The model's reply ended early");
            if (!cutOff) for (Action a : parser.finish()) { any = true; sink.action(a); }
            if (!any) throw new BadReply("The model's answer held no action");
        }
    }
}
