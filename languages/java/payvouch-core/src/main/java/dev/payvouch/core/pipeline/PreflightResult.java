package dev.payvouch.core.pipeline;

import dev.payvouch.core.auth.AuthResult;
import dev.payvouch.core.fx.FxQuote;
import dev.payvouch.core.payee.PayeeVerification;
import dev.payvouch.core.risk.RiskDecision;
import dev.payvouch.core.routing.RouteDecision;
import dev.payvouch.core.screening.ScreeningResult;

/** Evidence produced by the checks that ran (for hosts and receipts). */
public record PreflightResult(
        RiskDecision risk,
        ScreeningResult screening,
        PayeeVerification payee,
        AuthResult stepUp,
        RouteDecision route,
        FxQuote fxQuote) { }
