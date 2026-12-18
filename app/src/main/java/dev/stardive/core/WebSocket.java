package dev.stardive.core;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/** A minimal TLS WebSocket client (RFC 6455), enough for Soniox. */
public final class WebSocket {
    private static final int MAX_MESSAGE = 1 << 20;
    private final SecureRandom random = new SecureRandom();
    private final Socket socket;
    private final DataInputStream in;
    private final OutputStream out;

    public WebSocket(String host, String path, String bearer) throws Exception {
        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(host, 443), 8000);
        SSLSocket tls = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(plain, host, 443, true);
        SSLParameters p = tls.getSSLParameters();
        p.setEndpointIdentificationAlgorithm("HTTPS"); // SSLSocket does not check the host name by default.
        tls.setSSLParameters(p);
        tls.setSoTimeout(30000);
        tls.startHandshake();
        socket = tls;
        in = new DataInputStream(tls.getInputStream());
        out = tls.getOutputStream();

        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.getEncoder().encodeToString(nonce);
        out.write(("GET " + path + " HTTP/1.1\r\nHost: " + host + "\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Key: " + key + "\r\nAuthorization: Bearer " + bearer
                + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        String status = readLine(in);
        String accept = "", header;
        while (!(header = readLine(in)).isEmpty())
            if (header.regionMatches(true, 0, "Sec-WebSocket-Accept:", 0, 21)) accept = header.substring(21).trim();
        String expected = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
        if (!status.contains(" 101 ") || !accept.equals(expected)) {
            close();
            throw new IOException("Speech server refused the connection: " + status);
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != '\n') {
            if (c < 0) throw new IOException("connection closed");
            if (c != '\r') b.append((char) c);
            if (b.length() > 8192) throw new IOException("header too long");
        }
        return b.toString();
    }

    public void sendText(String text) throws IOException {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        send(1, b, b.length);
    }

    public void sendBinary(byte[] data, int length) throws IOException { send(2, data, length); }

    private synchronized void send(int opcode, byte[] data, int length) throws IOException {
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        out.write(frame(opcode, data, length, mask));
        out.flush();
    }

    static byte[] frame(int opcode, byte[] data, int length, byte[] mask) {
        ByteArrayOutputStream f = new ByteArrayOutputStream(length + 14);
        f.write(0x80 | opcode);
        if (length < 126) f.write(0x80 | length);
        else if (length < 65536) { f.write(0x80 | 126); f.write(length >> 8); f.write(length); }
        else { f.write(0x80 | 127); for (int s = 56; s >= 0; s -= 8) f.write((int) ((long) length >>> s)); }
        f.write(mask, 0, 4);
        for (int i = 0; i < length; i++) f.write(data[i] ^ mask[i & 3]);
        return f.toByteArray();
    }

    /** The next text message, or null when the server closed. Answers pings itself. */
    public String receive() throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        while (true) {
            int first = in.readUnsignedByte(), second = in.readUnsignedByte();
            long length = second & 0x7f;
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if (length < 0 || length + message.size() > MAX_MESSAGE) throw new IOException("message too large");
            byte[] mask = new byte[4];
            if ((second & 0x80) != 0) in.readFully(mask);
            byte[] payload = new byte[(int) length];
            in.readFully(payload);
            if ((second & 0x80) != 0) for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
            int opcode = first & 0x0f;
            if (opcode == 8) return null;
            if (opcode == 9) { send(10, payload, payload.length); continue; }
            if (opcode == 10) continue;
            message.write(payload, 0, payload.length);
            if ((first & 0x80) != 0) return new String(message.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public void close() {
        try { socket.close(); } catch (IOException ignored) { }
    }
}
