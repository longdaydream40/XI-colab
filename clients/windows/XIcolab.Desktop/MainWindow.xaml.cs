using System.ComponentModel;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Xi.XIcolab.Desktop.Localization;
using Xi.XIcolab.Desktop.ViewModels;

namespace Xi.XIcolab.Desktop;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm = new();
    private WindowStyle _savedStyle = WindowStyle.SingleBorderWindow;
    private WindowState _savedState = WindowState.Normal;
    private ResizeMode _savedResize = ResizeMode.CanResize;
    private bool _isWindowFullscreen;

    public MainWindow()
    {
        InitializeComponent();
        DataContext = _vm;
        _vm.PropertyChanged += (_, args) =>
        {
            if (args.PropertyName == nameof(MainViewModel.ShouldHideChrome))
            {
                UpdateSidebarWidth();
                ApplyWindowFullscreen(_vm.ShouldHideChrome);
            }
        };
        SourceInitialized += (_, _) => _vm.AttachWindow(this);
        Loaded += (_, _) => _vm.StartAutoConnect();
        Closed += (_, _) => _vm.Dispose();
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        if (_vm.HasAnyActiveSession)
        {
            var prompt = _vm.IsLocalDirectMode
                ? Loc.Current.Pick(
                    "当前仍有运行中的云端实例。关闭本机窗口将尝试自动停止并释放本机托管的实例，是否确认退出？",
                    "There are active cloud instances. Closing will attempt to stop and release locally managed instances. Exit anyway?")
                : Loc.Current.Pick(
                    "当前仍有运行中的云端实例（远程控制端将继续托管）。是否确认关闭窗口？",
                    "There are active cloud instances (the remote controller will continue managing them). Close window anyway?");
            var answer = MessageBox.Show(
                this,
                prompt,
                "XIcolab",
                MessageBoxButton.YesNo,
                MessageBoxImage.Warning,
                MessageBoxResult.No);
            if (answer != MessageBoxResult.Yes)
            {
                e.Cancel = true;
                return;
            }
        }
        base.OnClosing(e);
    }

    private void Window_SizeChanged(object sender, SizeChangedEventArgs e) => UpdateSidebarWidth();

    private void Window_PreviewKeyDown(object sender, KeyEventArgs e)
    {
        if (e.Key == Key.F11 && _vm.ActiveSection == NavSection.Workbench && _vm.IsWorkbenchReady)
        {
            _vm.WorkbenchFullscreen = !_vm.WorkbenchFullscreen;
            e.Handled = true;
        }
        else if (e.Key == Key.Escape && _vm.WorkbenchFullscreen)
        {
            _vm.WorkbenchFullscreen = false;
            e.Handled = true;
        }
    }

    private void ApplyWindowFullscreen(bool enable)
    {
        if (enable == _isWindowFullscreen) return;
        _isWindowFullscreen = enable;
        if (enable)
        {
            _savedStyle = WindowStyle;
            _savedState = WindowState;
            _savedResize = ResizeMode;
            WindowStyle = WindowStyle.None;
            ResizeMode = ResizeMode.NoResize;
            WindowState = WindowState.Maximized;
        }
        else
        {
            WindowStyle = _savedStyle;
            ResizeMode = _savedResize;
            WindowState = _savedState;
        }
    }

    private void UpdateSidebarWidth()
    {
        if (_vm.ShouldHideChrome)
        {
            SidebarColumn.Width = new GridLength(0);
            return;
        }
        bool compact = ActualWidth > 0 && ActualWidth < 1100;
        SidebarColumn.Width = new GridLength(compact ? 210 : 264);
    }

    private async void TopRefresh_Click(object sender, RoutedEventArgs e)
    {
        await _vm.RefreshStateAsync(silent: false);
    }

    private void QuickNewInstance_Click(object sender, RoutedEventArgs e)
    {
        _vm.ActiveSection = NavSection.Dashboard;
    }

    private void SessionChip_Click(object sender, MouseButtonEventArgs e)
    {
        if (sender is FrameworkElement { Tag: string sid })
            _vm.SelectSession(sid);
    }

    private async void DismissChip_Click(object sender, RoutedEventArgs e)
    {
        e.Handled = true;
        if (sender is Button { Tag: string sid })
            await _vm.DismissSessionAsync(sid);
    }
}
