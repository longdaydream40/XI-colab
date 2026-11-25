using System.IO;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.RegularExpressions;

namespace Xi.EasyColab.Desktop.Security;

public enum AppThemeMode
{
    ObsidianLuxe,
    PeachSouffle
}

public static class ServerOriginValidator
{
    public const string DefaultServerUrl = "http://100.126.201.48:8765";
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
            error = "请输入控制端服务地址";
            return false;
        }
        if (!Uri.TryCreate(trimmed, UriKind.Absolute, out var parsed))
        {
            error = "服务地址格式无效";
            return false;
        }
        bool validHttp = parsed.Scheme == "http" && (parsed.Host is "127.0.0.1" or "100.126.201.48");
        bool validHttps = parsed.Scheme == "https" && !string.IsNullOrWhiteSpace(parsed.Host);
        if (parsed.UserInfo.Length != 0 || parsed.AbsolutePath != "/" ||
            parsed.Query.Length != 0 || parsed.Fragment.Length != 0 ||
            !(validHttps || validHttp))
        {
            error = "仅允许 HTTPS 域名、默认 Tailscale 地址 (100.126.201.48) 或本机回环 (127.0.0.1)";
            return false;
        }
        origin = parsed;
        return true;
    }
}

/// <summary>
/// Persists the EasyColab pairing token encrypted with Windows DPAPI (DataProtectionScope.CurrentUser).
/// Plaintext pairing tokens are never written to disk, URLs, or logs.
/// </summary>
public sealed class DpapiTokenStore
{
    private static readonly byte[] AppEntropy = Encoding.UTF8.GetBytes("Xi.EasyColab.ComfyUI.Desktop.DPAPI.v1");
    private readonly string _settingsPath;

    private sealed class PersistedConfig
    {
        public string ServerUrl { get; set; } = ServerOriginValidator.DefaultServerUrl;
        public string Theme { get; set; } = nameof(AppThemeMode.ObsidianLuxe);
        public string? ProtectedTokenBase64 { get; set; }
        public string? LogsClearedBefore { get; set; }
    }

    public DpapiTokenStore(string? baseDirectory = null)
    {
        var root = baseDirectory
            ?? Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "EasyColabComfy");
        Directory.CreateDirectory(root);
        _settingsPath = Path.Combine(root, "settings.json");
    }

    public string LoadServerUrl()
    {
        var cfg = ReadConfig();
        return string.IsNullOrWhiteSpace(cfg.ServerUrl)
            ? ServerOriginValidator.DefaultServerUrl
            : cfg.ServerUrl.Trim().TrimEnd('/');
    }

    public void SaveServerUrl(string url)
    {
        var cfg = ReadConfig();
        cfg.ServerUrl = url.Trim().TrimEnd('/');
        WriteConfig(cfg);
    }

    public AppThemeMode LoadThemeMode()
    {
        var cfg = ReadConfig();
        return Enum.TryParse<AppThemeMode>(cfg.Theme, ignoreCase: true, out var mode)
            ? mode
            : AppThemeMode.ObsidianLuxe;
    }

    public void SaveThemeMode(AppThemeMode mode)
    {
        var cfg = ReadConfig();
        cfg.Theme = mode.ToString();
        WriteConfig(cfg);
    }

    public string? LoadToken()
    {
        var cfg = ReadConfig();
        if (string.IsNullOrWhiteSpace(cfg.ProtectedTokenBase64))
            return null;
        try
        {
            var cipherBytes = Convert.FromBase64String(cfg.ProtectedTokenBase64);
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
            throw new ArgumentException("配对令牌须为 32–128 位字母、数字、下划线或短横线", nameof(token));

        var plainBytes = Encoding.UTF8.GetBytes(cleaned);
        var cipherBytes = ProtectedData.Protect(plainBytes, AppEntropy, DataProtectionScope.CurrentUser);
        var cfg = ReadConfig();
        cfg.ProtectedTokenBase64 = Convert.ToBase64String(cipherBytes);
        WriteConfig(cfg);
    }

    public void ClearToken()
    {
        var cfg = ReadConfig();
        cfg.ProtectedTokenBase64 = null;
        WriteConfig(cfg);
    }

    public string? LoadLogsClearedBefore() => ReadConfig().LogsClearedBefore;

    public void SaveLogsClearedBefore(string? cutoff)
    {
        var cfg = ReadConfig();
        cfg.LogsClearedBefore = string.IsNullOrWhiteSpace(cutoff) ? null : cutoff.Trim();
        WriteConfig(cfg);
    }

    private PersistedConfig ReadConfig()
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

    private void WriteConfig(PersistedConfig cfg)
    {
        var tmp = _settingsPath + ".tmp";
        var json = JsonSerializer.Serialize(cfg, new JsonSerializerOptions { WriteIndented = true });
        File.WriteAllText(tmp, json, Encoding.UTF8);
        File.Move(tmp, _settingsPath, overwrite: true);
    }
}
