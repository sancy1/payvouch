package dev.payvouch.core.crypto;

/** A protected object carries its key ID and version. */
public record ProtectedObject(byte[] data, String id, int keyVersion) { }
