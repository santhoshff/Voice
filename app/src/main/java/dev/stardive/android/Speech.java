package dev.stardive.android;

import dev.stardive.core.Json;
import dev.stardive.core.UtteranceAssembler;
import dev.stardive.core.WebSocket;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Streaming speech recognition over Soniox's real-time WebSocket API. */
final class Speech {
    interface Listener {
        void partial(String text);
        void utterance(String text);
        void failed(String reason);
    }

    private static final int[] RETRY_MS = {0, 250, 500, 1000, 2000, 5000};
    private final String key;
    private final Listener listener;
    private final ArrayBlockingQueue<byte[]> audio = new ArrayBlockingQueue<>(300); // 30 s of 100 ms chunks
    private final UtteranceAssembler assembler = new UtteranceAssembler();
    private volatile boolean stopped;
    private Thread thread;

    Speech(String key, Listener listener) { this.key = key; this.listener = listener; }

    void start() {
        thread = new Thread("stardive-speech") {
            @Override public void run() { loop(); }
        };
        thread.start();
    }

    void stop() {
        stopped = true;
        if (thread != null) thread.interrupt();
    }

    /** Never blocks: the oldest audio is dropped when the connection falls behind. */
    void append(byte[] chunk) {
        while (!audio.offer(chunk)) audio.poll();
    }

    private void loop() {
        int failures = 0;
        while (!stopped) {
            WebSocket socket = null;
            try {
                socket = new WebSocket("stt-rt.soniox.com", "/transcribe-websocket", key);
                socket.sendText(Json.write(Json.obj("model", "stt-rt-v6", "audio_format", "pcm_s16le",
                        "sample_rate", 16000, "num_channels", 1, "language_hints", java.util.Arrays.asList("en"),
                        "enable_endpoint_detection", true, "max_endpoint_delay_ms", 1500,
                        "endpoint_sensitivity", 0.3, "endpoint_latency_adjustment_level", 2)));
                failures = 0;
                run(socket);
            } catch (Fatal e) {
                if (!stopped) listener.failed(e.getMessage());
                return;
            } catch (Exception e) {
                if (stopped) return;
                if (failures >= RETRY_MS.length) { listener.failed("Speech server unreachable"); return; }
                try { Thread.sleep(RETRY_MS[failures++]); } catch (InterruptedException ie) { return; }
            } finally {
                if (socket != null) socket.close();
                emit(null, true);
            }
        }
    }

    private static final class Fatal extends Exception {
        Fatal(String m) { super(m); }
    }

    private void run(final WebSocket socket) throws Exception {
        final Exception[] readFailure = {null};
        Thread reader = new Thread("stardive-speech-read") {
            @Override public void run() {
                try {
                    String message;
                    while (!stopped && (message = socket.receive()) != null) handle(message);
                    if (!stopped) readFailure[0] = new java.io.IOException("closed");
                } catch (Exception e) {
                    if (!stopped) readFailure[0] = e;
                }
                socket.close();
            }
        };
        reader.start();
        long lastPing = System.currentTimeMillis();
        int pingId = 0;
        try {
            while (!stopped && readFailure[0] == null) {
                byte[] chunk = audio.poll(200, TimeUnit.MILLISECONDS);
                long now = System.currentTimeMillis();
                if (chunk != null) socket.sendBinary(chunk, chunk.length);
                if (now - lastPing >= 5000) { socket.sendText("{\"type\":\"ping\",\"id\":" + (++pingId) + "}"); lastPing = now; }
                boolean expired;
                synchronized (assembler) {
                    UtteranceAssembler.Event e = assembler.expire(System.nanoTime() / 1_000_000);
                    expired = e != null;
                    if (e != null) deliver(e);
                }
                if (expired) socket.sendText("{\"type\":\"finalize\"}");
            }
        } finally {
            socket.close();
            reader.interrupt();
        }
        if (readFailure[0] instanceof Fatal) throw (Fatal) readFailure[0];
        if (readFailure[0] != null) throw readFailure[0];
    }

    private void handle(String text) throws Exception {
        Object parsed = Json.parse(text);
        if (!(parsed instanceof Map)) return;
        Map<?, ?> m = (Map<?, ?>) parsed;
        if (m.get("error_code") instanceof Double) {
            int code = ((Double) m.get("error_code")).intValue();
            if (code >= 400 && code <= 403) {
                throw new Fatal(code == 401 ? "Soniox rejected the API key"
                        : code == 402 ? "Soniox balance is exhausted" : "Soniox refused the request");
            }
            throw new java.io.IOException("Soniox error " + code);
        }
        if (m.get("type") != null || !(m.get("tokens") instanceof List)) return;
        List<UtteranceAssembler.Token> tokens = new ArrayList<>();
        for (Object o : (List<?>) m.get("tokens")) {
            Map<?, ?> t = (Map<?, ?>) o;
            tokens.add(new UtteranceAssembler.Token(String.valueOf(t.get("text")), Boolean.TRUE.equals(t.get("is_final"))));
        }
        synchronized (assembler) {
            for (UtteranceAssembler.Event e : assembler.consume(tokens, System.nanoTime() / 1_000_000)) deliver(e);
        }
    }

    private void emit(UtteranceAssembler.Event ignored, boolean flush) {
        if (!flush) return;
        synchronized (assembler) {
            UtteranceAssembler.Event e = assembler.finish();
            if (e != null && !stopped) deliver(e);
        }
    }

    private void deliver(UtteranceAssembler.Event e) {
        if (e.finished) listener.utterance(e.text); else listener.partial(e.text);
    }
}
