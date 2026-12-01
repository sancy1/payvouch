using System.Threading.RateLimiting;
using Polly;
using Polly.CircuitBreaker;
using Polly.Retry;
using Polly.Timeout;

namespace PayVouch.Providers;

/// <summary>Resilience options for the payment-safe pipeline. Conservative defaults.</summary>
public sealed record ResilienceOptions
{
    public int MaxConcurrentWrites { get; init; } = 32;
    public int MaxConcurrentReads { get; init; } = 64;
    public int RateLimitWritesPerSecond { get; init; } = 50;
    public int RateLimitReadsPerSecond { get; init; } = 200;
    public int BreakerFailureThreshold { get; init; } = 5;
    public TimeSpan BreakerSamplingDuration { get; init; } = TimeSpan.FromSeconds(30);
    public TimeSpan BreakerBreakDuration { get; init; } = TimeSpan.FromSeconds(30);
    public int ReadRetryMaxAttempts { get; init; } = 3;
    public TimeSpan ReadRetryBaseDelay { get; init; } = TimeSpan.FromMilliseconds(200);
    public TimeSpan WriteTimeout { get; init; } = TimeSpan.FromSeconds(10);
    public TimeSpan ReadTimeout { get; init; } = TimeSpan.FromSeconds(5);
}

/// <summary>
/// Payment-safe resilience pipeline (PV-11). Wraps an established library (Polly.Core).
///
/// Order: validate → reserve → policy → rate limit → bulkhead → breaker → retry → timeout → adapter → persist.
/// Identity and idempotency live OUTSIDE the pipeline (operation identity is created before).
///
/// Write path: NO retry, NO hedging. A write retry requires an Execution Permit (P2.2-S1)
/// and goes through PermitStore.ConsumeAsync, never through this pipeline.
/// Read path: retries and hedging are allowed (reads are idempotent).
///
/// No configuration can enable write hedging: the write pipeline is built without
/// retry or hedging strategies, and there is no API to add them.
/// </summary>
public sealed class PaymentSafePipeline
{
    private readonly ResiliencePipeline _writePipeline;
    private readonly ResiliencePipeline _readPipeline;

    public PaymentSafePipeline(ResilienceOptions? options = null)
    {
        var o = options ?? new ResilienceOptions();

        var writeRateLimiter = new System.Threading.RateLimiting.FixedWindowRateLimiter(
            new System.Threading.RateLimiting.FixedWindowRateLimiterOptions
            {
                PermitLimit = o.RateLimitWritesPerSecond,
                Window = TimeSpan.FromSeconds(1),
                QueueLimit = o.MaxConcurrentWrites,
            });
        var readRateLimiter = new System.Threading.RateLimiting.FixedWindowRateLimiter(
            new System.Threading.RateLimiting.FixedWindowRateLimiterOptions
            {
                PermitLimit = o.RateLimitReadsPerSecond,
                Window = TimeSpan.FromSeconds(1),
                QueueLimit = o.MaxConcurrentReads,
            });

        _writePipeline = new ResiliencePipelineBuilder()
            .AddRateLimiter(new Polly.RateLimiting.RateLimiterStrategyOptions
            {
                RateLimiter = _ => writeRateLimiter.AcquireAsync(1),
            })
            .AddConcurrencyLimiter(o.MaxConcurrentWrites, o.MaxConcurrentWrites)
            .AddCircuitBreaker(new CircuitBreakerStrategyOptions
            {
                FailureRatio = 0.5,
                SamplingDuration = o.BreakerSamplingDuration,
                MinimumThroughput = o.BreakerFailureThreshold,
                BreakDuration = o.BreakerBreakDuration,
                // Cancellations are caller-initiated, not provider failures — never trip the breaker.
                ShouldHandle = new PredicateBuilder().Handle<Exception>(ex => ex is not OperationCanceledException),
            })
            .AddTimeout(new TimeoutStrategyOptions { Timeout = o.WriteTimeout })
            .Build();

        _readPipeline = new ResiliencePipelineBuilder()
            .AddRateLimiter(new Polly.RateLimiting.RateLimiterStrategyOptions
            {
                RateLimiter = _ => readRateLimiter.AcquireAsync(1),
            })
            .AddConcurrencyLimiter(o.MaxConcurrentReads, o.MaxConcurrentReads)
            .AddCircuitBreaker(new CircuitBreakerStrategyOptions
            {
                FailureRatio = 0.5,
                SamplingDuration = o.BreakerSamplingDuration,
                MinimumThroughput = o.BreakerFailureThreshold,
                BreakDuration = o.BreakerBreakDuration,
                // Cancellations are caller-initiated, not provider failures — never trip the breaker.
                ShouldHandle = new PredicateBuilder().Handle<Exception>(ex => ex is not OperationCanceledException),
            })
            .AddRetry(new RetryStrategyOptions
            {
                MaxRetryAttempts = o.ReadRetryMaxAttempts,
                BackoffType = DelayBackoffType.Exponential,
                Delay = o.ReadRetryBaseDelay,
                // Do not retry cancellations (timeout is handled by the timeout strategy).
                ShouldHandle = new PredicateBuilder().Handle<Exception>(ex => ex is not OperationCanceledException),
            })
            .AddTimeout(new TimeoutStrategyOptions { Timeout = o.ReadTimeout })
            .Build();
    }

    /// <summary>Executes a write (initiate, capture, refund). Never retries, never hedges.</summary>
    public async Task<T> ExecuteWriteAsync<T>(Func<CancellationToken, Task<T>> action, CancellationToken cancellationToken = default) =>
        await _writePipeline.ExecuteAsync(async (context, ct) => await action(ct).ConfigureAwait(false), cancellationToken).ConfigureAwait(false);

    /// <summary>Executes a read (status, resolve). Retries and is safe to hedge at the call site.</summary>
    public async Task<T> ExecuteReadAsync<T>(Func<CancellationToken, Task<T>> action, CancellationToken cancellationToken = default) =>
        await _readPipeline.ExecuteAsync(async (context, ct) => await action(ct).ConfigureAwait(false), cancellationToken).ConfigureAwait(false);
}
