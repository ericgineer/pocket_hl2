import app.pockethl2.core.*; import java.lang.management.*; import java.net.*; import java.util.*;
/** Demo mode played into a speaker that pulls sound in bursts, as Android Auto does. Args: burst ms, sink buffer ms, reserve ms (0 = default). */
public class AudioTest {
    static class Burst extends CoreTest.H { final int burst, cap; volatile long silent, total; Burst(int b, int c) { burst = b * 48; cap = c * 48; }
        public Engine.AudioOut openAudioOut() { return new Engine.AudioOut() { double level; long t0 = System.nanoTime(), taken; int quiet;
            public void write(double[] m, int n) { for (;;) { long due = (System.nanoTime() - t0) * 48 / 1000000 / burst * burst; if (due > taken) { level = Math.max(0, level - (due - taken)); taken = due; } if (level + n <= cap) break; try { Thread.sleep(1); } catch (InterruptedException e) { return; } } level += n;
                for (int i = 0; i < n; i++) { total++; if (m[i] == 0) { if (++quiet == 48) silent += 48; else if (quiet > 48) silent++; } else quiet = 0; } } public void close() { } }; } }
    public static void main(String[] a) throws Exception {
        Sim sim = new Sim(); sim.signals = Sim.demoBand(); sim.start(1024); Burst h = new Burst(Integer.parseInt(a[0]), Integer.parseInt(a[1])); Engine e = new Engine(h); Map<String, String> m = new HashMap<>(); m.put("a", "14250000"); m.put("mode", "USB"); m.put("agc", "3"); e.load(m);
        int res = Integer.parseInt(a[2]); if (res > 0) Engine.class.getMethod("setAudioReserve", int.class).invoke(e, res);
        e.connect(new DatagramSocket(), InetAddress.getByName("127.0.0.1"), "x"); Thread.sleep(6000); long s0 = h.silent, t0 = h.total; ThreadMXBean mx = ManagementFactory.getThreadMXBean(); Map<Long, Long> c0 = new HashMap<>(); for (long id : mx.getAllThreadIds()) c0.put(id, mx.getThreadCpuTime(id)); long w = System.nanoTime(); Thread.sleep(12000); double el = System.nanoTime() - w;
        StringBuilder sb = new StringBuilder(); for (long id : mx.getAllThreadIds()) { ThreadInfo t = mx.getThreadInfo(id); if (t != null && (t.getThreadName().startsWith("hl2") || t.getThreadName().startsWith("sim"))) sb.append(String.format(" %s %.0f%%", t.getThreadName(), (mx.getThreadCpuTime(id) - c0.getOrDefault(id, 0L)) / el * 100)); }
        System.out.printf("burst %s ms: dropouts %.1f %% of the time (%d ms in 12 s) | core use:%s%n", a[0], 100.0 * (h.silent - s0) / (h.total - t0), (h.silent - s0) / 48, sb); System.exit(0); } }
