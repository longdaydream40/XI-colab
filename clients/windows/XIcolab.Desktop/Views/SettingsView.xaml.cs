using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Controls;
using Microsoft.Win32;
using Xi.XIcolab.Desktop.ViewModels;

namespace Xi.XIcolab.Desktop.Views;

public partial class SettingsView : UserControl
{
    public SettingsView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void SaveConnection_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var token = PairingTokenBox.Password;
        PairingTokenBox.Clear();
        await Vm.SaveConnectionAndConnectAsync(string.IsNullOrWhiteSpace(token) ? null : token);
    }

    private async void PingServer_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.PingAsync();
    }

    private void ClearToken_Click(object sender, RoutedEventArgs e) => Vm?.ClearSavedToken();

    private void CopyLocalAgentEnv_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var block = Vm.GetLocalAgentEnvBlock();
        if (string.IsNullOrEmpty(block))
        {
            Vm.ShowToast(Vm.L.Pick("本机引擎尚未启动", "Local engine is not running yet."), true);
            return;
        }
        try
        {
            Clipboard.SetText(block);
            Vm.ShowToast(Vm.L.Pick("已复制本机 Agent 地址与令牌到剪贴板", "Copied local Agent endpoint & token to clipboard."));
        }
        catch
        {
            Vm.ShowToast(Vm.L.Pick("剪贴板暂时被占用，请重试", "Clipboard is temporarily busy. Please try again."), true);
        }
    }

    private void ImportDriveOAuthFile_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var dlg = new OpenFileDialog
        {
            Title = Vm.L.Pick("选择 Google Drive OAuth JSON 文件", "Select Google Drive OAuth JSON"),
            Filter = "JSON Files (*.json)|*.json|All Files (*.*)|*.*"
        };
        if (dlg.ShowDialog() != true) return;
        try
        {
            var raw = File.ReadAllText(dlg.FileName, Encoding.UTF8);
            Vm.ImportDriveOAuthJson(raw);
        }
        catch (Exception ex)
        {
            Vm.ShowToast(ex.Message, true);
        }
    }

    private void SaveDriveOAuthJson_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var raw = Vm.LocalOAuthJsonInput;
        if (string.IsNullOrWhiteSpace(raw))
        {
            Vm.ShowToast(Vm.L.Pick("请先粘贴 JSON 内容", "Paste OAuth JSON first."), true);
            return;
        }
        Vm.ImportDriveOAuthJson(raw);
    }

    private void SaveDriveOAuthManual_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var cid = Vm.LocalOAuthClientIdInput;
        var secret = LocalDriveSecretBox.Password;
        LocalDriveSecretBox.Clear();
        Vm.SaveDriveOAuthManual(cid, secret);
    }

    private void ClearDriveOAuth_Click(object sender, RoutedEventArgs e) => Vm?.ClearDriveOAuth();

    private async void BeginGoogleLogin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.BeginGoogleLoginAsync();
    }

    private void OpenLoginBrowser_Click(object sender, RoutedEventArgs e) => Vm?.OpenCurrentLoginBrowserUrl();

    private async void PollLogin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.PollLoginProgressOnceAsync();
    }

    private async void SubmitDriveCallback_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SubmitDriveCallbackAsync();
    }

    private async void CompleteLogin_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.CompleteGoogleLoginAsync();
    }

    private void CancelLogin_Click(object sender, RoutedEventArgs e) => Vm?.CancelGoogleLogin();

    private async void SaveCivitai_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var val = CivitaiKeyBox.Password.Trim();
        CivitaiKeyBox.Clear();
        if (val.Length > 0) await Vm.SaveSecretsAsync(val, false, null, false);
    }

    private async void ClearCivitai_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SaveSecretsAsync(null, true, null, false);
    }

    private async void SaveHf_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var val = HfTokenBox.Password.Trim();
        HfTokenBox.Clear();
        if (val.Length > 0) await Vm.SaveSecretsAsync(null, false, val, false);
    }

    private async void ClearHf_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SaveSecretsAsync(null, false, null, true);
    }
}
