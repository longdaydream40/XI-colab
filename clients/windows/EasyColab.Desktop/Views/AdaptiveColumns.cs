using System.Windows;
using System.Windows.Controls;

namespace Xi.EasyColab.Desktop.Views;

/// <summary>Measures two cards side by side on wide pages, or stacks them in reading order.</summary>
public sealed class AdaptiveColumns : Panel
{
    private const double Gap = 18;
    public static readonly DependencyProperty LeftShareProperty = DependencyProperty.Register(
        nameof(LeftShare), typeof(double), typeof(AdaptiveColumns),
        new FrameworkPropertyMetadata(0.55, FrameworkPropertyMetadataOptions.AffectsMeasure));

    public double LeftShare
    {
        get => (double)GetValue(LeftShareProperty);
        set => SetValue(LeftShareProperty, value);
    }

    private bool IsWide(double width) => width >= 930 && InternalChildren.Count == 2;

    protected override Size MeasureOverride(Size available)
    {
        double width = double.IsPositiveInfinity(available.Width) ? 1480 : available.Width;
        bool wide = IsWide(width);
        double height = 0;
        for (int i = 0; i < InternalChildren.Count; i++)
        {
            var child = InternalChildren[i];
            child.Measure(new Size(wide ? (width - Gap) * (i == 0 ? LeftShare : 1 - LeftShare) : width,
                double.PositiveInfinity));
            height = wide ? Math.Max(height, child.DesiredSize.Height) : height + child.DesiredSize.Height + (i > 0 ? Gap : 0);
        }
        return new Size(width, height);
    }

    protected override Size ArrangeOverride(Size finalSize)
    {
        bool wide = IsWide(finalSize.Width);
        double leftWidth = (finalSize.Width - Gap) * LeftShare;
        double y = 0;
        for (int i = 0; i < InternalChildren.Count; i++)
        {
            var child = InternalChildren[i];
            double width = wide ? (i == 0 ? leftWidth : finalSize.Width - Gap - leftWidth) : finalSize.Width;
            child.Arrange(new Rect(wide && i == 1 ? leftWidth + Gap : 0, y, width, child.DesiredSize.Height));
            if (!wide) y += child.DesiredSize.Height + Gap;
        }
        return finalSize;
    }
}
