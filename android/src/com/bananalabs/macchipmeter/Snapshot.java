package com.bananalabs.macchipmeter;

import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** One reading from the agent. Values the Mac does not report are NaN or null. */
final class Snapshot {
    static final class Cluster {
        int level;
        String name;
        int[] cores;
    }

    static final class App {
        String name;
        double cores;
    }

    final String chip;
    final int gpuCores;
    final double memoryTotal;
    /** Clusters of each die, fastest cores first. */
    final List<List<Cluster>> dies = new ArrayList<>();

    final double cpu;
    final double gpu;
    final double memoryUsed;
    final String memoryPressure;
    final double temperature;
    final double fanRpm;
    final double gpuWatts;
    final double[] cores;
    final List<App> apps = new ArrayList<>();
    final double[] cpuHistory;
    final double[] gpuHistory;

    final String gpuSize;
    final boolean showHistory;
    final boolean showApps;
    final boolean showTemperature;
    final boolean showFans;
    final boolean showPressure;

    Snapshot(JSONObject json) throws JSONException {
        JSONObject machine = json.getJSONObject("machine");
        chip = machine.getString("chip");
        gpuCores = machine.getInt("gpuCores");
        memoryTotal = machine.getDouble("memoryTotal");
        JSONArray clusters = machine.getJSONArray("clusters");
        for (int i = 0; i < clusters.length(); i++) {
            JSONObject source = clusters.getJSONObject(i);
            Cluster cluster = new Cluster();
            cluster.level = source.getInt("level");
            cluster.name = source.getString("name");
            JSONArray ids = source.getJSONArray("cores");
            cluster.cores = new int[ids.length()];
            for (int k = 0; k < ids.length(); k++) cluster.cores[k] = ids.getInt(k);
            int die = source.getInt("die");
            while (dies.size() <= die) dies.add(new ArrayList<>());
            dies.get(die).add(cluster);
        }

        JSONObject latest = json.getJSONObject("latest");
        cpu = latest.getJSONObject("cpu").optDouble("load");
        cores = numbers(latest.getJSONObject("cpu").getJSONArray("cores"));
        gpu = latest.getJSONObject("gpu").optDouble("load");
        memoryUsed = latest.getJSONObject("memory").optDouble("used");
        memoryPressure = latest.getJSONObject("memory").optString("pressure");
        JSONObject sensors = latest.getJSONObject("sensors");
        temperature = sensors.optDouble("temperature");
        fanRpm = sensors.optDouble("fanRpm");
        gpuWatts = sensors.optDouble("gpuWatts");
        JSONArray list = latest.getJSONArray("apps");
        for (int i = 0; i < list.length(); i++) {
            App app = new App();
            app.name = list.getJSONObject(i).getString("name");
            app.cores = list.getJSONObject(i).getDouble("cores");
            apps.add(app);
        }
        cpuHistory = numbers(json.getJSONObject("history").getJSONArray("cpu"));
        gpuHistory = numbers(json.getJSONObject("history").getJSONArray("gpu"));

        JSONObject display = json.getJSONObject("display");
        gpuSize = display.getString("gpu");
        showHistory = display.getBoolean("cpuHistory");
        showApps = display.getBoolean("apps");
        showTemperature = display.getBoolean("temperature");
        showFans = display.getBoolean("fans");
        showPressure = display.getBoolean("memoryPressure");
    }

    boolean showGpu() {
        return !gpuSize.equals("hidden") && gpuCores > 0;
    }

    private static double[] numbers(JSONArray source) {
        double[] result = new double[source.length()];
        for (int i = 0; i < result.length; i++) result[i] = source.optDouble(i, 0);
        return result;
    }
}
