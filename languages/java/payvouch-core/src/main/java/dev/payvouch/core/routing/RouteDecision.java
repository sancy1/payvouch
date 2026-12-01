package dev.payvouch.core.routing;

/** A routing decision with an explainable reason. */
public record RouteDecision(String providerId, String reason) { }
