using System.IO;
using System.Text;
using System.Windows;
using System.Windows.Threading;
using Xi.XIcolab.Desktop.Localization;

namespace Xi.XIcolab.Desktop;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        DispatcherUnhandledException += OnDispatcherUnhandledException;
        AppDomain.CurrentDomain.UnhandledException += OnDomainUnhandledException;
        TaskScheduler.UnobservedTaskException += OnUnobservedTaskException;
        base.OnStartup(e);
    }

    private static void OnDispatcherUnhandledException(object sender, DispatcherUnhandledExceptionEventArgs e)
    {
        var logPath = WriteCrashLog("UI", e.Exception);
        MessageBox.Show(
            Loc.Current.Pick(
                $"XIcolab 遇到了一点意外，已将详细信息保存到：\n{logPath}\n\n请重试或发送日志以便排查。",
                $"XIcolab encountered an unexpected error. Details were saved to:\n{logPath}\n\nPlease retry or share this log for support."),
            "XIcolab",
            MessageBoxButton.OK,
            MessageBoxImage.Information);
        e.Handled = true;
    }

    private static void OnDomainUnhandledException(object sender, UnhandledExceptionEventArgs e)
    {
        if (e.ExceptionObject is Exception ex)
        {
            var logPath = WriteCrashLog("Domain", ex);
            if (e.IsTerminating)
            {
                try
                {
                    MessageBox.Show(
                        Loc.Current.Pick(
                            $"XIcolab 启动遇到问题，日志已保存到：\n{logPath}",
                            $"XIcolab failed to start. Details were saved to:\n{logPath}"),
                        "XIcolab",
                        MessageBoxButton.OK,
                        MessageBoxImage.Information);
                }
                catch { /* ignore */ }
            }
        }
    }

    private static void OnUnobservedTaskException(object? sender, UnobservedTaskExceptionEventArgs e)
    {
        WriteCrashLog("Task", e.Exception);
        e.SetObserved();
    }

    private static string WriteCrashLog(string source, Exception ex)
    {
        try
        {
            var dir = Path.Combine(
                Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "XIcolab");
            Directory.CreateDirectory(dir);
            var path = Path.Combine(dir, "crash.log");
            var entry = $"[{DateTimeOffset.Now:O}] ({source}) {ex}\n\n";
            File.AppendAllText(path, entry, Encoding.UTF8);
            return path;
        }
        catch
        {
            return "%LOCALAPPDATA%\\XIcolab\\crash.log";
        }
    }
}
