package com.aidigital.marketplace.generation.infrastructure.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.TrustManagerFactory;

import org.junit.jupiter.api.Test;

import com.aidigital.marketplace.generation.config.GenerationProperties;
import com.aidigital.marketplace.shared.web.ApiException;
import com.sun.net.httpserver.HttpServer;

class PinnedGenerationHttpClientTest {

    @Test
    void connectsToTheFirstResolvedAddressAndDoesNotResolveAgain() throws Exception {
        AtomicInteger lookups = new AtomicInteger();
        AtomicReference<String> host = new AtomicReference<>();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/pinned", exchange -> {
            host.set(exchange.getRequestHeaders().getFirst("Host"));
            byte[] response = "pinned".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(response);
            }
        });
        server.start();
        try {
            GenerationProperties properties = privateHttp();
            GenerationHttpUrlGuard guard = new GenerationHttpUrlGuard(properties, hostname -> {
                int call = lookups.incrementAndGet();
                if (call == 1) {
                    return new InetAddress[] {InetAddress.getByName("127.0.0.1")};
                }
                return new InetAddress[] {InetAddress.getByName("203.0.113.9")};
            });
            int port = server.getAddress().getPort();
            try (var response = new PinnedGenerationHttpClient(guard).exchange(
                    "POST",
                    java.net.URI.create("http://rebind.example:" + port + "/pinned"),
                    java.util.Map.of("X-Test", "1"),
                    "hello",
                    3000)) {
                assertThat(new String(response.body().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("pinned");
                assertThat(response.statusCode()).isEqualTo(200);
            }
            assertThat(lookups).hasValue(1);
            assertThat(host.get()).isEqualTo("rebind.example:" + port);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void doesNotConnectWhenAnyResolvedAddressIsBlocked() throws Exception {
        AtomicInteger hits = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.start();
        try {
            GenerationHttpUrlGuard guard = new GenerationHttpUrlGuard(new GenerationProperties(), hostname -> new InetAddress[] {
                    InetAddress.getByName("127.0.0.1"),
                    InetAddress.getByName("8.8.8.8")
            });
            assertThatThrownBy(() -> new PinnedGenerationHttpClient(guard).exchange(
                    "GET",
                    java.net.URI.create("https://mixed.example/v1"),
                    java.util.Map.of(),
                    null,
                    1000))
                    .isInstanceOf(ApiException.class);
            assertThat(hits).hasValue(0);
        } finally {
            server.stop(0);
        }
    }

    @Test
    void httpsKeepsTheOriginalHostnameForCertificateChecks() throws Exception {
        Path dir = Files.createTempDirectory("pinned-tls");
        Path store = dir.resolve("pin.p12");
        try {
            generateCertificate(store);
            KeyStore keys = KeyStore.getInstance("PKCS12");
            try (InputStream input = Files.newInputStream(store)) {
                keys.load(input, "changeit".toCharArray());
            }
            KeyManagerFactory keysFactory = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keysFactory.init(keys, "changeit".toCharArray());
            TrustManagerFactory trustFactory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            trustFactory.init(keys);
            SSLContext serverContext = SSLContext.getInstance("TLS");
            serverContext.init(keysFactory.getKeyManagers(), null, null);
            SSLContext clientContext = SSLContext.getInstance("TLS");
            clientContext.init(null, trustFactory.getTrustManagers(), null);
            try (SSLServerSocket server = (SSLServerSocket) serverContext.getServerSocketFactory()
                    .createServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
                server.setSoTimeout(5000);
                AtomicReference<String> request = new AtomicReference<>();
                Thread accepted = new Thread(() -> acceptOnce(server, request));
                accepted.start();
                GenerationProperties properties = new GenerationProperties();
                properties.setAllowPrivateAddresses(true);
                GenerationHttpUrlGuard guard = new GenerationHttpUrlGuard(properties, hostname -> {
                    assertThat(hostname).isEqualTo("pin.example");
                    return new InetAddress[] {InetAddress.getByName("127.0.0.1")};
                });
                int port = server.getLocalPort();
                try (var response = new PinnedGenerationHttpClient(guard, clientContext).exchange(
                        "GET",
                        java.net.URI.create("https://pin.example:" + port + "/ok"),
                        java.util.Map.of(),
                        null,
                        5000)) {
                    assertThat(response.statusCode()).isEqualTo(200);
                    assertThat(new String(response.body().readAllBytes(), StandardCharsets.UTF_8)).isEqualTo("ok");
                }
                accepted.join(5000);
                assertThat(request.get()).contains("Host: pin.example:" + port);

                GenerationHttpUrlGuard wrong = new GenerationHttpUrlGuard(properties, hostname -> {
                    assertThat(hostname).isEqualTo("wrong.example");
                    return new InetAddress[] {InetAddress.getByName("127.0.0.1")};
                });
                Thread rejected = new Thread(() -> acceptOnce(server, new AtomicReference<>()));
                rejected.start();
                assertThatThrownBy(() -> new PinnedGenerationHttpClient(wrong, clientContext).exchange(
                        "GET",
                        java.net.URI.create("https://wrong.example:" + port + "/ok"),
                        java.util.Map.of(),
                        null,
                        5000))
                        .isInstanceOf(java.io.IOException.class);
                rejected.join(5000);
            }
        } finally {
            Files.deleteIfExists(store);
            Files.deleteIfExists(dir);
        }
    }

    private static void acceptOnce(SSLServerSocket server, AtomicReference<String> request) {
        try (var socket = (javax.net.ssl.SSLSocket) server.accept()) {
            socket.setSoTimeout(5000);
            ByteArrayOutputStream raw = new ByteArrayOutputStream();
            InputStream input = socket.getInputStream();
            int previous = -1;
            int matched = 0;
            while (raw.size() < 8192) {
                int current = input.read();
                if (current < 0) {
                    break;
                }
                raw.write(current);
                if (previous == '\r' && current == '\n') {
                    matched++;
                    if (matched == 2) {
                        break;
                    }
                } else if (current != '\r') {
                    matched = 0;
                }
                previous = current;
            }
            request.set(raw.toString(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().write(
                    "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok".getBytes(StandardCharsets.ISO_8859_1));
            socket.getOutputStream().flush();
        } catch (Exception ignored) {
            // The negative hostname case fails during handshake.
        }
    }

    private static void generateCertificate(Path store) throws Exception {
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool.exe");
        if (!Files.exists(keytool)) {
            keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        }
        Process process = new ProcessBuilder(
                keytool.toString(),
                "-genkeypair",
                "-alias", "pin",
                "-keyalg", "RSA",
                "-keysize", "2048",
                "-storetype", "PKCS12",
                "-keystore", store.toString(),
                "-storepass", "changeit",
                "-keypass", "changeit",
                "-dname", "CN=pin.example",
                "-ext", "san=dns:pin.example",
                "-validity", "1",
                "-noprompt")
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = process.waitFor();
        assertThat(code).as(output).isZero();
    }

    @Test
    void doesNotReplayPostAcrossAddressesAfterRequestBytesAreWritten() throws Exception {
        AtomicInteger firstHits = new AtomicInteger();
        AtomicInteger secondHits = new AtomicInteger();
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (ServerSocket first = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            int port = first.getLocalPort();
            try (ServerSocket second = new ServerSocket(port, 1, InetAddress.getByName("127.0.0.2"))) {
                first.setSoTimeout(5000);
                second.setSoTimeout(1000);
                Future<?> f1 = pool.submit(() -> {
                    try (Socket s = first.accept()) {
                        firstHits.incrementAndGet();
                        s.setSoTimeout(3000);
                        InputStream in = s.getInputStream();
                        byte[] buf = new byte[512];
                        in.read(buf);
                    } catch (Exception ignored) {
                    }
                });
                Future<?> f2 = pool.submit(() -> {
                    try (Socket s = second.accept()) {
                        secondHits.incrementAndGet();
                    } catch (Exception ignored) {
                    }
                });
                GenerationHttpUrlGuard guard = new GenerationHttpUrlGuard(privateHttp(), hostname -> new InetAddress[] {
                        InetAddress.getByAddress(new byte[] {127, 0, 0, 1}),
                        InetAddress.getByAddress(new byte[] {127, 0, 0, 2})
                });
                assertThatThrownBy(() -> new PinnedGenerationHttpClient(guard).exchange(
                        "POST",
                        java.net.URI.create("http://multi.example:" + port + "/submit"),
                        java.util.Map.of("Content-Type", "application/json"),
                        "{\"prompt\":\"hello\"}",
                        2000))
                        .isInstanceOf(java.io.IOException.class);
                f1.get(5, TimeUnit.SECONDS);
                f2.get(5, TimeUnit.SECONDS);
                assertThat(firstHits).hasValue(1);
                assertThat(secondHits).hasValue(0);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void enforcesTotalRequestDeadlineAcrossSlowTrickleResponse() throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(5000);
            Future<?> serverTask = pool.submit(() -> {
                try (Socket s = server.accept()) {
                    s.setSoTimeout(3000);
                    s.getInputStream().read(new byte[512]);
                    OutputStream out = s.getOutputStream();
                    out.write("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1));
                    out.flush();
                    for (int i = 0; i < 30; i++) {
                        Thread.sleep(60);
                        out.write("1\r\na\r\n".getBytes(StandardCharsets.ISO_8859_1));
                        out.flush();
                    }
                } catch (Exception ignored) {
                }
            });
            GenerationHttpUrlGuard guard = new GenerationHttpUrlGuard(
                    privateHttp(), hostname -> new InetAddress[] {InetAddress.getByName("127.0.0.1")});
            long startNanos = System.nanoTime();
            assertThatThrownBy(() -> {
                try (var response = new PinnedGenerationHttpClient(guard).exchange(
                        "GET",
                        java.net.URI.create("http://slow.example:" + server.getLocalPort() + "/trickle"),
                        java.util.Map.of(),
                        null,
                        250)) {
                    response.body().readAllBytes();
                }
            }).isInstanceOf(SocketTimeoutException.class);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
            assertThat(elapsedMs).isLessThan(1500L);
            serverTask.get(5, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
    }

    private static GenerationProperties privateHttp() {
        GenerationProperties properties = new GenerationProperties();
        properties.setHttpsOnly(false);
        properties.setAllowPrivateAddresses(true);
        return properties;
    }
}
