using System.Windows;
using System.Windows.Controls;
using Microsoft.Web.WebView2.Core;
using Xi.EasyColab.Desktop.Models;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class WorkbenchView : UserControl
{
    private WorkbenchCredentials? _activeCredentials;
    private Task? _webViewInitialization;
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
            if (!ReferenceEquals(creds, _activeCredentials)) return;
            if (creds is null)
            {
                _lastNavigatedUri = null;
                ComfyWebView.Visibility = Visibility.Collapsed;
                CanvasNoticeText.Text = "正在连接 ComfyUI 画布…";
                CanvasNotice.Visibility = Visibility.Visible;
                ComfyWebView.CoreWebView2?.Navigate("about:blank");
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
            await (_webViewInitialization ??= InitializeWebViewAsync());
            var credentials = _activeCredentials;
            if (credentials is null || _lastNavigatedUri == credentials.Url) return;
            _lastNavigatedUri = credentials.Url;
            ComfyWebView.Visibility = Visibility.Visible;
            ComfyWebView.CoreWebView2.Navigate(credentials.Url.ToString());
        }
        catch (Exception ex)
        {
            _webViewInitialization = null;
            ShowCanvasError($"无法加载内嵌画布。请确认已安装 Microsoft Edge WebView2 运行库，或用系统浏览器打开。\n{ex.Message}");
        }
    }

    private async Task InitializeWebViewAsync()
    {
        var localData = System.IO.Path.Combine(
            Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "EasyColabComfy", "WebView2");
        var environment = await CoreWebView2Environment.CreateAsync(userDataFolder: localData);
        await ComfyWebView.EnsureCoreWebView2Async(environment);
        ComfyWebView.CoreWebView2.BasicAuthenticationRequested += OnBasicAuthenticationRequested;
        ComfyWebView.CoreWebView2.NavigationCompleted += (_, e) =>
        {
            if (_activeCredentials is null || !IsLoaded) return;
            if (!e.IsSuccess || e.HttpStatusCode >= 400)
            {
                if (e.WebErrorStatus != CoreWebView2WebErrorStatus.OperationCanceled)
                    ShowCanvasError($"ComfyUI 画布未打开。请刷新画布或改用系统浏览器。状态：{e.HttpStatusCode} / {e.WebErrorStatus}");
                return;
            }
            CanvasNotice.Visibility = Visibility.Collapsed;
            ComfyWebView.Visibility = Visibility.Visible;
        };
    }

    private void ShowCanvasError(string message)
    {
        ComfyWebView.Visibility = Visibility.Collapsed;
        CanvasNoticeText.Text = message;
        CanvasNotice.Visibility = Visibility.Visible;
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
        if (_activeCredentials is null && Vm is not null)
            await Vm.LoadWorkbenchAsync();
        _lastNavigatedUri = null;
        await EnsureWebViewAndNavigateAsync();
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
