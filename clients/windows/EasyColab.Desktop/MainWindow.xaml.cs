using System.Windows;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop;

public partial class MainWindow : Window
{
    private readonly MainViewModel _vm = new();

    public MainWindow()
    {
        InitializeComponent();
        DataContext = _vm;
        _vm.PropertyChanged += (_, args) =>
        {
            if (args.PropertyName == nameof(MainViewModel.ShouldHideChrome))
                UpdateSidebarWidth();
        };
        SourceInitialized += (_, _) => _vm.AttachWindow(this);
        Loaded += (_, _) => _vm.StartAutoConnect();
        Closed += (_, _) => _vm.Dispose();
    }

    private void Window_SizeChanged(object sender, SizeChangedEventArgs e) => UpdateSidebarWidth();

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
}
