package dev.payvouch.spring;

import dev.payvouch.core.providers.ProviderAdapter;
import dev.payvouch.core.webhooks.WebhookSignatureVerifier;
import dev.payvouch.storage.postgres.OperationStore;
import dev.payvouch.storage.postgres.PayVouchFacade;
import dev.payvouch.storage.postgres.WebhookInbox;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * One-call registration. Safe behaviour is the default; there is no unsafe mode.
 * Provide a {@link PayVouchOptions} bean plus {@link ProviderAdapter} and
 * {@link WebhookSignatureVerifier} beans; this configuration wires the rest.
 */
@Configuration(proxyBeanMethods = false)
public class PayVouchAutoConfiguration {

    @Bean
    public PayVouchFacade payVouchFacade(PayVouchOptions options) {
        return new PayVouchFacade(options.connectionString());
    }

    @Bean
    public OperationStore operationStore(PayVouchOptions options) {
        return new OperationStore(options.connectionString());
    }

    @Bean
    public WebhookInbox webhookInbox(PayVouchOptions options, OperationStore operationStore) {
        return new WebhookInbox(options.connectionString(), operationStore);
    }
}
