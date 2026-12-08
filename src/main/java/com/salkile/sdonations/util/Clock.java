package com.salkile.sdonations.util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Formatting helpers for timestamps shown in chat, embeds and commands. */
public final class Clock {

    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("dd/MM/yyyy").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());
    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneId.systemDefault());

    private Clock() {
    }

    public static String date(Instant instant) {
        return instant == null ? "-" : DATE.format(instant);
    }

    public static String time(Instant instant) {
        return instant == null ? "-" : TIME.format(instant);
    }

    public static String stamp(Instant instant) {
        return instant == null ? "-" : STAMP.format(instant);
    }

    public static Instant now() {
        return Instant.now();
    }
}
