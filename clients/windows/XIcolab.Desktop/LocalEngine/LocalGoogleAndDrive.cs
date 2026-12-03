using System.IO;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace Xi.XIcolab.Desktop.LocalEngine;

public sealed record OAuthClientCreds(string ClientId, string ClientSecret);

/// <summary>
/// Two-step Google Drive + Google Colab PKCE OAuth manager and Google Drive v3 client.
/// Uses the user's own Google Cloud Desktop OAuth client for Drive and the public google-colab-cli OAuth client for Colab.
/// </summary>
public sealed class LocalGoogleAndDrive : IDisposable
{
    private const string AuthUrl = "https://accounts.google.com/o/oauth2/v2/auth";
    private const string TokenUrl = "https://oauth2.googleapis.com/token";
    private const string UserInfoUrl = "https://openidconnect.googleapis.com/v1/userinfo";
    private const string DriveFilesUrl = "https://www.googleapis.com/drive/v3/files";
    private const string DriveUploadUrl = "https://www.googleapis.com/upload/drive/v3/files";
    private const string FolderMime = "application/vnd.google-apps.folder";
    private const string DriveMetaFields = "id,name,mimeType,trashed,size,sha256Checksum,capabilities(canListChildren,canAddChildren,canDownload)";
    private const string ColabRedirectUri = "https://sdk.cloud.google.com/applicationdefaultauthcode.html";

    // Public Apache-2.0 OAuth client shipped in google-colab-cli 0.8.0
    private static readonly OAuthClientCreds ColabOAuthClient = new(
        "764086051850-6qr4p6gpi6hn506pt8ejuq83di341hur.apps.googleusercontent.com",
        "d-FL95Q19q7MQmFpd7hHD0Ty");

    private static readonly string[] DriveScopes =
    [
        "https://www.googleapis.com/auth/drive",
        "https://www.googleapis.com/auth/userinfo.email",
        "openid"
    ];

    private static readonly string[] ColabScopes =
    [
        "https://www.googleapis.com/auth/cloud-platform",
        "https://www.googleapis.com/auth/colaboratory",
        "https://www.googleapis.com/auth/drive.file",
        "https://www.googleapis.com/auth/userinfo.email",
        "https://www.googleapis.com/auth/userinfo.profile",
        "openid"
    ];

    private static readonly HashSet<string> DriveScopeSet = new(DriveScopes, StringComparer.Ordinal);
    private static readonly HashSet<string> ColabScopeSet = new(ColabScopes, StringComparer.Ordinal);
    private static readonly HashSet<string> WriteCategories = new(StringComparer.Ordinal) { "logs", "output", "input" };

    private readonly LocalStateStore _store;
    private readonly HttpClient _http = new(new HttpClientHandler { AllowAutoRedirect = false, UseCookies = false })
    {
        Timeout = TimeSpan.FromSeconds(30)
    };
    private readonly SemaphoreSlim _tokenLock = new(1, 1);
    private readonly object _flowLock = new();
    private volatile bool _disposed;
    private LoginFlow? _flow;
    public string CallbackUrl { get; set; } = "http://127.0.0.1:8765/google/callback";

    private sealed class LoginFlow
    {
        public string Id { get; init; } = "";
        public string State { get; init; } = "";
        public double Until { get; init; }
        public string Step { get; set; } = "drive";
        public string DriveVerifier { get; set; } = "";
        public string ColabVerifier { get; set; } = "";
        public string? ColabUrl { get; set; }
        public JsonObject? DriveGrant { get; set; }
    }

    public LocalGoogleAndDrive(LocalStateStore store)
    {
        _store = store;
    }

    public OAuthClientCreds? LoadDriveOAuthClient()
    {
        var obj = _store.GetObject("drive-oauth.json");
        var cid = obj["client_id"]?.GetValue<string>()?.Trim();
        var sec = obj["client_secret"]?.GetValue<string>()?.Trim();
        return !string.IsNullOrWhiteSpace(cid) && !string.IsNullOrWhiteSpace(sec)
            ? new OAuthClientCreds(cid, sec)
            : null;
    }

    public bool HasDriveOAuthClient => LoadDriveOAuthClient() is not null;

    public (string ClientId, string ClientSecret) SaveDriveOAuthFromJson(string rawJson)
    {
        JsonObject root;
        try
        {
            root = JsonNode.Parse(rawJson) as JsonObject
                ?? throw new LocalProblemException("invalid_oauth_json", "Expected a Google OAuth client JSON object.", 422);
        }
        catch (JsonException)
        {
            throw new LocalProblemException("invalid_oauth_json", "Invalid JSON syntax for Google Drive OAuth config.", 422);
        }
        var section = root["installed"] as JsonObject ?? root["web"] as JsonObject ?? root;
        var cid = section["client_id"]?.GetValue<string>()?.Trim() ?? "";
        var sec = section["client_secret"]?.GetValue<string>()?.Trim() ?? "";
        SaveDriveOAuthManual(cid, sec);
        return (cid, sec);
    }

    public void SaveDriveOAuthManual(string clientId, string clientSecret)
    {
        var cid = clientId.Trim();
        var sec = clientSecret.Trim();
        if (string.IsNullOrWhiteSpace(cid) || string.IsNullOrWhiteSpace(sec))
            throw new LocalProblemException("invalid_oauth_json", "Both client_id and client_secret are required.", 422);
        if (string.Equals(cid, ColabOAuthClient.ClientId, StringComparison.Ordinal))
            throw new LocalProblemException("invalid_oauth_json", "Use your own Google Cloud Desktop OAuth client for Google Drive.", 422);
        _store.PutNode("drive-oauth.json", new JsonObject { ["client_id"] = cid, ["client_secret"] = sec });
    }

    public void ClearDriveOAuth() => _store.Remove("drive-oauth.json");

    public JsonObject StatusJson()
    {
        var grants = _store.GetObject("grants.json");
        return new JsonObject
        {
            ["drive"] = (grants["drive"] as JsonObject)?["email"]?.GetValue<string>(),
            ["colab"] = (grants["colab"] as JsonObject)?["email"]?.GetValue<string>(),
        };
    }

    public (string Id, string DriveUrl) BeginLogin()
    {
        var driveClient = LoadDriveOAuthClient()
            ?? throw new LocalProblemException(
                "oauth_not_configured",
                "Import your Google Drive Desktop OAuth JSON (client_id & client_secret) in Settings first.",
                503);

        lock (_flowLock)
        {
            var flow = new LoginFlow
            {
                Id = RandomUrlSafe(24),
                State = RandomUrlSafe(32),
                Until = NowEpoch() + 900,
                Step = "drive",
                DriveVerifier = RandomUrlSafe(64),
            };
            _flow = flow;
            var url = BuildAuthorizeUrl(driveClient.ClientId, DriveScopes, CallbackUrl, flow.State, flow.DriveVerifier, isColab: false);
            return (flow.Id, url);
        }
    }

    public async Task HandleDriveCallbackAsync(string state, string code, CancellationToken ct = default)
    {
        LoginFlow? flow;
        lock (_flowLock)
        {
            flow = _flow;
            if (flow is null || flow.Until < NowEpoch() || flow.Step != "drive" ||
                !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(flow.State), Encoding.UTF8.GetBytes(state)))
                throw new LocalProblemException("oauth_invalid_state", "Authorization expired or did not match this sign-in.", 400);
            flow.Step = "failed";
        }
        if (string.IsNullOrWhiteSpace(code)) return;
        var driveClient = LoadDriveOAuthClient()
            ?? throw new LocalProblemException("oauth_not_configured", "Drive OAuth client is missing.", 503);
        var grant = await ExchangeCodeAsync("drive", driveClient, code, CallbackUrl, flow.DriveVerifier, ct).ConfigureAwait(false);
        lock (_flowLock)
        {
            flow.DriveGrant = grant;
            flow.ColabVerifier = RandomUrlSafe(64);
            flow.ColabUrl = BuildAuthorizeUrl(ColabOAuthClient.ClientId, ColabScopes, ColabRedirectUri, flow.State, flow.ColabVerifier, isColab: true);
            flow.Step = "colab";
        }
    }

    public static (string State, string Code) ParseDriveCallbackInput(string? raw)
    {
        var text = (raw ?? "").Trim();
        if (text.Length == 0 || text.Length > 8192)
            throw new LocalProblemException("oauth_invalid_callback", "Paste the full browser callback URL containing state and code parameters.", 422);
        string query;
        if (text.Contains("://", StringComparison.Ordinal))
        {
            if (!Uri.TryCreate(text, UriKind.Absolute, out var uri) ||
                (uri.Scheme != "http" && uri.Scheme != "https") ||
                string.IsNullOrEmpty(uri.Query))
                throw new LocalProblemException("oauth_invalid_callback", "Paste the full browser callback URL containing state and code parameters.", 422);
            query = uri.Query.TrimStart('?');
        }
        else
        {
            var qIdx = text.IndexOf('?');
            query = (qIdx >= 0 ? text[(qIdx + 1)..] : text).TrimStart('?');
        }
        string? state = null, code = null, err = null;
        foreach (var pair in query.Split('&', StringSplitOptions.RemoveEmptyEntries))
        {
            var eq = pair.IndexOf('=');
            var k = Uri.UnescapeDataString((eq >= 0 ? pair[..eq] : pair).Replace('+', ' '));
            var v = eq >= 0 ? Uri.UnescapeDataString(pair[(eq + 1)..].Replace('+', ' ')).Trim() : "";
            if (k == "error" && !string.IsNullOrEmpty(v)) err = v;
            else if (k == "state" && state is null) state = v;
            else if (k == "code" && code is null) code = v;
        }
        if (!string.IsNullOrEmpty(err))
            throw new LocalProblemException("google_grant_rejected", "Google Drive authorization was canceled or denied. Start sign-in again.", 400);
        if (string.IsNullOrEmpty(state) || !Regex.IsMatch(state, @"\A[A-Za-z0-9_-]{20,100}\z", RegexOptions.CultureInvariant) ||
            string.IsNullOrEmpty(code) || code.Length > 4096)
            throw new LocalProblemException("oauth_invalid_callback", "Paste the full browser callback URL containing state and code parameters.", 422);
        return (state, code);
    }

    public async Task<JsonObject> SubmitDriveCallbackAsync(string loginId, string callbackUrl, CancellationToken ct = default)
    {
        lock (_flowLock)
        {
            var f = _flow;
            if (f is null || f.Until < NowEpoch() ||
                !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(f.Id), Encoding.UTF8.GetBytes(loginId)))
                throw new LocalProblemException("oauth_session_missing", "Start a new sign-in.", 404);
            if (f.Step == "colab") return LoginProgress(loginId);
        }
        var (state, code) = ParseDriveCallbackInput(callbackUrl);
        await HandleDriveCallbackAsync(state, code, ct).ConfigureAwait(false);
        return LoginProgress(loginId);
    }

    public JsonObject LoginProgress(string loginId)
    {
        lock (_flowLock)
        {
            var f = _flow;
            if (f is null || f.Until < NowEpoch() ||
                !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(f.Id), Encoding.UTF8.GetBytes(loginId)))
                throw new LocalProblemException("oauth_session_missing", "Start a new sign-in.", 404);
            return new JsonObject
            {
                ["step"] = f.Step,
                ["url"] = f.Step == "colab" ? f.ColabUrl : null,
            };
        }
    }

    public async Task<JsonObject> CompleteLoginAsync(string loginId, string code, CancellationToken ct = default)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);
        LoginFlow flow;
        lock (_flowLock)
        {
            var f = _flow;
            if (f is null || f.Until < NowEpoch() ||
                !CryptographicOperations.FixedTimeEquals(Encoding.UTF8.GetBytes(f.Id), Encoding.UTF8.GetBytes(loginId)))
                throw new LocalProblemException("oauth_session_missing", "Start a new sign-in.", 404);
            if (f.Step != "colab" || f.DriveGrant is null)
                throw new LocalProblemException("oauth_step", "Complete Drive consent before Colab consent.", 409);
            f.Step = "failed";
            flow = f;
        }
        var colabGrant = await ExchangeCodeAsync("colab", ColabOAuthClient, code.Trim(), ColabRedirectUri, flow.ColabVerifier, ct).ConfigureAwait(false);
        var grants = new JsonObject
        {
            ["drive"] = flow.DriveGrant!.DeepClone(),
            ["colab"] = colabGrant,
        };
        ObjectDisposedException.ThrowIf(_disposed, this);
        await _tokenLock.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            _store.PutNode("grants.json", grants);
        }
        finally
        {
            _tokenLock.Release();
        }
        lock (_flowLock)
        {
            if (ReferenceEquals(_flow, flow)) _flow = null;
        }
        return StatusJson();
    }

    public async Task<(string AccessToken, int ExpiresIn)> GetAccessTokenAsync(string service, CancellationToken ct = default)
    {
        ObjectDisposedException.ThrowIf(_disposed, this);

        // Fast path: return a non-expiring cached token without blocking on the lock
        // so refreshing one service does not stall the other.
        if (service != "drive" || HasDriveOAuthClient)
        {
            var cachedGrants = _store.GetObject("grants.json");
            if (cachedGrants[service] is JsonObject cachedGrant)
            {
                var cachedExpires = cachedGrant["expires"] is JsonValue cev && cev.TryGetValue<double>(out var ce) ? ce : 0;
                var cachedAccess = cachedGrant["access"] is JsonValue cav && cav.TryGetValue<string>(out var ca) ? ca : null;
                if (!string.IsNullOrWhiteSpace(cachedAccess) && cachedExpires >= NowEpoch() + 180)
                    return (cachedAccess, Math.Max(1, (int)(cachedExpires - NowEpoch())));
            }
        }

        await _tokenLock.WaitAsync(ct).ConfigureAwait(false);
        try
        {
            ObjectDisposedException.ThrowIf(_disposed, this);
            var grants = _store.GetObject("grants.json");
            var grant = grants[service] as JsonObject
                ?? throw new LocalProblemException("google_sign_in_required", $"Complete {service} authorization.", 401);
            var client = service == "drive"
                ? (LoadDriveOAuthClient() ?? throw new LocalProblemException("oauth_not_configured", "Drive OAuth client missing.", 401))
                : ColabOAuthClient;

            var expires = grant["expires"] is JsonValue expVal && expVal.TryGetValue<double>(out var expD) ? expD : 0;
            var existingAccess = grant["access"] is JsonValue accVal && accVal.TryGetValue<string>(out var accS) ? accS : "";
            if (expires < NowEpoch() + 180 || string.IsNullOrWhiteSpace(existingAccess))
            {
                var refresh = grant["refresh"] is JsonValue refVal && refVal.TryGetValue<string>(out var refS) ? refS : "";
                var payload = await ExchangeTokenAsync(service, client, new Dictionary<string, string>
                {
                    ["grant_type"] = "refresh_token",
                    ["refresh_token"] = refresh,
                }, ct).ConfigureAwait(false);
                var access = payload["access_token"]?.GetValue<string>() ?? "";
                var expiresIn = payload["expires_in"]?.GetValue<int>() ?? 3600;
                var nextRefresh = payload["refresh_token"] is JsonValue nrVal && nrVal.TryGetValue<string>(out var nrS) ? nrS : null;

                // Re-read grants.json right before write and verify the refresh token still matches
                // to prevent overwriting a newer account after a concurrent re-login.
                var latestGrants = _store.GetObject("grants.json");
                var latestGrant = latestGrants[service] as JsonObject;
                var latestRefresh = latestGrant?["refresh"] is JsonValue lrVal && lrVal.TryGetValue<string>(out var lrS) ? lrS : null;
                if (latestGrant is not null && string.Equals(latestRefresh, refresh, StringComparison.Ordinal))
                {
                    latestGrant["access"] = access;
                    latestGrant["expires"] = NowEpoch() + expiresIn;
                    if (!string.IsNullOrWhiteSpace(nextRefresh)) latestGrant["refresh"] = nextRefresh;
                    _store.PutNode("grants.json", latestGrants);
                }
                return (access, expiresIn);
            }
            return (existingAccess, Math.Max(1, (int)(expires - NowEpoch())));
        }
        finally
        {
            _tokenLock.Release();
        }
    }

    private static HashSet<string> ParseScopes(JsonObject payload)
    {
        var raw = payload["scope"]?.GetValue<string>() ?? "";
        var result = new HashSet<string>(StringComparer.Ordinal);
        foreach (var part in raw.Split(' ', StringSplitOptions.RemoveEmptyEntries))
        {
            var normalized = part switch
            {
                "email" => "https://www.googleapis.com/auth/userinfo.email",
                "profile" => "https://www.googleapis.com/auth/userinfo.profile",
                _ => part,
            };
            result.Add(normalized);
        }
        return result;
    }

    private async Task<JsonObject> ExchangeCodeAsync(
        string name, OAuthClientCreds client, string code, string redirectUri, string verifier, CancellationToken ct)
    {
        var payload = await ExchangeTokenAsync(name, client, new Dictionary<string, string>
        {
            ["grant_type"] = "authorization_code",
            ["code"] = code,
            ["redirect_uri"] = redirectUri,
            ["code_verifier"] = verifier,
        }, ct).ConfigureAwait(false);

        var access = payload["access_token"]?.GetValue<string>() ?? "";
        var refresh = payload["refresh_token"]?.GetValue<string>() ?? "";
        var expiresIn = payload["expires_in"]?.GetValue<int>() ?? 3600;
        var granted = ParseScopes(payload);
        var required = name == "drive"
            ? DriveScopeSet.Where(s => s != "openid")
            : ColabScopeSet.Where(s => s is not ("openid" or "https://www.googleapis.com/auth/userinfo.profile"));
        if (string.IsNullOrWhiteSpace(refresh) || required.Any(reqScope => !granted.Contains(reqScope)))
            throw new LocalProblemException("google_scopes_missing", $"Consent did not grant offline access and the required {name} scopes.", 403);

        using var req = new HttpRequestMessage(HttpMethod.Get, UserInfoUrl);
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", access);
        using var resp = await _http.SendAsync(req, ct).ConfigureAwait(false);
        if (!resp.IsSuccessStatusCode)
            throw new LocalProblemException("google_identity_unavailable", "Could not verify Google account identity.", 502);
        var user = JsonNode.Parse(await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false)) as JsonObject
            ?? throw new LocalProblemException("google_identity_unavailable", "Invalid userinfo response.", 502);
        bool emailVerified = user["email_verified"] is JsonValue evVal && evVal.TryGetValue<bool>(out var isVerified) && isVerified;
        if (!emailVerified)
            throw new LocalProblemException("google_identity_unavailable", "Google account email is not verified.", 502);
        var email = user["email"]?.GetValue<string>() ?? throw new LocalProblemException("google_identity_unavailable", "Missing account email.", 502);
        var scopesArr = new JsonArray();
        foreach (var s in granted.OrderBy(x => x, StringComparer.Ordinal))
            scopesArr.Add(s);
        return new JsonObject
        {
            ["email"] = email,
            ["scopes"] = scopesArr,
            ["access"] = access,
            ["refresh"] = refresh,
            ["expires"] = NowEpoch() + expiresIn,
        };
    }

    private async Task<JsonObject> ExchangeTokenAsync(string name, OAuthClientCreds client, Dictionary<string, string> form, CancellationToken ct)
    {
        form["client_id"] = client.ClientId;
        form["client_secret"] = client.ClientSecret;
        using var content = new FormUrlEncodedContent(form);
        string text;
        bool isSuccess;
        try
        {
            using var resp = await _http.PostAsync(TokenUrl, content, ct).ConfigureAwait(false);
            text = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
            isSuccess = resp.IsSuccessStatusCode;
        }
        catch (Exception ex) when (ex is HttpRequestException or IOException || (ex is TaskCanceledException && !ct.IsCancellationRequested))
        {
            throw new LocalProblemException("google_unavailable", "Could not reach Google OAuth token service.", 502);
        }
        if (!isSuccess)
            throw new LocalProblemException("google_grant_rejected", $"Google rejected the {name} grant; authorize again.", 401);
        JsonObject payload;
        try
        {
            payload = JsonNode.Parse(text) as JsonObject
                ?? throw new LocalProblemException("google_unavailable", "Invalid Google token response.", 502);
        }
        catch (JsonException)
        {
            throw new LocalProblemException("google_unavailable", "Invalid Google token response.", 502);
        }
        var access = payload["access_token"]?.GetValue<string>();
        bool validExpiry = payload["expires_in"] is JsonValue expVal && expVal.TryGetValue<int>(out var expSec) && expSec >= 1;
        if (string.IsNullOrWhiteSpace(access) || !validExpiry)
            throw new LocalProblemException("google_unavailable", "Google token service returned invalid data.", 502);
        if (name == "drive")
        {
            var granted = ParseScopes(payload);
            if (granted.Any(s => !DriveScopeSet.Contains(s)))
                throw new LocalProblemException("drive_scope_not_isolated", "The Drive grant contains unrelated scopes.", 403);
        }
        return payload;
    }

    // -------------------------------------------------------------------------
    // Google Drive API v3 helpers
    // -------------------------------------------------------------------------

    private async Task<JsonObject> DriveCallAsync(
        HttpMethod method,
        string url,
        Dictionary<string, string?>? query = null,
        HttpContent? body = null,
        CancellationToken ct = default)
    {
        var (token, _) = await GetAccessTokenAsync("drive", ct).ConfigureAwait(false);
        var fullUrl = AppendQuery(url, query);
        using var req = new HttpRequestMessage(method, fullUrl) { Content = body };
        req.Headers.Authorization = new AuthenticationHeaderValue("Bearer", token);
        using var resp = await _http.SendAsync(req, ct).ConfigureAwait(false);
        var text = await resp.Content.ReadAsStringAsync(ct).ConfigureAwait(false);
        if ((int)resp.StatusCode == 404)
            throw new LocalProblemException("drive_missing", "Drive item does not exist or is not accessible.", 404);
        if ((int)resp.StatusCode is 401 or 403)
            throw new LocalProblemException("drive_denied", "Drive denied access; check permissions.", 403);
        if (!resp.IsSuccessStatusCode)
            throw new LocalProblemException("drive_unavailable", $"Google Drive returned HTTP {(int)resp.StatusCode}.", 502);
        return JsonNode.Parse(text) as JsonObject ?? new JsonObject();
    }

    public async Task<JsonObject> ListFoldersAsync(string parent = "root", string? page = null, CancellationToken ct = default)
    {
        var q = $"'{EscapeDriveLiteral(parent)}' in parents and trashed = false and mimeType = '{FolderMime}'";
        var res = await DriveCallAsync(HttpMethod.Get, DriveFilesUrl, new Dictionary<string, string?>
        {
            ["q"] = q,
            ["fields"] = "nextPageToken,files(id,name,capabilities(canAddChildren))",
            ["pageSize"] = "100",
            ["orderBy"] = "name_natural",
            ["supportsAllDrives"] = "true",
            ["includeItemsFromAllDrives"] = "true",
            ["pageToken"] = page,
        }, ct: ct).ConfigureAwait(false);

        var items = new JsonArray();
        if (res["files"] is JsonArray files)
        {
            foreach (var f in files.OfType<JsonObject>())
            {
                items.Add(new JsonObject
                {
                    ["id"] = f["id"]?.GetValue<string>() ?? "",
                    ["name"] = f["name"]?.GetValue<string>() ?? "",
                    ["writable"] = (f["capabilities"] as JsonObject)?["canAddChildren"]?.GetValue<bool>() ?? false,
                });
            }
        }
        return new JsonObject
        {
            ["items"] = items,
            ["next_page"] = res["nextPageToken"]?.GetValue<string>(),
        };
    }

    public async Task<JsonObject> ResolveFolderAsync(string folderId, string? relative, bool requireWrite, CancellationToken ct = default)
    {
        var item = await GetDriveMetaAsync(folderId, ct).ConfigureAwait(false);
        ValidateFolder(item, requireWrite: false);
        if (!string.IsNullOrWhiteSpace(relative))
        {
            foreach (var part in relative.Split('/', StringSplitOptions.RemoveEmptyEntries))
            {
                var child = await MatchChildAsync(item["id"]!.GetValue<string>(), part, isFolder: true, ct).ConfigureAwait(false)
                    ?? throw new LocalProblemException("drive_missing_child", $"Drive folder '{part}' was not found.", 422);
                item = child;
                ValidateFolder(item, requireWrite: false);
            }
        }
        ValidateFolder(item, requireWrite);
        return new JsonObject
        {
            ["id"] = item["id"]?.GetValue<string>() ?? "",
            ["name"] = item["name"]?.GetValue<string>() ?? "",
            ["writable"] = (item["capabilities"] as JsonObject)?["canAddChildren"]?.GetValue<bool>() ?? false,
        };
    }

    public async Task<JsonObject> EnsureFolderPathAsync(string rootFolderId, string? relative, CancellationToken ct = default)
    {
        var item = await GetDriveMetaAsync(rootFolderId, ct).ConfigureAwait(false);
        ValidateFolder(item, requireWrite: false);
        if (!string.IsNullOrWhiteSpace(relative))
        {
            foreach (var part in relative.Split('/', StringSplitOptions.RemoveEmptyEntries))
            {
                var parentId = item["id"]!.GetValue<string>();
                var existing = await MatchChildAsync(parentId, part, isFolder: true, ct).ConfigureAwait(false);
                if (existing is not null)
                {
                    item = existing;
                }
                else
                {
                    ValidateFolder(item, requireWrite: true);
                    var payload = new JsonObject
                    {
                        ["name"] = part,
                        ["mimeType"] = FolderMime,
                        ["parents"] = new JsonArray(parentId),
                    };
                    item = await DriveCallAsync(
                        HttpMethod.Post,
                        DriveFilesUrl,
                        new Dictionary<string, string?> { ["fields"] = DriveMetaFields, ["supportsAllDrives"] = "true" },
                        new StringContent(payload.ToJsonString(), Encoding.UTF8, "application/json"),
                        ct).ConfigureAwait(false);
                }
                ValidateFolder(item, requireWrite: false);
            }
        }
        return new JsonObject
        {
            ["id"] = item["id"]?.GetValue<string>() ?? "",
            ["name"] = item["name"]?.GetValue<string>() ?? "",
            ["writable"] = (item["capabilities"] as JsonObject)?["canAddChildren"]?.GetValue<bool>() ?? false,
        };
    }

    public async Task<HashSet<string>> ListFileNamesAsync(string folderId, CancellationToken ct = default)
    {
        var names = new HashSet<string>(StringComparer.Ordinal);
        string? page = null;
        for (int i = 0; i < 20; i++)
        {
            var q = $"'{EscapeDriveLiteral(folderId)}' in parents and trashed = false and mimeType != '{FolderMime}'";
            var res = await DriveCallAsync(HttpMethod.Get, DriveFilesUrl, new Dictionary<string, string?>
            {
                ["q"] = q,
                ["fields"] = "nextPageToken,files(name)",
                ["pageSize"] = "200",
                ["supportsAllDrives"] = "true",
                ["includeItemsFromAllDrives"] = "true",
                ["pageToken"] = page,
            }, ct: ct).ConfigureAwait(false);
            if (res["files"] is JsonArray arr)
            {
                foreach (var f in arr.OfType<JsonObject>())
                {
                    var n = f["name"]?.GetValue<string>();
                    if (!string.IsNullOrEmpty(n)) names.Add(n);
                }
            }
            page = res["nextPageToken"]?.GetValue<string>();
            if (string.IsNullOrEmpty(page)) break;
        }
        return names;
    }

    public async Task UploadFileAsync(string folderId, string filename, byte[] content, string contentType = "application/json", CancellationToken ct = default)
    {
        var existing = await MatchChildAsync(folderId, filename, isFolder: false, ct).ConfigureAwait(false);
        if (existing is not null)
        {
            var id = existing["id"]!.GetValue<string>();
            var patchContent = new ByteArrayContent(content);
            patchContent.Headers.ContentType = new MediaTypeHeaderValue(contentType);
            await DriveCallAsync(
                HttpMethod.Patch,
                $"{DriveUploadUrl}/{Uri.EscapeDataString(id)}",
                new Dictionary<string, string?> { ["uploadType"] = "media", ["fields"] = "id,name", ["supportsAllDrives"] = "true" },
                patchContent,
                ct).ConfigureAwait(false);
            return;
        }
        var boundary = "xicolab_" + RandomUrlSafe(12);
        var meta = new JsonObject { ["name"] = filename, ["parents"] = new JsonArray(folderId) }.ToJsonString();
        using var ms = new MemoryStream();
        void WriteAscii(string s) => ms.Write(Encoding.UTF8.GetBytes(s));
        WriteAscii($"--{boundary}\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n{meta}\r\n");
        WriteAscii($"--{boundary}\r\nContent-Type: {contentType}\r\n\r\n");
        ms.Write(content);
        WriteAscii($"\r\n--{boundary}--\r\n");
        var mp = new ByteArrayContent(ms.ToArray());
        mp.Headers.TryAddWithoutValidation("Content-Type", $"multipart/related; boundary={boundary}");
        await DriveCallAsync(
            HttpMethod.Post,
            DriveUploadUrl,
            new Dictionary<string, string?> { ["uploadType"] = "multipart", ["fields"] = "id,name", ["supportsAllDrives"] = "true" },
            mp,
            ct).ConfigureAwait(false);
    }

    public async Task ArchiveRowAsync(string logsFolderId, JsonObject row, CancellationToken ct = default)
    {
        var at = row["at"]?.GetValue<string>() ?? LocalStateStore.UtcStamp();
        var date = at.Length >= 10 ? at[..10] : "unknown";
        var hour = at.Length >= 13 ? at[11..13] : "00";
        var sid = row["session_id"]?.GetValue<string>();
        var sessionDir = string.IsNullOrWhiteSpace(sid) ? "general" : sid;
        var targetDir = await EnsureFolderPathAsync(logsFolderId, $"{date}/{hour}/{sessionDir}", ct).ConfigureAwait(false);
        var archiveId = row["archive_id"]?.GetValue<string>() ?? Guid.NewGuid().ToString("N");
        var ev = row["event"]?.GetValue<string>() ?? "feedback";
        var filename = $"{ev}-{archiveId}.json";
        var bytes = Encoding.UTF8.GetBytes(row.ToJsonString());
        await UploadFileAsync(targetDir["id"]!.GetValue<string>(), filename, bytes, "application/json", ct).ConfigureAwait(false);
    }

    public async Task<bool> TrashChildFolderAsync(string parentId, string name, CancellationToken ct = default)
    {
        var existing = await MatchChildAsync(parentId, name, isFolder: true, ct).ConfigureAwait(false);
        if (existing is null) return false;
        var id = existing["id"]!.GetValue<string>();
        await DriveCallAsync(
            HttpMethod.Patch,
            $"{DriveFilesUrl}/{Uri.EscapeDataString(id)}",
            new Dictionary<string, string?> { ["fields"] = "id", ["supportsAllDrives"] = "true" },
            new StringContent("{\"trashed\":true}", Encoding.UTF8, "application/json"),
            ct).ConfigureAwait(false);
        return true;
    }

    public async Task<JsonObject> CheckMappingsAsync(JsonObject mappings, CancellationToken ct = default)
    {
        var folders = mappings["folders"] as JsonObject ?? new JsonObject();
        var errors = new JsonObject();
        var resolved = new JsonObject();
        if (!folders.ContainsKey("logs"))
            errors["logs"] = "A writable archive folder is required.";
        foreach (var kv in folders)
        {
            if (kv.Value is not JsonObject bind) continue;
            var fid = bind["folder_id"]?.GetValue<string>() ?? "";
            var rel = bind["relative"]?.GetValue<string>() ?? "";
            try
            {
                resolved[kv.Key] = await ResolveFolderAsync(fid, rel, WriteCategories.Contains(kv.Key), ct).ConfigureAwait(false);
            }
            catch (LocalProblemException ex) when (ex.Status is not (401 or 502))
            {
                errors[kv.Key] = ex.Message;
            }
        }
        return new JsonObject
        {
            ["ok"] = errors.Count == 0,
            ["folders"] = resolved,
            ["errors"] = errors,
        };
    }

    private async Task<JsonObject> GetDriveMetaAsync(string folderId, CancellationToken ct) =>
        await DriveCallAsync(HttpMethod.Get, $"{DriveFilesUrl}/{Uri.EscapeDataString(folderId)}", new Dictionary<string, string?>
        {
            ["fields"] = DriveMetaFields,
            ["supportsAllDrives"] = "true",
        }, ct: ct).ConfigureAwait(false);

    private async Task<JsonObject?> MatchChildAsync(string parentId, string name, bool isFolder, CancellationToken ct)
    {
        var op = isFolder ? "=" : "!=";
        var q = $"'{EscapeDriveLiteral(parentId)}' in parents and trashed = false and name = '{EscapeDriveLiteral(name)}' and mimeType {op} '{FolderMime}'";
        var res = await DriveCallAsync(HttpMethod.Get, DriveFilesUrl, new Dictionary<string, string?>
        {
            ["q"] = q,
            ["fields"] = $"files({DriveMetaFields})",
            ["pageSize"] = "2",
            ["supportsAllDrives"] = "true",
            ["includeItemsFromAllDrives"] = "true",
        }, ct: ct).ConfigureAwait(false);
        var files = res["files"] as JsonArray;
        return files is { Count: > 0 } ? files[0] as JsonObject : null;
    }

    private static void ValidateFolder(JsonObject item, bool requireWrite)
    {
        if (item["trashed"]?.GetValue<bool>() == true || item["mimeType"]?.GetValue<string>() != FolderMime)
            throw new LocalProblemException("drive_not_folder", "Selected Google Drive item is not an active folder.", 422);
        var caps = item["capabilities"] as JsonObject;
        if (requireWrite && caps?["canAddChildren"]?.GetValue<bool>() != true)
            throw new LocalProblemException("drive_read_only", "Selected Drive folder does not allow writes.", 422);
    }

    private static string BuildAuthorizeUrl(string clientId, string[] scopes, string redirectUri, string state, string verifier, bool isColab)
    {
        var challenge = Convert.ToBase64String(SHA256.HashData(Encoding.ASCII.GetBytes(verifier)))
            .Replace('+', '-').Replace('/', '_').TrimEnd('=');
        var q = new Dictionary<string, string?>
        {
            ["client_id"] = clientId,
            ["response_type"] = "code",
            ["access_type"] = "offline",
            ["prompt"] = "select_account consent",
            ["state"] = state,
            ["code_challenge"] = challenge,
            ["code_challenge_method"] = "S256",
            ["scope"] = string.Join(" ", scopes),
            ["redirect_uri"] = redirectUri,
        };
        if (isColab) q["token_usage"] = "remote";
        return AppendQuery(AuthUrl, q);
    }

    private static string AppendQuery(string url, Dictionary<string, string?>? query)
    {
        if (query is null || query.Count == 0) return url;
        var parts = query
            .Where(kv => kv.Value is not null)
            .Select(kv => $"{Uri.EscapeDataString(kv.Key)}={Uri.EscapeDataString(kv.Value!)}");
        var qs = string.Join("&", parts);
        if (string.IsNullOrEmpty(qs)) return url;
        return url.Contains('?') ? $"{url}&{qs}" : $"{url}?{qs}";
    }

    private static string EscapeDriveLiteral(string v) => v.Replace("\\", "\\\\").Replace("'", "\\'");
    private static double NowEpoch() => DateTimeOffset.UtcNow.ToUnixTimeSeconds();
    private static string RandomUrlSafe(int bytes) =>
        Convert.ToBase64String(RandomNumberGenerator.GetBytes(bytes)).Replace('+', '-').Replace('/', '_').TrimEnd('=');

    public void Dispose()
    {
        _disposed = true;
        _http.Dispose();
        // Do not dispose _tokenLock: SemaphoreSlim holds no OS wait handle unless AvailableWaitHandle
        // is accessed, and leaving it alive prevents ObjectDisposedException in in-flight finally blocks.
    }
}
