using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Routing;
using Microsoft.Extensions.DependencyInjection;
using PayVouch.Core.Idempotency;
using PayVouch.Core.Providers;
using PayVouch.Core.Storage;
using PayVouch.Core.Webhooks;
using PayVouch.Storage.PostgreSql;
using Microsoft.AspNetCore.RateLimiting;
using System.Threading.RateLimiting;

namespace PayVouch.AspNetCore;

/// <summary>PayVouch options. Phase 1 is single-tenant: one tenant id per deployment.</summary>
/// <param name="TenantId">The single tenant this deployment serves.</param>
/// <param name="ConnectionString">PostgreSQL connection string.</param>
/// <param name="Profile">Optional provider profile; when set, webhook providerId is validated against it.</param>
/// <param name="ApiKey">Optional API key required on charge/status endpoints (header X-PayVouch-Key).
/// When null, endpoints are unauthenticated — the host application MUST protect them itself.</param>
public sealed record PayVouchOptions(Guid TenantId, string ConnectionString, ProviderProfile? Profile = null, string? ApiKey = null);

/// <summary>One-call registration. Safe behaviour is the default; there is no unsafe mode.</summary>
public static class PayVouchServiceCollectionExtensions
{
    public static IServiceCollection AddPayVouch(this IServiceCollection services, PayVouchOptions options,
        IProviderAdapter adapter, IWebhookSignatureVerifier webhookVerifier)
    {
        services.AddSingleton(options);
        services.AddSingleton(adapter);
        services.AddSingleton(webhookVerifier);
        services.AddSingleton(new PayVouchFacade(options.ConnectionString));
        services.AddSingleton(new OperationStore(options.ConnectionString));
        services.AddSingleton(new WebhookInbox(options.ConnectionString, new OperationStore(options.ConnectionString)));
        services.AddRateLimiter(limiter => limiter.AddFixedWindowLimiter("payvouch", opt =>
        {
            opt.PermitLimit = 60;
            opt.Window = TimeSpan.FromMinutes(1);
            opt.QueueLimit = 0;
        }));
        return services;
    }
}

/// <summary>Maps the PayVouch endpoints: charge, status, webhook.</summary>
public static class PayVouchEndpointRouteBuilderExtensions
{
    public static IEndpointRouteBuilder MapPayVouch(this IEndpointRouteBuilder app)
    {
        app.MapPost("/payvouch/charge", async (HttpContext ctx, PayVouchFacade facade, IProviderAdapter adapter, PayVouchOptions options) =>
        {
            if (!IsAuthorized(ctx, options)) return Results.Unauthorized();
            var body = await ctx.Request.ReadFromJsonAsync<ChargeRequest>(ctx.RequestAborted);
            if (body is null) return Results.BadRequest(new { error = "invalid_request" });
            try
            {
                var intent = PayVouch.Core.Intents.PaymentIntent.Create(
                    options.TenantId, PayVouch.Core.Money.Money.Of(body.AmountMinor, body.Currency),
                    body.PayerRef, body.PayeeRef, body.Purpose, body.Methods);
                var result = await facade.ChargeAsync(TenantContext.Create(options.TenantId), body.IdemKey, intent, adapter, ctx.RequestAborted);
                return Results.Ok(new { result.PublicRef, result.Outcome, nextAction = result.NextAction });
            }
            catch (MissingIdempotencyKeyException) { return Results.BadRequest(new { error = "missing_idempotency_key" }); }
            catch (ArgumentOutOfRangeException) { return Results.BadRequest(new { error = "invalid_amount" }); }
            catch (InvalidOperationException ex) when (ex.Message.Contains("422")) { return Results.UnprocessableEntity(new { error = "idempotency_mismatch" }); }
        }).RequireRateLimiting("payvouch");

        app.MapGet("/payvouch/operations/{publicRef}", async (string publicRef, HttpContext ctx, PayVouchFacade facade, PayVouchOptions options) =>
        {
            if (!IsAuthorized(ctx, options)) return Results.Unauthorized();
            var op = await facade.GetStatusAsync(TenantContext.Create(options.TenantId), publicRef);
            return op is null ? Results.NotFound() : Results.Ok(new { op.PublicRef, state = op.State.ToString() });
        }).RequireRateLimiting("payvouch");

        app.MapPost("/payvouch/webhooks/{providerId}", async (string providerId, HttpContext ctx, WebhookInbox inbox,
            IProviderAdapter adapter, IWebhookSignatureVerifier verifier, PayVouchOptions options) =>
        {
            // F6: only the configured provider's webhooks are accepted.
            if (options.Profile is not null &&
                !providerId.Equals(options.Profile.Provider, StringComparison.OrdinalIgnoreCase))
                return Results.NotFound();
            using var ms = new MemoryStream();
            await ctx.Request.Body.CopyToAsync(ms, ctx.RequestAborted);
            var raw = ms.ToArray();
            var headers = ctx.Request.Headers.ToDictionary(h => h.Key, h => h.Value.ToString(), StringComparer.OrdinalIgnoreCase);
            var receipt = await inbox.ReceiveAsync(TenantContext.Create(options.TenantId), providerId, raw, headers, verifier, ctx.RequestAborted);
            if (receipt.Kind == WebhookReceiptKind.Rejected) return Results.BadRequest(new { error = receipt.Reason });
            if (receipt.Kind == WebhookReceiptKind.Stored && options.Profile is not null && receipt.EventId is not null)
                await inbox.ProcessAsync(TenantContext.Create(options.TenantId), providerId, receipt.EventId, adapter, options.Profile, ctx.RequestAborted);
            return Results.Ok(new { receipt.Kind });
        }).RequireRateLimiting("payvouch");

        // PV-51: Privy custody webhooks (Svix-signed). Verifies signature on raw bytes,
        // returns 200 on valid, 400 on invalid. Event→operation correlation is future work.
        app.MapPost("/payvouch/webhooks/privy", async (HttpContext ctx) =>
        {
            var secret = Environment.GetEnvironmentVariable("PRIVY_WEBHOOK_SIGNING_SECRET");
            if (string.IsNullOrEmpty(secret))
                return Results.Problem("PRIVY_WEBHOOK_SIGNING_SECRET not configured", statusCode: 500);

            // F3: cap body size before reading (same limit as WebhookInbox).
            if (ctx.Request.ContentLength is > PayVouch.Storage.PostgreSql.WebhookInbox.MaxBodyBytes)
                return Results.StatusCode(StatusCodes.Status413PayloadTooLarge);
            using var ms = new MemoryStream();
            var buffer = new byte[8192];
            int read;
            while ((read = await ctx.Request.Body.ReadAsync(buffer, ctx.RequestAborted)) > 0)
            {
                if (ms.Length + read > PayVouch.Storage.PostgreSql.WebhookInbox.MaxBodyBytes)
                    return Results.StatusCode(StatusCodes.Status413PayloadTooLarge);
                ms.Write(buffer, 0, read);
            }
            var raw = ms.ToArray();

            var svixId = ctx.Request.Headers["svix-id"].ToString();
            var svixTs = ctx.Request.Headers["svix-timestamp"].ToString();
            var svixSig = ctx.Request.Headers["svix-signature"].ToString();

            if (!PayVouch.Providers.Privy.PrivyWebhookVerifier.Verify(raw, svixId, svixTs, svixSig, secret))
                return Results.BadRequest(new { error = "invalid_signature" });

            // Signature valid — acknowledge. Event processing (transaction.confirmed etc.)
            // will be wired to custody operation resolution in a later sprint.
            return Results.Ok(new { received = true });
        }).RequireRateLimiting("payvouch");

        return app;
    }

    /// <summary>Constant-time API key check. No key configured = open (host must protect endpoints).</summary>
    private static bool IsAuthorized(HttpContext ctx, PayVouchOptions options)
    {
        if (options.ApiKey is null) return true;
        if (!ctx.Request.Headers.TryGetValue("X-PayVouch-Key", out var provided) || provided.Count != 1)
            return false;
        var expected = System.Text.Encoding.UTF8.GetBytes(options.ApiKey);
        var actual = System.Text.Encoding.UTF8.GetBytes(provided[0]!);
        return expected.Length == actual.Length
            && System.Security.Cryptography.CryptographicOperations.FixedTimeEquals(actual, expected);
    }

    public sealed record ChargeRequest(string IdemKey, long AmountMinor, string Currency, string PayerRef, string PayeeRef, string Purpose, string[] Methods);
}
