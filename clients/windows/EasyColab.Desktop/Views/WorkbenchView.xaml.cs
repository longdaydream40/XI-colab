using System.Windows;
using System.Windows.Controls;
using Microsoft.Web.WebView2.Core;
using Xi.EasyColab.Desktop.Models;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class WorkbenchView : UserControl
{
    private WorkbenchCredentials? _activeCredentials;
    private bool _webViewInitialized;
    private Uri? _lastNavigatedUri;

    public WorkbenchView()
    {
        InitializeComponent();
        DataContextChanged += OnDataContextChanged;
        Loaded += async (_, _) => await EnsureWebViewAndNavigateAsync();
    }

    private MainViewModel? Vm => DataContext as MainViewModel;

    private void OnDataContextChanged(object sender, DependencyPropertyChangedEventArgs e)
    {
        if (e.OldValue is MainViewModel oldVm)
            oldVm.WorkbenchChanged -= OnWorkbenchChanged;
        if (e.NewValue is MainViewModel newVm)
        {
            newVm.WorkbenchChanged += OnWorkbenchChanged;
            _activeCredentials = newVm.Workbench;
        }
    }

    private void OnWorkbenchChanged(WorkbenchCredentials? creds)
    {
        _activeCredentials = creds;
        Dispatcher.InvokeAsync(async () =>
        {
            if (creds is null)
            {
                _lastNavigatedUri = null;
                if (_webViewInitialized && ComfyWebView.CoreWebView2 is not null)
                    ComfyWebView.CoreWebView2.Navigate("about:blank");
            }
            else
            {
                await EnsureWebViewAndNavigateAsync();
            }
        });
    }

    private async Task EnsureWebViewAndNavigateAsync()
    {
        if (_activeCredentials is null) return;
        try
        {
            if (!_webViewInitialized)
            {
                await ComfyWebView.EnsureCoreWebView2Async();
                // Security invariant from docs/backend/API.zh-CN.md:
                // - Populate HTTP Basic Auth ONLY if host == active workbench host AND realm == "EasyColab ComfyUI".
                // - Cancel any other authentication challenge.
                // - NEVER bypass TLS certificate validation errors.
                // - NEVER attach the control API Bearer token to ComfyUI traffic.
                ComfyWebView.CoreWebView2.BasicAuthenticationRequested += OnBasicAuthenticationRequested;
                _webViewInitialized = true;
            }
            if (_lastNavigatedUri != _activeCredentials.Url)
            {
                _lastNavigatedUri = _activeCredentials.Url;
                ComfyWebView.CoreWebView2.Navigate(_activeCredentials.Url.ToString());
            }
        }
        catch (Exception ex)
        {
            Vm?.ShowToast($"WebView2 初始化失败（可改用系统浏览器打开）：{ex.Message}", isError: true);
        }
    }

    private void OnBasicAuthenticationRequested(object? sender, CoreWebView2BasicAuthenticationRequestedEventArgs e)
    {
        var creds = _activeCredentials;
        if (creds is not null && WorkbenchAuthGuard.ShouldRespond(e.Uri, e.Challenge, creds.Url))
        {
            e.Response.UserName = creds.Username;
            e.Response.Password = creds.Password;
        }
        else
        {
            e.Cancel = true;
        }
    }

    private void GoDashboard_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Dashboard;
    }

    private async void RefreshState_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshStateAsync(silent: false);
    }

    private async void ReloadCanvas_Click(object sender, RoutedEventArgs e)
    {
        if (_webViewInitialized && ComfyWebView.CoreWebView2 is not null)
            ComfyWebView.CoreWebView2.Reload();
        else if (Vm is not null)
            await Vm.LoadWorkbenchAsync();
    }

    private void CopyPassword_Click(object sender, RoutedEventArgs e) => Vm?.CopyWorkbenchPassword();
    private void OpenExternal_Click(object sender, RoutedEventArgs e) => Vm?.OpenWorkbenchInExternalBrowser();
    private void ToggleMask_Click(object sender, RoutedEventArgs e) { if (Vm is not null) Vm.MaskWorkbenchUrl = !Vm.MaskWorkbenchUrl; }
    private void ToggleFullscreen_Click(object sender, RoutedEventArgs e) { if (Vm is not null) Vm.WorkbenchFullscreen = !Vm.WorkbenchFullscreen; }

    private async void StopSession_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.StopSessionAsync();
    }
}
