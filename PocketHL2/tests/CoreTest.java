import app.pockethl2.core.*;
import java.net.*;
import java.util.*;

public class CoreTest {
    static int pass, fail;
    static void ok(String n, boolean c, String d) { if (c) pass++; else fail++; System.out.printf("%s %-46s %s%n", c ? "PASS" : "FAIL", n, d); }
    static double tone(double[] x, int from, int n, double f, double fs) { double a = 0, b = 0, w = 0; for (int i = 0; i < n; i++) { double h = FastConv.blackmanHarris(i, n), p = 2 * Math.PI * f * i / fs; a += h * x[from + i] * Math.cos(p); b += h * x[from + i] * Math.sin(p); w += h; } return 2 * Math.hypot(a, b) / w; }
    static double ctone(double[] r, double[] q, int from, int n, double f, double fs) { double a = 0, b = 0, w = 0; for (int i = 0; i < n; i++) { double h = FastConv.blackmanHarris(i, n), p = -2 * Math.PI * f * i / fs, c = Math.cos(p), s = Math.sin(p); a += h * (r[from + i] * c - q[from + i] * s); b += h * (r[from + i] * s + q[from + i] * c); w += h; } return Math.hypot(a, b) / w; }
    static double db(double v) { return 20 * Math.log10(v + 1e-12); }
    interface Src { double[] at(double t); }
    static double[] rx(RxDsp d, Src s, int blocks) {
        double[] out = new double[blocks * 1024]; long k = 0;
        for (int b = 0; b < blocks; b++) { double[] r = new double[d.inBlock], q = new double[d.inBlock]; for (int i = 0; i < d.inBlock; i++, k++) { double[] z = s.at(k / (double) d.rate); r[i] = z[0]; q[i] = z[1]; } d.process(r, q); System.arraycopy(r, 0, out, b * 1024, 1024); }
        return out;
    }
    static Src car(double f, double a) { return t -> new double[]{a * Math.cos(2 * Math.PI * f * t), a * Math.sin(2 * Math.PI * f * t)}; }
    static RxDsp mk(int rate, Mode m, double lo, double hi) { RxDsp d = new RxDsp(rate); d.mode = m; d.lo = lo; d.hi = hi; return d; }

    static void dsp() {
        for (int rate : new int[]{48000, 96000, 192000, 384000}) {
            RxDsp d = mk(rate, Mode.USB, 150, 2850); double[] a = rx(d, car(1000, 0.001), 250); double in = d.levelDbm;
            RxDsp e = mk(rate, Mode.USB, 150, 2850); rx(e, car(-1000, 0.001), 250); double op = e.levelDbm;
            RxDsp g = mk(rate, Mode.USB, 150, 2850); rx(g, car(3300, 0.001), 250); double nx = g.levelDbm;
            ok("USB " + rate / 1000 + "k level / sideband / +3.3k reject", Math.abs(in - (-60 + 14 - 20)) < 0.3 && in - op > 80 && in - nx > 80, String.format("%.1f dBm, %.0f dB, %.0f dB", in, in - op, in - nx));
            ok("USB " + rate / 1000 + "k tone at 1000 Hz", db(tone(a, 30000, 16384, 1000, 48000)) > -14, String.format("%.1f dBFS", db(tone(a, 30000, 16384, 1000, 48000))));
        }
        RxDsp d = mk(192000, Mode.LSB, 150, 2850); double[] a = rx(d, car(-1000, 0.001), 250); double l = d.levelDbm; d = mk(192000, Mode.LSB, 150, 2850); rx(d, car(1000, 0.001), 250);
        ok("LSB picks the lower side", l - d.levelDbm > 80 && tone(a, 30000, 16384, 1000, 48000) > 0.2, String.format("%.0f dB", l - d.levelDbm));
        double worst = 999; for (double f = 48000 - 2500; f < 96000; f += 7919) { d = mk(192000, Mode.USB, 150, 2850); rx(d, car(f, 0.1), 40); worst = Math.min(worst, -20 + 14 - 20 - d.levelDbm); }
        ok("Alias rejection at 192k", worst > 80, String.format("worst %.0f dB", worst));
        d = mk(192000, Mode.CWU, 350, 850); a = rx(d, car(600, 0.0001), 60); ok("CW tone at pitch", tone(a, 30000, 16384, 600, 48000) > 0.2, "");
        for (Mode m : new Mode[]{Mode.AM, Mode.SAM}) {
            d = mk(192000, m, 0, 3000); double off = m == Mode.SAM ? 80 : 0;
            a = rx(d, t -> { double e = 0.001 * (1 + 0.5 * Math.cos(2 * Math.PI * 700 * t)); return new double[]{e * Math.cos(2 * Math.PI * off * t), e * Math.sin(2 * Math.PI * off * t)}; }, 160);
            double f1 = tone(a, 130000, 16384, 700, 48000), f2 = tone(a, 130000, 16384, 1400, 48000); ok(m + " audio and 2nd harmonic", f1 > 0.08 && db(f2 / f1) < -35, String.format("%.2f, %.0f dBc", f1, db(f2 / f1)));
        }
        d = mk(192000, Mode.FM, 0, 5500); a = rx(d, t -> { double p = 2.5 * Math.sin(2 * Math.PI * 1000 * t); return new double[]{0.001 * Math.cos(p), 0.001 * Math.sin(p)}; }, 80);
        double f1 = tone(a, 50000, 16384, 1000, 48000), f2 = tone(a, 50000, 16384, 3000, 48000); ok("FM audio and distortion", f1 > 0.1 && db(f2 / f1) < -30, String.format("%.2f, %.0f dBc", f1, db(f2 / f1)));

        // AGC evenness across 80 dB
        double lo = 9, hi = 0; for (double lv = 1e-6; lv < 0.02; lv *= 10) { d = mk(192000, Mode.USB, 150, 2850); d.agcMaxDb = 120; a = rx(d, car(1000, lv), 80); double v = tone(a, 60000, 16384, 1000, 48000); lo = Math.min(lo, v); hi = Math.max(hi, v); }
        ok("AGC output spread for 80 dB input range", db(hi / lo) < 1.5, String.format("%.1f dB", db(hi / lo)));

        // Noise reduction: tone bursts in noise
        Random r = new Random(1); int n = 48000 * 8; double[] cl = new double[n], x = new double[n];
        for (int i = 0; i < n; i++) { boolean on = (i / 9600) % 3 == 1 && i > 48000 * 2; cl[i] = on ? 0.1 * Math.sin(2 * Math.PI * 800 * i / 48000.) + 0.05 * Math.sin(2 * Math.PI * 1600 * i / 48000.) : 0; x[i] = cl[i] + 0.05 * r.nextGaussian(); }
        double[] before = x.clone(); NoiseReducer nr = new NoiseReducer(); nr.setStrength(3); nr.process(x, n);
        double n0 = 0, n1 = 0, s0 = 0, s1 = 0; int c = 0, cs = 0; for (int i = 48000 * 3; i < n - 9600; i++) { int ph = i % 28800; if (ph > 3000 && ph < 8000) { n0 += before[i] * before[i]; n1 += x[i] * x[i]; c++; } }
        for (int b = 3 * 48000 / 28800 + 1; b < 12; b++) { int st = b * 28800 + 9600 + 2500; if (st + 4096 < n) { s0 += tone(before, st, 4096, 800, 48000); s1 += tone(x, st, 4096, 800, 48000); cs++; } }
        ok("NR3 noise cut / signal loss", db(Math.sqrt(n0 / n1)) > 14 && db(s0 / s1) < 1.5, String.format("%.1f dB / %.1f dB", db(Math.sqrt(n0 / n1)), db(s0 / s1)));
        x = new double[n]; for (int i = 0; i < n; i++) x[i] = 0.2 * Math.sin(2 * Math.PI * 1234 * i / 48000.) + 0.02 * r.nextGaussian(); AutoNotch an = new AutoNotch(); double t0 = tone(x, n - 20000, 16384, 1234, 48000); an.process(x, n);
        ok("Auto notch depth on a steady tone", db(t0 / tone(x, n - 20000, 16384, 1234, 48000)) > 25, String.format("%.0f dB", db(t0 / tone(x, n - 20000, 16384, 1234, 48000))));
        double[] ir = new double[2]; for (int k = 0; k < 2; k++) { d = mk(192000, Mode.USB, 150, 2850); d.nbThreshold = k == 0 ? 0 : 6; Random q = new Random(4); double pw = 0; double[] o = new double[1]; int[] cnt = {0};
            rx(d, t -> { cnt[0]++; double z = 1e-5 * q.nextGaussian(), y = 1e-5 * q.nextGaussian(); if (cnt[0] % 1600 < 3) z += 0.05; return new double[]{z, y}; }, 120); ir[k] = d.levelDbm; }
        ok("Noise blanker against 120 Hz impulses", ir[0] - ir[1] > 15, String.format("%.0f dB lower noise", ir[0] - ir[1]));
        d = mk(192000, Mode.USB, 150, 2850); d.squelchDbm = -90; a = rx(d, car(1000, 1e-6), 60); ok("Squelch closes on a weak signal", tone(a, 40000, 16384, 1000, 48000) < 1e-3, "");
    }

    static double[][] tx(TxDsp t, Src mic, int blocks) { double[] R = new double[blocks * 512], Q = new double[blocks * 512]; long k = 0; double[] m = new double[512], a = new double[512], b = new double[512], s = new double[512]; for (int i = 0; i < blocks; i++) { for (int j = 0; j < 512; j++, k++) m[j] = mic.at(k / 48000.)[0]; t.process(m, a, b, s); System.arraycopy(a, 0, R, i * 512, 512); System.arraycopy(b, 0, Q, i * 512, 512); } return new double[][]{R, Q}; }
    static double peak(double[][] z) { double p = 0; for (int i = 0; i < z[0].length; i++) p = Math.max(p, Math.hypot(z[0][i], z[1][i])); return p; }
    static void txd() {
        for (Mode m : new Mode[]{Mode.USB, Mode.LSB}) {
            TxDsp t = new TxDsp(); t.mode = m; t.compDb = 0; int s = m.side(); double[][] z = tx(t, x -> new double[]{0.2 * Math.sin(2 * Math.PI * 1000 * x), 0}, 400);
            double w = ctone(z[0], z[1], 170000, 16384, 1000 * s, 48000), o = ctone(z[0], z[1], 170000, 16384, -1000 * s, 48000), c = ctone(z[0], z[1], 170000, 16384, 0, 48000);
            ok(m + " TX level, other sideband, carrier", w > 0.45 && db(o / w) < -80 && db(c / w) < -80, String.format("%.2f, %.0f dBc, %.0f dBc", w, db(o / w), db(c / w)));
        }
        TxDsp t = new TxDsp(); t.compDb = 8; t.micGainDb = 12; Random r = new Random(5); double[] st = new double[3];
        double[][] z = tx(t, x -> { double g = Math.max(0, Math.sin(9 * x)); double v = 0; for (int h = 1; h < 24; h++) v += Math.sin(2 * Math.PI * 140 * h * x + h * h) / h; return new double[]{0.5 * g * v + 0.02 * r.nextGaussian(), 0}; }, 600);
        ok("Hard-driven speech never exceeds full scale", peak(z) <= 1.0, String.format("peak %.3f", peak(z)));
        double in = 0, out = 0; Fft f = new Fft(8192); int fr = 0; for (int p = 48000; p + 8192 < z[0].length; p += 8192, fr++) { double[] a = new double[8192], b = new double[8192]; for (int i = 0; i < 8192; i++) { double w = FastConv.blackmanHarris(i, 8192); a[i] = z[0][p + i] * w; b[i] = z[1][p + i] * w; } f.forward(a, b); for (int k = 0; k < 8192; k++) { double hz = (k < 4096 ? k : k - 8192) * 48000. / 8192, e = a[k] * a[k] + b[k] * b[k]; if (hz > 100 && hz < 2900) in += e; else if (hz > 3300 || hz < -300) out += e; } }
        ok("Splatter outside 3.3 kHz with 8 dB compression", 10 * Math.log10(out / in) < -45, String.format("%.0f dBc", 10 * Math.log10(out / in)));
        t = new TxDsp(); t.mode = Mode.AM; z = tx(t, x -> new double[]{0.3 * Math.sin(2 * Math.PI * 800 * x), 0}, 400); double c = ctone(z[0], z[1], 150000, 16384, 0, 48000), u = ctone(z[0], z[1], 150000, 16384, 800, 48000); ok("AM carrier 0.5, modulation, peak", Math.abs(c - 0.5) < 0.02 && 2 * u / c > 0.5 && peak(z) <= 1, String.format("%.2f, %.0f%%, %.2f", c, 200 * u / c, peak(z)));
        t = new TxDsp(); t.mode = Mode.CWU; t.keyer.wpm = 20; t.keyer.send("PARIS "); z = tx(t, x -> new double[]{0, 0}, 400); int last = 0, first = -1; for (int i = 0; i < z[0].length; i++) if (z[0][i] > 0.5) { if (first < 0) first = i; last = i; } double units = (last - first) / (48000 * 1.2 / 20); ok("CW timing: PARIS is 43 units long", Math.abs(units - 43) < 0.5, String.format("%.2f", units));
    }

    static void proto() {
        ok("30 m voice blocked, CW allowed", BandPlan.txProblem(10110000, Mode.USB, 150, 2850) != null && BandPlan.txProblem(10110000, Mode.CWU, 0, 0) == null, "");
        ok("USB at 14.348 would cross the edge", BandPlan.txProblem(14348000, Mode.USB, 150, 2850) != null && BandPlan.txProblem(14347000, Mode.USB, 150, 2850) == null, "");
        ok("LSB at 7.001 blocked, 7.178 ok", BandPlan.txProblem(7001000, Mode.LSB, 150, 2850) != null && BandPlan.txProblem(7178000, Mode.LSB, 150, 2850) == null, "");
        ok("60 m channels and segment", BandPlan.txProblem(5330500, Mode.USB, 150, 2850) == null && BandPlan.txProblem(5403500, Mode.USB, 150, 2850) == null && BandPlan.txProblem(5354000, Mode.USB, 150, 2850) == null && BandPlan.txProblem(5340000, Mode.USB, 150, 2850) != null, "");
        List<Memory> mem = Memory.defaults(); VoiceQuery v1 = VoiceQuery.parse("40 meters", mem), v2 = VoiceQuery.parse("tune to 14.285", mem), v3 = VoiceQuery.parse("CHU Canada", mem), v4 = VoiceQuery.parse("7 255", mem), v5 = VoiceQuery.parse("some music", mem), v6 = VoiceQuery.parse("20m on pocket hl2", mem), v7 = VoiceQuery.parse("", mem);
        ok("Voice requests", v1.band != null && v1.band.name.equals("40") && v2.hz == 14285000 && v3.memory != null && v3.memory.hz == 7850000 && v4.hz == 7255000 && v5.band == null && v5.memory == null && v5.hz < 0 && v6.band.name.equals("20") && v7.memory == null && v7.hz < 0, "");
        ok("CB and WWV cannot transmit", BandPlan.txProblem(27185000, Mode.AM, 0, 3000) != null && BandPlan.txProblem(10000000, Mode.AM, 0, 3000) != null, "");
    }

    static class H implements Engine.Host {
        List<String> msg = Collections.synchronizedList(new ArrayList<>()); double[] cap = new double[48000 * 60]; volatile int n; Map<String, String> saved; volatile boolean mic = true;
        public Engine.AudioOut openAudioOut() { return new Engine.AudioOut() { long t0 = System.nanoTime(), k; public void write(double[] m, int c) { for (int i = 0; i < c && n < cap.length; i++) cap[n++] = m[i]; k += c; long d = t0 + k * 1000000000L / 48010 - System.nanoTime(); if (d > 0) try { Thread.sleep(d / 1000000, (int) (d % 1000000)); } catch (InterruptedException e) { } } public void close() { } }; }
        public Engine.AudioIn openAudioIn() { return new Engine.AudioIn() { long t0 = System.nanoTime(), k; public boolean read(double[] m, int c) { if (!mic) return false; for (int i = 0; i < c; i++, k++) m[i] = 0.2 * Math.sin(2 * Math.PI * 1000 * k / 48000.); long d = t0 + k * 1000000000L / 47990 - System.nanoTime(); if (d > 0) try { Thread.sleep(d / 1000000, (int) (d % 1000000)); } catch (InterruptedException e) { } return true; } public void close() { } }; }
        public void changed() { } public void message(String s) { msg.add(s); } public void save(Map<String, String> m) { saved = m; }
        String last() { return msg.isEmpty() ? "" : msg.get(msg.size() - 1); }
    }
    static void nap(int ms) throws Exception { Thread.sleep(ms); }
    static boolean until(int ms, java.util.function.BooleanSupplier c) throws Exception { for (int i = 0; i < ms / 5; i++) { if (c.getAsBoolean()) return true; nap(5); } return c.getAsBoolean(); }

    static void e2e() throws Exception {
        Sim sim = new Sim(); sim.signals = new Sim.Sig[]{new Sim.Sig(14251000, -73, 0), new Sim.Sig(14249000, -40, 0), new Sim.Sig(14290000, -60, 2)}; sim.start(1024);
        InetAddress lo = InetAddress.getByName("127.0.0.1");
        DatagramSocket s = new DatagramSocket(); byte[] q = Protocol.discovery(); s.send(new DatagramPacket(q, q.length, lo, 1024)); byte[] b = new byte[100]; DatagramPacket dp = new DatagramPacket(b, 100); s.setSoTimeout(1000); s.receive(dp); Protocol.Found f = Protocol.parseDiscovery(b, dp.getLength());
        ok("Discovery reply decoded", f != null && f.hl2() && f.gateware == 74, f.mac);
        H h = new H(); Engine e = new Engine(h); Map<String, String> init = new HashMap<>(); init.put("a", "14250000"); init.put("mode", "USB"); init.put("tx", "true"); init.put("vol", "0.8"); e.load(init);
        e.connect(new DatagramSocket(), lo, "sim"); ok("Link comes up", until(2000, () -> e.link == Engine.Link.ON), ""); nap(2500);
        ok("Radio got frequency, rate, filter, gain", sim.rxHz == 14250000 && sim.rate == 192000 && sim.filter == 0x48 && sim.gain == e.effectiveGain, sim.rxHz + " " + sim.rate + " " + Integer.toHexString(sim.filter));
        ok("S-meter reads -73 dBm (S9) through the whole chain", Math.abs(e.levelDbm + 73) < 1 && Engine.sUnits(e.levelDbm).equals("S9"), String.format("%.1f dBm %s", e.levelDbm, Engine.sUnits(e.levelDbm)));
        int at = h.n - 40000; double up = tone(h.cap, at, 32768, 1000, 48000); ok("USB hears the signal above, not the stronger one below", up > 0.05, String.format("%.2f", up));
        Spectrum.Frame fr = e.lastFrame; int pk = 0; for (int i = 0; i < fr.db.length; i++) if (fr.db[i] > fr.db[pk]) pk = i; double pf = fr.centerHz + (pk - fr.db.length / 2) * fr.spanHz / fr.db.length; ok("Spectrum puts the strong signal at 14.249", Math.abs(pf - 14249000) < 30, String.format("%.0f Hz, %.1f dBm", pf, fr.db[pk]));
        int lp = e.lostPackets, bs = sim.badSeq; nap(3000); ok("No lost or misordered packets", e.lostPackets == lp && sim.badSeq == bs, e.lostPackets + "/" + sim.badSeq);

        // Transmit
        long t0 = System.nanoTime(); e.ptt(true); until(500, () -> sim.mox && sim.txN > 126); nap(1500); int n = sim.txN; double[] I = Arrays.copyOfRange(sim.txI, n - 20000, n), Q = Arrays.copyOfRange(sim.txQ, n - 20000, n);
        // On the wire the sense is inverted: a tone 1 kHz above the dial must appear as I + jQ at -1 kHz.
        double full = 0; for (int i = 0; i < I.length; i++) full = Math.max(full, Math.hypot(I[i], Q[i])); double w = ctone(I, Q, 0, 16384, -1000, 48000), o = ctone(I, Q, 0, 16384, 1000, 48000); ok("USB transmit is on the upper side on the wire", w > 0.4 && db(o / w) < -70, String.format("%.2f, other side %.0f dBc", w, db(o / w)));
        ok("PA on, drive full, TX frequency right", sim.pa && !sim.trLock && sim.drive == 15 && sim.txHz == 14250000, "");
        n = sim.txN; nap(1000); ok("Transmit sample rate is 48 kHz", Math.abs(sim.txN - n - 48000) < 2500, (sim.txN - n) + "/s");
        int gaps = 0; for (int i = sim.txN - 40000; i < sim.txN - 200; i++) { boolean z = true; for (int k = 0; k < 60 && z; k++) z = Math.abs(sim.txI[i + k]) < 0.001 && Math.abs(sim.txQ[i + k]) < 0.001; if (z) gaps++; } ok("No gaps in transmitted audio", gaps == 0, "" + gaps);
        long f0 = e.vfoA; e.setFreq(14300000); ok("Dial is locked while transmitting", e.vfoA == f0, "");
        t0 = System.nanoTime(); e.ptt(false); boolean off = until(600, () -> !sim.mox); ok("Returns to receive after release", off, (System.nanoTime() - t0) / 1000000 + " ms");
        e.power = 25; e.apply(); e.ptt(true); nap(700); n = sim.txN; double pw = 0; for (int i = n - 5000; i < n; i++) pw = Math.max(pw, Math.hypot(sim.txI[i], sim.txQ[i])); double tot = pw * Math.pow(10, -(15 - sim.drive) * .5 / 20); e.ptt(false); nap(300); ok("25 % power is 6 dB down", Math.abs(db(tot / full) + 6) < 0.3, String.format("%.1f dB (step %d)", db(tot / full), sim.drive)); e.power = 100; e.apply();
        e.tune(true); nap(500); boolean tn = sim.mox; e.tune(false); ok("Tune starts and stops", tn && until(300, () -> !sim.mox), "");

        // Safety
        e.setFreq(14348500); e.ptt(true); nap(100); ok("Refuses to cross the band edge", !sim.mox && !e.transmitting && h.last().contains("edge"), h.last()); nap(100); ok("PA disabled and relay locked out of band", !sim.pa && sim.trLock && sim.drive == 0, ""); e.ptt(false); e.setFreq(14250000);
        e.setDriving(true); nap(100); e.ptt(true); nap(100); ok("Driving lock blocks on-screen PTT", !sim.mox && !sim.pa, h.last()); e.tune(true); nap(60); ok("Driving lock blocks tune", !sim.mox, ""); sim.jackPtt = true; nap(200); ok("Driving lock blocks the PTT jack by default", !sim.mox && !e.transmitting, ""); sim.jackPtt = false; nap(100);
        e.jackPttInCar = true; e.apply(); nap(100); sim.jackPtt = true; ok("Hand mic works in the car when enabled", until(400, () -> sim.mox), ""); sim.jackPtt = false; ok("Hand mic release", until(500, () -> !sim.mox), ""); e.setDriving(false); nap(100);
        e.ptt(true); nap(200); e.setDriving(true); ok("Connecting to the car drops transmit", until(200, () -> !sim.mox), ""); e.setDriving(false); e.ptt(false);
        sim.fwd = 2400; sim.rev = 1900; e.ptt(true); ok("High SWR stops transmit", until(2500, () -> !e.transmitting), h.last()); e.ptt(false); sim.fwd = 2600; sim.rev = 200; nap(200); e.ptt(true); nap(1500); ok("Good SWR keeps transmitting", e.transmitting && e.status.swr() < 1.5, String.format("%.1f W, SWR %.2f", e.status.forwardW(), e.status.swr())); e.ptt(false); nap(300);
        e.timeoutSec = 1; e.ptt(true); ok("Time-out timer", until(1600, () -> !e.transmitting), h.last()); e.ptt(false); e.timeoutSec = 180;
        h.mic = false; e.ptt(true); ok("Missing microphone drops transmit", until(600, () -> !e.transmitting), h.last()); e.ptt(false); h.mic = true;

        // CW
        e.setMode(Mode.CWU); nap(200); ok("CW receive offset by the pitch, transmit on the dial", sim.rxHz == 14250000 - 600 && sim.txHz == 14250000, ""); sim.txN = 0; e.wpm = 25; e.cwSend("TEST"); boolean on = until(500, () -> sim.mox); boolean done = until(6000, () -> !sim.mox); double mx = 0; for (int i = 0; i < sim.txN; i++) mx = Math.max(mx, sim.txI[i]); ok("CW text keys, sends and returns to receive", on && done && mx > 0.98, String.format("%.1f s", sim.txN / 48000.));
        // Seek, split, rate change
        e.setMode(Mode.USB); e.setFreq(14255000); nap(900); e.seek(1); ok("Seek finds the voice at 14.290", until(20000, () -> !e.seeking()) && Math.abs(e.vfoA - 14290000) <= 1000, Engine.fmt(e.vfoA));
        e.setSplit(true); e.vfoB = 14295000; e.apply(); nap(80); ok("Split transmits on B", sim.txHz == 14295000 && sim.rxHz == e.vfoA, ""); e.setSplit(false);
        e.setFreq(14250000); for (int r : new int[]{384000, 48000, 96000}) { e.setRate(r); nap(1500); ok("Rate change to " + r / 1000 + "k keeps receiving", sim.rate == r && Math.abs(e.levelDbm + 73) < 1.5 && e.lastFrame.spanHz == r, String.format("%.1f dBm", e.levelDbm)); }
        sim.signals = new Sim.Sig[]{new Sim.Sig(14270000, 0, 0)}; int g0 = e.effectiveGain; nap(1500); ok("Auto gain backs off on overload", e.effectiveGain < g0, g0 + " to " + e.effectiveGain + " dB"); 
        // Link loss
        e.ptt(true); nap(300); sim.stop(); ok("Losing the radio is noticed and drops transmit", until(3000, () -> e.link == Engine.Link.LOST && !e.transmitting), h.last()); e.ptt(false);
        Sim s2 = new Sim(); s2.signals = sim.signals; s2.start(1024); ok("Reconnects by itself", until(3000, () -> e.link == Engine.Link.ON && s2.running), ""); e.disconnect(); nap(100); ok("Disconnect stops the radio", !s2.running, "");
        Engine e2 = new Engine(h); e2.load(h.saved); ok("Settings survive a restart", e2.vfoA == e.vfoA && e2.mode == e.mode && e2.memories.size() == 8 && e2.txEnabled, "");
        Engine e3 = new Engine(h); e3.connect(new DatagramSocket(), lo, "x"); until(1000, () -> s2.running); s2.lastPacket = 0; 
        e3.disconnect(); s2.stop();
        double[] junk = new double[2]; System.out.println("underruns etc: lost=" + e.lostPackets);
    }

    public static void main(String[] a) throws Exception {
        dsp(); txd(); proto(); e2e();
        long t0 = System.nanoTime(); RxDsp d = mk(192000, Mode.USB, 150, 2850); d.nrLevel = 2; d.anfOn = true; d.nbThreshold = 6; rx(d, car(1000, .001), 470); System.out.printf("CPU: %.1f %% of one core for 10 s of receive at 192k with NR, notch and blanker%n", (System.nanoTime() - t0) / 1e9 / 10.03 * 100);
        System.out.println(pass + " passed, " + fail + " failed"); System.exit(fail == 0 ? 0 : 1);
    }
}
