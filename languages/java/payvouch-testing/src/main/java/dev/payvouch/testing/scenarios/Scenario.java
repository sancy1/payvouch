package dev.payvouch.testing.scenarios;

import java.util.List;
import java.util.Map;

/** A parsed conformance scenario (conformance/scenarios/C-NNN.yaml). */
public record Scenario(
        String id,
        int phase,
        String title,
        List<String> features,
        List<String> given,
        List<String> when,
        Map<String, Object> expect,
        boolean fromReferenceDemo) { }
