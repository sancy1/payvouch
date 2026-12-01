package dev.payvouch.core.providers;

import java.util.List;

public record ProfileFact(String value, ProfileFactStatus status, List<String> evidence) {

    public ProfileFact(String value, ProfileFactStatus status) {
        this(value, status, List.of());
    }
}
