package dev.stardive.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Streaming chat clients for OpenAI-compatible providers and Anthropic, with retry and fallback. */
public final class Models {
    private Models() {}

    /** A reply that held no usable action; worth asking the same model again. */
    static final class BadReply extends IOException {
        BadReply(String message) { super(message); }
    }

    static final class HttpError extends IOException {
        final int status;
        HttpError(int status, String message) { super(message); this.status = status; }
    }

    // ---- Building a model from the user's choice ----

    /** The model for a choice. {@code key} may be empty only where the provider allows it. */
    public static ActionModel create(ModelChoice c, String key) {
        if (c.usesBuiltInPair()) return standard(key);
        ActionModel primary = retrying(chat(c, c.model, key, 12000));
        if (c.fallback.isEmpty() || c.fallback.equals(c.model)) return primary;
        return fallback(primary, retrying(chat(c, c.fallback, key, 15000)));
    }

    private static ActionModel chat(ModelChoice c, String model, String key, int timeoutMs) {
        if (c.provider.anthropic) return new AnthropicChat(c.endpoint(), key, model, timeoutMs);
        return new Chat(c.endpoint() + "/chat/completions", key, model, null,
                c.provider == Provider.OPENAI ? "max_completion_tokens" : "max_tokens", c.provider == Provider.OPENAI ? 4000 : 2000, timeoutMs);
    }

    /** DeepSeek V4.1 Flash, asked twice if it answers with nothing, then GPT-6.1 Terra, both on OpenRouter. */
    public static ActionModel standard(String openRouterKey) {
        String url = Provider.OPENROUTER.baseUrl + "/chat/completions";
        ActionModel fast = new Chat(url, openRouterKey, "deepseek/deepseek-v4.1-flash-1214",
                Arrays.asList("modal/fast", "fireworks/ultrafast", "particle-ai/us/fast"), "max_tokens", 2000, 8000);
        ActionModel accurate = new Chat(url, openRouterKey, "openai/gpt-6.1-terra",
                Arrays.asList("openai/fast", "openai"), "max_tokens", 2000, 15000);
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

    // ---- Checking a choice before a session ----

    /** Asks the model one question with no screenshot. Returns a sentence for the user; throws if it cannot be reached. */
    public static String test(ModelChoice c, String key) throws Exception {
        ActionModel model = c.usesBuiltInPair() ? chat(new ModelChoice(Provider.OPENROUTER, "deepseek/deepseek-v4.1-flash-1214", "", "", false),
                "deepseek/deepseek-v4.1-flash-1214", key, 12000) : chat(c, c.model, key, 12000);
        final int[] got = {0};
        try {
            model.actions(new ModelRequest("Reply with exactly: wait", new Observation(null, 400, 800, new ArrayList<ScreenElement>(), "", false),
                    new ArrayList<CompletedStep>(), false), new ActionModel.Sink() {
                @Override public void action(Action a) { got[0]++; }
            }, new Cancellation());
        } catch (BadReply e) {
            return "Connected, but the model did not answer in Stardive's action format. A stronger model may work better.";
        }
        return got[0] > 0 ? "Connected. The model answered correctly." : "Connected.";
    }

    /** The model names a provider offers, sorted. */
    public static List<String> list(ModelChoice c, String key) throws IOException {
        Map<String, String> headers = headers(c.provider, key);
        String url = c.endpoint() + "/models" + (c.provider.anthropic ? "?limit=1000" : "");
        HttpURLConnection conn = request(url, "GET", headers, null, 12000, null);
        try (InputStream in = conn.getInputStream()) {
            StringBuilder b = new StringBuilder();
            BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            char[] buf = new char[8192];
            int n;
            while ((n = r.read(buf)) > 0) {
                b.append(buf, 0, n);
                if (b.length() > 8 << 20) throw new IOException("The model list is too large");
            }
            return parseModelList(b.toString());
        }
    }

    static List<String> parseModelList(String json) throws IOException {
        Object parsed;
        try { parsed = Json.parse(json); } catch (RuntimeException e) { throw new IOException("The model list was not readable"); }
        java.util.Set<String> names = new LinkedHashSet<>();
        Object data = parsed instanceof Map ? ((Map<?, ?>) parsed).get("data") : parsed;
        if (data instanceof List) {
            for (Object o : (List<?>) data) {
                Object id = o instanceof Map ? ((Map<?, ?>) o).get("id") : o;
                if (id instanceof String && !((String) id).isEmpty())
                    names.add(((String) id).startsWith("models/") ? ((String) id).substring(7) : (String) id);
            }
        }
        List<String> sorted = new ArrayList<>(names);
        Collections.sort(sorted);
        return sorted;
    }

    // ---- HTTP ----

    private static Map<String, String> headers(Provider p, String key) {
        Map<String, String> h = new LinkedHashMap<>();
        if (p.anthropic) {
            h.put("x-api-key", key);
            h.put("anthropic-version", "2023-06-01");
        } else if (!key.isEmpty()) {
            h.put("Authorization", "Bearer " + key);
        }
        return h;
    }

    private static HttpURLConnection request(String url, String method, Map<String, String> headers, String body,
                                             int timeoutMs, Cancellation cancel) throws IOException {
        final HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        if (cancel != null) {
            cancel.onCancel(new Runnable() {
                @Override public void run() {
                    // disconnect() may block on the socket, so never on the caller's thread.
                    new Thread() { @Override public void run() { c.disconnect(); } }.start();
                }
            });
        }
        c.setConnectTimeout(timeoutMs);
        c.setReadTimeout(timeoutMs);
        c.setInstanceFollowRedirects(false);
        c.setRequestMethod(method);
        for (Map.Entry<String, String> h : headers.entrySet()) c.setRequestProperty(h.getKey(), h.getValue());
        if (body != null) {
            c.setRequestProperty("Content-Type", "application/json");
            c.setDoOutput(true);
            try (OutputStream out = c.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
        }
        int status = c.getResponseCode();
        if (status < 200 || status >= 300) {
            c.disconnect();
            throw new HttpError(status, status == 401 || status == 403 ? "The provider rejected the API key"
                    : status == 402 ? "The provider says the account is out of credit"
                    : status == 404 ? "The provider does not know that model or address; check the model name"
                    : status == 400 || status == 422 ? "The provider rejected the request; check the model name"
                    : status == 429 ? "The provider's rate limit was hit" : "The provider returned HTTP " + status);
        }
        return c;
    }

    // ---- Streams ----

    /** What one event of a stream carried. */
    static final class Chunk {
        String text;
        boolean complete, cutOff;
    }

    interface Decoder { void decode(Map<?, ?> event, Chunk out) throws IOException; }

    static final Decoder OPENAI = new Decoder() {
        @Override public void decode(Map<?, ?> chunk, Chunk out) throws IOException {
            if (chunk.get("error") != null) throw new IOException("The model endpoint reported an error");
            Object choices = chunk.get("choices");
            if (!(choices instanceof List)) return;
            StringBuilder text = new StringBuilder();
            for (Object o : (List<?>) choices) {
                if (!(o instanceof Map)) continue;
                Map<?, ?> choice = (Map<?, ?>) o;
                Object reason = choice.get("finish_reason");
                if (reason != null) { out.complete = true; out.cutOff = reason.equals("length"); }
                Object delta = choice.get("delta");
                if (!(delta instanceof Map)) continue;
                Object t = ((Map<?, ?>) delta).get("content");
                if (t instanceof String) text.append((String) t);
            }
            if (text.length() > 0) out.text = text.toString();
        }
    };

    static final Decoder ANTHROPIC = new Decoder() {
        @Override public void decode(Map<?, ?> event, Chunk out) throws IOException {
            Object type = event.get("type");
            if ("error".equals(type)) throw new IOException("The model endpoint reported an error");
            if ("content_block_delta".equals(type) && event.get("delta") instanceof Map) {
                Map<?, ?> d = (Map<?, ?>) event.get("delta");
                if ("text_delta".equals(d.get("type")) && d.get("text") instanceof String) out.text = (String) d.get("text");
            } else if ("message_delta".equals(type) && event.get("delta") instanceof Map) {
                if ("max_tokens".equals(((Map<?, ?>) event.get("delta")).get("stop_reason"))) out.cutOff = true;
            } else if ("message_stop".equals(type)) {
                out.complete = true;
            }
        }
    };

    /** Reads the event stream, emitting actions as their lines complete. */
    static void read(BufferedReader reader, ActionModel.Sink sink, Cancellation cancel, long deadline, Decoder decoder) throws IOException {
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
            Chunk chunk = new Chunk();
            decoder.decode((Map<?, ?>) parsed, chunk);
            if (chunk.complete) complete = true;
            if (chunk.cutOff) cutOff = true;
            if (chunk.text != null) for (Action a : parser.feed(chunk.text)) { any = true; sink.action(a); }
            if (chunk.complete && decoder == ANTHROPIC) break;
        }
        if (cancel.isCancelled()) return;
        if (!complete) throw new BadReply("The model's reply ended early");
        if (!cutOff) for (Action a : parser.finish()) { any = true; sink.action(a); }
        if (!any) throw new BadReply("The model's answer held no action");
    }

    static void read(BufferedReader reader, ActionModel.Sink sink, Cancellation cancel, long deadline) throws IOException {
        read(reader, sink, cancel, deadline, OPENAI);
    }

    private static void stream(HttpURLConnection c, ActionModel.Sink sink, Cancellation cancel, int timeoutMs, Decoder d) throws IOException {
        try (InputStream in = c.getInputStream()) {
            read(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), sink, cancel,
                    System.currentTimeMillis() + timeoutMs, d);
        }
    }

    private static String imageData(ModelRequest r) {
        return Base64.getEncoder().encodeToString(r.observation.jpeg);
    }

    private static ModelRequest withoutImage(ModelRequest r) {
        Observation o = r.observation;
        return new ModelRequest(r.instruction, new Observation(null, o.width, o.height, o.elements, o.app, o.keyboardVisible),
                r.history, r.sentenceUnfinished);
    }

    // ---- OpenAI-compatible ----

    static final class Chat implements ActionModel {
        private final String url, key, model, tokenField;
        private final List<String> routing;
        private final int tokens, timeoutMs;

        /** {@code routing} pins OpenRouter providers; null elsewhere. */
        Chat(String url, String key, String model, List<String> routing, String tokenField, int tokens, int timeoutMs) {
            this.url = url; this.key = key; this.model = model; this.routing = routing;
            this.tokenField = tokenField; this.tokens = tokens; this.timeoutMs = timeoutMs;
        }

        String body(ModelRequest r) {
            Object content = ActionPrompt.userText(r);
            if (r.observation.jpeg != null) {
                content = Arrays.asList(Json.obj("type", "text", "text", content),
                        Json.obj("type", "image_url", "image_url", Json.obj("url", "data:image/jpeg;base64," + imageData(r))));
            }
            Map<String, Object> body = Json.obj("model", model, "stream", true, tokenField, tokens);
            if (routing != null) body.put("provider", Json.obj("order", routing, "allow_fallbacks", false));
            body.put("messages", Arrays.asList(Json.obj("role", "system", "content", ActionPrompt.SYSTEM),
                    Json.obj("role", "user", "content", content)));
            return Json.write(body);
        }

        @Override public void actions(ModelRequest r, Sink sink, Cancellation cancel) throws Exception {
            Map<String, String> h = new LinkedHashMap<>();
            if (!key.isEmpty()) h.put("Authorization", "Bearer " + key);
            h.put("Accept", "text/event-stream");
            HttpURLConnection c;
            try {
                c = request(url, "POST", h, body(r), timeoutMs, cancel);
            } catch (HttpError e) {
                // A text-only model rejects images; the element list alone still works.
                if ((e.status == 400 || e.status == 422) && r.observation.jpeg != null && !cancel.isCancelled()) {
                    actions(withoutImage(r), sink, cancel);
                    return;
                }
                throw e;
            }
            stream(c, sink, cancel, timeoutMs, OPENAI);
        }
    }

    // ---- Anthropic ----

    static final class AnthropicChat implements ActionModel {
        private final String base, key, model;
        private final int timeoutMs;

        AnthropicChat(String base, String key, String model, int timeoutMs) {
            this.base = base; this.key = key; this.model = model; this.timeoutMs = timeoutMs;
        }

        String body(ModelRequest r) {
            List<Object> content = new ArrayList<>();
            if (r.observation.jpeg != null)
                content.add(Json.obj("type", "image", "source", Json.obj("type", "base64", "media_type", "image/jpeg", "data", imageData(r))));
            content.add(Json.obj("type", "text", "text", ActionPrompt.userText(r)));
            return Json.write(Json.obj("model", model, "stream", true, "max_tokens", 2000, "system", ActionPrompt.SYSTEM,
                    "messages", Arrays.asList(Json.obj("role", "user", "content", content))));
        }

        @Override public void actions(ModelRequest r, Sink sink, Cancellation cancel) throws Exception {
            Map<String, String> h = headers(Provider.ANTHROPIC, key);
            h.put("Accept", "text/event-stream");
            HttpURLConnection c;
            try {
                c = request(base + "/messages", "POST", h, body(r), timeoutMs, cancel);
            } catch (HttpError e) {
                if ((e.status == 400 || e.status == 422) && r.observation.jpeg != null && !cancel.isCancelled()) {
                    actions(withoutImage(r), sink, cancel);
                    return;
                }
                throw e;
            }
            stream(c, sink, cancel, timeoutMs, ANTHROPIC);
        }
    }
}
