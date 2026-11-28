using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Nodes;

namespace Xi.XIcolab.Desktop.LocalEngine;

public sealed class LocalProblemException(string code, string message, int status = 409) : Exception(message)
{
    public string Code { get; } = code;
    public int Status { get; } = status;
}

/// <summary>
/// Thread-safe local JSON state store for Windows Local Direct Mode.
/// Sensitive files (OAuth grants, client credentials, download secrets, pairing token) are DPAPI-encrypted.
/// </summary>
public sealed class LocalStateStore
{
    private static readonly byte[] Entropy = Encoding.UTF8.GetBytes("Xi.XIcolab.LocalEngine.DPAPI.v1");
    private static readonly HashSet<string> SensitiveFiles = new(StringComparer.OrdinalIgnoreCase)
    {
        "grants.json",
        "drive-oauth.json",
        "download-secrets.json",
        "local-token.json",
        "sessions.json",
    };

    private readonly object _lock = new();
    public string RootDir { get; }

    public LocalStateStore(string? baseDir = null)
    {
        RootDir = baseDir ?? Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
            "XIcolab",
            "local-state");
        Directory.CreateDirectory(RootDir);
    }

    public static string UtcStamp() => DateTimeOffset.UtcNow.ToString("yyyy-MM-ddTHH:mm:ss+00:00");

    public JsonNode? GetNode(string name)
    {
        lock (_lock)
        {
            var path = Path.Combine(RootDir, name);
            if (!File.Exists(path)) return null;
            try
            {
                var raw = File.ReadAllBytes(path);
                if (SensitiveFiles.Contains(name))
                    raw = ProtectedData.Unprotect(raw, Entropy, DataProtectionScope.CurrentUser);
                return JsonNode.Parse(Encoding.UTF8.GetString(raw));
            }
            catch
            {
                return null;
            }
        }
    }

    public JsonObject GetObject(string name) => GetNode(name) as JsonObject ?? new JsonObject();

    public void PutNode(string name, JsonNode value)
    {
        lock (_lock)
        {
            var path = Path.Combine(RootDir, name);
            var jsonBytes = Encoding.UTF8.GetBytes(value.ToJsonString());
            var payload = SensitiveFiles.Contains(name)
                ? ProtectedData.Protect(jsonBytes, Entropy, DataProtectionScope.CurrentUser)
                : jsonBytes;
            var tmp = path + ".tmp";
            File.WriteAllBytes(tmp, payload);
            File.Move(tmp, path, overwrite: true);
        }
    }

    public void Remove(string name)
    {
        lock (_lock)
        {
            var path = Path.Combine(RootDir, name);
            if (File.Exists(path)) File.Delete(path);
        }
    }

    public string GetOrCreateLocalToken()
    {
        lock (_lock)
        {
            var existing = GetObject("local-token.json")["token"]?.GetValue<string>();
            if (!string.IsNullOrWhiteSpace(existing) && existing.Length >= 32)
                return existing;
            var bytes = RandomNumberGenerator.GetBytes(36);
            var token = Convert.ToBase64String(bytes).Replace('+', '-').Replace('/', '_').TrimEnd('=');
            PutNode("local-token.json", new JsonObject { ["token"] = token });
            return token;
        }
    }

    public void AppendEvent(string? sessionId, string eventName, JsonObject? extra = null)
    {
        lock (_lock)
        {
            var row = new JsonObject
            {
                ["at"] = UtcStamp(),
                ["session_id"] = sessionId,
                ["event"] = eventName,
            };
            if (extra is not null)
            {
                foreach (var kv in extra)
                    row[kv.Key] = kv.Value?.DeepClone();
            }
            var path = Path.Combine(RootDir, "events.jsonl");
            File.AppendAllText(path, row.ToJsonString() + "\n", Encoding.UTF8);
        }
    }

    public JsonArray ReadEvents(int limit)
    {
        lock (_lock)
        {
            var arr = new JsonArray();
            var path = Path.Combine(RootDir, "events.jsonl");
            if (!File.Exists(path)) return arr;
            var lines = File.ReadAllLines(path, Encoding.UTF8);
            var start = Math.Max(0, lines.Length - Math.Clamp(limit, 1, 250));
            for (int i = start; i < lines.Length; i++)
            {
                try
                {
                    if (JsonNode.Parse(lines[i]) is JsonObject obj)
                        arr.Add(obj);
                }
                catch { /* skip malformed line */ }
            }
            return arr;
        }
    }
}
