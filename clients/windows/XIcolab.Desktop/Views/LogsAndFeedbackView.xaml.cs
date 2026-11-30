using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using Xi.XIcolab.Desktop.Models;
using Xi.XIcolab.Desktop.ViewModels;

namespace Xi.XIcolab.Desktop.Views;

public partial class LogsAndFeedbackView : UserControl
{
    public LogsAndFeedbackView() => InitializeComponent();

    private MainViewModel? Vm => DataContext as MainViewModel;

    private async void EventsLimit_SelectionChanged(object sender, SelectionChangedEventArgs e)
    {
        if (Vm is null) return;
        if (sender is ComboBox { SelectedItem: ComboBoxItem { Tag: string raw } } && int.TryParse(raw, out var lim))
        {
            Vm.EventsLimit = lim;
            await Vm.RefreshEventsAsync();
        }
    }

    private async void RefreshEvents_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.RefreshEventsAsync();
    }

    private void ClearLogsLocal_Click(object sender, RoutedEventArgs e) => Vm?.ClearLogsLocal();
    private void RestoreLogsLocal_Click(object sender, RoutedEventArgs e) => Vm?.RestoreClearedLogsLocal();

    private void EventItem_Click(object sender, MouseButtonEventArgs e)
    {
        if (sender is FrameworkElement { Tag: ControlEventModel ev })
        {
            RawLogTitle.Text = $"{ev.Title} ({ev.Event})";
            RawLogSubtitle.Text = $"{ev.TimeShort} · {Vm?.L.RawLogHeader ?? "Raw Log"}";
            RawLogTextBox.Text = string.IsNullOrWhiteSpace(ev.RawJson) ? ev.ToString() : ev.RawJson;
            RawLogOverlay.Visibility = Visibility.Visible;
        }
    }

    private void CopyRawLog_Click(object sender, RoutedEventArgs e)
    {
        if (!string.IsNullOrEmpty(RawLogTextBox.Text))
        {
            try
            {
                Clipboard.SetText(RawLogTextBox.Text);
                Vm?.ShowToast(Vm.L.Pick("已复制原始日志", "Log copied to clipboard."));
            }
            catch
            {
                Vm?.ShowToast(Vm.L.Pick("剪贴板暂时被占用，请重试", "Clipboard is temporarily busy. Please try again."), true);
            }
        }
    }

    private void CloseRawLog_Click(object sender, RoutedEventArgs e)
    {
        RawLogOverlay.Visibility = Visibility.Collapsed;
    }

    private async void SubmitFeedback_Click(object sender, RoutedEventArgs e)
    {
        if (Vm is not null) await Vm.SubmitFeedbackAsync();
    }
}
