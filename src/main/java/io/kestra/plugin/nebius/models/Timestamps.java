package io.kestra.plugin.nebius.models;

import com.google.protobuf.Timestamp;

import java.time.Instant;

final class Timestamps {
    private Timestamps() {
    }

    static Instant toInstant(boolean present, Timestamp timestamp) {
        if (!present) {
            return null;
        }
        return Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos());
    }
}
