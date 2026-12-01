package dev.payvouch.core.lifecycle;

public record TransitionRule(String from, String event, String to) { }
