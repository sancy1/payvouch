package dev.payvouch.core.evidence;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Portable payment evidence receipt (IN-03). A signed bundle linking intent, approval,
 * risk decision, attempts, provider references, webhooks and settlement, verifiable
 * offline in any of the five languages. Proves what was recorded here, not what a bank did.
 */
public final class EvidenceReceiptService {
    private EvidenceReceiptService() { }

    /** Creates a receipt from records with salted selective disclosure. */
    public static EvidenceReceipt create(List<EvidenceRecord> records, String secret) {
        byte[] saltBytes = new byte[16];
        new java.security.SecureRandom().nextBytes(saltBytes);
        String salt = HexFormat.of().formatHex(saltBytes);
        String canonical = canonicalize(records, salt);
        String signature = sign(canonical, secret);
        return new EvidenceReceipt("rcpt_" + UUID.randomUUID().toString().replace("-", ""),
                List.copyOf(records), signature, salt);
    }

    /** Verifies a receipt offline. Any edit fails. */
    public static boolean verify(EvidenceReceipt receipt, String secret) {
        String canonical = canonicalize(receipt.records(), receipt.salt());
        String expected = sign(canonical, secret);
        byte[] expectedBytes = expected.getBytes(StandardCharsets.US_ASCII);
        byte[] actualBytes = receipt.signature().getBytes(StandardCharsets.US_ASCII);
        return expectedBytes.length == actualBytes.length
                && java.security.MessageDigest.isEqual(expectedBytes, actualBytes);
    }

    /** Canonicalizes records with salt for selective disclosure. */
    private static String canonicalize(List<EvidenceRecord> records, String salt) {
        List<EvidenceRecord> sorted = new ArrayList<>(records);
        sorted.sort(Comparator.comparing(EvidenceRecord::type).thenComparing(EvidenceRecord::id));
        StringBuilder sb = new StringBuilder();
        sb.append(salt);
        for (EvidenceRecord r : sorted) {
            sb.append('|').append(r.type()).append(':').append(r.id()).append(':').append(r.data());
        }
        return sb.toString();
    }

    /** Signs canonical data with HMAC-SHA256. */
    private static String sign(String data, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
