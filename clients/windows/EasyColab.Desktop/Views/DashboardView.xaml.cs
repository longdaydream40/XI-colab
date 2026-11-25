using System.Windows;
using System.Windows.Controls;
using Xi.EasyColab.Desktop.ViewModels;

namespace Xi.EasyColab.Desktop.Views;

public partial class DashboardView : UserControl
{
    public DashboardView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private void GoSettings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Settings;
    }

    private void GoMappings_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.Mappings;
    }

    private void GoLogs_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) Vm.ActiveSection = NavSection.LogsAndFeedback;
    }

    private async void OpenWorkbench_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        await Vm.LoadWorkbenchAsync();
        Vm.ActiveSection = NavSection.Workbench;
    }

    private async void RefreshState_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshStateAsync(silent: false);
    }

    private async void RefreshUsage_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshUsageAsync();
    }

    private async void RunPreflight_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RunPreflightAsync();
    }

    private async void StartSession_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.StartSessionAsync();
    }

    private async void UpdateIdle_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.UpdateRunningIdleAsync();
    }

    private async void StopSession_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is null) return;
        var res = MessageBox.Show(
            Vm.Snapshot.Session.Busy
                ? "当前工作台队列或下载仍在运行。确认停机并尽量等待网盘写回后释放显卡？"
                : "确认停止 ComfyUI 实例并释放云端显卡以停止计费？",
            "确认停机释放",
            MessageBoxButton.YesNo,
            MessageBoxImage.Warning);
        if (res == MessageBoxResult.Yes)
            await Vm.StopSessionAsync();
    }
}
