package dev.payvouch.testing.scenarios;

/** Thrown when a scenario YAML file is malformed. */
public class ScenarioFormatException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    public ScenarioFormatException(String message) {
        super(message);
    }
}
