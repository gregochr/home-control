import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/**
 * The container HEALTHCHECK probe: the JRE image has no curl, so this asks the service's own liveness endpoint
 * (127.0.0.1 on the HEALTH_PORT set at build time) and exits 0 only on a 200. Any failure, including a timeout, is
 * an uncaught exception and so exits 1. Compiled by the Dockerfile; not part of any Maven module.
 */
public final class Healthcheck {

    private Healthcheck() {
    }

    public static void main(String[] args) throws Exception {
        String port = System.getenv().getOrDefault("HEALTH_PORT", "8080");
        HttpRequest request = HttpRequest
            .newBuilder(URI.create("http://127.0.0.1:" + port + "/actuator/health/liveness"))
            .timeout(Duration.ofSeconds(3))
            .build();
        HttpResponse<Void> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding());
        System.exit(response.statusCode() == 200 ? 0 : 1);
    }
}
