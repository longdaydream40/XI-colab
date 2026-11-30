using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;
using Xi.XIcolab.Desktop.Localization;

namespace Xi.XIcolab.Desktop.Security;

public enum AppThemeMode
{
    AutumnTecho,
    ObsidianLuxe,
    PeachSouffle
}

public enum AppConnectionMode
{
    RemoteServer,
    LocalDirect
}

public static class ServerOriginValidator
{
    public const string DefaultServerUrl = "http://127.0.0.1:8765";
    private static readonly Regex TokenPattern = new(@"\A[A-Za-z0-9_-]{32,128}\z", RegexOptions.CultureInvariant);

    public static bool IsValidToken(string? token) =>
        !string.IsNullOrWhiteSpace(token) && TokenPattern.IsMatch(token.Trim());

    public static bool TryValidateOrigin(string? raw, out Uri? origin, out string? error)
    {
        origin = null;
        error = null;
        var trimmed = raw?.Trim().TrimEnd('/') ?? string.Empty;
        if (string.IsNullOrEmpty(trimmed))
        {
            error = Loc.Current.Pick("请输入服务地址", "Please enter the server address.");
            return false;
        }
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var parsed))
        {
            error = Loc.Current.Pick("服务地址格式无效", "Invalid server URL format.");
            return false;
        }
        bool validHttp = parsed.Scheme == "http" && XIcolabClient.IsAllowedPrivateHttpHost(parsed.Host);
        bool validHttps = parsed.Scheme == "https" && !string.IsNullOrWhiteSpace(parsed.Host);
        if (parsed.UserInfo.Length != 0 || parsed.AbsolutePath != "/" ||
            parsed.Query.Length != 0 || parsed.Fragment.Length != 0 ||
            !(validHttps || validHttp))
        {
            error = Loc.Current.Pick(
                "仅支持 HTTPS 域名、Tailscale / 局域网私有 IP 或本机地址",
                "Use an HTTPS domain, a Tailscale/private LAN IP, or localhost.");
            return false;
        }
        origin = parsed;
        return true;
    }
}

public sealed class DpapiTokenStore
{
    private static readonly byte[] AppEntropy = Encoding.UTF8.GetBytes("Xi.XIcolab.Desktop.DPAPI.v1");
    private static readonly UTF8Encoding Utf8NoBom = new(encoderShouldEmitUTF8Identifier: false);
    private readonly object _lock = new();
    private readonly string _settingsPath;

    private sealed class PersistedConfig
    {
        public string ServerUrl { get; set; } = ServerOriginValidator.DefaultServerUrl;
        public string Theme { get; set; } = nameof(AppThemeMode.AutumnTecho);
        public string Language { get; set; } = nameof(AppLanguage.Zh);
        public string ConnectionMode { get; set; } = nameof(AppConnectionMode.RemoteServer);
        public bool LocalDevMode { get; set; }
        public string? ProtectedTokenBase64 { get; set; }
        public string? LogsClearedBefore { get; set; }
    }

    public DpapiTokenStore(string? baseDirectory = null)
    {
        var root = baseDirectory
            ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "XIcolab");
        Directory.CreateDirectory(root);
        _settingsPath = Path.Combine(root, "settings.json");
    }

    public string LoadServerUrl()
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            return string.IsNullOrWhiteSpace(cfg.ServerUrl)
                ? ServerOriginValidator.DefaultServerUrl
                : cfg.ServerUrl.Trim().TrimEnd('/');
        }
    }

    public void SaveServerUrl(string url)
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.ServerUrl = url.Trim().TrimEnd('/');
            WriteConfigLocked(cfg);
        }
    }

    public AppThemeMode LoadThemeMode()
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            return Enum.TryParse<AppThemeMode>(cfg.Theme, ignoreCase: true, out var mode)
                ? mode
                : AppThemeMode.AutumnTecho;
        }
    }

    public void SaveThemeMode(AppThemeMode mode)
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.Theme = mode.ToString();
            WriteConfigLocked(cfg);
        }
    }

    public AppLanguage LoadLanguage()
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            return Enum.TryParse<AppLanguage>(cfg.Language, ignoreCase: true, out var lang)
                ? lang
                : AppLanguage.Zh;
        }
    }

    public void SaveLanguage(AppLanguage lang)
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.Language = lang.ToString();
            WriteConfigLocked(cfg);
        }
    }

    public AppConnectionMode LoadConnectionMode()
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            return Enum.TryParse<AppConnectionMode>(cfg.ConnectionMode, ignoreCase: true, out var mode)
                ? mode
                : AppConnectionMode.RemoteServer;
        }
    }

    public void SaveConnectionMode(AppConnectionMode mode)
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.ConnectionMode = mode.ToString();
            WriteConfigLocked(cfg);
        }
    }

    public bool LoadLocalDevMode()
    {
        lock (_lock)
        {
            return ReadConfigLocked().LocalDevMode;
        }
    }

    public void SaveLocalDevMode(bool enabled)
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.LocalDevMode = enabled;
            WriteConfigLocked(cfg);
        }
    }

    public string? LoadToken()
    {
        string? protectedB64;
        lock (_lock)
        {
            protectedB64 = ReadConfigLocked().ProtectedTokenBase64;
        }
        if (string.IsNullOrWhiteSpace(protectedB64))
            return null;
        try
        {
            var cipherBytes = Convert.FromBase64String(protectedB64);
            var plainBytes = ProtectedData.Unprotect(cipherBytes, AppEntropy, DataProtectionScope.CurrentUser);
            var token = Encoding.UTF8.GetString(plainBytes);
            return ServerOriginValidator.IsValidToken(token) ? token : null;
        }
        catch
        {
            return null;
        }
    }

    public void SaveToken(string token)
    {
        var cleaned = token.Trim();
        if (!ServerOriginValidator.IsValidToken(cleaned))
            throw new ArgumentException("Invalid token length or format", nameof(token));

        var plainBytes = Encoding.UTF8.GetBytes(cleaned);
        var cipherBytes = ProtectedData.Protect(plainBytes, AppEntropy, DataProtectionScope.CurrentUser);
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.ProtectedTokenBase64 = Convert.ToBase64String(cipherBytes);
            WriteConfigLocked(cfg);
        }
    }

    public void ClearToken()
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.ProtectedTokenBase64 = null;
            WriteConfigLocked(cfg);
        }
    }

    public string? LoadLogsClearedBefore()
    {
        lock (_lock)
        {
            return ReadConfigLocked().LogsClearedBefore;
        }
    }

    public void SaveLogsClearedBefore(string? cutoff)
    {
        lock (_lock)
        {
            var cfg = ReadConfigLocked();
            cfg.LogsClearedBefore = string.IsNullOrWhiteSpace(cutoff) ? null : cutoff.Trim();
            WriteConfigLocked(cfg);
        }
    }

    private PersistedConfig ReadConfigLocked()
    {
        try
        {
            if (!File.Exists(_settingsPath)) return new PersistedConfig();
            var json = File.ReadAllText(_settingsPath, Encoding.UTF8);
            return JsonSerializer.Deserialize<PersistedConfig>(json) ?? new PersistedConfig();
        }
        catch
        {
            return new PersistedConfig();
        }
    }

    private void WriteConfigLocked(PersistedConfig cfg)
    {
        var tmp = $"{_settingsPath}.{Guid.NewGuid():N}.tmp";
        var json = JsonSerializer.Serialize(cfg, new JsonSerializerOptions { WriteIndented = true });
        try
        {
            File.WriteAllText(tmp, json, Utf8NoBom);
            File.Move(tmp, _settingsPath, overwrite: true);
        }
        finally
        {
            if (File.Exists(tmp))
            {
                try { File.Delete(tmp); } catch { /* ignore */ }
            }
        }
    }
}
