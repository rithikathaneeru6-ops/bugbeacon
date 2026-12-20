package com.rithika.bugbeacon;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

/** End-to-end demo: starts a collector, reports a few errors, prints what the collector grouped. */
public final class Demo {
    public static void main(String[] args) throws Exception {
        try (CollectorServer server = new CollectorServer(0, new ReportStore(), "demo-key")) {
            server.start();
            String base = "http://127.0.0.1:" + server.port();

            try (BugBeaconClient client = BugBeaconClient.builder()
                    .endpoint(base + "/api/reports")
                    .apiKey("demo-key")
                    .appName("demo-app")
                    .environment("development")
                    .build()) {

                client.installUncaughtExceptionHandler();

                // The same bug three times, with different messages: should group into one entry.
                for (int i = 1; i <= 3; i++) {
                    try {
                        parseAge("abc" + i);
                    } catch (NumberFormatException e) {
                        client.report(e, Map.of("userId", "42", "screen", "signup"));
                    }
                }
                // A different bug.
                try {
                    Object o = null;
                    o.toString();
                } catch (NullPointerException e) {
                    client.report(e);
                }

                client.flush(Duration.ofSeconds(5));
                System.out.println("Client stats: " + client.stats());
            }

            HttpResponse<String> list = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(base + "/api/reports"))
                            .header("X-Api-Key", "demo-key").build(),
                    HttpResponse.BodyHandlers.ofString());
            System.out.println("Collector grouped reports:\n" + list.body());
        }
    }

    private static int parseAge(String s) {
        return Integer.parseInt(s);
    }
}
