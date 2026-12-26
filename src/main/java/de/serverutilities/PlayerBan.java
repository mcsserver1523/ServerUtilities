package de.serverutilities;

import java.time.Duration;
import java.util.Locale;

record PlayerBan(String reason, long expires) {
    static PlayerBan create(String reason, int days, long now) {
        if (days < 0 || reason.isBlank()) {
            throw new IllegalArgumentException();
        }
        return new PlayerBan(reason, days == 0 ? 0 : Math.addExact(now, Duration.ofDays(days).toMillis()));
    }

    boolean active(long now) {
        return expires == 0 || expires > now;
    }

    String message(long now) {
        String duration = "This ban is permanent.";
        if (expires != 0) {
            long seconds = Math.max(0, Math.ceilDiv(expires - now, 1000L));
            duration = String.format(Locale.ROOT, "Please come back in %02dd %02dh %02dm %02ds.",
                seconds / 86400, seconds / 3600 % 24, seconds / 60 % 60, seconds % 60);
        }
        return "You are banned. Reason: \"" + reason + "\"\n" + duration
            + " If you believe this was a mistake, please contact a staff member.";
    }
}
