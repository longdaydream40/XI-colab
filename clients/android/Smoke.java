import java.net.URI;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONObject;
import xi.easycolab.EasyColabClient;

final class Smoke {
    public static void main(String[] args) throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            EasyColabClient client = new EasyColabClient(URI.create(args[0]),
                    "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", executor);
            long latency = client.latencyMillis().get();
            JSONObject state = client.state().get();
            if (!state.getJSONObject("google").getString("drive").endsWith(".test")) throw new AssertionError("account");
            if (client.capabilities().get().getJSONArray("gpu_choices").length() != 5) throw new AssertionError("GPUs");
            if (client.events(20).get().getJSONArray("items").length() < 1) throw new AssertionError("events");
            if (!client.workbench().get().url.getHost().equals("fixture-run.trycloudflare.com")) throw new AssertionError("workbench");
            if (!client.feedback(new JSONObject().put("text", "android fixture")).get().getString("state").equals("queued_for_drive")) {
                throw new AssertionError("feedback");
            }
            System.out.println("Android Java client: state, workbench, feedback and ping passed, RTT=" + latency + " ms");
        } finally {
            executor.shutdownNow();
        }
    }
}
