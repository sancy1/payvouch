package dev.payvouch.core.security;

/** Roles for tenant isolation and permissions (PV-29). Deny by default. */
public enum Role { INITIATOR, APPROVER, FINANCE_ADMIN, AUDITOR, SERVICE }
