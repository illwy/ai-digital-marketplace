package com.aidigital.marketplace.generation.infrastructure.adapter;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

import com.aidigital.marketplace.generation.infrastructure.adapter.GenerationHttpUrlGuard.PinnedDestination;

/**
 * Connects to addresses already accepted by GenerationHttpUrlGuard.
 * java.net.http.HttpClient resolves the hostname again at connect time, and Java 17
 * exposes no per-client DNS resolver. A checked InetAddress is used for the socket
 * while the original hostname stays on the Host header and TLS SNI.
 */
final class PinnedGenerationHttpClient {

    private static final int MAX_HEADER_CHARS = 64 * 1024;
    private static final int MAX_ADDRESSES_TRIED = 8;

    private final GenerationHttpUrlGuard urlGuard;
    private final SSLContext sslContext;

    PinnedGenerationHttpClient(GenerationHttpUrlGuard urlGuard) {
        this(urlGuard, defaultSslContext());
    }

    PinnedGenerationHttpClient(GenerationHttpUrlGuard urlGuard, SSLContext sslContext) {
        this.urlGuard = urlGuard;
        this.sslContext = sslContext;
    }

    PinnedHttpResponse exchange(String method, URI uri, Map<String, String> headers, String body, int timeoutMs)
            throws IOException {
        byte[] payload = body == null ? null : body.getBytes(StandardCharsets.UTF_8);
        return exchangeBytes(method, uri, headers, payload, timeoutMs);
    }

    PinnedHttpResponse exchangeBytes(String method, URI uri, Map<String, String> headers, byte[] payload, int timeoutMs)
            throws IOException {
        PinnedDestination pinned = urlGuard.pin(uri.toString());
        String verb = method == null ? "" : method.trim().toUpperCase(Locale.ROOT);
        if (!verb.matches("[A-Z]{1,16}")) {
            throw new IOException("unsupported method");
        }
        int timeout = Math.max(1, timeoutMs);
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeout);
        ConnectedSocket connected = connectAndHandshake(pinned, deadlineNanos);
        boolean ready = false;
        try {
            connected.active().setSoTimeout(remainingTimeoutMs(deadlineNanos));
            writeRequest(connected.out(), pinned, verb, headers, payload);
            InputStream deadlineIn = new DeadlineInputStream(connected.active(), connected.in(), deadlineNanos);
            PinnedHttpResponse response = readResponse(connected.active(), deadlineIn);
            ready = true;
            return response;
        } finally {
            if (!ready) {
                closeQuietly(connected.tls(), connected.raw());
            }
        }
    }

    private ConnectedSocket connectAndHandshake(PinnedDestination pinned, long deadlineNanos) throws IOException {
        int attempts = Math.min(MAX_ADDRESSES_TRIED, pinned.addresses().size());
        IOException lastFailure = null;
        for (int i = 0; i < attempts; i++) {
            Socket raw = new Socket();
            SSLSocket tls = null;
            boolean connected = false;
            try {
                int connectTimeout = Math.min(remainingTimeoutMs(deadlineNanos), 15_000);
                raw.connect(new InetSocketAddress(pinned.addresses().get(i), pinned.port()), connectTimeout);
                raw.setSoTimeout(remainingTimeoutMs(deadlineNanos));
                raw.setTcpNoDelay(true);
                Socket active = raw;
                OutputStream out;
                InputStream in;
                if ("https".equalsIgnoreCase(pinned.uri().getScheme())) {
                    tls = (SSLSocket) sslContext.getSocketFactory()
                            .createSocket(raw, pinned.host(), pinned.port(), true);
                    SSLParameters parameters = tls.getSSLParameters();
                    parameters.setEndpointIdentificationAlgorithm("HTTPS");
                    parameters.setApplicationProtocols(new String[] {"http/1.1"});
                    if (!pinned.host().contains(":")) {
                        parameters.setServerNames(List.of(new SNIHostName(pinned.host())));
                    }
                    tls.setSSLParameters(parameters);
                    tls.setSoTimeout(remainingTimeoutMs(deadlineNanos));
                    tls.startHandshake();
                    active = tls;
                    out = tls.getOutputStream();
                    in = tls.getInputStream();
                } else {
                    out = raw.getOutputStream();
                    in = raw.getInputStream();
                }
                connected = true;
                return new ConnectedSocket(raw, tls, active, out, in);
            } catch (IOException ex) {
                lastFailure = ex;
            } finally {
                if (!connected) {
                    closeQuietly(tls, raw);
                }
            }
        }
        throw new IOException("pinned connection failed", lastFailure);
    }

    private static int remainingTimeoutMs(long deadlineNanos) throws SocketTimeoutException {
        long remainingNanos = deadlineNanos - System.nanoTime();
        if (remainingNanos <= 0L) {
            throw new SocketTimeoutException("request deadline exceeded");
        }
        long millis = TimeUnit.NANOSECONDS.toMillis(remainingNanos);
        return (int) Math.max(1L, Math.min(Integer.MAX_VALUE, millis));
    }

    private static void closeQuietly(SSLSocket tls, Socket raw) {
        try {
            if (tls != null) {
                tls.close();
            } else if (raw != null) {
                raw.close();
            }
        } catch (IOException ignored) {
            // Best-effort close on failed connect/exchange.
        }
    }

    private static void writeRequest(
            OutputStream out, PinnedDestination pinned, String method, Map<String, String> headers, byte[] body)
            throws IOException {
        StringBuilder raw = new StringBuilder();
        raw.append(method).append(' ').append(requestTarget(pinned.uri())).append(" HTTP/1.1\r\n");
        raw.append("Host: ").append(hostHeader(pinned)).append("\r\n");
        if (headers != null) {
            for (Map.Entry<String, String> header : headers.entrySet()) {
                if (header.getKey() == null || header.getValue() == null || "host".equalsIgnoreCase(header.getKey())) {
                    continue;
                }
                if (hasLineBreak(header.getKey()) || hasLineBreak(header.getValue())) {
                    throw new IOException("invalid header");
                }
                raw.append(header.getKey()).append(": ").append(header.getValue()).append("\r\n");
            }
        }
        raw.append("Connection: close\r\n");
        if (body != null) {
            raw.append("Content-Length: ").append(body.length).append("\r\n");
        }
        raw.append("\r\n");
        out.write(raw.toString().getBytes(StandardCharsets.ISO_8859_1));
        if (body != null && body.length > 0) {
            out.write(body);
        }
        out.flush();
    }

    private static PinnedHttpResponse readResponse(Socket socket, InputStream rawIn) throws IOException {
        InputStream in = new BufferedInputStream(rawIn);
        String statusLine = readLine(in);
        if (!statusLine.startsWith("HTTP/1.")) {
            throw new IOException("unsupported response");
        }
        String[] parts = statusLine.split(" ", 3);
        if (parts.length < 2) {
            throw new IOException("invalid status");
        }
        int status;
        try {
            status = Integer.parseInt(parts[1]);
        } catch (NumberFormatException ex) {
            throw new IOException("invalid status");
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        int headerBytes = statusLine.length();
        while (true) {
            String line = readLine(in);
            headerBytes += line.length();
            if (headerBytes > MAX_HEADER_CHARS) {
                throw new IOException("response headers too large");
            }
            if (line.isEmpty()) {
                break;
            }
            int split = line.indexOf(':');
            if (split <= 0) {
                throw new IOException("invalid response header");
            }
            String name = line.substring(0, split).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(split + 1).trim();
            headers.computeIfAbsent(name, ignored -> new ArrayList<>()).add(value);
        }
        return new PinnedHttpResponse(socket, status, headers, bodyStream(in, headers));
    }

    private static InputStream bodyStream(InputStream in, Map<String, List<String>> headers) throws IOException {
        List<String> transfer = headers.get("transfer-encoding");
        if (transfer != null && !transfer.isEmpty()) {
            if (transfer.size() != 1 || !"chunked".equalsIgnoreCase(transfer.get(0))) {
                throw new IOException("unsupported transfer encoding");
            }
            return new ChunkedInputStream(in);
        }
        List<String> lengths = headers.get("content-length");
        if (lengths != null) {
            if (lengths.size() != 1) {
                throw new IOException("invalid content length");
            }
            long length;
            try {
                length = Long.parseLong(lengths.get(0).trim());
            } catch (NumberFormatException ex) {
                throw new IOException("invalid content length");
            }
            if (length < 0) {
                throw new IOException("invalid content length");
            }
            return new FixedLengthInputStream(in, length);
        }
        return in;
    }

    private static String requestTarget(URI uri) {
        String path = uri.getRawPath();
        if (path == null || path.isBlank()) {
            path = "/";
        }
        if (uri.getRawQuery() != null) {
            return path + "?" + uri.getRawQuery();
        }
        return path;
    }

    private static String hostHeader(PinnedDestination pinned) {
        String host = pinned.host().contains(":") ? "[" + pinned.host() + "]" : pinned.host();
        int defaultPort = "https".equalsIgnoreCase(pinned.uri().getScheme()) ? 443 : 80;
        return pinned.port() == defaultPort ? host : host + ":" + pinned.port();
    }

    private static boolean hasLineBreak(String value) {
        return value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || value.indexOf('\0') >= 0;
    }

    private static String readLine(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int previous = -1;
        while (out.size() <= MAX_HEADER_CHARS) {
            int current = in.read();
            if (current < 0) {
                throw new IOException("unexpected eof");
            }
            if (previous == '\r' && current == '\n') {
                byte[] data = out.toByteArray();
                return new String(data, 0, Math.max(0, data.length - 1), StandardCharsets.ISO_8859_1);
            }
            out.write(current);
            previous = current;
        }
        throw new IOException("response headers too large");
    }

    private static SSLContext defaultSslContext() {
        try {
            return SSLContext.getDefault();
        } catch (Exception ex) {
            throw new IllegalStateException("TLS unavailable");
        }
    }

    static final class PinnedHttpResponse implements AutoCloseable {
        private final Socket socket;
        private final int statusCode;
        private final Map<String, List<String>> headers;
        private final InputStream body;

        private PinnedHttpResponse(Socket socket, int statusCode, Map<String, List<String>> headers, InputStream body) {
            this.socket = socket;
            this.statusCode = statusCode;
            this.headers = headers;
            this.body = new FilterInputStream(body) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        socket.close();
                    }
                }
            };
        }

        int statusCode() {
            return statusCode;
        }

        Optional<String> firstHeader(String name) {
            List<String> values = headers.get(name.toLowerCase(Locale.ROOT));
            if (values == null || values.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(values.get(0));
        }

        InputStream body() {
            return body;
        }

        @Override
        public void close() throws IOException {
            body.close();
        }
    }

    private record ConnectedSocket(Socket raw, SSLSocket tls, Socket active, OutputStream out, InputStream in) {}

    private static final class DeadlineInputStream extends FilterInputStream {
        private final Socket socket;
        private final long deadlineNanos;

        private DeadlineInputStream(Socket socket, InputStream in, long deadlineNanos) {
            super(in);
            this.socket = socket;
            this.deadlineNanos = deadlineNanos;
        }

        @Override
        public int read() throws IOException {
            socket.setSoTimeout(remainingTimeoutMs(deadlineNanos));
            return in.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            socket.setSoTimeout(remainingTimeoutMs(deadlineNanos));
            return in.read(buffer, offset, length);
        }
    }

    private static final class FixedLengthInputStream extends InputStream {
        private final InputStream in;
        private long remaining;

        private FixedLengthInputStream(InputStream in, long remaining) {
            this.in = in;
            this.remaining = remaining;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (remaining == 0) {
                return -1;
            }
            int n = in.read(buffer, offset, (int) Math.min(length, remaining));
            if (n < 0) {
                throw new IOException("truncated body");
            }
            remaining -= n;
            return n;
        }
    }

    private static final class ChunkedInputStream extends InputStream {
        private final InputStream in;
        private long remaining;
        private boolean done;

        private ChunkedInputStream(InputStream in) {
            this.in = in;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int n = read(one, 0, 1);
            return n < 0 ? -1 : one[0] & 0xff;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            if (done) {
                return -1;
            }
            if (remaining == 0 && !nextChunk()) {
                return -1;
            }
            int n = in.read(buffer, offset, (int) Math.min(length, remaining));
            if (n < 0) {
                throw new IOException("truncated chunk");
            }
            remaining -= n;
            if (remaining == 0) {
                consumeCrlf();
            }
            return n;
        }

        private boolean nextChunk() throws IOException {
            String line = readLine(in);
            int extension = line.indexOf(';');
            String sizeText = (extension >= 0 ? line.substring(0, extension) : line).trim();
            long size;
            try {
                size = Long.parseLong(sizeText, 16);
            } catch (NumberFormatException ex) {
                throw new IOException("invalid chunk");
            }
            if (size < 0) {
                throw new IOException("invalid chunk");
            }
            if (size == 0) {
                while (!readLine(in).isEmpty()) {
                    // Discard trailers. Response headers were already captured.
                }
                done = true;
                return false;
            }
            remaining = size;
            return true;
        }

        private void consumeCrlf() throws IOException {
            int first = in.read();
            int second = in.read();
            if (first != '\r' || second != '\n') {
                throw new IOException("invalid chunk");
            }
        }
    }
}
