package org.openhab.binding.tclhome.internal.api;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Minimal AWS Signature Version 4 signer, enough for the AWS IoT data plane REST API
 * (GetThingShadow / Publish) so we do not need the full AWS SDK inside openHAB.
 */
public final class AwsSigV4 {

    private static final DateTimeFormatter AMZ_DATE = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'");
    private static final DateTimeFormatter DATE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd");

    private AwsSigV4() {
    }

    /**
     * Builds a signed request.
     *
     * @param method HTTP method
     * @param host target host, e.g. data-ats.iot.eu-central-1.amazonaws.com
     * @param pathSegments raw (not encoded) path segments
     * @param query canonical query string (already sorted and encoded), or empty
     * @param body request body (empty array for none)
     */
    public static HttpRequest build(String method, String host, List<String> pathSegments, String query, byte[] body,
            String region, String service, String accessKey, String secretKey, String sessionToken,
            Duration timeout) {
        return build(method, host, pathSegments, query, body, region, service, accessKey, secretKey, sessionToken,
                timeout, ZonedDateTime.now(ZoneOffset.UTC));
    }

    static HttpRequest build(String method, String host, List<String> pathSegments, String query, byte[] body,
            String region, String service, String accessKey, String secretKey, String sessionToken, Duration timeout,
            ZonedDateTime now) {
        StringBuilder path = new StringBuilder();
        StringBuilder canonicalPath = new StringBuilder();
        for (String segment : pathSegments) {
            String encoded = uriEncode(segment);
            path.append('/').append(encoded);
            // non-S3 services: each path segment is encoded twice in the canonical request
            canonicalPath.append('/').append(uriEncode(encoded));
        }
        if (path.length() == 0) {
            path.append('/');
            canonicalPath.append('/');
        }

        String amzDate = AMZ_DATE.format(now);
        String dateStamp = DATE_STAMP.format(now);
        String payloadHash = hex(sha256(body));

        StringBuilder canonicalHeaders = new StringBuilder();
        canonicalHeaders.append("host:").append(host).append('\n');
        canonicalHeaders.append("x-amz-date:").append(amzDate).append('\n');
        String signedHeaders = "host;x-amz-date";
        if (sessionToken != null && !sessionToken.isEmpty()) {
            canonicalHeaders.append("x-amz-security-token:").append(sessionToken).append('\n');
            signedHeaders += ";x-amz-security-token";
        }

        String canonicalRequest = method + '\n' + canonicalPath + '\n' + (query == null ? "" : query) + '\n'
                + canonicalHeaders + '\n' + signedHeaders + '\n' + payloadHash;

        String scope = dateStamp + '/' + region + '/' + service + "/aws4_request";
        String stringToSign = "AWS4-HMAC-SHA256\n" + amzDate + '\n' + scope + '\n'
                + hex(sha256(canonicalRequest.getBytes(StandardCharsets.UTF_8)));

        byte[] kDate = hmac(("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8), dateStamp);
        byte[] kRegion = hmac(kDate, region);
        byte[] kService = hmac(kRegion, service);
        byte[] kSigning = hmac(kService, "aws4_request");
        String signature = hex(hmac(kSigning, stringToSign));

        String authorization = "AWS4-HMAC-SHA256 Credential=" + accessKey + '/' + scope + ", SignedHeaders="
                + signedHeaders + ", Signature=" + signature;

        String url = "https://" + host + path + (query == null || query.isEmpty() ? "" : "?" + query);
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url)).timeout(timeout)
                .header("x-amz-date", amzDate).header("Authorization", authorization)
                .header("x-amz-content-sha256", payloadHash);
        if (sessionToken != null && !sessionToken.isEmpty()) {
            builder.header("x-amz-security-token", sessionToken);
        }
        if (body.length > 0) {
            builder.header("Content-Type", "application/json");
            builder.method(method, HttpRequest.BodyPublishers.ofByteArray(body));
        } else {
            builder.method(method, HttpRequest.BodyPublishers.noBody());
        }
        return builder.build();
    }

    /** RFC 3986 percent encoding, as required by SigV4. */
    public static String uriEncode(String value) {
        StringBuilder sb = new StringBuilder();
        for (byte b : value.getBytes(StandardCharsets.UTF_8)) {
            char c = (char) (b & 0xFF);
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '-' || c == '_'
                    || c == '.' || c == '~') {
                sb.append(c);
            } else {
                sb.append('%').append(String.format("%02X", b & 0xFF));
            }
        }
        return sb.toString();
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
