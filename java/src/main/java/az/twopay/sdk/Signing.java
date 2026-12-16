package az.twopay.sdk;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The API's signatures. A request carries {@code X-Signature = hex(HMAC-SHA256(secret, canonical))},
 * where canonical is {@code "<timestamp>\n<METHOD>\n<path?query as sent>\n<hex sha256(body)>"}; a
 * webhook carries {@code X-2Pay-Signature = hex(HMAC-SHA256(webhook secret, "<timestamp>.<raw body>"))}.
 */
public final class Signing {
  private static final char[] HEX = "0123456789abcdef".toCharArray();

  private Signing() {}

  /** Hex SHA-256 of the body (of the empty string when there is none). */
  public static String sha256Hex(byte[] body) {
    try {
      return hex(MessageDigest.getInstance("SHA-256").digest(body == null ? new byte[0] : body));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  /** The four lines a request signature covers, joined with {@code \n}. */
  public static String canonicalRequest(long timestamp, String method, String pathWithQuery, byte[] body) {
    return timestamp + "\n" + method.toUpperCase(Locale.ROOT) + "\n" + pathWithQuery + "\n" + sha256Hex(body);
  }

  /** {@code X-Signature} for a request. */
  public static String signRequest(String secret, long timestamp, String method, String pathWithQuery, byte[] body) {
    return hmacHex(secret, canonicalRequest(timestamp, method, pathWithQuery, body).getBytes(StandardCharsets.UTF_8));
  }

  /** The three signing headers for a request. */
  public static Map<String, String> signedHeaders(String apiKey, String secret, long timestamp, String method, String pathWithQuery, byte[] body) {
    Map<String, String> headers = new LinkedHashMap<>();
    headers.put("X-Api-Key", apiKey);
    headers.put("X-Timestamp", Long.toString(timestamp));
    headers.put("X-Signature", signRequest(secret, timestamp, method, pathWithQuery, body));
    return headers;
  }

  /** {@code X-2Pay-Signature} of a webhook body. */
  public static String signWebhook(String secret, String timestamp, byte[] payload) {
    byte[] prefix = (timestamp + ".").getBytes(StandardCharsets.UTF_8);
    byte[] message = new byte[prefix.length + payload.length];
    System.arraycopy(prefix, 0, message, 0, prefix.length);
    System.arraycopy(payload, 0, message, prefix.length, payload.length);
    return hmacHex(secret, message);
  }

  /** Constant-time comparison of two hex signatures, ignoring letter case. */
  public static boolean signaturesEqual(String a, String b) {
    if (a == null || b == null) return false;
    return MessageDigest.isEqual(a.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8), b.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
  }

  private static String hmacHex(String secret, byte[] message) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
      return hex(mac.doFinal(message));
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 is not available", e);
    }
  }

  private static String hex(byte[] bytes) {
    char[] out = new char[bytes.length * 2];
    for (int i = 0; i < bytes.length; i++) {
      out[2 * i] = HEX[(bytes[i] >> 4) & 0xf];
      out[2 * i + 1] = HEX[bytes[i] & 0xf];
    }
    return new String(out);
  }
}
