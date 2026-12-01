package dev.payvouch.provider.privy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import dev.payvouch.core.custody.CustodyProvider;
import dev.payvouch.core.custody.SigningRequest;
import dev.payvouch.core.custody.SigningResponse;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * PV-51: Privy custody provider adapter (development/sandbox per ADR-016).
 * Uses the Privy REST API directly (no official Java SDK). Auth: HTTP Basic app_id:app_secret
 * plus privy-app-id header. Signs Ethereum transactions via eth_signTransaction.
 * The library never holds private keys; Privy holds the key material.
 */
public final class PrivyCustodyProvider implements CustodyProvider {
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final PrivyOptions options;
    private final HttpClient http;
    private final List<PrivyAuthorizationSigner> signers;

    public PrivyCustodyProvider(PrivyOptions options, HttpClient http,
                                List<PrivyAuthorizationSigner> authorizationSigners) {
        this.options = options;
        this.http = http != null ? http : HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30)).build();
        this.signers = authorizationSigners;
    }

    public PrivyCustodyProvider(PrivyOptions options) {
        this(options, null, null);
    }

    /**
     * Signs a payload. Payload must be a JSON Ethereum transaction object:
     * {"to":"0x...","value":"0x...","chain_id":1,"data":"0x...","gas_limit":"0x...","nonce":0,
     *  "max_fee_per_gas":"0x...","max_priority_fee_per_gas":"0x..."}
     * Returns the signed transaction (RLP hex) as the signature.
     */
    @Override
    public CompletableFuture<SigningResponse> sign(SigningRequest request) {
        JsonNode transaction;
        try {
            transaction = MAPPER.readTree(request.payload());
        } catch (Exception ex) {
            return CompletableFuture.completedFuture(
                    new SigningResponse(false, null, "invalid_payload_json: " + ex.getMessage()));
        }

        try {
            ObjectNode body = MAPPER.createObjectNode();
            body.put("method", "eth_signTransaction");
            ObjectNode params = body.putObject("params");
            params.set("transaction", transaction);
            String bodyJson = MAPPER.writeValueAsString(body);

            String url = options.baseUrl() + "/v1/wallets/" + options.walletId() + "/rpc";
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(30))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(
                            (options.appId() + ":" + options.appSecret()).getBytes(StandardCharsets.UTF_8)))
                    .header("privy-app-id", options.appId())
                    .POST(HttpRequest.BodyPublishers.ofString(bodyJson));

            // PV-51: quorum/owner authorization signatures (required when wallet owner is a key quorum).
            if (signers != null && !signers.isEmpty()) {
                JsonNode bodyDoc = MAPPER.readTree(bodyJson);
                StringBuilder sigHeader = new StringBuilder();
                for (int i = 0; i < signers.size(); i++) {
                    if (i > 0) sigHeader.append(',');
                    sigHeader.append(signers.get(i).sign("POST", url, bodyDoc, options.appId()));
                }
                builder.header("privy-authorization-signature", sigHeader.toString());
            }

            HttpRequest httpRequest = builder.build();
            return http.sendAsync(httpRequest, HttpResponse.BodyHandlers.ofString())
                    .thenApply(resp -> {
                        String responseBody = resp.body();
                        if (resp.statusCode() < 200 || resp.statusCode() >= 300)
                            return new SigningResponse(false, null,
                                    "http_" + resp.statusCode() + ": " + truncate(responseBody));
                        try {
                            JsonNode root = MAPPER.readTree(responseBody);
                            JsonNode data = root.path("data");
                            if (data.has("signed_transaction") && data.path("signed_transaction").isTextual())
                                return new SigningResponse(true,
                                        data.path("signed_transaction").asText(), null);
                            return new SigningResponse(false, null,
                                    "unexpected_response: " + truncate(responseBody));
                        } catch (Exception e) {
                            return new SigningResponse(false, null,
                                    "invalid_response_json: " + e.getMessage());
                        }
                    })
                    .exceptionally(ex -> {
                        // Transport failure: outcome is UNKNOWN, not failure. Caller must not treat as rejected.
                        String name = ex.getClass().getSimpleName();
                        return new SigningResponse(false, null, "transport_error: " + name);
                    });
        } catch (Exception e) {
            return CompletableFuture.completedFuture(
                    new SigningResponse(false, null, "transport_error: " + e.getClass().getSimpleName()));
        }
    }

    private static String truncate(String s) {
        return s.length() <= 300 ? s : s.substring(0, 300);
    }
}
