package dev.payvouch.provider.paystack;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

/** Fake HttpClient for Paystack tests: canned response, captures URL and body. */
final class FakeHttpClient extends HttpClient {
    int status = 200;
    String responseBody = "{}";
    RuntimeException failWith;
    int calls;
    String lastUrl;
    String lastBody;

    private void capture(HttpRequest request) {
        calls++;
        lastUrl = request.uri().toString();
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
            lastBody = bodyFuture.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            lastBody = null;
        }
    }

    @Override
    @SuppressWarnings("unchecked")
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                           HttpResponse.BodyHandler<T> responseBodyHandler) {
        capture(request);
        if (failWith != null)
            return CompletableFuture.failedFuture(failWith);
        return CompletableFuture.completedFuture(new FakeResponse<>((T) responseBody, status, request));
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                           HttpResponse.BodyHandler<T> responseBodyHandler,
                                                           HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
        return sendAsync(request, responseBodyHandler);
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> responseBodyHandler)
            throws IOException, InterruptedException {
        throw new UnsupportedOperationException();
    }

    @Override public Optional<CookieHandler> cookieHandler() { return Optional.empty(); }
    @Override public Optional<Duration> connectTimeout() { return Optional.empty(); }
    @Override public Redirect followRedirects() { return Redirect.NEVER; }
    @Override public Optional<java.net.ProxySelector> proxy() { return Optional.empty(); }
    @Override public SSLContext sslContext() { return null; }
    @Override public SSLParameters sslParameters() { return new SSLParameters(); }
    @Override public Optional<Authenticator> authenticator() { return Optional.empty(); }
    @Override public Version version() { return Version.HTTP_1_1; }
    @Override public Optional<java.util.concurrent.Executor> executor() { return Optional.empty(); }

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
        @Override public Version version() { return Version.HTTP_1_1; }
    }
}
