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

    /** Sizes are in GB and speeds in MB per second, both decimal like in Finder. */
    static final class Disk {
        String name;
        double free;
        double total;
        /** Speeds in the last seconds, oldest first. */
        double[] reads;
        double[] writes;

        double usedFraction() {
            return total > 0 ? 1 - free / total : 0;
        }

        double readSpeed() {
            return reads.length == 0 ? 0 : reads[reads.length - 1];
        }

        double writeSpeed() {
            return writes.length == 0 ? 0 : writes[writes.length - 1];
        }
    }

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
    /** Network speeds in MB/s, not a number while unknown. */
    final double download;
    final double upload;
    final double systemWatts;
    final double gpuWatts;
    /** From 0 to 1, or not a number when the phone keeps its own brightness. */
    final double brightness;
    final double[] cores;
    final List<App> apps = new ArrayList<>();
    final List<Disk> disks = new ArrayList<>();
    final double[] cpuHistory;
    final double[] gpuHistory;

    final String gpuSize;
    final String diskStyle;
    final boolean showHistory;
    final boolean showApps;
    final boolean showTemperature;
    final boolean showFans;
    final boolean showPower;
    final boolean showNetwork;
    final boolean showPressure;
    final boolean soundOn;

    Snapshot(JSONObject json) throws JSONException {
        JSONObject machine = json.getJSONObject("machine");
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
        JSONObject network = latest.optJSONObject("network");
        download = network == null ? Double.NaN : network.getDouble("down");
        upload = network == null ? Double.NaN : network.getDouble("up");
        JSONObject sensors = latest.getJSONObject("sensors");
        temperature = sensors.optDouble("temperature");
        fanRpm = sensors.optDouble("fanRpm");
        systemWatts = sensors.optDouble("systemWatts");
        gpuWatts = sensors.optDouble("gpuWatts");
        boolean followsDisplay = json.getJSONObject("display").optString("brightness", "display").equals("display");
        brightness = followsDisplay ? sensors.optDouble("displayBrightness") : Double.NaN;
        JSONArray list = latest.getJSONArray("apps");
        for (int i = 0; i < list.length(); i++) {
            App app = new App();
            app.name = list.getJSONObject(i).getString("name");
            app.cores = list.getJSONObject(i).getDouble("cores");
            apps.add(app);
        }
        JSONArray drives = latest.optJSONArray("disks");
        for (int i = 0; drives != null && i < drives.length(); i++) {
            JSONObject source = drives.getJSONObject(i);
            Disk disk = new Disk();
            disk.name = source.getString("name");
            disk.free = source.getDouble("free");
            disk.total = source.getDouble("total");
            disk.reads = numbers(source.getJSONArray("read"));
            disk.writes = numbers(source.getJSONArray("write"));
            disks.add(disk);
        }
        cpuHistory = numbers(json.getJSONObject("history").getJSONArray("cpu"));
        gpuHistory = numbers(json.getJSONObject("history").getJSONArray("gpu"));

        JSONObject display = json.getJSONObject("display");
        gpuSize = display.getString("gpu");
        diskStyle = display.optString("disks", "hidden");
        showHistory = display.getBoolean("cpuHistory");
        showApps = display.getBoolean("apps");
        showTemperature = display.getBoolean("temperature");
        showFans = display.getBoolean("fans");
        showNetwork = display.optBoolean("network", true);
        showPower = display.optBoolean("power", true);
        showPressure = display.getBoolean("memoryPressure");
        soundOn = display.optBoolean("sound", true);
    }

    boolean showGpu() {
        return !gpuSize.equals("hidden") && gpuCores > 0;
    }

    boolean showGpuHistory() {
        return showGpu() && !gpuSize.equals("number");
    }

    /** Style is "list", "dots" or "activity". */
    boolean showDisksAs(String style) {
        return diskStyle.equals(style) && !disks.isEmpty();
    }

    private static double[] numbers(JSONArray source) {
        double[] result = new double[source.length()];
        for (int i = 0; i < result.length; i++) result[i] = source.optDouble(i, 0);
        return result;
    }
}
