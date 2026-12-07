package com.enroll.service;

import com.enroll.util.JsonUtil;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Handles persistence to Cloud Firestore (default free Spark tier) or Firebase Realtime Database
 * via REST API (java.net.http.HttpClient), maintaining a local JSON mirror for fast startup/offline fallback.
 */
public final class FirebaseClient {
    private static final String DEFAULT_CLOUD_FIRESTORE_URL =
            "https://firestore.googleapis.com/v1/projects/gcem-course-portal-1gd/databases/(default)/documents/gcem_portal/snapshot";
    private static final String RTDB_NODE_PATH = "/gcem_enrollment.json";

    private final HttpClient httpClient;
    private final Path localStorePath;
    private final Path configPath;

    private String databaseUrl = DEFAULT_CLOUD_FIRESTORE_URL;
    private String authSecret = "";
    private boolean lastCloudSyncOk = false;
    private boolean remoteEmptyOnLastRead = false;
    private String lastSyncStatus = "Connecting to Cloud Firestore...";
    private String lastSyncTime = "";

    public FirebaseClient(Path dataDir) {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(8))
                .build();
        this.localStorePath = dataDir.resolve("firebase-local-store.json");
        this.configPath = dataDir.resolve("firebase.properties");
        try {
            Files.createDirectories(dataDir);
        } catch (Exception ignored) {
        }
        loadConfig();
    }

    private void loadConfig() {
        String envUrl = System.getenv("FIREBASE_DATABASE_URL");
        if (envUrl != null && !envUrl.trim().isEmpty()) {
            this.databaseUrl = normalizeUrl(envUrl);
        }
        String envAuth = System.getenv("FIREBASE_AUTH_TOKEN");
        if (envAuth != null && !envAuth.trim().isEmpty()) {
            this.authSecret = envAuth.trim();
        }

        File file = configPath.toFile();
        if (file.exists()) {
            Properties props = new Properties();
            try (FileInputStream fis = new FileInputStream(file)) {
                props.load(fis);
                if (props.containsKey("databaseUrl")) {
                    String url = props.getProperty("databaseUrl", "").trim();
                    this.databaseUrl = url.isEmpty() ? "" : normalizeUrl(url);
                }
                String secret = props.getProperty("authSecret", "").trim();
                if (!secret.isEmpty()) this.authSecret = secret;
            } catch (Exception ignored) {
            }
        }

        if (isCloudConfigured()) {
            this.lastSyncStatus = isFirestoreUrl(this.databaseUrl)
                    ? "Connected to Cloud Firestore (Free Tier)"
                    : "Connected to Firebase Realtime Database";
        } else {
            this.lastSyncStatus = "Local Storage Mode";
        }
    }

    public synchronized void configure(String newDatabaseUrl, String newAuthSecret) {
        String normalized = normalizeUrl(newDatabaseUrl);
        if (!normalized.isEmpty()) {
            if (!normalized.startsWith("https://") && !normalized.startsWith("http://")) {
                throw new IllegalArgumentException("Database URL must start with https://");
            }
            try {
                URI parsed = URI.create(normalized);
                if (parsed.getHost() == null || parsed.getHost().isBlank()) {
                    throw new IllegalArgumentException("Please enter a valid Firebase or Firestore URL.");
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Please enter a valid Firebase or Firestore URL.");
            }
        }
        this.databaseUrl = normalized;
        this.authSecret = newAuthSecret == null ? "" : newAuthSecret.trim();

        Properties props = new Properties();
        props.setProperty("databaseUrl", this.databaseUrl);
        props.setProperty("authSecret", this.authSecret);
        try (FileOutputStream fos = new FileOutputStream(configPath.toFile())) {
            props.store(fos, "Firebase Cloud Database Configuration");
        } catch (Exception ignored) {
        }

        if (isCloudConfigured()) {
            this.lastSyncStatus = isFirestoreUrl(this.databaseUrl)
                    ? "Configured Cloud Firestore"
                    : "Configured Firebase Realtime Database";
        } else {
            this.lastCloudSyncOk = false;
            this.lastSyncStatus = "Local Storage Mode";
        }
    }

    private String normalizeUrl(String url) {
        if (url == null) return "";
        String clean = url.trim();
        while (clean.endsWith("/")) {
            clean = clean.substring(0, clean.length() - 1);
        }
        return clean;
    }

    private boolean isFirestoreUrl(String url) {
        return url != null && url.contains("firestore.googleapis.com");
    }

    public boolean isCloudConfigured() {
        return databaseUrl != null
                && (databaseUrl.startsWith("https://") || databaseUrl.startsWith("http://"))
                && !databaseUrl.contains("YOUR_PROJECT_ID");
    }

    public String getDatabaseUrl() {
        return databaseUrl;
    }

    public Map<String, Object> getStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        boolean live = isCloudConfigured() && lastCloudSyncOk;
        status.put("cloudConnected", live);
        status.put("databaseUrl", databaseUrl);
        status.put("provider", isFirestoreUrl(databaseUrl) ? "CLOUD_FIRESTORE" : "FIREBASE_RTDB");
        status.put("mode", live ? "FIREBASE_CLOUD" : "LOCAL_MIRROR");
        status.put("lastSyncStatus", lastSyncStatus);
        status.put("lastSyncTime", lastSyncTime);
        return status;
    }

    public boolean isRemoteEmptyOnLastRead() {
        return remoteEmptyOnLastRead;
    }

    /**
     * Loads the entire database snapshot from Cloud Firestore / RTDB (or local mirror fallback).
     */
    public Map<String, Object> loadSnapshot() {
        this.remoteEmptyOnLastRead = false;
        if (isCloudConfigured()) {
            if (isFirestoreUrl(databaseUrl)) {
                Map<String, Object> remote = loadFromFirestore();
                if (remote != null) return remote;
            } else {
                Map<String, Object> remote = loadFromRtdb();
                if (remote != null) return remote;
            }
        } else {
            this.lastCloudSyncOk = false;
        }

        // Fallback to local mirror file
        try {
            if (Files.exists(localStorePath)) {
                String json = Files.readString(localStorePath, StandardCharsets.UTF_8);
                if (!json.trim().isEmpty()) {
                    return JsonUtil.parseObject(json);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> loadFromFirestore() {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(databaseUrl))
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                this.lastCloudSyncOk = true;
                Map<String, Object> doc = JsonUtil.parseObject(resp.body());
                Object fieldsObj = doc.get("fields");
                if (fieldsObj instanceof Map) {
                    Map<String, Object> decoded = decodeFirestoreFields((Map<String, Object>) fieldsObj);
                    if (decoded.containsKey("courses") && decoded.containsKey("students")) {
                        this.lastSyncStatus = "Synced live with Cloud Firestore (Free Tier)";
                        this.lastSyncTime = java.time.Instant.now().toString();
                        saveLocalMirror(JsonUtil.toJson(decoded));
                        return decoded;
                    }
                }
                this.remoteEmptyOnLastRead = true;
                this.lastSyncStatus = "Connected to Cloud Firestore - initializing data";
                return null;
            } else if (resp.statusCode() == 404) {
                // Document does not exist yet in Firestore collection -> reachable and ready to seed!
                this.lastCloudSyncOk = true;
                this.remoteEmptyOnLastRead = true;
                this.lastSyncStatus = "Connected to Cloud Firestore - ready to sync";
                return null;
            } else {
                this.lastCloudSyncOk = false;
                this.lastSyncStatus = "Cloud Firestore error HTTP " + resp.statusCode() + " (using local store)";
            }
        } catch (Exception e) {
            this.lastCloudSyncOk = false;
            this.lastSyncStatus = "Cloud Firestore unreachable: " + e.getMessage() + " (using local store)";
        }
        return null;
    }

    private Map<String, Object> loadFromRtdb() {
        try {
            String endpoint = buildRtdbEndpoint(RTDB_NODE_PATH);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(8))
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                this.lastCloudSyncOk = true;
                String body = resp.body();
                if (body != null && !body.trim().equals("null") && !body.trim().isEmpty()) {
                    this.lastSyncStatus = "Synced live with Firebase Realtime Database";
                    this.lastSyncTime = java.time.Instant.now().toString();
                    saveLocalMirror(body);
                    return JsonUtil.parseObject(body);
                }
                this.remoteEmptyOnLastRead = true;
                this.lastSyncStatus = "Connected to Firebase DB - initializing data";
                return null;
            } else {
                this.lastCloudSyncOk = false;
                this.lastSyncStatus = "Firebase DB error HTTP " + resp.statusCode() + " (using local store)";
            }
        } catch (Exception e) {
            this.lastCloudSyncOk = false;
            this.lastSyncStatus = "Firebase offline (" + e.getMessage() + ") - using local store";
        }
        return null;
    }

    /**
     * Persists the full database snapshot to Cloud Firestore / RTDB and updates local mirror.
     */
    public boolean saveSnapshot(Map<String, Object> snapshot) {
        String localPayload = JsonUtil.toJson(snapshot);
        saveLocalMirror(localPayload);

        if (!isCloudConfigured()) {
            this.lastCloudSyncOk = false;
            this.lastSyncTime = java.time.Instant.now().toString();
            this.lastSyncStatus = "Saved locally";
            return true;
        }

        if (isFirestoreUrl(databaseUrl)) {
            return saveToFirestore(snapshot);
        } else {
            return saveToRtdb(localPayload);
        }
    }

    private boolean saveToFirestore(Map<String, Object> snapshot) {
        try {
            Map<String, Object> docBody = new LinkedHashMap<>();
            docBody.put("fields", encodeFirestoreFields(snapshot));
            String payload = JsonUtil.toJson(docBody);

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(databaseUrl))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .method("PATCH", HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            this.lastSyncTime = java.time.Instant.now().toString();
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                this.lastCloudSyncOk = true;
                this.lastSyncStatus = "Synced live with Cloud Firestore (Free Tier)";
                return true;
            } else {
                this.lastCloudSyncOk = false;
                this.lastSyncStatus = "Cloud Firestore write HTTP " + resp.statusCode() + " (saved locally)";
                return false;
            }
        } catch (Exception e) {
            this.lastCloudSyncOk = false;
            this.lastSyncStatus = "Cloud Firestore write failed: " + e.getMessage() + " (saved locally)";
            return false;
        }
    }

    private boolean saveToRtdb(String payload) {
        try {
            String endpoint = buildRtdbEndpoint(RTDB_NODE_PATH);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpoint))
                    .timeout(Duration.ofSeconds(8))
                    .header("Content-Type", "application/json")
                    .PUT(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            this.lastSyncTime = java.time.Instant.now().toString();
            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                this.lastCloudSyncOk = true;
                this.lastSyncStatus = "Synced live with Firebase Realtime Database";
                return true;
            } else {
                this.lastCloudSyncOk = false;
                this.lastSyncStatus = "Firebase write HTTP " + resp.statusCode() + " (saved locally)";
                return false;
            }
        } catch (Exception e) {
            this.lastCloudSyncOk = false;
            this.lastSyncStatus = "Firebase write failed: " + e.getMessage() + " (saved locally)";
            return false;
        }
    }

    // ==================== FIRESTORE REST JSON CODEC ====================

    private Map<String, Object> encodeFirestoreFields(Map<String, Object> map) {
        Map<String, Object> fields = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            fields.put(entry.getKey(), encodeFirestoreValue(entry.getValue()));
        }
        return fields;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> encodeFirestoreValue(Object val) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (val == null) {
            out.put("nullValue", null);
        } else if (val instanceof Boolean) {
            out.put("booleanValue", val);
        } else if (val instanceof Integer || val instanceof Long) {
            out.put("integerValue", String.valueOf(val));
        } else if (val instanceof Number) {
            out.put("doubleValue", ((Number) val).doubleValue());
        } else if (val instanceof Map) {
            Map<String, Object> mv = new LinkedHashMap<>();
            mv.put("fields", encodeFirestoreFields((Map<String, Object>) val));
            out.put("mapValue", mv);
        } else if (val instanceof List) {
            List<Object> encodedItems = new ArrayList<>();
            for (Object item : (List<?>) val) {
                encodedItems.add(encodeFirestoreValue(item));
            }
            Map<String, Object> av = new LinkedHashMap<>();
            av.put("values", encodedItems);
            out.put("arrayValue", av);
        } else {
            out.put("stringValue", String.valueOf(val));
        }
        return out;
    }

    private Map<String, Object> decodeFirestoreFields(Map<String, Object> fields) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : fields.entrySet()) {
            out.put(entry.getKey(), decodeFirestoreValue(entry.getValue()));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private Object decodeFirestoreValue(Object raw) {
        if (!(raw instanceof Map)) return null;
        Map<String, Object> m = (Map<String, Object>) raw;
        if (m.containsKey("stringValue")) return m.get("stringValue");
        if (m.containsKey("booleanValue")) return m.get("booleanValue");
        if (m.containsKey("integerValue")) {
            Object iv = m.get("integerValue");
            try {
                return Integer.parseInt(String.valueOf(iv));
            } catch (NumberFormatException e) {
                return Long.parseLong(String.valueOf(iv));
            }
        }
        if (m.containsKey("doubleValue")) return m.get("doubleValue");
        if (m.containsKey("nullValue")) return null;
        if (m.containsKey("mapValue")) {
            Object mvObj = m.get("mapValue");
            if (mvObj instanceof Map) {
                Object innerFields = ((Map<String, Object>) mvObj).get("fields");
                if (innerFields instanceof Map) {
                    return decodeFirestoreFields((Map<String, Object>) innerFields);
                }
            }
            return new LinkedHashMap<>();
        }
        if (m.containsKey("arrayValue")) {
            List<Object> list = new ArrayList<>();
            Object avObj = m.get("arrayValue");
            if (avObj instanceof Map) {
                Object valsObj = ((Map<String, Object>) avObj).get("values");
                if (valsObj instanceof List) {
                    for (Object item : (List<Object>) valsObj) {
                        list.add(decodeFirestoreValue(item));
                    }
                }
            }
            return list;
        }
        return null;
    }

    private String buildRtdbEndpoint(String path) {
        String url = databaseUrl + path;
        if (authSecret != null && !authSecret.isEmpty()) {
            url += "?auth=" + URLEncoder.encode(authSecret, StandardCharsets.UTF_8);
        }
        return url;
    }

    private void saveLocalMirror(String json) {
        try {
            Files.writeString(localStorePath, json, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
    }
}
