package dev.stardive.core;

import static org.junit.Assert.*;

import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class ProvidersTest {
    static ModelRequest request(boolean image) {
        return new ModelRequest("press next", new Observation(image ? new byte[] {1, 2, 3} : null, 400, 800,
                new ArrayList<ScreenElement>(), "", false), new ArrayList<CompletedStep>(), false);
    }

    @Test public void addressesMustBeSafeToSendAKeyTo() {
        assertNull(Provider.checkUrl("https://api.example.com/v1"));
        assertNotNull(Provider.checkUrl("http://api.example.com/v1"));
        assertNotNull(Provider.checkUrl("https://user:pw@api.example.com/v1"));
        assertNotNull(Provider.checkUrl("https:///v1"));
        assertNotNull(Provider.checkUrl("https://a.com/v1?x=1"));
        assertNotNull(Provider.checkUrl("not a url"));
    }

    @Test public void choiceValidation() {
        assertNull(new ModelChoice(Provider.OPENROUTER, "", "", "", true).problem());
        assertTrue(new ModelChoice(Provider.OPENROUTER, "", "", "", true).usesBuiltInPair());
        assertNotNull(new ModelChoice(Provider.OPENAI, "", "", "", true).problem());
        assertNotNull(new ModelChoice(Provider.CUSTOM, "m", "", "", true).problem());
        assertNull(new ModelChoice(Provider.CUSTOM, "m", "", "https://h.example/v1/", true).problem());
        assertEquals("https://h.example/v1", new ModelChoice(Provider.CUSTOM, "m", "", "https://h.example/v1/", true).endpoint());
        assertEquals(Provider.ANTHROPIC, Provider.byId("anthropic"));
        assertEquals(Provider.OPENROUTER, Provider.byId("nonsense"));
    }

    @Test public void parsesModelLists() throws Exception {
        List<String> names = Models.parseModelList("{\"data\":[{\"id\":\"models/gemini-x\"},{\"id\":\"b\"},{\"id\":\"a\"},{\"id\":\"b\"}]}");
        assertEquals(Arrays.asList("a", "b", "gemini-x"), names);
        assertTrue(Models.parseModelList("{\"data\":[]}").isEmpty());
    }

    @Test public void openAiBodiesDifferByProvider() {
        Map<?, ?> openai = (Map<?, ?>) Json.parse(new Models.Chat("u", "k", "m", null, "max_completion_tokens", 4000, 1).body(request(true)));
        assertEquals(4000.0, openai.get("max_completion_tokens"));
        assertNull(openai.get("max_tokens"));
        assertNull(openai.get("provider"));
        Map<?, ?> router = (Map<?, ?>) Json.parse(new Models.Chat("u", "k", "m", Arrays.asList("p"), "max_tokens", 2000, 1).body(request(false)));
        assertNotNull(router.get("provider"));
        assertTrue(Json.write(router).contains("\"content\":\"Instruction"));
    }

    @Test public void anthropicBodyAndStream() throws Exception {
        Map<?, ?> body = (Map<?, ?>) Json.parse(new Models.AnthropicChat("u", "k", "claude-x", 1).body(request(true)));
        assertEquals(ActionPrompt.SYSTEM, body.get("system"));
        String json = Json.write(body);
        assertTrue(json.contains("\"type\":\"image\"") && json.contains("image/jpeg"));
        final List<Action> got = new ArrayList<>();
        String sse = "event: message_start\ndata: {\"type\":\"message_start\"}\n\n"
                + "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"tap 4\\nta\"}}\n\n"
                + "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"p 5\"}}\n\n"
                + "data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\ndata: {\"type\":\"message_stop\"}\n\n";
        Models.read(new BufferedReader(new StringReader(sse)), new ActionModel.Sink() {
            @Override public void action(Action a) { got.add(a); }
        }, new Cancellation(), Long.MAX_VALUE, Models.ANTHROPIC);
        assertEquals(Arrays.asList(Action.tap(4), Action.tap(5)), got);
    }

    @Test public void anthropicErrorEventsFail() {
        try {
            Models.read(new BufferedReader(new StringReader("data: {\"type\":\"error\"}\n")), new ActionModel.Sink() {
                @Override public void action(Action a) { }
            }, new Cancellation(), Long.MAX_VALUE, Models.ANTHROPIC);
            fail();
        } catch (java.io.IOException expected) { }
    }

    @Test public void cutOffRepliesDropTheUnfinishedLine() throws Exception {
        final List<Action> got = new ArrayList<>();
        String sse = "data: {\"choices\":[{\"delta\":{\"content\":\"tap 1\\ntap 2\"},\"finish_reason\":\"length\"}]}\n\ndata: [DONE]\n";
        Models.read(new BufferedReader(new StringReader(sse)), new ActionModel.Sink() {
            @Override public void action(Action a) { got.add(a); }
        }, new Cancellation(), Long.MAX_VALUE);
        assertEquals(Arrays.asList(Action.tap(1)), got);
    }

    /** A tiny server that records requests; it refuses images with 400, as a text-only model would. */
    @Test public void retriesWithoutTheScreenshotWhenImagesAreRefused() throws Exception {
        final List<String> bodies = new ArrayList<>(), auth = new ArrayList<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", new com.sun.net.httpserver.HttpHandler() {
            @Override public void handle(com.sun.net.httpserver.HttpExchange x) throws java.io.IOException {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                InputStream in = x.getRequestBody();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
                String body = new String(b.toByteArray(), StandardCharsets.UTF_8);
                synchronized (bodies) { bodies.add(body); auth.add(String.valueOf(x.getRequestHeaders().getFirst("Authorization"))); }
                boolean image = body.contains("image_url");
                byte[] out = (image ? "{\"error\":\"no images\"}"
                        : "data: {\"choices\":[{\"delta\":{\"content\":\"tap 7\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n").getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(image ? 400 : 200, out.length);
                OutputStream o = x.getResponseBody();
                o.write(out);
                o.close();
            }
        });
        server.start();
        try {
            final List<Action> got = new ArrayList<>();
            new Models.Chat("http://127.0.0.1:" + server.getAddress().getPort() + "/v1/chat/completions", "sk-test", "m", null,
                    "max_tokens", 100, 5000).actions(request(true), new ActionModel.Sink() {
                @Override public void action(Action a) { got.add(a); }
            }, new Cancellation());
            assertEquals(Arrays.asList(Action.tap(7)), got);
            assertEquals(2, bodies.size());
            assertTrue(bodies.get(0).contains("image_url"));
            assertFalse(bodies.get(1).contains("image_url"));
            assertEquals("Bearer sk-test", auth.get(1));
        } finally {
            server.stop(0);
        }
    }

    @Test public void errorMessagesNeverContainTheKey() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", new com.sun.net.httpserver.HttpHandler() {
            @Override public void handle(com.sun.net.httpserver.HttpExchange x) throws java.io.IOException {
                x.sendResponseHeaders(401, -1);
                x.close();
            }
        });
        server.start();
        try {
            new Models.Chat("http://127.0.0.1:" + server.getAddress().getPort() + "/c", "sk-secret-123", "m", null, "max_tokens", 1, 5000)
                    .actions(request(false), new ActionModel.Sink() { @Override public void action(Action a) { } }, new Cancellation());
            fail();
        } catch (Exception e) {
            assertEquals("The provider rejected the API key", e.getMessage());
            assertFalse(String.valueOf(e.getMessage()).contains("sk-secret"));
        } finally {
            server.stop(0);
        }
    }
}
