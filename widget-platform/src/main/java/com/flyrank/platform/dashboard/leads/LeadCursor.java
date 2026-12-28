package com.flyrank.platform.dashboard.leads;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.UUID;

public record LeadCursor(OffsetDateTime submittedAt, UUID id, Direction direction) {

    public enum Direction {
        AFTER,
        BEFORE
    }

    public static LeadCursor decode(String token) {
        if (token == null || token.length() > 256) {
            throw new IllegalArgumentException("Invalid lead cursor");
        }
        try {
            String decoded = new String(
                    Base64.getUrlDecoder().decode(token),
                    StandardCharsets.UTF_8);
            String[] parts = decoded.split("\\|", -1);
            if (parts.length != 3) {
                throw new IllegalArgumentException("Invalid lead cursor");
            }
            return new LeadCursor(
                    OffsetDateTime.parse(parts[0]),
                    UUID.fromString(parts[1]),
                    Direction.valueOf(parts[2]));
        } catch (DateTimeException | IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid lead cursor", exception);
        }
    }

    public String encode() {
        String value = submittedAt + "|" + id + "|" + direction.name();
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
