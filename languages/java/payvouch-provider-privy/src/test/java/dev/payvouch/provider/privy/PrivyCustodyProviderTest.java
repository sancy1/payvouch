package dev.payvouch.provider.privy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.payvouch.core.custody.SigningRequest;
import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import org.junit.jupiter.api.Test;

/** PV-51: Privy custody adapter tests (fake HTTP, no network). */
class PrivyCustodyProviderTest {

    /** Fake HttpClient capturing the request and returning a canned response. */
    private static final class FakeHttpClient extends HttpClient {
        int status = 200;
        String responseBody = "{\"method\":\"eth_signTransaction\",\"data\":{\"signed_transaction\":\"0xsigned\",\"encoding\":\"rlp\"}}";
        boolean transportError;
        String lastAuthHeader;
        String lastAppIdHeader;
        String lastBody;

        private void capture(HttpRequest request) {
            lastAuthHeader = request.headers().firstValue("Authorization").orElse(null);
            lastAppIdHeader = request.headers().firstValue("privy-app-id").orElse(null);
            StringBuilder sb = new StringBuilder();
            CompletableFuture<String> bodyFuture = new CompletableFuture<>();
            request.bodyPublisher().ifPresent(bp -> bp.subscribe(new Flow.Subscriber<ByteBuffer>() {
                @Override public void onSubscribe(Flow.Subscription subscription) {
                    subscription.request(Long.MAX_VALUE);
                }
                @Override public void onNext(ByteBuffer item) {
                    sb.append(StandardCharsets.UTF_8.decode(item));
                }
                @Override public void onError(Throwable throwable) {
                    bodyFuture.completeExceptionally(throwable);
                }
                @Override public void onComplete() {
                    bodyFuture.complete(sb.toString());
                }
            }));
            try {
                lastBody = bodyFuture.get(5, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception e) {
                lastBody = null;
            }
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                               HttpResponse.BodyHandler<T> responseBodyHandler) {
            capture(request);
            if (transportError)
                return CompletableFuture.failedFuture(new IOException("connection refused"));
            return CompletableFuture.completedFuture(new FakeResponse<>((T) responseBody, status, request));
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                               HttpResponse.BodyHandler<T> responseBodyHandler,
                                                               HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            return sendAsync(request, responseBodyHandler);
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler) {
            throw new UnsupportedOperationException();
        }

        @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
        @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
        @Override public Redirect followRedirects() { return Redirect.NEVER; }
        @Override public Optional<java.net.ProxySelector> proxy() { return Optional.empty(); }
        @Override public SSLContext sslContext() { return null; }
        @Override public SSLParameters sslParameters() { return new SSLParameters(); }
        @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
        @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
        @Override public Optional<java.util.concurrent.Executor> executor() { return Optional.empty(); }
    }

    private static final class FakeResponse<T> implements HttpResponse<T> {
        private final T body;
        private final int status;
        private final HttpRequest request;

        FakeResponse(T body, int status, HttpRequest request) {
            this.body = body;
            this.status = status;
            this.request = request;
        }

        @Override public int statusCode() { return status; }
        @Override public HttpRequest request() { return request; }
        @Override public Optional<HttpResponse<T>> previousResponse() { return Optional.empty(); }
        @Override public HttpHeaders headers() { return HttpHeaders.of(Map.of(), (a, b) -> true); }
        @Override public T body() { return body; }
        @Override public Optional<SSLSession> sslSession() { return Optional.empty(); }
        @Override public URI uri() { return request.uri(); }
        @Override public HttpClient.Version version() { return HttpClient.Version.HTTP_1_1; }
    }

    private static PrivyCustodyProvider provider(FakeHttpClient client) {
        return new PrivyCustodyProvider(
                new PrivyOptions("app-id", "app-secret", "wallet-1", "https://privy.test"), client, null);
    }

    private static SigningRequest request() {
        return new SigningRequest("r1", "digest-1",
                "{\"to\":\"0xabc\",\"value\":\"0x1\",\"chain_id\":1}", "privy", Instant.now());
    }

    @Test
    void signSuccessReturnsSignedTransaction() {
        FakeHttpClient client = new FakeHttpClient();
        var result = provider(client).sign(request()).join();
        assertTrue(result.success());
        assertEquals("0xsigned", result.signature());
        assertNull(result.error());
    }

    @Test
    void signSendsBasicAuthAndAppIdHeader() {
        FakeHttpClient client = new FakeHttpClient();
        provider(client).sign(request()).join();
        assertEquals("Basic YXBwLWlkOmFwcC1zZWNyZXQ=", client.lastAuthHeader);
        assertEquals("app-id", client.lastAppIdHeader);
    }

    @Test
    void signSendsEthSignTransactionMethod() {
        FakeHttpClient client = new FakeHttpClient();
        provider(client).sign(request()).join();
        assertTrue(client.lastBody.contains("eth_signTransaction"));
    }

    @Test
    void signHttpErrorReturnsFailureWithStatus() {
        FakeHttpClient client = new FakeHttpClient();
        client.status = 400;
        client.responseBody = "{\"error\":\"policy_violation\"}";
        var result = provider(client).sign(request()).join();
        assertFalse(result.success());
        assertTrue(result.error().contains("http_400"));
    }

    @Test
    void signInvalidPayloadJsonReturnsFailure() {
        FakeHttpClient client = new FakeHttpClient();
        SigningRequest bad = new SigningRequest("r1", "d", "not-json", "privy", Instant.now());
        var result = provider(client).sign(bad).join();
        assertFalse(result.success());
        assertTrue(result.error().contains("invalid_payload_json"));
    }

    @Test
    void signTransportErrorReturnsUnknownNotFailure() {
        FakeHttpClient client = new FakeHttpClient();
        client.transportError = true;
        var result = provider(client).sign(request()).join();
        assertFalse(result.success());
        assertTrue(result.error().contains("transport_error")); // caller must treat as UNKNOWN, not rejected
    }

    @Test
    void optionsFromEnvironmentReturnsNullWithoutVars() {
        // Ensure no Privy vars leak from the test environment.
        String appId = System.getenv("PRIVY_APP_ID");
        String appSecret = System.getenv("PRIVY_APP_SECRET");
        String walletId = System.getenv("PRIVY_WALLET_ID");
        if (appId == null || appSecret == null || walletId == null)
            assertNull(PrivyOptions.fromEnvironment());
    }
}
