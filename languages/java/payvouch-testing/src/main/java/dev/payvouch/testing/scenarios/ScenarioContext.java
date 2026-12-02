package dev.payvouch.testing.scenarios;

import dev.payvouch.testing.FakeClock;
import dev.payvouch.testing.FakeProvider;
import dev.payvouch.testing.FakeWebhookInbox;

/** Everything a scenario run needs: the fake provider, clock, webhooks and initial state. */
public final class ScenarioContext {
    public final FakeProvider provider;
    public final FakeClock clock;
    public final FakeWebhookInbox webhooks;
    public String initialState;
    public String initialOperationState;
    public String expectedQueryOutcome;

    public ScenarioContext(FakeProvider provider, FakeClock clock, FakeWebhookInbox webhooks) {
        this.provider = provider;
        this.clock = clock;
        this.webhooks = webhooks;
    }
}
