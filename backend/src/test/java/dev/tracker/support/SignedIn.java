package dev.tracker.support;

import java.util.Map;
import java.util.Random;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A signed-in test user: their Keycloak account, app user ID and browser. */
public record SignedIn(KeycloakIntegrationTest.TestUser account, UUID userId, Browser browser) {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Random RANDOM = new Random();

    public static String json(Map<String, ?> body) {
        return JSON.writeValueAsString(body);
    }

    public static JsonNode read(String body) {
        return JSON.readTree(body);
    }

    /** A fresh, valid project key, so tests sharing a database never collide. */
    public static String newProjectKey() {
        StringBuilder key = new StringBuilder("T");
        for (int i = 0; i < 7; i++) {
            key.append((char) ('A' + RANDOM.nextInt(26)));
        }
        return key.toString();
    }
}
