# PayVouch.AspNetCore

ASP.NET Core integration for PayVouch — one-call registration, initiate/status endpoints, webhook endpoint and operator resolution.

## Install

```bash
dotnet add package PayVouch.AspNetCore
```

## Usage

```csharp
builder.Services.AddPayVouch(o =>
{
    o.ConnectionString = builder.Configuration.GetConnectionString("PayVouch");
    o.AddProvider<PaystackAdapter>(...);
});
```

## What's inside

- `PayVouchExtensions` — `AddPayVouch` DI registration
- `SecurityMiddleware` — request hardening for payment endpoints

## Status

Developer preview `0.1.0`. No refund or retry endpoints in release 1. See `languages/dotnet/README.md` for the full quick start.

## Links

- Repository: https://github.com/sancy1/payvouch
