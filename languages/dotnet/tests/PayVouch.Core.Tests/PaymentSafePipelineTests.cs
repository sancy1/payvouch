using PayVouch.Providers;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P2.3-S2-U/I/S: payment-safe resilience pipeline.</summary>
public class PaymentSafePipelineTests
{
    [Fact]
    public async Task Write_never_retries_on_failure()
    {
        var pipeline = new PaymentSafePipeline(new ResilienceOptions { BreakerFailureThreshold = 100 });
        var calls = 0;
        await Assert.ThrowsAsync<InvalidOperationException>(() => pipeline.ExecuteWriteAsync<int>(async _ =>
        {
            calls++;
            await Task.Delay(1, _);
            throw new InvalidOperationException("provider error");
        }));
        Assert.Equal(1, calls); // no retry, no hedging
    }

    [Fact]
    public async Task Read_retries_on_failure()
    {
        var pipeline = new PaymentSafePipeline(new ResilienceOptions
        {
            BreakerFailureThreshold = 100,
            ReadRetryMaxAttempts = 3,
            ReadRetryBaseDelay = TimeSpan.FromMilliseconds(1),
        });
        var calls = 0;
        var result = await pipeline.ExecuteReadAsync<int>(async _ =>
        {
            calls++;
            if (calls < 3) throw new InvalidOperationException("transient");
            return 42;
        });
        Assert.Equal(42, result);
        Assert.Equal(3, calls);
    }

    [Fact]
    public async Task Breaker_opens_and_recovers()
    {
        var pipeline = new PaymentSafePipeline(new ResilienceOptions
        {
            BreakerFailureThreshold = 2,
            BreakerSamplingDuration = TimeSpan.FromSeconds(10),
            BreakerBreakDuration = TimeSpan.FromMilliseconds(600),
        });
        var calls = 0;
        // Trip the breaker with 2 failures.
        for (var i = 0; i < 2; i++)
            await Assert.ThrowsAsync<InvalidOperationException>(() => pipeline.ExecuteWriteAsync<int>(async _ =>
            {
                calls++;
                await Task.Delay(1, _);
                throw new InvalidOperationException("fail");
            }));
        // Breaker is open: next call fails fast without invoking the action.
        var before = calls;
        await Assert.ThrowsAsync<Polly.CircuitBreaker.BrokenCircuitException>(() => pipeline.ExecuteWriteAsync<int>(async _ =>
        {
            calls++;
            return 1;
        }));
        Assert.Equal(before, calls);

        // After break duration, the breaker half-opens and recovers.
        await Task.Delay(700);
        var recovered = await pipeline.ExecuteWriteAsync<int>(async _ => 7);
        Assert.Equal(7, recovered);
    }

    [Fact]
    public async Task Brownout_bounded_queues_no_retry_storm()
    {
        var pipeline = new PaymentSafePipeline(new ResilienceOptions
        {
            MaxConcurrentWrites = 50,
            RateLimitWritesPerSecond = 1000,
            BreakerFailureThreshold = 100,
        });
        var calls = 0;
        var tasks = Enumerable.Range(0, 50).Select(_ => Task.Run(async () =>
        {
            try
            {
                await pipeline.ExecuteWriteAsync<int>(async _ =>
                {
                    Interlocked.Increment(ref calls);
                    await Task.Delay(5, _);
                    throw new InvalidOperationException("fail");
                });
            }
            catch (InvalidOperationException) { }
        })).ToList();
        await Task.WhenAll(tasks);
        // Each write attempted exactly once: no retry storm.
        Assert.Equal(50, calls);
    }

    [Fact]
    public void No_configuration_can_enable_write_hedging()
    {
        // The write pipeline is built without retry or hedging strategies; there is no
        // public API to add them. This test documents the invariant.
        var pipeline = new PaymentSafePipeline();
        var writeMethod = typeof(PaymentSafePipeline).GetMethod("ExecuteWriteAsync");
        Assert.NotNull(writeMethod);
        // No hedging-related public members exist.
        Assert.DoesNotContain(typeof(PaymentSafePipeline).GetMethods(),
            m => m.Name.Contains("Hedge", StringComparison.OrdinalIgnoreCase));
    }
}
