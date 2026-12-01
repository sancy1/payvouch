package dev.payvouch.core.custody;

/** A signing response. */
public record SigningResponse(boolean success, String signature, String error) { }
