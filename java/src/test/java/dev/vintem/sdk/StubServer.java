package dev.vintem.sdk;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A one-request-per-connection HTTP/1.1 server on a raw {@link ServerSocket}.
 *
 * <p>The JDK {@code HttpServer} cannot reliably cut a connection without answering, and the
 * transport tests need exactly that: {@link Reply#DROP} closes the socket after the request was
 * read, so the client sees an {@link IOException}; {@link Reply#HANG} never answers.
 */
final class StubServer implements AutoCloseable {

    /** Answers a request; {@code attempt} counts requests from 1. */
    @FunctionalInterface
    interface Handler {
        Reply handle(RecordedRequest request, int attempt);
    }

    record RecordedRequest(String method, String target, Map<String, String> headers, String body) {
        /** Header value by case-insensitive name, or null. */
        String header(String name) {
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        String path() {
            int q = target.indexOf('?');
            return q < 0 ? target : target.substring(0, q);
        }

        String query() {
            int q = target.indexOf('?');
            return q < 0 ? null : target.substring(q + 1);
        }
    }

    record Reply(int status, Map<String, String> headers, String body) {
        static final Reply DROP = new Reply(-1, Map.of(), "");
        static final Reply HANG = new Reply(-2, Map.of(), "");
        /** Sends a 200 head promising a body, then stops sending. */
        static final Reply STALL_BODY = new Reply(-3, Map.of(), "");

        static Reply json(int status, String body) {
            return new Reply(status, Map.of("Content-Type", "application/json"), body);
        }

        static Reply problem(int status, String code) {
            return new Reply(status, Map.of("Content-Type", "application/problem+json"),
                    "{\"type\":\"https://vintem.dev/problems/" + code + "\",\"title\":\"t\",\"status\":" + status
                            + ",\"detail\":\"" + code + " detail\"}");
        }

        Reply withHeader(String name, String value) {
            var copy = new TreeMap<String, String>(headers);
            copy.put(name, value);
            return new Reply(status, copy, body);
        }
    }

    private final ServerSocket server;
    private final Handler handler;
    private final AtomicInteger attempts = new AtomicInteger();
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    final List<RecordedRequest> requests = new CopyOnWriteArrayList<>();

    private StubServer(Handler handler) throws IOException {
        this.handler = handler;
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        Thread.ofPlatform().daemon().name("stub-accept").start(this::acceptLoop);
    }

    static StubServer start(Handler handler) {
        try {
            return new StubServer(handler);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    URI url() {
        return URI.create("http://127.0.0.1:" + server.getLocalPort());
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                open.add(socket);
                Thread.ofPlatform().daemon().start(() -> serve(socket));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket socket) {
        try (socket) {
            InputStream in = socket.getInputStream();
            String head = readHead(in);
            if (head == null) {
                return;
            }
            String[] lines = head.split("\r\n");
            String[] requestLine = lines[0].split(" ");
            Map<String, String> headers = new TreeMap<>();
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                headers.put(lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT),
                        lines[i].substring(colon + 1).trim());
            }
            int length = Integer.parseInt(headers.getOrDefault("content-length", "0"));
            String body = new String(in.readNBytes(length), StandardCharsets.UTF_8);
            var request = new RecordedRequest(requestLine[0], requestLine[1], headers, body);
            requests.add(request);

            Reply reply = handler.handle(request, attempts.incrementAndGet());
            if (reply == Reply.DROP) {
                return;
            }
            if (reply == Reply.STALL_BODY) {
                socket.getOutputStream().write(("HTTP/1.1 200 X\r\nContent-Type: application/json\r\n"
                        + "Content-Length: 1000\r\n\r\n{\"id\":").getBytes(StandardCharsets.ISO_8859_1));
                socket.getOutputStream().flush();
                in.read(); // blocks until the client gives up or the server closes
                return;
            }
            if (reply == Reply.HANG) {
                in.read(); // blocks until the client gives up or the server closes
                return;
            }
            write(socket.getOutputStream(), reply);
        } catch (IOException ignored) {
            // the client went away; nothing to do
        } finally {
            open.remove(socket);
        }
    }

    private static String readHead(InputStream in) throws IOException {
        var buffer = new ByteArrayOutputStream();
        int matched = 0;
        int b;
        while ((b = in.read()) != -1) {
            buffer.write(b);
            matched = (b == "\r\n\r\n".charAt(matched)) ? matched + 1 : (b == '\r' ? 1 : 0);
            if (matched == 4) {
                String head = buffer.toString(StandardCharsets.ISO_8859_1);
                return head.substring(0, head.length() - 4);
            }
        }
        return null;
    }

    private static void write(OutputStream out, Reply reply) throws IOException {
        byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
        var head = new StringBuilder("HTTP/1.1 ").append(reply.status()).append(" X\r\n");
        reply.headers().forEach((k, v) -> head.append(k).append(": ").append(v).append("\r\n"));
        head.append("Content-Length: ").append(body.length).append("\r\nConnection: close\r\n\r\n");
        out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        out.write(body);
        out.flush();
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException ignored) {
            // closing anyway
        }
        for (Socket socket : open) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }
}
