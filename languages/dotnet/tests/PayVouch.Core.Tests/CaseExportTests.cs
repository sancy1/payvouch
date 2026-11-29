using PayVouch.Core.Cases;
using Xunit;

namespace PayVouch.Core.Tests;

/// <summary>T-P4.5-S1-U/I/S: cases, disputes and regulatory export.</summary>
public class CaseExportTests
{
    [Fact]
    public void Deadline_calculation()
    {
        var now = DateTimeOffset.UtcNow;
        var deadline = TimeSpan.FromDays(30);
        var record = CaseExport.OpenCase("op-1", "DISPUTE", deadline, now);
        Assert.Equal(now + deadline, record.Deadline);
        Assert.Equal("OPEN", record.Status);
    }

    [Fact]
    public void Export()
    {
        var now = DateTimeOffset.UtcNow;
        var record = CaseExport.OpenCase("op-1", "DISPUTE", TimeSpan.FromDays(30), now);
        var timeline = new List<TimelineEntry>
        {
            new(now.AddMinutes(-10), "intent", "payment created"),
            new(now.AddMinutes(-5), "webhook", "provider confirmed"),
        };
        var json = CaseExport.ExportJson(record, timeline);
        Assert.Contains("case_", json);
        Assert.Contains("DISPUTE", json);

        var csv = CaseExport.ExportCsv(record, timeline);
        Assert.Contains("CaseId", csv);
        Assert.Contains("At,Event,Detail", csv);
    }

    [Fact]
    public void Open_and_export_a_case_smoke()
    {
        var now = DateTimeOffset.UtcNow;
        var record = CaseExport.OpenCase("op-1", "SCAM_REPORT", TimeSpan.FromDays(7), now);
        var timeline = new List<TimelineEntry> { new(now, "opened", "case opened") };
        var json = CaseExport.ExportJson(record, timeline);
        Assert.Contains("SCAM_REPORT", json);
    }
}
