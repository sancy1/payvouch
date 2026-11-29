using PayVouch.AspNetCore;
using PayVouch.Core.Providers;
using PayVouch.Core.Webhooks;
using PayVouch.Providers;
using PayVouch.Providers.Paystack;
using PayVouch.Testing;

var builder = WebApplication.CreateBuilder(args);

var conn = builder.Configuration.GetConnectionString("PayVouch")
    ?? "Host=localhost;Port=5433;Username=payvouch;Password=local-dev-only;Database=payvouch";
var tenantId = Guid.Parse(builder.Configuration["PayVouch:TenantId"] ?? Guid.NewGuid().ToString());
var providerName = builder.Configuration["PayVouch:Provider"] ?? "fake";

IProviderAdapter adapter;
IWebhookSignatureVerifier verifier;
ProviderProfile profile;

if (providerName.Equals("paystack", StringComparison.OrdinalIgnoreCase))
{
    // Real Paystack adapter (sandbox keys from env vars; never hardcoded).
    var options = PaystackOptions.FromEnvironment();
    adapter = new PaystackAdapter(options);
    verifier = new PaystackWebhookVerifier(options.SecretKey);
    var profilePath = builder.Configuration["PayVouch:ProfilePath"]
        ?? Path.GetFullPath(Path.Combine(builder.Environment.ContentRootPath, "..", "..", "..", "..", "conformance", "provider-profiles", "paystack", "profile.yaml"));
    profile = ProviderProfileLoader.LoadFile(profilePath);
    Console.WriteLine($"PayVouch: provider=paystack (sandbox) profile={profilePath}");
}
else
{
    // Fake provider (labelled fake) served over HTTP; swap for a real adapter with a reviewed profile.
    var fake = new FakeProviderServer();
    fake.Start();
    adapter = new ReferenceProviderAdapter(fake.BaseUrl, new StaticSecretSource(("webhook-secret", "test-webhook-secret")));
    verifier = new FakeWebhookVerifier("test-webhook-secret");
    profile = new ProviderProfile("fake", 1, false, false, new Dictionary<string, ProfileFact>());
    Console.WriteLine("PayVouch: provider=fake");
}

var apiKey = builder.Configuration["PayVouch:ApiKey"];
if (string.IsNullOrEmpty(apiKey))
    Console.WriteLine("WARNING: PayVouch:ApiKey not set — charge/status endpoints are UNAUTHENTICATED. Set it before exposing this app.");
builder.Services.AddPayVouch(new PayVouchOptions(tenantId, conn, profile, apiKey), adapter, verifier);

var app = builder.Build();
app.UseMiddleware<PayVouchSecurityMiddleware>();
app.UseRateLimiter();
app.MapPayVouch();
app.MapGet("/health", () => "ok");
app.MapGet("/payment-success", () => "Payment received. You can close this page.");
app.Run();
