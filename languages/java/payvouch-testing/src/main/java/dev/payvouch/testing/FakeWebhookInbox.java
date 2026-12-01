package dev.payvouch.testing;

import java.util.ArrayList;
import java.util.List;

/**
 * Simulates webhook delivery: normal, duplicate and reordered. The inbox (P1.6) consumes these.
 */
public final class FakeWebhookInbox {
    private final List<FakeWebhook> pending = new ArrayList<>();
    private int sequence;

    public void enqueue(String type, String payload) {
        pending.add(new FakeWebhook("evt-" + (++sequence), type, payload, sequence));
    }

    /** Delivers the next webhook. Duplicates are possible when duplicate is true. */
    public FakeWebhook dequeue(boolean duplicate) {
        if (pending.isEmpty()) return null;
        FakeWebhook next = pending.remove(0);
        // same EventId: a true duplicate
        return next;
    }

    public FakeWebhook dequeue() {
        return dequeue(false);
    }

    /** Reorders remaining webhooks (simulates out-of-order delivery). */
    public void reorder() {
        if (pending.size() < 2) return;
        FakeWebhook tmp = pending.get(0);
        pending.set(0, pending.get(1));
        pending.set(1, tmp);
    }

    public int pendingCount() {
        return pending.size();
    }
}
