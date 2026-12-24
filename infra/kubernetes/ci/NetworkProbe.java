import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

/**
 * Network client of the platform validation; the runtime image has no HTTP client of its own.
 *
 * <pre>
 * connect HOST PORT             prints open or blocked (timed out); anything else is an error
 * listen PORT...                accepts and closes connections
 * load URL CA_FILE STOP_FILE    requests URL, each on a new connection, until STOP_FILE exists
 * </pre>
 */
public final class NetworkProbe {

    private static final int TIMEOUT_MILLIS = 3000;

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "connect" -> connect(args[1], Integer.parseInt(args[2]));
            case "listen" -> listen(args);
            case "load" -> load(args[1], args[2], Path.of(args[3]));
            default -> throw new IllegalArgumentException(args[0]);
        }
    }

    private static void connect(String host, int port) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), TIMEOUT_MILLIS);
            System.out.println("open");
        } catch (SocketTimeoutException timedOut) {
            System.out.println("blocked");
        }
    }

    private static void listen(String[] args) throws Exception {
        Thread last = null;
        for (int i = 1; i < args.length; i++) {
            ServerSocket server = new ServerSocket(Integer.parseInt(args[i]));
            last = new Thread(() -> {
                while (true) {
                    try {
                        server.accept().close();
                    } catch (IOException failure) {
                        throw new IllegalStateException(failure);
                    }
                }
            });
            last.start();
        }
        last.join();
    }

    private static void load(String url, String authority, Path stop) throws Exception {
        System.setProperty("http.keepAlive", "false");
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        try (InputStream certificate = new FileInputStream(authority)) {
            trust.setCertificateEntry("ca", CertificateFactory.getInstance("X.509").generateCertificate(certificate));
        }
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        SSLContext context = SSLContext.getInstance("TLSv1.3");
        context.init(null, managers.getTrustManagers(), null);

        int requests = 0;
        int failures = 0;
        while (!Files.exists(stop)) {
            requests++;
            try {
                HttpsURLConnection connection = (HttpsURLConnection) URI.create(url).toURL().openConnection();
                connection.setSSLSocketFactory(context.getSocketFactory());
                connection.setConnectTimeout(TIMEOUT_MILLIS);
                connection.setReadTimeout(TIMEOUT_MILLIS);
                int status = connection.getResponseCode();
                if (status != 200) {
                    throw new IOException("status " + status);
                }
                try (InputStream body = connection.getInputStream()) {
                    body.readAllBytes();
                }
                if (requests == 1) {
                    System.out.println("started");
                }
            } catch (IOException failure) {
                failures++;
                System.out.println("request " + requests + " failed: " + failure);
            }
            Thread.sleep(100);
        }
        System.out.println("requests=" + requests + " failures=" + failures);
        System.exit(requests > 0 && failures == 0 ? 0 : 1);
    }
}
