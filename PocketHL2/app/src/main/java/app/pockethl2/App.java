package app.pockethl2;

import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import app.pockethl2.core.Engine;
import app.pockethl2.core.Protocol;
import app.pockethl2.core.Sim;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Owns the radio engine, so the phone screen and the car display always control the same thing. */
public final class App extends Application implements Engine.Host {
    public interface Watcher { void changed(); void message(String s); }

    public Engine engine;
    public Net net;
    public CarMonitor car;
    public final Handler main = new Handler(Looper.getMainLooper());
    public final java.util.concurrent.CopyOnWriteArrayList<Watcher> watchers = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private SharedPreferences prefs;
    private Sim sim;
    public volatile boolean searching;
    private int scans;
    /** Shown on the car display when the radio cannot be reached. */
    public volatile String problem;

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("radio", MODE_PRIVATE);
        net = new Net(this);
        engine = new Engine(this);
        Map<String, String> m = new HashMap<>();
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) if (e.getKey().startsWith("e.") && e.getValue() instanceof String) m.put(e.getKey().substring(2), (String) e.getValue());
        if (!m.isEmpty()) engine.load(m); else engine.apply();
        car = new CarMonitor(this);
        car.start();
    }

    public static App of(Context c) { return (App) c.getApplicationContext(); }

    public String ui() { return prefs.getString("ui", null); }
    public void ui(String s) { prefs.edit().putString("ui", s).apply(); }
    public boolean known() { return prefs.contains("mac"); }

    // ---- connecting --------------------------------------------------------

    public interface ScanDone { void done(List<Protocol.Found> list, String note); }

    public void scan(ScanDone cb) {
        final int id = ++scans;
        searching = true;
        worker.execute(() -> {
            List<Protocol.Found> l = net.discover();
            String note = l.isEmpty() ? net.explain() : null;
            main.post(() -> { if (id == scans) searching = false; cb.done(l, note); });
        });
    }

    public void connect(Protocol.Found f) {
        prefs.edit().putString("mac", f.mac).apply();
        open(f.ip, f.hl2() ? "Hermes Lite 2" : "openHPSDR radio");
    }

    public void open(String ip, String name) {
        worker.execute(() -> {
            try {
                InetAddress a = InetAddress.getByName(ip);
                DatagramSocket s = net.socketFor(a);
                stopSim();
                engine.connect(s, a, name);
                problem = null;
                main.post(this::startService);
            } catch (Exception e) { message("Could not open " + ip); }
        });
    }

    public void demo() {
        worker.execute(() -> {
            try {
                engine.disconnect(); stopSim();
                Sim s = new Sim(); s.signals = Sim.demoBand(); s.fwd = 2850; s.rev = 210; s.start(Protocol.PORT); sim = s;
                engine.connect(new DatagramSocket(), InetAddress.getByName("127.0.0.1"), "Demo, no radio");
                problem = null;
                main.post(this::startService);
            } catch (Exception e) { message("The demo could not start"); }
        });
    }

    /** Finds the radio used last time, or the only one on the network, without any questions. */
    public void autoConnect() {
        if (engine.running() || searching) return;
        problem = null;
        scan((l, note) -> {
            String mac = prefs.getString("mac", "");
            Protocol.Found pick = null;
            for (Protocol.Found f : l) if (!f.busy && f.hl2() && (pick == null || f.mac.equals(mac))) pick = f;
            if (pick != null) connect(pick);
            else { problem = l.isEmpty() ? "Hermes Lite not found" : "The radio is in use by another program"; changed(); }
        });
    }

    public void disconnect() {
        worker.execute(() -> { engine.disconnect(); stopSim(); main.post(() -> stopService(new Intent(this, RadioService.class))); });
    }

    private void stopSim() { if (sim != null) { sim.stop(); sim = null; } }

    private void startService() {
        try { startForegroundService(new Intent(this, RadioService.class).setAction(RadioService.RUN)); }
        catch (RuntimeException e) { message("Open the app once so it can keep running in the background"); }
    }

    // ---- Engine.Host ---------------------------------------------------------

    @Override public Engine.AudioOut openAudioOut() { return new Audio.Out(); }
    @Override public Engine.AudioIn openAudioIn() { return Audio.In.open(this); }
    @Override public void changed() { main.post(() -> { for (Watcher w : watchers) w.changed(); }); }
    @Override public void message(String s) { main.post(() -> { for (Watcher w : watchers) w.message(s); }); }
    @Override public void save(Map<String, String> m) {
        SharedPreferences.Editor e = prefs.edit();
        for (Map.Entry<String, String> x : m.entrySet()) e.putString("e." + x.getKey(), x.getValue());
        e.apply();
    }
}
