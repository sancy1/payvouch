package dev.payvouch.testing.scenarios;

import java.util.ArrayList;
import java.util.List;

public final class ScenarioRunReport {
    public final String scenarioId;
    public boolean passed;
    public final List<String> failures = new ArrayList<>();

    public ScenarioRunReport(String scenarioId) {
        this.scenarioId = scenarioId;
    }
}
