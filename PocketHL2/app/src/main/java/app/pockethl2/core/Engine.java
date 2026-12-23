package app.pockethl2.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/** The radio: owns the network link, both signal chains, transmit safety and the operator's settings. */
public final class Engine {
    public interface AudioOut { void write(double[] mono, int n); void close(); }
    /** Fills the buffer completely (blocking) or returns false when no microphone is available. */
    public interface AudioIn { boolean read(double[] mono, int n); void close(); }
    public interface Host {
        AudioOut openAudioOut();
        AudioIn openAudioIn();
        void changed();
        void message(String text);
        /** Lets the platform give a signal thread its proper scheduling priority. */
        default void threadStarted(String name) { }
        void save(Map<String, String> settings);
    }
    public enum Link { OFF, CONNECTING, ON, LOST }

    private final Host host;
    private final Protocol.Control ctl = new Protocol.Control();
    public final Protocol.Status status = new Protocol.Status();

    // ---- operator settings -------------------------------------------------
    public volatile long vfoA = 7200000, vfoB = 7200000;
    public volatile Mode mode = Mode.LSB;
    public volatile int width = 2700, rit, pitch = 600, step = 100;
    public volatile boolean ritOn, split, muted;
    public volatile double volume = 0.6;
    /** Lowered by the phone while navigation or a call is speaking. */
    public volatile double duck = 1;
    public volatile int rate = 192000;
    public volatile int rfGain = 20, effectiveGain = 20;
    public volatile boolean autoGain = true, filterBoard = true;
    public volatile double ppm, meterCal;
    public volatile int nr, nb, agc = Agc.MED;
    public volatile double agcMax = 80, squelch = -140;
    public volatile boolean anf;
    public volatile int power = 100, tunePower = 25, timeoutSec = 180;
    public volatile double micGain, comp = 3;
    public volatile boolean crisp = true, txEnabled, latchPtt;
    public volatile boolean jackPtt = true, jackPttInCar;
    public volatile int txWidth = 2700;
    public volatile int wpm = 18;
    public volatile String[] cwMemo = {"CQ CQ DE MYCALL MYCALL K", "599 TU", "TU 73 E E"};
    public volatile int carStep = 1000;
    /** In the car, use its hands-free microphone instead of the phone's. */
    public volatile boolean carMic;
    public List<Memory> memories = Memory.defaults();
    private final java.util.concurrent.ConcurrentHashMap<String, String> bandStack = new java.util.concurrent.ConcurrentHashMap<>();

    // ---- live state --------------------------------------------------------
    public volatile Link link = Link.OFF;
    public volatile String radioName = "";
    public volatile boolean transmitting, tuning, driving;
    public volatile String txBlocked;
    public volatile double levelDbm = -140;
    public volatile boolean overload;
    public volatile int lostPackets;
    public volatile Spectrum.Frame lastFrame;
    public final ConcurrentLinkedQueue<Spectrum.Frame> frames = new ConcurrentLinkedQueue<>();

    private volatile boolean run;
    private volatile DatagramSocket sock;
    private InetAddress addr;
    private Thread[] threads = {};
    private volatile RxDsp rx;
    public final TxDsp tx = new TxDsp();
    private final Ring audio = new Ring(65536, 4800), mic = new Ring(16384, 1500);
    private ArrayBlockingQueue<double[][]> toDsp, pool;
    private final double[] txRe = new double[16384], txIm = new double[16384];
    private volatile long txW, txR;
    private volatile long txStart, endAt, muteUntil, lastRx, cwIdleAt, swrSince;
    private volatile boolean softPtt, jackActive, screenKey, dirty;
    private volatile float[] avg; // quick to rise, slow to fall, so pauses in speech do not hide a signal
    private double avgCenter, avgSpan; private int settle;
    private int seekDir, seekHops; private long seekAt, seekFrom;

    public Engine(Host h) { host = h; }

    // ======================== connection ====================================

    public synchronized void connect(DatagramSocket s, InetAddress a, String name) {
        disconnect();
        sock = s; addr = a; radioName = name; run = true; link = Link.CONNECTING;
        lastRx = 0; lostPackets = 0; audio.reset(); mic.reset(); status.overload = false;
        effectiveGain = rfGain;
        openChain();
        apply();
        threads = new Thread[]{
            start("net", this::netLoop, 10), start("dsp", this::dspLoop, 9),
            start("audio", this::audioLoop, 10), start("tx", this::txLoop, 9), start("tick", this::tickLoop, 5)};
        host.changed();
    }

    private void openChain() {
        RxDsp r = new RxDsp(rate);
        ArrayBlockingQueue<double[][]> q = new ArrayBlockingQueue<>(16), p = new ArrayBlockingQueue<>(16);
        for (int i = 0; i < 16; i++) p.add(new double[2][r.inBlock]);
        rx = r; toDsp = q; pool = p;
    }

    private Thread start(String n, Runnable r, int pri) {
        Thread t = new Thread(() -> { host.threadStarted(n); r.run(); }, "hl2-" + n); t.setPriority(pri); t.setDaemon(true); t.start(); return t;
    }

    public synchronized void disconnect() {
        if (!run) { link = Link.OFF; return; }
        softPtt = screenKey = jackActive = tuning = false;
        transmitting = false; ctl.mox = false;
        DatagramSocket s = sock;
        run = false;
        for (Thread t : threads) if (t != Thread.currentThread()) try { t.join(700); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (s != null) {
            try { for (int i = 0; i < 3; i++) { byte[] b = Protocol.startStop(false); s.send(new DatagramPacket(b, b.length, addr, Protocol.PORT)); } } catch (Exception ignored) { }
            s.close();
        }
        sock = null; link = Link.OFF; lastFrame = null; frames.clear();
        host.save(settings());
        host.changed();
    }

    public boolean running() { return run; }
    /** Audio held in reserve before the speaker, in milliseconds. Cars need more than the phone's own speaker. */
    public void setAudioReserve(int ms) { audio.setTarget(ms * 48); }
    public int audioGaps() { return audio.underruns; }

    private void netLoop() {
        byte[] in = new byte[2048], out = new byte[Protocol.SIZE];
        double[] tr = new double[126], ti = new double[126];
        double[] sr = new double[126], si = new double[126];
        DatagramPacket dp = new DatagramPacket(in, in.length);
        double[][] cur = null; int fill = 0, seqOut = 0, expect = -1, owed = 0;
        long lastStart = 0;
        ArrayBlockingQueue<double[][]> p = pool, q = toDsp;
        RxDsp chain = rx;
        try {
            sock.setSoTimeout(100);
            sock.setReceiveBufferSize(1 << 20);
        } catch (Exception ignored) { }
        while (run) {
            long now = System.currentTimeMillis();
            try {
                if (now - lastRx > 1000 && now - lastStart > 500) {
                    if (link == Link.ON) { link = Link.LOST; forceRx("Radio stopped answering"); }
                    lastStart = now; expect = -1;
                    for (int i = 0; i < 10; i++) { Protocol.build(out, seqOut++, ctl, null, null, 0, 0); send(out); } // prime every register
                    send(Protocol.startStop(true));
                }
                dp.setLength(in.length);
                try { sock.receive(dp); } catch (SocketTimeoutException e) { continue; }
                if (!dp.getAddress().equals(addr)) continue;
                if (chain != rx) { chain = rx; p = pool; q = toDsp; cur = null; fill = 0; expect = -1; }
                int n = Protocol.parse(in, dp.getLength(), status, sr, si, 0);
                if (n == 0) continue;
                lastRx = System.currentTimeMillis();
                if (link != Link.ON) { link = Link.ON; host.changed(); }
                int seq = Protocol.get32(in, 4);
                if (expect != -1 && seq != expect) lostPackets++;
                expect = seq + 1;
                boolean quiet = transmitting || lastRx < muteUntil;
                for (int i = 0; i < n; i++) {
                    if (cur == null) { cur = p.poll(); fill = 0; if (cur == null) break; } // DSP is behind: drop
                    cur[0][fill] = quiet ? 0 : sr[i]; cur[1][fill] = quiet ? 0 : si[i];
                    if (++fill == chain.inBlock) { q.offer(cur); cur = null; }
                }
                owed += n;
                int per = 126 * (chain.rate / 48000);
                while (owed >= per) {
                    owed -= per;
                    if (transmitting && txW - txR >= 126) {
                        for (int i = 0; i < 126; i++) { int k = (int) (txR + i & txRe.length - 1); tr[i] = txRe[k]; ti[i] = txIm[k]; }
                        txR += 126;
                        Protocol.build(out, seqOut++, ctl, tr, ti, 0, txScale);
                    } else Protocol.build(out, seqOut++, ctl, null, null, 0, 0);
                    send(out);
                }
            } catch (Exception e) {
                if (!run) break;
                if (link == Link.ON) { link = Link.LOST; forceRx("Network connection dropped"); }
                try { Thread.sleep(200); } catch (InterruptedException ie) { break; }
            }
        }
    }

    private void send(byte[] b) throws java.io.IOException { sock.send(new DatagramPacket(b, b.length, addr, Protocol.PORT)); }

    // ======================== receive =======================================

    private void dspLoop() {
        RxDsp chain = null; Spectrum spec = null;
        while (run) {
            try {
                RxDsp now = rx;
                if (now != chain) { chain = now; spec = new Spectrum(now.rate >= 384000 ? 16384 : 8192, now.rate, 24); }
                double[][] b = toDsp.poll(100, TimeUnit.MILLISECONDS);
                if (b == null) continue;
                if (b[0].length != chain.inBlock) continue;
                boolean quiet = transmitting || System.currentTimeMillis() < muteUntil;
                double off = 14 + meterCal - effectiveGain;
                if (!quiet) spec.add(b[0], b[1], chain.inBlock, rxNco(), off, false, this::frame);
                chain.calDb = 14 + meterCal; chain.lnaGain = effectiveGain;
                chain.process(b[0], b[1]);
                if (!transmitting) { audio.write(b[0], RxDsp.BLOCK); if (!quiet) levelDbm = chain.levelDbm; }
                pool.offer(b);
            } catch (InterruptedException e) { return; }
        }
    }

    private void frame(Spectrum.Frame f) {
        lastFrame = f;
        frames.add(f);
        while (frames.size() > 12) frames.poll();
        if (f.tx) return;
        if (avgCenter != f.centerHz || avgSpan != f.spanHz) { avg = null; settle = 7; avgCenter = f.centerHz; avgSpan = f.spanHz; return; }
        if (settle > 0) { settle--; return; } // frames right after a retune still contain the old frequency
        if (avg == null) avg = f.db.clone();
        else { float[] a = avg; for (int i = 0; i < a.length; i++) { float d = f.db[i] - a[i]; a[i] += d * (d > 0 ? 0.5f : 0.03f); } }
    }

    private void audioLoop() {
        AudioOut out = null;
        double[] b = new double[480];
        double g = 0;
        try {
            out = host.openAudioOut();
            while (run) {
                audio.read(b, b.length);
                double t = muted ? 0 : volume * volume * 1.6 * duck;
                for (int i = 0; i < b.length; i++) { g += (t - g) * 0.002; b[i] *= g; }
                out.write(b, b.length);
            }
        } catch (RuntimeException e) { host.message("Audio output failed: " + e.getMessage()); }
        finally { if (out != null) out.close(); }
    }

    // ======================== transmit ======================================

    private volatile double txScale = 1;

    private void txLoop() {
        double[] m = new double[TxDsp.BLOCK], re = new double[TxDsp.BLOCK], im = new double[TxDsp.BLOCK], side = new double[TxDsp.BLOCK];
        double[] raw = new double[240];
        Spectrum spec = null; Thread micThread = null; double ph = 0; long over = -1;
        while (run) {
            if (!transmitting) {
                micThread = null; spec = null;
                try { Thread.sleep(3); } catch (InterruptedException e) { return; }
                continue;
            }
            if (over != txStart) { over = txStart; micThread = null; spec = new Spectrum(4096, 48000, 24); tx.reset(); }
            boolean voice = !tuning && !mode.cw();
            if (voice && micThread == null) {
                mic.clear();
                final long id = over;
                micThread = start("mic", () -> {
                    AudioIn in = host.openAudioIn();
                    double[] x = new double[240];
                    boolean ok = in != null;
                    while (ok && run && transmitting && txStart == id) { ok = in.read(x, x.length); if (ok) mic.write(x, x.length); }
                    if (in != null) in.close();
                    if (!ok && run && transmitting && txStart == id) forceRx(in == null ? null : "The microphone stopped working"); // the platform has already said why it could not open
                }, 10);
            }
            if (txW - txR > 1700) { try { Thread.sleep(2); } catch (InterruptedException e) { return; } continue; }
            if (voice && endAt == 0) mic.read(m, m.length); else java.util.Arrays.fill(m, 0);
            tx.process(m, re, im, side);
            for (int i = 0; i < re.length; i++) { int k = (int) (txW + i & txRe.length - 1); txRe[k] = re[i]; txIm[k] = im[i]; }
            txW += re.length;
            for (int i = 0; i < side.length; i++) { // sidetone goes to the speaker in place of receive audio
                m[i] = 0.25 * side[i] * Math.sin(ph);
                ph += 2 * Math.PI * pitch / 48000; if (ph > 6.283185307) ph -= 6.283185307;
            }
            audio.write(m, m.length);
            Spectrum sp = spec;
            if (sp != null) sp.add(re, im, re.length, txDial(), 20 * Math.log10(txScale + 1e-6), true, this::frame);
        }
    }

    /** On-screen push-to-talk. */
    public void ptt(boolean down) {
        if (down) { if (driving) { host.message("Transmit is locked while driving"); return; } softPtt = true; key(); }
        else { softPtt = false; unkey(); }
    }

    public void tune(boolean on) {
        if (on) {
            if (driving) { host.message("Transmit is locked while driving"); return; }
            tuning = true; softPtt = true;
            if (!key()) { tuning = false; softPtt = false; }
        } else if (tuning) { softPtt = false; endNow(); }
    }

    /** On-screen straight key. */
    public void cwKey(boolean down) {
        if (down) { if (driving || !mode.cw()) return; screenKey = true; if (!key()) { screenKey = false; return; } }
        else screenKey = false;
        tx.keyer.key(down);
        cwIdleAt = System.currentTimeMillis() + 500;
    }

    public void cwSend(String s) {
        if (driving) { host.message("Transmit is locked while driving"); return; }
        if (!mode.cw()) { host.message("Switch to CW first"); return; }
        tx.keyer.wpm = wpm;
        tx.keyer.send(s + " ");
        cwIdleAt = System.currentTimeMillis() + 500;
        if (!key()) tx.keyer.stop();
    }

    private synchronized boolean key() {
        if (transmitting && endAt == 0) return true;
        String why = !txEnabled ? "Transmit is turned off in Setup" : link != Link.ON ? "No radio connected"
                : status.txInhibited ? "The radio's TX inhibit input is active" : txProblem();
        if (why != null) { softPtt = false; host.message(why); return false; }
        stopSeek();
        apply();
        txW = txR = 0; endAt = 0; swrSince = 0;
        txStart = System.nanoTime();
        txStartMs = System.currentTimeMillis();
        audio.clear();
        transmitting = true; ctl.mox = true;
        host.changed();
        return true;
    }
    private volatile long txStartMs;

    private synchronized void unkey() {
        if (!transmitting || endAt != 0) return;
        // Let speech already in the pipeline finish before dropping the carrier.
        endAt = System.currentTimeMillis() + (tuning ? 0 : 60 + (txW - txR) / 48);
    }

    private synchronized void endNow() {
        if (!transmitting) { tuning = false; return; }
        muteUntil = System.currentTimeMillis() + 90;
        ctl.mox = false; transmitting = false; tuning = false; endAt = 0; screenKey = false; jackActive = false;
        tx.keyer.stop(); tx.keyer.key(false);
        audio.clear();
        apply();
        host.changed();
    }

    /** Drops back to receive at once, whatever is keying the transmitter. */
    public void forceRx(String why) {
        boolean was = transmitting;
        softPtt = false; screenKey = false;
        jackHold = status.ptt;
        endNow();
        if (was && why != null) host.message(why);
    }
    private volatile boolean jackHold; // jack must be released before it can key again

    private void tickLoop() {
        int n = 0;
        while (run) {
            try { Thread.sleep(20); } catch (InterruptedException e) { return; }
            long now = System.currentTimeMillis();
            boolean p = status.ptt && link == Link.ON;
            if (!p) jackHold = false;
            boolean ok = driving ? jackPttInCar : jackPtt;
            if (p && ok && !jackHold && !mode.cw() && !status.key && !transmitting) { jackActive = true; if (!key()) { jackActive = false; jackHold = true; } }
            else if (!p && jackActive) { jackActive = false; unkey(); }

            if (transmitting) {
                if (endAt != 0 && now >= endAt) endNow();
                else if (mode.cw() && !tuning && !softPtt) {
                    if (tx.keyer.busy()) cwIdleAt = now + 500; else if (now > cwIdleAt) endNow();
                }
                if (transmitting && now - txStartMs > timeoutSec * 1000L) forceRx("Transmit time limit reached");
                if (transmitting && status.txInhibited) forceRx("The radio's TX inhibit input is active");
                if (status.swr() > 3.5 && status.forwardW() > 0.7) {
                    if (swrSince == 0) swrSince = now;
                    else if (now - swrSince > 700 && !tuning) forceRx("High SWR, transmit stopped");
                    else if (now - swrSince > 8000) forceRx("High SWR, tuning stopped");
                } else swrSince = 0;
            }
            if (++n % 12 == 0) {
                boolean ov = status.overload; status.overload = false; overload = ov && !transmitting;
                if (!autoGain) setGain(rfGain);
                else if (overload) setGain(Math.max(-12, effectiveGain - 3));
                else if (n % 480 == 0 && effectiveGain < rfGain && !transmitting) setGain(effectiveGain + 1);
            }
            if (seekDir != 0 && now > seekAt) seekStep(now);
            if (n % 50 == 0 && dirty) { dirty = false; host.save(settings()); }
        }
    }

    private void setGain(int g) { if (g != effectiveGain) { effectiveGain = g; ctl.lnaGain = g; } }

    // ======================== tuning and settings ===========================

    public long txDial() { return split ? vfoB : vfoA; }
    public long rxDial() { return vfoA + (ritOn ? rit : 0); }
    /** Centre of the received spectrum. In CW it sits one pitch away from the dial. */
    public double rxNco() { return rxDial() - (mode == Mode.CWU ? pitch : mode == Mode.CWL ? -pitch : 0); }

    /** Pass band edges relative to the dial, in Hz, for drawing. */
    public double[] passband() {
        double[] f = audioBand(width);
        if (mode.cw()) return new double[]{-width / 2.0, width / 2.0};
        if (mode.side() > 0) return f;
        if (mode.side() < 0) return new double[]{-f[1], -f[0]};
        return new double[]{-f[1], f[1]};
    }

    private double[] audioBand(int w) {
        if (mode.cw()) return new double[]{Math.max(30, pitch - w / 2.0), pitch + w / 2.0};
        if (mode.side() == 0) return new double[]{0, w / 2.0};
        if (mode == Mode.DIGU || mode == Mode.DIGL) { double lo = w >= 2000 ? 150 : 1500 - w / 2.0; return new double[]{lo, lo + w}; }
        double lo = w >= 2700 ? 150 : 250;
        return new double[]{lo, lo + w};
    }

    private String txProblem() {
        double[] f = txBand();
        return BandPlan.txProblem(txDial(), mode, f[0], f[1]);
    }
    private double[] txBand() {
        if (mode == Mode.AM || mode == Mode.SAM || mode == Mode.FM) return new double[]{0, 3000};
        return new double[]{150, 150 + txWidth};
    }

    /** Pushes settings to the radio and both signal chains. Safe to call from any thread. */
    public synchronized void apply() {
        double cal = 1 + ppm * 1e-6;
        ctl.rate = rate;
        ctl.rxHz = Math.round(rxNco() * cal);
        ctl.txHz = Math.round(txDial() * cal);
        ctl.filterBits = filterBoard ? BandPlan.n2adr(transmitting ? txDial() : vfoA) : 0;
        ctl.lnaGain = effectiveGain;
        txBlocked = txProblem();
        ctl.txAllowed = txEnabled && txBlocked == null && (!driving ? true : jackPttInCar);
        // The HL2 has 16 hardware drive steps of 0.5 dB; the rest of the range is digital.
        double amp = Math.sqrt(Math.max(0, Math.min(100, tuning ? tunePower : power)) / 100.0);
        int hw = 15;
        while (hw > 0 && amp <= Math.pow(10, -(15 - hw + 1) * 0.5 / 20)) hw--;
        ctl.drive = hw;
        txScale = amp <= 0 ? 0 : Math.min(1, amp / Math.pow(10, -(15 - hw) * 0.5 / 20));
        RxDsp r = rx;
        if (r != null) {
            double[] f = audioBand(width);
            r.mode = mode; r.lo = f[0]; r.hi = f[1]; r.agcMode = agc; r.agcMaxDb = agcMax; r.nrLevel = nr;
            r.nbThreshold = nb == 0 ? 0 : nb == 1 ? 12 : 6; r.squelchDbm = squelch; r.anfOn = anf;
        }
        double[] t = txBand();
        tx.mode = mode; tx.lo = t[0]; tx.hi = t[1]; tx.micGainDb = micGain; tx.compDb = comp; tx.crisp = crisp; tx.tune = tuning;
        tx.keyer.wpm = wpm;
        dirty = true;
    }

    private void tuned() { apply(); host.changed(); }

    public void setFreq(long hz) {
        if (transmitting && !split) return; // never move the transmitter while it is on the air
        vfoA = Math.max(10000, Math.min(38000000, hz));
        remember(); tuned();
    }
    public void tuneBy(long d) { setFreq(vfoA + d); }
    /** Moves to the next multiple of the step in the given direction. */
    public void stepBy(int dir, long st) { long f = vfoA; setFreq(dir > 0 ? (f / st + 1) * st : (f + st - 1) / st * st - st); }

    public void setMode(Mode m) {
        if (transmitting) return;
        if (m != mode) { mode = m; width = m.defaultWidth(); step = m.defaultStep(); }
        remember(); tuned();
    }
    public void setMuted(boolean m) { muted = m; host.changed(); }
    public void setWidth(int w) { width = Math.max(50, Math.min(20000, w)); tuned(); }

    public void goBand(BandPlan.Band b) {
        if (transmitting) return;
        stopSeek();
        String s = bandStack.get(b.name);
        long f = b.start; Mode m = b.mode;
        if (s != null) try { String[] t = s.split(","); f = Long.parseLong(t[0]); m = Mode.valueOf(t[1]); } catch (RuntimeException ignored) { }
        if (m != mode) { mode = m; width = m.defaultWidth(); step = m.defaultStep(); }
        rit = 0; split = false;
        effectiveGain = rfGain;
        setFreq(f);
    }

    public void recall(Memory m) {
        if (transmitting) return;
        stopSeek();
        if (m.mode != mode) { mode = m.mode; width = m.mode.defaultWidth(); step = m.mode.defaultStep(); }
        rit = 0; split = false;
        setFreq(m.hz);
    }

    private void remember() { BandPlan.Band b = BandPlan.at(vfoA); if (b != null) bandStack.put(b.name, vfoA + "," + mode); }

    public void swapVfo() { if (transmitting) return; long t = vfoA; vfoA = vfoB; vfoB = t; remember(); tuned(); }
    public void setSplit(boolean on) { if (transmitting) return; if (on && !split) vfoB = vfoA; split = on; tuned(); }

    public synchronized void setRate(int r) {
        if (transmitting) return;
        rate = r;
        if (run) { openChain(); frames.clear(); }
        tuned();
    }

    public void setDriving(boolean d) {
        if (d == driving) return;
        driving = d;
        if (d && transmitting && !jackActive) forceRx("Transmit is locked while driving");
        tuned();
    }

    // ======================== seek ==========================================

    public boolean seeking() { return seekDir != 0; }
    public void stopSeek() { seekDir = 0; }
    public void seek(int dir) {
        if (transmitting || link != Link.ON) return;
        seekHops = 0; seekDir = dir; seekAt = 0; seekFrom = System.currentTimeMillis(); host.changed();
    }

    private void seekStep(long now) {
        float[] a = avg;
        if (a == null || Math.abs(avgCenter - rxNco()) > 1) { seekAt = now + 100; return; }
        int n = a.length; double hz = avgSpan / n;
        BandPlan.Band b = BandPlan.at(vfoA);
        double lo = b == null ? vfoA - 500000 : b.lo, hi = b == null ? vfoA + 500000 : b.hi;
        int side = mode.side();
        double w = mode.cw() ? 60 : side == 0 ? 200 : 2300;
        int wb = Math.max(1, (int) (w / hz));
        double[] cum = new double[n + 1];
        for (int i = 0; i < n; i++) cum[i + 1] = cum[i] + Math.pow(10, a[i] / 10.0);
        double[] sorted = new double[n / 4];
        for (int i = 0; i < sorted.length; i++) sorted[i] = cum[Math.min(n, i * 4 + wb)] - cum[i * 4];
        java.util.Arrays.sort(sorted);
        double thr = sorted[(int) (sorted.length * 0.4)] * (side == 0 || mode.cw() ? 20 : 8);
        double grid = mode.cw() ? 10 : side == 0 ? 1000 : 500, start = mode.cw() ? 300 : side == 0 ? 4000 : 2500, reach = avgSpan * 0.42;
        double best = 0, pick = 0;
        for (double d = start; d < reach; d += grid) {
            double f = Math.rint((vfoA + seekDir * d) / grid) * grid;
            if (f < lo || f > hi) break;
            double from = mode.cw() || side == 0 ? f - w / 2 : side > 0 ? f + 300 : f - 300 - w;
            int i0 = (int) Math.round((from - avgCenter) / hz) + n / 2;
            if (i0 < 0 || i0 + wb >= n) break;
            double e = cum[i0 + wb] - cum[i0];
            if (e > thr && e > best) { best = e; pick = f; }
            else if (best > 0 && Math.abs(f - pick) > w * 0.6) break;
        }
        if (best > 0) { seekDir = 0; setFreq((long) pick); return; }
        if (now - seekFrom < 1800) { seekAt = now + 150; return; } // people pause between words: listen before moving on
        if (++seekHops > 14) { seekDir = 0; host.message("No signals found"); host.changed(); return; }
        long next = (long) (vfoA + seekDir * reach * 0.9);
        if (next > hi) next = (long) lo; else if (next < lo) next = (long) hi;
        next = Math.round(next / grid) * (long) grid;
        setFreq(next); seekFrom = now; seekAt = now + 450;
    }

    // ======================== persistence ===================================

    public Map<String, String> settings() {
        Map<String, String> m = new java.util.TreeMap<>();
        m.put("a", "" + vfoA); m.put("b", "" + vfoB); m.put("mode", mode.name()); m.put("width", "" + width); m.put("step", "" + step); m.put("pitch", "" + pitch);
        m.put("vol", "" + volume); m.put("rate", "" + rate); m.put("gain", "" + rfGain); m.put("autoGain", "" + autoGain); m.put("n2adr", "" + filterBoard);
        m.put("ppm", "" + ppm); m.put("cal", "" + meterCal); m.put("nr", "" + nr); m.put("nb", "" + nb); m.put("agc", "" + agc); m.put("agcMax", "" + agcMax);
        m.put("sql", "" + squelch); m.put("anf", "" + anf); m.put("pwr", "" + power); m.put("tpwr", "" + tunePower); m.put("tot", "" + timeoutSec);
        m.put("mic", "" + micGain); m.put("comp", "" + comp); m.put("crisp", "" + crisp); m.put("tx", "" + txEnabled); m.put("latch", "" + latchPtt);
        m.put("jack", "" + jackPtt); m.put("jackCar", "" + jackPttInCar); m.put("txw", "" + txWidth); m.put("wpm", "" + wpm); m.put("carStep", "" + carStep); m.put("carMic", "" + carMic);
        for (int i = 0; i < cwMemo.length; i++) m.put("cw" + i, cwMemo[i]);
        StringBuilder s = new StringBuilder();
        for (Memory x : memories) s.append(x.name.replace('\t', ' ').replace('\n', ' ')).append('\t').append(x.hz).append('\t').append(x.mode).append('\n');
        m.put("mem", s.toString());
        for (Map.Entry<String, String> e : bandStack.entrySet()) m.put("band." + e.getKey(), e.getValue());
        return m;
    }

    public void load(Map<String, String> m) {
        try {
            vfoA = Long.parseLong(m.getOrDefault("a", "" + vfoA)); vfoB = Long.parseLong(m.getOrDefault("b", "" + vfoB));
            mode = Mode.valueOf(m.getOrDefault("mode", mode.name())); width = num(m, "width", width); step = num(m, "step", step); pitch = num(m, "pitch", pitch);
            volume = dbl(m, "vol", volume); rate = num(m, "rate", rate); rfGain = num(m, "gain", rfGain); autoGain = flag(m, "autoGain", autoGain); filterBoard = flag(m, "n2adr", filterBoard);
            ppm = dbl(m, "ppm", ppm); meterCal = dbl(m, "cal", meterCal); nr = num(m, "nr", nr); nb = num(m, "nb", nb); agc = num(m, "agc", agc); agcMax = dbl(m, "agcMax", agcMax);
            squelch = dbl(m, "sql", squelch); anf = flag(m, "anf", anf); power = num(m, "pwr", power); tunePower = num(m, "tpwr", tunePower); timeoutSec = num(m, "tot", timeoutSec);
            micGain = dbl(m, "mic", micGain); comp = dbl(m, "comp", comp); crisp = flag(m, "crisp", crisp); txEnabled = flag(m, "tx", txEnabled); latchPtt = flag(m, "latch", latchPtt);
            jackPtt = flag(m, "jack", jackPtt); jackPttInCar = flag(m, "jackCar", jackPttInCar); txWidth = num(m, "txw", txWidth); wpm = num(m, "wpm", wpm); carStep = num(m, "carStep", carStep); carMic = flag(m, "carMic", carMic);
            for (int i = 0; i < cwMemo.length; i++) cwMemo[i] = m.getOrDefault("cw" + i, cwMemo[i]);
            if (m.containsKey("mem")) {
                List<Memory> l = new java.util.concurrent.CopyOnWriteArrayList<>();
                for (String line : m.get("mem").split("\n")) { String[] t = line.split("\t"); if (t.length == 3) l.add(new Memory(t[0], Long.parseLong(t[1]), Mode.valueOf(t[2]))); }
                memories = l;
            }
            for (Map.Entry<String, String> e : m.entrySet()) if (e.getKey().startsWith("band.")) bandStack.put(e.getKey().substring(5), e.getValue());
        } catch (RuntimeException e) { host.message("Some saved settings could not be read"); }
        effectiveGain = rfGain;
        apply();
    }

    private static int num(Map<String, String> m, String k, int d) { String s = m.get(k); return s == null ? d : Integer.parseInt(s); }
    private static double dbl(Map<String, String> m, String k, double d) { String s = m.get(k); return s == null ? d : Double.parseDouble(s); }
    private static boolean flag(Map<String, String> m, String k, boolean d) { String s = m.get(k); return s == null ? d : Boolean.parseBoolean(s); }

    /** "S7", "S9+20" and so on, from dBm (S9 = -73 dBm on HF). */
    public static String sUnits(double dbm) {
        double o = dbm + 73;
        if (o >= 5) return "S9+" + (int) (Math.floor(o / 5) * 5);
        return "S" + Math.max(0, Math.min(9, (int) Math.round(9 + o / 6)));
    }
    public static String fmt(long hz) { return String.format(java.util.Locale.US, "%d.%03d.%03d", hz / 1000000, hz / 1000 % 1000, hz % 1000); }
}
