package app.pockethl2.core;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;

/**
 * A stand-in Hermes-Lite 2 on the loopback interface. Drives the demo mode and the automated tests.
 * It never touches any real transmitter.
 */
public final class Sim {
    /** A signal at an absolute radio frequency. type: 0 carrier, 1 CW, 2 USB voice, 3 LSB voice, 4 AM. */
    public static final class Sig { public double hz, dbm; public int type; double ph; double env; public Sig(double h, double d, int t) { hz = h; dbm = d; type = t; } }

    public volatile Sig[] signals;
    public volatile double noiseDbm = -120; // in 2.5 kHz
    public volatile long rxHz = 7200000, txHz; public volatile int rate = 48000, filter, gain = 20, drive; public volatile boolean pa, trLock, mox, jackPtt, jackKey, running;
    public volatile int fwd, rev, packetsIn, badSeq;
    public volatile long lastPacket;
    public final double[] txI = new double[1 << 19], txQ = new double[1 << 19]; public volatile int txN;
    private DatagramSocket sock; private volatile boolean alive; private Thread a, b; private SocketAddress peer;
    private final java.util.Random rnd = new java.util.Random(7);
    public int port;

    public static Sig[] demoBand() {
        java.util.List<Sig> l = new java.util.ArrayList<>();
        java.util.Random r = new java.util.Random(3);
        for (BandPlan.Band bd : BandPlan.BANDS) {
            if (!bd.ham) continue;
            boolean lsb = bd.hi < 10000000 && !bd.name.equals("60");
            double split = bd.lo + (bd.hi - bd.lo) * (bd.name.equals("30") ? 1 : 0.35);
            for (double f = bd.lo + 4000; f < split; f += 2000 + r.nextInt(9000)) l.add(new Sig(f, -110 + r.nextInt(45), 1));
            for (double f = split + 5000; f < bd.hi - 3000; f += 5000 + r.nextInt(5) * 3000) l.add(new Sig(Math.rint(f / 1000) * 1000, -105 + r.nextInt(50), lsb ? 3 : 2));
        }
        for (double f : new double[]{5000000, 10000000, 15000000, 7290000, 3885000}) l.add(new Sig(f, -70, 4));
        return l.toArray(new Sig[0]);
    }

    public void start(int port) throws Exception {
        sock = new DatagramSocket(port, InetAddress.getByName("127.0.0.1"));
        this.port = sock.getLocalPort();
        sock.setSoTimeout(200); sock.setReceiveBufferSize(1 << 20);
        alive = true;
        a = new Thread(this::rx, "sim-in"); b = new Thread(this::tx, "sim-out");
        a.setDaemon(true); b.setDaemon(true); a.start(); b.start();
    }

    public void stop() { alive = false; running = false; if (sock != null) sock.close(); }

    private void rx() {
        byte[] p = new byte[2048]; DatagramPacket d = new DatagramPacket(p, p.length); int seq = -1;
        while (alive) {
            try { d.setLength(p.length); sock.receive(d); } catch (SocketTimeoutException e) { continue; } catch (Exception e) { return; }
            if ((p[0] & 255) != 0xEF || (p[1] & 255) != 0xFE) continue;
            try {
                if (p[2] == 2) {
                    byte[] r = new byte[60]; r[0] = (byte) 0xEF; r[1] = (byte) 0xFE; r[2] = (byte) (running ? 3 : 2);
                    r[3] = 0; r[4] = 0x1C; r[5] = (byte) 0xC0; r[6] = (byte) 0xA2; r[7] = 0x13; r[8] = (byte) 0xDD; r[9] = 74; r[10] = 6; r[0x13] = 4; r[0x15] = 2;
                    sock.send(new DatagramPacket(r, r.length, d.getSocketAddress()));
                } else if (p[2] == 4) { running = (p[3] & 1) != 0; peer = d.getSocketAddress(); lastPacket = System.currentTimeMillis(); seq = -1; }
                else if (p[2] == 1 && p[3] == 2 && d.getLength() == 1032) {
                    int s = Protocol.get32(p, 4); if (seq != -1 && s != seq + 1) badSeq++; seq = s; packetsIn++; lastPacket = System.currentTimeMillis();
                    for (int f = 0; f < 2; f++) {
                        int o = 8 + f * 512; int c0 = p[o + 3] & 255, v = Protocol.get32(p, o + 4);
                        mox = (c0 & 1) != 0;
                        switch (c0 >> 1 & 63) {
                            case 0: rate = 48000 << (v >> 24 & 3); filter = v >> 17 & 127; break;
                            case 1: txHz = v & 0xFFFFFFFFL; break;
                            case 2: rxHz = v & 0xFFFFFFFFL; break;
                            case 9: drive = v >>> 28; pa = (v >> 19 & 1) != 0; trLock = (v >> 18 & 1) != 0; break;
                            case 10: gain = (v & 63) - 12; break;
                            default: break;
                        }
                        if (mox) for (int i = 0; i < 63; i++) {
                            int q = o + 8 + i * 8 + 4, k = txN;
                            if (k < txI.length) { txI[k] = (short) ((p[q] & 255) << 8 | p[q + 1] & 255) / 32767.0; txQ[k] = (short) ((p[q + 2] & 255) << 8 | p[q + 3] & 255) / 32767.0; txN = k + 1; }
                        }
                    }
                }
            } catch (Exception e) { if (!alive) return; }
        }
    }

    private static final String CODE = "1110101011100011101110100010111010001000";
    private static final int VOICES = 8;
    private static final double[] NOISE = new double[1 << 17];
    static { java.util.Random q = new java.util.Random(11); for (int i = 0; i < NOISE.length; i++) NOISE[i] = q.nextGaussian(); }
    private final double[] X = new double[63], Y = new double[63];
    private final double[][] VR = new double[VOICES][63], VI = new double[VOICES][63], vph = new double[VOICES][6];
    private final boolean[] made = new boolean[VOICES];

    /** Synthetic speech for one block: gliding harmonics gated into syllables. Shared by several signals. */
    private void voice(int v, double t0, double t1, int r) {
        double a = t0 + v * 1.37, b = t1 + v * 1.37, g0 = gate(a), g1 = gate(b), f0 = 118 + 6 * (v % 4) + 22 * Math.sin(a * 1.7);
        double[] vr = VR[v], vi = VI[v]; java.util.Arrays.fill(vr, 0); java.util.Arrays.fill(vi, 0);
        for (int h = 0; h < 6; h++) {
            double w = 2 * Math.PI * f0 * (3 + h * 3) / r, q = 0.5 / (1 + h * 0.6), c = Math.cos(vph[v][h]) * q, d = Math.sin(vph[v][h]) * q, wc = Math.cos(w), ws = Math.sin(w);
            vph[v][h] = Math.IEEEremainder(vph[v][h] + w * 63, 2 * Math.PI);
            if (g0 == 0 && g1 == 0) continue;
            for (int i = 0; i < 63; i++) { double e = g0 + (g1 - g0) * i / 63; vr[i] += c * e; vi[i] += d * e; double n = c * wc - d * ws; d = c * ws + d * wc; c = n; }
        }
    }
    private static double gate(double t) { return Math.max(0, Math.sin(t * 7.3) + 0.55 * Math.sin(t * 2.1)); }

    /** Called on each generator thread as it starts. */
    public volatile Runnable onThread;

    private void tx() {
        Runnable hook = onThread; if (hook != null) hook.run();
        byte[] p = new byte[1032]; int seq = 0, slot = 0; double t = 0; long t0 = System.nanoTime(), sent = 0; int r0 = 0;
        while (alive) {
            if (!running) { try { Thread.sleep(10); } catch (InterruptedException e) { return; } t0 = System.nanoTime(); sent = 0; seq = 0; continue; }
            if (System.currentTimeMillis() - lastPacket > 1200) { running = false; mox = false; continue; } // watchdog
            int r = rate; if (r != r0) { r0 = r; t0 = System.nanoTime(); sent = 0; }
            long due = (System.nanoTime() - t0) * r / 1000000000L;
            if (sent >= due) { try { Thread.sleep(1); } catch (InterruptedException e) { return; } continue; }
            if (due - sent > r / 4) { t0 = System.nanoTime(); sent = 0; }
            java.util.Arrays.fill(p, (byte) 0);
            p[0] = (byte) 0xEF; p[1] = (byte) 0xFE; p[2] = 1; p[3] = 6; Protocol.put32(p, 4, seq++);
            double g = mox ? -40 : gain - 14; // dBFS = dBm + gain - 14
            double nz = Math.pow(10, (noiseDbm + 10 * Math.log10(r / 2500.0) + g) / 20) / 1.41421356;
            Sig[] all = signals; int m = 0; Sig[] use = new Sig[all.length]; double[] amp = new double[all.length];
            for (Sig s : all) if (Math.abs(s.hz - rxHz) < r / 2.0 - 1000) { use[m] = s; amp[m++] = Math.pow(10, (s.dbm + g) / 20); }
            boolean clip = false; int ni = rnd.nextInt(NOISE.length);
            for (int f = 0; f < 2; f++) {
                int o = 8 + f * 512; p[o] = p[o + 1] = p[o + 2] = 0x7F;
                p[o + 3] = (byte) (slot << 3 | (jackKey ? 4 : 0) | (jackPtt || jackKey ? 1 : 0));
                int v = slot == 0 ? 0x1E000000 | 74 : slot == 1 ? 1005 << 16 | (mox && pa ? fwd : 0) : slot == 2 ? (mox && pa ? rev : 0) << 16 : 0;
                Protocol.put32(p, o + 4, v); slot = (slot + 1) % 4;
                double t1 = t + 63.0 / r;
                for (int i = 0; i < 63; i++) { X[i] = NOISE[ni++ & NOISE.length - 1] * nz; Y[i] = NOISE[ni++ & NOISE.length - 1] * nz; }
                java.util.Arrays.fill(made, false);
                for (int k = 0; k < m; k++) {
                    Sig s = use[k];
                    // One sine and cosine per block; samples in between come from rotating a vector.
                    double w = 2 * Math.PI * (s.hz - rxHz) / r, c = Math.cos(s.ph) * amp[k], d = Math.sin(s.ph) * amp[k], wc = Math.cos(w), ws = Math.sin(w);
                    s.ph = Math.IEEEremainder(s.ph + w * 63, 2 * Math.PI);
                    double e0 = 1, e1 = 1; int vc = 0;
                    if (s.type == 1) {
                        e0 = s.env; int bit = (int) ((t + s.hz * 0.001) * 12 % 40); double lim = 63.0 / r / 0.004;
                        e1 = s.env = Math.max(e0 - lim, Math.min(e0 + lim, CODE.charAt(bit) == '1' ? 1 : 0)); // 4 ms keying edges
                        if (e0 == 0 && e1 == 0) continue;
                    } else if (s.type >= 2) { vc = (int) (s.hz / 1000) % VOICES; if (!made[vc]) { made[vc] = true; voice(vc, t, t1, r); } }
                    double[] vr = VR[vc], vi = VI[vc];
                    for (int i = 0; i < 63; i++) {
                        if (s.type < 2) { double q = e0 + (e1 - e0) * i / 63; X[i] += c * q; Y[i] += d * q; }
                        else if (s.type == 2) { X[i] += c * vr[i] - d * vi[i]; Y[i] += d * vr[i] + c * vi[i]; }
                        else if (s.type == 3) { X[i] += c * vr[i] + d * vi[i]; Y[i] += d * vr[i] - c * vi[i]; }
                        else { double q = 1 + 0.6 * vr[i]; X[i] += c * q; Y[i] += d * q; }
                        double n = c * wc - d * ws; d = c * ws + d * wc; c = n;
                    }
                }
                t = t1;
                for (int i = 0; i < 63; i++) {
                    double x = X[i], y = Y[i];
                    // Radio convention: I = Re, Q = -Im.
                    int a = (int) Math.max(-8388607, Math.min(8388607, x * 8388607)), b = (int) Math.max(-8388607, Math.min(8388607, -y * 8388607));
                    if (Math.abs(a) > 8300000 || Math.abs(b) > 8300000) clip = true;
                    int q = o + 8 + i * 8;
                    p[q] = (byte) (a >> 16); p[q + 1] = (byte) (a >> 8); p[q + 2] = (byte) a; p[q + 3] = (byte) (b >> 16); p[q + 4] = (byte) (b >> 8); p[q + 5] = (byte) b;
                }
            }
            if (clip) { p[8 + 3] = (byte) (p[8 + 3] & 7); Protocol.put32(p, 8 + 4, 0x1F000000 | 74); }
            sent += 126;
            try { sock.send(new DatagramPacket(p, p.length, peer)); } catch (Exception e) { if (!alive) return; }
        }
    }
}
