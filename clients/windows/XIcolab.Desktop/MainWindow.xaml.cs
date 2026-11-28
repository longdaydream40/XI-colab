using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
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
        SidebarColumn.Width = new GridLength(compact ? 196 : 256);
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
