using Xi.EasyColab;

using var client = new EasyColabClient(new string('a', 45), new Uri(args[0]));
var rtt = await client.LatencyMillisecondsAsync();
var caps = await client.CapabilitiesAsync();
if (caps.GetProperty("gpu_choices").GetArrayLength() != 5) throw new Exception("GPU choices");
await client.SaveMappingsAsync(new { folders = new { logs = new { folder_id = "logs-test-001" } } });
var check = await client.PreflightAsync();
if (!check.GetProperty("ok").GetBoolean()) throw new Exception("preflight");
var started = await client.StartAsync(new { gpu = "L4", preflight_id = check.GetProperty("id").GetString() });
if (started.GetProperty("phase").GetString() != "queued") throw new Exception("start");
for (int retry = 0; retry < 40; retry++)
{
    var session = (await client.StateAsync()).GetProperty("session");
    if (session.GetProperty("phase").GetString() == "running")
    {
        var workbench = await client.WorkbenchAsync();
        if (workbench.Url.Host != "fixture-run.trycloudflare.com" || workbench.Password.Length < 24)
            throw new Exception("workbench");
        Console.WriteLine($"Windows .NET client: mappings, preflight, start, state, workbench and ping passed, RTT={rtt:F1} ms");
        return;
    }
    await Task.Delay(400);
}
throw new Exception("fixture workbench did not start");
