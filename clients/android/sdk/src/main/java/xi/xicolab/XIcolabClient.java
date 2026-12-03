package xi.xicolab;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Android API 26+, no UI or Google credentials. Call from a background executor. */
public final class XIcolabClient {
    public static final URI DEFAULT_SERVER = URI.create("http://127.0.0.1:8765");
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{32,128}");
    private static final Pattern IPV4 = Pattern.compile("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$");
    private final URI server;
    private final String token;
    private final Executor executor;

    public XIcolabClient(URI server, String token, Executor executor) {
        this.server = validateOrigin(server);
        if (token == null || !TOKEN.matcher(token).matches()) throw new IllegalArgumentException("Invalid control token");
        this.token = token;
        this.executor = java.util.Objects.requireNonNull(executor);
    }

    public XIcolabClient(String token, Executor executor) {
        this(DEFAULT_SERVER, token, executor);
    }

    public static boolean isAllowedPrivateHttpHost(String host) {
        if (host == null || host.isEmpty()) return false;
        String normalized = host.trim().toLowerCase(java.util.Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        if ("localhost".equals(normalized) || "::1".equals(normalized)) return true;
        java.util.regex.Matcher m = IPV4.matcher(normalized);
        if (!m.matches()) return false;
        int a = Integer.parseInt(m.group(1));
        int b = Integer.parseInt(m.group(2));
        int c = Integer.parseInt(m.group(3));
        int d = Integer.parseInt(m.group(4));
        if (a > 255 || b > 255 || c > 255 || d > 255) return false;
        return a == 127
                || a == 10
                || (a == 172 && b >= 16 && b <= 31)
                || (a == 192 && b == 168)
                || (a == 100 && b >= 64 && b <= 127);
    }

    private static URI validateOrigin(URI value) {
        String scheme = value.getScheme(), host = value.getHost();
        String path = value.getRawPath();
        if (host == null || value.getRawUserInfo() != null || value.getRawQuery() != null || value.getRawFragment() != null
                || !(path.isEmpty() || path.equals("/")) || !("https".equals(scheme)
                || ("http".equals(scheme) && isAllowedPrivateHttpHost(host)))) {
            throw new IllegalArgumentException("Use HTTPS, a Tailscale/private LAN IP, or local loopback");
        }
        return value;
    }

    public static final class ResponseError extends IOException {
        private static final long serialVersionUID = 1L;
        public final int status;
        public final String code;

        private ResponseError(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    private JSONObject request(String method, String path, JSONObject body) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) server.resolve(path).toURL().openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8_000);
            connection.setReadTimeout(70_000);
            connection.setRequestMethod(method);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (java.io.OutputStream out = connection.getOutputStream()) { out.write(bytes); }
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                JSONObject error;
                try { error = read(connection.getErrorStream()); }
                catch (IOException ignored) { error = new JSONObject(); }
                throw new ResponseError(status, error.optString("code", "http_error"),
                                        error.optString("message", "Control server returned HTTP " + status));
            }
            return read(connection.getInputStream());
        } finally {
            connection.disconnect();
        }
    }

    private static JSONObject read(InputStream source) throws IOException {
        if (source == null) return new JSONObject();
        try (InputStream stream = source; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            for (int count; (count = stream.read(buffer)) != -1; ) {
                if (out.size() + count > 2 * 1024 * 1024) throw new IOException("Control response too large");
                out.write(buffer, 0, count);
            }
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        } catch (JSONException e) {
            throw new IOException("Invalid JSON response", e);
        }
    }

    private CompletableFuture<JSONObject> call(String method, String path, JSONObject data) {
        return CompletableFuture.supplyAsync(() -> {
            try { return request(method, path, data); }
            catch (IOException e) { throw new CompletionException(e); }
        }, executor);
    }

    private static JSONObject value(String name, Object value) {
        try { return new JSONObject().put(name, value == null ? JSONObject.NULL : value); }
        catch (JSONException e) { throw new IllegalArgumentException("Invalid JSON value", e); }
    }

    private static String encoded(String value) {
        try { return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20"); }
        catch (java.io.UnsupportedEncodingException e) { throw new AssertionError(e); }
    }

    public CompletableFuture<Long> latencyMillis() {
        return CompletableFuture.supplyAsync(() -> {
            long start = System.nanoTime();
            try { request("GET", "/v1/ping", null); }
            catch (IOException e) { throw new CompletionException(e); }
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        }, executor);
    }

    public CompletableFuture<JSONObject> state() { return call("GET", "/v1/state", null); }
    public CompletableFuture<JSONObject> capabilities() { return call("GET", "/v1/capabilities", null); }
    public CompletableFuture<JSONObject> usage() { return call("GET", "/v1/usage", null); }
    public CompletableFuture<JSONObject> events(int limit) { return call("GET", "/v1/events?limit=" + limit, null); }
    public CompletableFuture<JSONObject> beginLogin() { return call("POST", "/v1/google/login", null); }
    public CompletableFuture<JSONObject> loginProgress(String id) { return call("GET", "/v1/google/login/" + encoded(id), null); }
    public CompletableFuture<JSONObject> submitDriveCallback(String id, String callbackUrl) {
        return call("POST", "/v1/google/login/" + encoded(id) + "/drive-callback", value("callback_url", callbackUrl));
    }
    public CompletableFuture<JSONObject> completeLogin(String id, String code) {
        return call("POST", "/v1/google/login/" + encoded(id) + "/complete", value("code", code));
    }
    public CompletableFuture<JSONObject> saveSecrets(JSONObject secrets) { return call("PUT", "/v1/secrets", secrets); }
    public CompletableFuture<JSONObject> driveFolders(String parent, String page) {
        return call("GET", "/v1/drive/folders?parent=" + encoded(parent == null ? "root" : parent)
                    + (page == null ? "" : "&page=" + encoded(page)), null);
    }
    public CompletableFuture<JSONObject> mappings() { return call("GET", "/v1/mappings", null); }
    public CompletableFuture<JSONObject> saveMappings(JSONObject config) { return call("PUT", "/v1/mappings", config); }
    public CompletableFuture<JSONObject> preflight() { return call("POST", "/v1/preflight", null); }
    public CompletableFuture<JSONObject> start(JSONObject selection) { return call("POST", "/v1/session/start", selection); }

    public CompletableFuture<JSONObject> stop() { return stop(null); }
    public CompletableFuture<JSONObject> stop(String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/session/stop"
                : "/v1/sessions/" + encoded(sessionId) + "/stop";
        return call("POST", path, null);
    }

    public CompletableFuture<JSONObject> setIdle(int minutes) { return setIdle(minutes, null); }
    public CompletableFuture<JSONObject> setIdle(int minutes, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/session/idle"
                : "/v1/sessions/" + encoded(sessionId) + "/idle";
        return call("PUT", path, value("minutes", minutes));
    }

    public CompletableFuture<JSONObject> dismissSession(String sessionId) {
        return call("DELETE", "/v1/sessions/" + encoded(sessionId), null);
    }

    public CompletableFuture<JSONObject> download(JSONObject source) { return download(source, null); }
    public CompletableFuture<JSONObject> download(JSONObject source, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/downloads"
                : "/v1/sessions/" + encoded(sessionId) + "/downloads";
        return call("POST", path, source);
    }

    public CompletableFuture<JSONObject> feedback(JSONObject data) { return call("POST", "/v1/feedback", data); }
    public CompletableFuture<JSONObject> archive(String id) { return call("GET", "/v1/archives/" + encoded(id), null); }

    public CompletableFuture<JSONObject> plugins() { return call("GET", "/v1/plugins", null); }
    public CompletableFuture<JSONObject> inspectPlugin(String url) { return call("POST", "/v1/plugins/inspect", value("url", url)); }
    public CompletableFuture<JSONObject> installPlugin(JSONObject payload) { return call("POST", "/v1/plugins/install", payload); }
    public CompletableFuture<JSONObject> togglePlugin(String pluginId, boolean enabled) {
        return call("PUT", "/v1/plugins/" + encoded(pluginId), value("enabled", enabled));
    }
    public CompletableFuture<JSONObject> updatePlugin(String pluginId) {
        return call("POST", "/v1/plugins/" + encoded(pluginId) + "/update", null);
    }
    public CompletableFuture<JSONObject> uninstallPlugin(String pluginId, boolean deleteWorkflows) {
        return call("DELETE", "/v1/plugins/" + encoded(pluginId) + "?delete_workflows=" + deleteWorkflows, null);
    }
    public CompletableFuture<JSONObject> deployPlugin(String pluginId, JSONObject payload) {
        return call("POST", "/v1/plugins/" + encoded(pluginId) + "/deploy", payload);
    }
    public CompletableFuture<JSONObject> pluginJob(String jobId) {
        return call("GET", "/v1/plugins/jobs/" + encoded(jobId), null);
    }
    public CompletableFuture<JSONObject> cancelPluginJob(String jobId) {
        return call("POST", "/v1/plugins/jobs/" + encoded(jobId) + "/cancel", null);
    }

    public CompletableFuture<JSONObject> comfyRestart(JSONObject payload, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/comfy/restart"
                : "/v1/sessions/" + encoded(sessionId) + "/comfy/restart";
        return call("POST", path, payload == null ? new JSONObject() : payload);
    }

    public CompletableFuture<JSONObject> comfyLogs(String source, int tail, String sessionId) {
        String qs = "?source=" + encoded(source == null ? "comfyui" : source) + "&tail=" + tail;
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/comfy/logs" + qs
                : "/v1/sessions/" + encoded(sessionId) + "/comfy/logs" + qs;
        return call("GET", path, null);
    }

    public CompletableFuture<JSONObject> comfySyncNode(String nodeName, JSONObject payload, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/comfy/nodes/" + encoded(nodeName) + "/sync"
                : "/v1/sessions/" + encoded(sessionId) + "/comfy/nodes/" + encoded(nodeName) + "/sync";
        return call("POST", path, payload);
    }

    public CompletableFuture<JSONObject> comfySyncCore(JSONObject payload, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/comfy/core/sync"
                : "/v1/sessions/" + encoded(sessionId) + "/comfy/core/sync";
        return call("POST", path, payload);
    }

    public CompletableFuture<JSONObject> comfyPip(JSONObject payload, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/comfy/pip"
                : "/v1/sessions/" + encoded(sessionId) + "/comfy/pip";
        return call("POST", path, payload);
    }

    public CompletableFuture<JSONObject> comfyProxy(JSONObject payload, String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/comfy/proxy"
                : "/v1/sessions/" + encoded(sessionId) + "/comfy/proxy";
        return call("POST", path, payload);
    }

    public CompletableFuture<Workbench> workbench() { return workbench(null); }
    public CompletableFuture<Workbench> workbench(String sessionId) {
        String path = (sessionId == null || sessionId.isEmpty())
                ? "/v1/workbench"
                : "/v1/sessions/" + encoded(sessionId) + "/workbench";
        return call("GET", path, null).thenApply(data -> new Workbench(
                URI.create(data.optString("url")), data.optString("username"), data.optString("password")));
    }

    public static final class Workbench {
        public final URI url;
        public final String username;
        public final String password;

        private Workbench(URI url, String username, String password) {
            String host = url.getHost();
            String path = url.getPath();
            if (!"https".equals(url.getScheme()) || host == null || !host.matches("[a-z0-9-]+\\.trycloudflare\\.com")
                    || url.getUserInfo() != null || url.getPort() != -1 || url.getQuery() != null
                    || url.getFragment() != null || path == null || !(path.isEmpty() || path.equals("/"))) {
                throw new IllegalArgumentException("Unexpected workbench URL");
            }
            this.url = url;
            this.username = username;
            this.password = password;
        }
    }
}
