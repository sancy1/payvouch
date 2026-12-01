package dev.payvouch.provider.privy;

/** Privy connection options loaded from environment variables. */
public record PrivyOptions(String appId, String appSecret, String walletId, String baseUrl) {

    public PrivyOptions {
        if (baseUrl == null) baseUrl = "https://api.privy.io";
    }

    public static PrivyOptions fromEnvironment() {
        String appId = System.getenv("PRIVY_APP_ID");
        String appSecret = System.getenv("PRIVY_APP_SECRET");
        String walletId = System.getenv("PRIVY_WALLET_ID");
        if (appId == null || appId.isEmpty() || appSecret == null || appSecret.isEmpty()
                || walletId == null || walletId.isEmpty())
            return null;
        return new PrivyOptions(appId, appSecret, walletId, "https://api.privy.io");
    }
}
