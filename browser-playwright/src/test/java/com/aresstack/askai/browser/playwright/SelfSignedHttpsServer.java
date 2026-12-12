package com.aresstack.askai.browser.playwright;

import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * A local HTTPS server whose certificate no trust store knows: a key pair made by the JDK's own {@code keytool} for
 * 127.0.0.1, signed by itself. It answers every path with one body.
 */
final class SelfSignedHttpsServer implements AutoCloseable {

    private static final char[] PASSWORD = "changeit".toCharArray();

    private final HttpsServer server;
    private final File folder;

    SelfSignedHttpsServer(final String contentType, final byte[] body) throws Exception {
        folder = Files.createTempDirectory("askai-self-signed").toFile();
        try {
            server = start(contentType, body);
        } catch (Exception | Error failed) {
            deleteFolder();
            throw failed;
        }
    }

    private HttpsServer start(final String contentType, final byte[] body) throws Exception {
        File keystore = new File(folder, "server.p12");
        String keytool = new File(new File(System.getProperty("java.home"), "bin"),
                System.getProperty("os.name", "").toLowerCase().startsWith("windows") ? "keytool.exe" : "keytool")
                .getPath();
        List<String> command = Arrays.asList(keytool, "-genkeypair", "-alias", "server", "-keyalg", "RSA",
                "-keysize", "2048", "-validity", "2", "-dname", "CN=127.0.0.1", "-ext", "SAN=ip:127.0.0.1",
                "-storetype", "PKCS12", "-keystore", keystore.getPath(), "-storepass", new String(PASSWORD),
                "-keypass", new String(PASSWORD));
        Process process = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(new File(folder, "keytool.log")).start();
        try {
            if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0 || !keystore.isFile()) {
                throw new IOException("keytool could not make a key pair: "
                        + new String(Files.readAllBytes(new File(folder, "keytool.log").toPath())));
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly().waitFor(10, TimeUnit.SECONDS);
            }
        }
        KeyStore keys = KeyStore.getInstance("PKCS12");
        try (InputStream in = new FileInputStream(keystore)) {
            keys.load(in, PASSWORD);
        }
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(keys, PASSWORD);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(managers.getKeyManagers(), null, null);
        HttpsServer https = HttpsServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        https.setHttpsConfigurator(new HttpsConfigurator(context));
        https.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        https.start();
        return https;
    }

    /** {@code https://127.0.0.1:<port>} */
    String base() {
        return "https://127.0.0.1:" + server.getAddress().getPort();
    }

    @Override
    public void close() {
        server.stop(0);
        deleteFolder();
    }

    private void deleteFolder() {
        File[] files = folder.listFiles();
        if (files != null) {
            for (File file : files) {
                file.delete();
            }
        }
        folder.delete();
    }
}
