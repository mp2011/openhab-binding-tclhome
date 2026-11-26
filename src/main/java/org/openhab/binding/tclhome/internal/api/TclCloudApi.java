package org.openhab.binding.tclhome.internal.api;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Client for the TCL Home cloud.
 *
 * Flow (reverse engineered from the TCL Home Android app, same as the Home Assistant integration
 * https://github.com/nemesa/ha-tcl-home-unofficial-integration):
 * <ol>
 * <li>account login (MD5 password) -> SSO token</li>
 * <li>cloud_url_get -> region specific URLs and AWS region</li>
 * <li>refresh_tokens -> saasToken (TCL REST API) + cognitoToken</li>
 * <li>Cognito GetCredentialsForIdentity -> temporary AWS credentials</li>
 * <li>AWS IoT data plane: GetThingShadow to read, Publish on $aws/things/{id}/shadow/update to command</li>
 * </ol>
 * All tokens are cached in memory and renewed when expired.
 */
public class TclCloudApi {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);
    private static final long EXPIRY_MARGIN_SECONDS = 60;
    private static final String APP_VERSION = "5.4.1";
    private static final String THOME_VERSION = "4.8.1";

    private final Logger logger = LoggerFactory.getLogger(TclCloudApi.class);
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL).build();
    private final SecureRandom random = new SecureRandom();

    private final String username;
    private final String password;
    private final String loginUrl;
    private final String cloudUrlsUrl;
    private final String appId;
    private final String iotEndpointOverride;

    // session state
    private String ssoToken;
    private String ssoRefreshToken;
    private String ssoUsername;
    private String countryAbbr;
    private JsonObject cloudUrls;
    private String saasToken;
    private String cognitoToken;
    private String awsAccessKey;
    private String awsSecretKey;
    private String awsSessionToken;
    private long awsExpiration;

    public TclCloudApi(String username, String password, String loginUrl, String cloudUrlsUrl, String appId,
            String iotEndpointOverride) {
        this.username = username;
        this.password = password;
        this.loginUrl = loginUrl;
        this.cloudUrlsUrl = cloudUrlsUrl;
        this.appId = appId;
        this.iotEndpointOverride = iotEndpointOverride == null ? "" : iotEndpointOverride.trim();
    }

    // ------------------------------------------------------------------------------------------
    // public API
    // ------------------------------------------------------------------------------------------

    /** Returns the list of devices ("things") bound to the account. */
    public synchronized JsonArray getThings() throws TclApiException {
        try {
            return doGetThings();
        } catch (TclAuthException e) {
            throw e;
        } catch (TclApiException e) {
            logger.debug("get_things failed ({}), renewing tokens and retrying", e.getMessage());
            saasToken = null;
            cognitoToken = null;
            return doGetThings();
        }
    }

    /** Returns the full AWS IoT shadow document of a device ({"state":{"reported":..,"delta":..},...}). */
    public synchronized JsonObject getShadow(String deviceId) throws TclApiException {
        try {
            return doGetShadow(deviceId);
        } catch (TclAuthException e) {
            throw e;
        } catch (TclApiException e) {
            logger.debug("GetThingShadow failed ({}), renewing AWS credentials and retrying", e.getMessage());
            invalidateAws(true);
            return doGetShadow(deviceId);
        }
    }

    /** Publishes a desired state change for a device. */
    public synchronized void setDesiredState(String deviceId, JsonObject desired) throws TclApiException {
        try {
            doPublishDesired(deviceId, desired);
        } catch (TclAuthException e) {
            throw e;
        } catch (TclApiException e) {
            logger.debug("Publish failed ({}), renewing AWS credentials and retrying", e.getMessage());
            invalidateAws(true);
            doPublishDesired(deviceId, desired);
        }
    }

    /** Drops every cached token, forcing a full login at the next call. */
    public synchronized void invalidateAll() {
        ssoToken = null;
        ssoRefreshToken = null;
        cloudUrls = null;
        invalidateAws(true);
    }

    // ------------------------------------------------------------------------------------------
    // TCL REST calls
    // ------------------------------------------------------------------------------------------

    private JsonArray doGetThings() throws TclApiException {
        ensureSaasToken();
        String url = cloudString("device_url") + "/v3/user/get_things";
        HttpRequest request = signedTclRequest(url).POST(HttpRequest.BodyPublishers.ofString("{}")).build();
        JsonObject resp = sendJson(request, "get_things");
        Integer code = JsonUtil.getInt(resp, "code");
        if (code != null && code != 0) {
            throw new TclApiException("get_things returned code " + code + ": " + JsonUtil.getString(resp, "message"));
        }
        JsonElement data = resp.get("data");
        if (data == null || !data.isJsonArray()) {
            throw new TclApiException("get_things: unexpected response " + resp);
        }
        return data.getAsJsonArray();
    }

    private void login() throws TclApiException {
        logger.debug("Logging in to TCL account {}", username);
        JsonObject payload = new JsonObject();
        payload.addProperty("equipment", 2);
        payload.addProperty("password", md5Hex(password));
        payload.addProperty("osType", 1);
        payload.addProperty("username", username);
        payload.addProperty("clientVersion", THOME_VERSION);
        payload.addProperty("osVersion", "6.0");
        payload.addProperty("deviceModel", "AndroidAndroid SDK built for x86");
        payload.addProperty("captchaRule", 2);
        payload.addProperty("channel", "app");

        HttpRequest request = HttpRequest.newBuilder(URI.create(loginUrl)).timeout(TIMEOUT)
                .header("th_platform", "android").header("th_version", THOME_VERSION).header("th_appbulid", "830")
                .header("user-agent", "Android").header("content-type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        JsonObject resp = sendJson(request, "login");

        Integer status = JsonUtil.getInt(resp, "status");
        if (status == null || status != 1) {
            String msg = JsonUtil.getString(resp, "msg", "message");
            throw new TclAuthException("TCL login failed" + (msg != null ? ": " + msg : " (status " + status + ")"));
        }
        ssoToken = JsonUtil.getString(resp, "token");
        ssoRefreshToken = JsonUtil.getString(resp, "refresh_token", "refreshtoken", "refreshToken");
        JsonObject user = JsonUtil.getObject(resp, "user");
        ssoUsername = user != null ? JsonUtil.getString(user, "username") : null;
        countryAbbr = user != null ? JsonUtil.getString(user, "country_abbr", "countryAbbr") : null;
        if (ssoToken == null || ssoUsername == null) {
            throw new TclApiException("TCL login: token or username missing in response");
        }
        // everything downstream depends on the SSO token
        cloudUrls = null;
        saasToken = null;
        cognitoToken = null;
        invalidateAws(false);
        logger.debug("TCL login successful (country {})", countryAbbr);
    }

    private void ensureLogin() throws TclApiException {
        if (ssoToken == null || isJwtExpired(ssoToken, "exp")
                || (ssoRefreshToken != null && isJwtExpired(ssoRefreshToken, "exp"))) {
            login();
        }
    }

    private void ensureCloudUrls() throws TclApiException {
        ensureLogin();
        if (cloudUrls != null) {
            return;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("ssoId", ssoUsername);
        payload.addProperty("ssoToken", ssoToken);
        HttpRequest request = HttpRequest.newBuilder(URI.create(cloudUrlsUrl)).timeout(TIMEOUT)
                .header("user-agent", "Android").header("content-type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        JsonObject resp = sendJson(request, "cloud_url_get");
        JsonObject data = JsonUtil.getObject(resp, "data");
        if (data == null || JsonUtil.getString(data, "cloud_url") == null) {
            throw new TclApiException("cloud_url_get: unexpected response " + resp);
        }
        cloudUrls = data;
        logger.debug("TCL cloud region {}, device url {}", JsonUtil.getString(data, "cloud_region"),
                JsonUtil.getString(data, "device_url"));
    }

    private void ensureSaasToken() throws TclApiException {
        ensureCloudUrls();
        if (saasToken != null && !isJwtExpired(saasToken, "expiredDate") && cognitoToken != null
                && !isJwtExpired(cognitoToken, "exp")) {
            return;
        }
        JsonObject payload = new JsonObject();
        payload.addProperty("userId", ssoUsername);
        payload.addProperty("ssoToken", ssoToken);
        payload.addProperty("appId", appId);
        String url = cloudString("cloud_url") + "/v3/auth/refresh_tokens";
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).header("user-agent", "Android")
                .header("content-type", "application/json; charset=UTF-8")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        JsonObject resp;
        try {
            resp = sendJson(request, "refresh_tokens");
        } catch (TclApiException e) {
            // SSO token probably revoked: force a new login next time
            ssoToken = null;
            throw e;
        }
        JsonObject data = JsonUtil.getObject(resp, "data");
        String saas = data != null ? JsonUtil.getString(data, "saas_token", "saasToken") : null;
        String cognito = data != null ? JsonUtil.getString(data, "cognito_token", "cognitoToken") : null;
        if (saas == null || cognito == null) {
            ssoToken = null;
            throw new TclApiException("refresh_tokens: unexpected response code " + JsonUtil.getString(resp, "code")
                    + " " + JsonUtil.getString(resp, "message"));
        }
        saasToken = saas;
        cognitoToken = cognito;
        invalidateAws(false);
    }

    // ------------------------------------------------------------------------------------------
    // AWS
    // ------------------------------------------------------------------------------------------

    private void ensureAwsCredentials() throws TclApiException {
        ensureSaasToken();
        long now = System.currentTimeMillis() / 1000;
        if (awsAccessKey != null && awsExpiration - EXPIRY_MARGIN_SECONDS > now) {
            return;
        }
        String region = region();
        String identityId = jwtClaim(cognitoToken, "sub");
        if (identityId == null) {
            throw new TclApiException("Cognito token does not contain an identity id");
        }
        JsonObject logins = new JsonObject();
        logins.addProperty("cognito-identity.amazonaws.com", cognitoToken);
        JsonObject payload = new JsonObject();
        payload.addProperty("IdentityId", identityId);
        payload.add("Logins", logins);

        HttpRequest request = HttpRequest.newBuilder(URI.create("https://cognito-identity." + region + ".amazonaws.com/"))
                .timeout(TIMEOUT).header("X-Amz-Target", "AWSCognitoIdentityService.GetCredentialsForIdentity")
                .header("content-type", "application/x-amz-json-1.1")
                .POST(HttpRequest.BodyPublishers.ofString(payload.toString())).build();
        JsonObject resp;
        try {
            resp = sendJson(request, "GetCredentialsForIdentity");
        } catch (TclApiException e) {
            cognitoToken = null;
            throw e;
        }
        JsonObject creds = JsonUtil.getObject(resp, "Credentials");
        if (creds == null) {
            cognitoToken = null;
            throw new TclApiException("GetCredentialsForIdentity: unexpected response " + resp);
        }
        awsAccessKey = JsonUtil.getString(creds, "AccessKeyId");
        awsSecretKey = JsonUtil.getString(creds, "SecretKey");
        awsSessionToken = JsonUtil.getString(creds, "SessionToken");
        Double exp = JsonUtil.getDouble(creds, "Expiration");
        awsExpiration = exp != null ? exp.longValue() : now + 900;
        if (awsAccessKey == null || awsSecretKey == null) {
            invalidateAws(false);
            throw new TclApiException("GetCredentialsForIdentity: credentials missing");
        }
        logger.debug("Obtained AWS credentials valid until {}", awsExpiration);
    }

    private JsonObject doGetShadow(String deviceId) throws TclApiException {
        ensureAwsCredentials();
        HttpRequest request = AwsSigV4.build("GET", iotHost(), List.of("things", deviceId, "shadow"), "", new byte[0],
                region(), "iotdata", awsAccessKey, awsSecretKey, awsSessionToken, TIMEOUT);
        return sendJson(request, "GetThingShadow");
    }

    private void doPublishDesired(String deviceId, JsonObject desired) throws TclApiException {
        ensureAwsCredentials();
        JsonObject state = new JsonObject();
        state.add("desired", desired);
        JsonObject payload = new JsonObject();
        payload.add("state", state);
        payload.addProperty("clientToken", "mobile_" + (System.currentTimeMillis() / 1000));
        byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);

        String topic = "$aws/things/" + deviceId + "/shadow/update";
        HttpRequest request = AwsSigV4.build("POST", iotHost(), List.of("topics", topic), "qos=1", body, region(),
                "iotdata", awsAccessKey, awsSecretKey, awsSessionToken, TIMEOUT);
        logger.debug("Publishing to {}: {}", topic, payload);
        send(request, "Publish");
    }

    private void invalidateAws(boolean alsoCognito) {
        awsAccessKey = null;
        awsSecretKey = null;
        awsSessionToken = null;
        awsExpiration = 0;
        if (alsoCognito) {
            saasToken = null;
            cognitoToken = null;
        }
    }

    private String region() throws TclApiException {
        String region = cloudString("cloud_region");
        if (region.isEmpty()) {
            throw new TclApiException("TCL cloud did not return an AWS region");
        }
        return region;
    }

    private String iotHost() throws TclApiException {
        if (!iotEndpointOverride.isEmpty()) {
            return iotEndpointOverride.replaceFirst("^https?://", "").replaceAll("/+$", "");
        }
        // same default endpoint the boto3 "iot-data" client uses
        return "data-ats.iot." + region() + ".amazonaws.com";
    }

    // ------------------------------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------------------------------

    private String cloudString(String key) throws TclApiException {
        if (cloudUrls == null) {
            throw new TclApiException("Cloud URLs not loaded");
        }
        String value = JsonUtil.getString(cloudUrls, key);
        if (value == null) {
            throw new TclApiException("Cloud URLs: missing " + key);
        }
        return value;
    }

    private HttpRequest.Builder signedTclRequest(String url) {
        String timestamp = Long.toString(System.currentTimeMillis());
        String nonce = randomNonce(16);
        String sign = md5Hex(timestamp + nonce + saasToken);
        return HttpRequest.newBuilder(URI.create(url)).timeout(TIMEOUT).header("platform", "android")
                .header("appversion", APP_VERSION).header("thomeversion", THOME_VERSION)
                .header("accesstoken", saasToken).header("accept-language", "en").header("timestamp", timestamp)
                .header("nonce", nonce).header("sign", sign).header("user-agent", "Android")
                .header("content-type", "application/json; charset=UTF-8");
    }

    private String send(HttpRequest request, String what) throws TclApiException {
        HttpResponse<String> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new TclApiException(what + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new TclApiException(what + ": interrupted", e);
        }
        String body = response.body();
        logger.trace("{} -> HTTP {}: {}", what, response.statusCode(), body);
        if (response.statusCode() / 100 != 2) {
            throw new TclApiException(what + ": HTTP " + response.statusCode() + " " + truncate(body));
        }
        return body;
    }

    private JsonObject sendJson(HttpRequest request, String what) throws TclApiException {
        String body = send(request, what);
        try {
            JsonElement e = JsonParser.parseString(body);
            if (!e.isJsonObject()) {
                throw new TclApiException(what + ": response is not a JSON object");
            }
            return e.getAsJsonObject();
        } catch (JsonParseException e) {
            throw new TclApiException(what + ": invalid JSON " + truncate(body), e);
        }
    }

    private static String truncate(String s) {
        return s == null ? "" : s.length() > 300 ? s.substring(0, 300) + "..." : s;
    }

    private String randomNonce(int len) {
        String chars = "abcdefghijklmnopqrstuvwxyz0123456789";
        StringBuilder sb = new StringBuilder(len);
        for (int i = 0; i < len; i++) {
            sb.append(chars.charAt(random.nextInt(chars.length())));
        }
        return sb.toString();
    }

    static String md5Hex(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8));
            return AwsSigV4.hex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Reads a claim from a JWT without verifying the signature. */
    static String jwtClaim(String jwt, String claim) {
        if (jwt == null) {
            return null;
        }
        String[] parts = jwt.split("\\.");
        if (parts.length < 2) {
            return null;
        }
        try {
            String json = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
            return JsonUtil.getString(obj, claim);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** True if the JWT claim (epoch seconds or millis) is in the past. Undecodable tokens count as valid. */
    static boolean isJwtExpired(String jwt, String claim) {
        String value = jwtClaim(jwt, claim);
        if (value == null) {
            return false;
        }
        try {
            long exp = (long) Double.parseDouble(value);
            if (exp > 100_000_000_000L) {
                exp /= 1000; // milliseconds
            }
            return exp - EXPIRY_MARGIN_SECONDS < System.currentTimeMillis() / 1000;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
