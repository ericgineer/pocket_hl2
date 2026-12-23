package app.pockethl2.core;

/** openHPSDR protocol 1 packets as used by the Hermes-Lite 2. */
public final class Protocol {
    public static final int PORT = 1024, SIZE = 1032;

    /** Values sent to the radio in the command-and-control bytes. */
    public static final class Control {
        public volatile long rxHz = 7200000, txHz = 7200000;
        public volatile int rate = 192000, filterBits, lnaGain = 20, drive; // drive 0-15
        public volatile boolean mox, txAllowed;
        private int cycle;
    }

    /** Values reported by the radio. */
    public static final class Status {
        public volatile boolean ptt, key, overload;
        public volatile int temperature, forward, reverse, current, gateware;
        public volatile boolean txInhibited;
        public double celsius() { return (3.26 * temperature / 4096.0 - 0.5) / 0.01; }
        public static double watts(int adc) { double v = Math.max(0, adc - 6) / 4095.0 * 3.3; return v * v / 1.5; }
        public double forwardW() { return watts(Math.max(forward, reverse)); }
        public double reverseW() { return watts(Math.min(forward, reverse)); }
        public double swr() {
            double f = forwardW(), r = reverseW();
            if (f < 0.05) return 1;
            double g = Math.min(0.99, Math.sqrt(r / f));
            return (1 + g) / (1 - g);
        }
    }

    public static byte[] discovery() { byte[] b = new byte[63]; b[0] = (byte) 0xEF; b[1] = (byte) 0xFE; b[2] = 2; return b; }

    public static byte[] startStop(boolean run) {
        byte[] b = new byte[64];
        b[0] = (byte) 0xEF; b[1] = (byte) 0xFE; b[2] = 4; b[3] = (byte) (run ? 1 : 0); // watchdog stays enabled
        return b;
    }

    public static final class Found {
        public String mac = "", ip = ""; public int gateware, minor, board; public boolean busy;
        public boolean hl2() { return board == 6 && gateware >= 40; }
    }

    public static Found parseDiscovery(byte[] b, int len) {
        if (len < 11 || (b[0] & 255) != 0xEF || (b[1] & 255) != 0xFE || (b[2] != 2 && b[2] != 3)) return null;
        Found f = new Found();
        f.busy = b[2] == 3;
        StringBuilder s = new StringBuilder();
        for (int i = 3; i < 9; i++) s.append(i > 3 ? ":" : "").append(String.format("%02X", b[i] & 255));
        f.mac = s.toString();
        f.gateware = b[9] & 255; f.board = b[10] & 255; f.minor = len > 0x15 ? b[0x15] & 255 : 0;
        return f;
    }

    /** Builds one host-to-radio packet with 126 transmit samples (zeros when iq is null). */
    public static void build(byte[] p, int seq, Control c, double[] re, double[] im, int off, double scale) {
        java.util.Arrays.fill(p, (byte) 0);
        p[0] = (byte) 0xEF; p[1] = (byte) 0xFE; p[2] = 1; p[3] = 2;
        put32(p, 4, seq);
        for (int f = 0; f < 2; f++) {
            int o = 8 + f * 512;
            p[o] = p[o + 1] = p[o + 2] = 0x7F;
            command(p, o + 3, c, f);
            if (re == null) continue;
            for (int i = 0; i < 63; i++) {
                int k = off + f * 63 + i, d = o + 8 + i * 8;
                // The HL2 mixers use the opposite spectral sense, hence the minus sign on Q.
                // The lowest bit stays clear: the gateware reads it as a CW key in CWX mode.
                int a = s16(re[k] * scale) & ~1, b = s16(-im[k] * scale) & ~1;
                p[d + 4] = (byte) (a >> 8); p[d + 5] = (byte) a;
                p[d + 6] = (byte) (b >> 8); p[d + 7] = (byte) b;
            }
        }
    }

    private static int s16(double v) { return (int) Math.max(-32767, Math.min(32767, Math.rint(v * 32766))); }

    private static void command(byte[] p, int o, Control c, int frame) {
        boolean mox = c.mox && c.txAllowed;
        int addr; int v = 0;
        if (frame == 0) {
            addr = 0;
            int speed = c.rate == 384000 ? 3 : c.rate == 192000 ? 2 : c.rate == 96000 ? 1 : 0;
            v = speed << 24 | (c.filterBits & 0x7F) << 17 | 1 << 2;  // one receiver, duplex on
        } else {
            switch (c.cycle++ % 9) {
                case 0: case 4: addr = 0x02; v = (int) c.rxHz; break;
                case 1: addr = 0x01; v = (int) c.txHz; break;
                case 2:
                    addr = 0x09;
                    // PA on only when transmitting is allowed; otherwise also lock the T/R relay in receive,
                    // so the key and PTT jacks cannot put a signal on the antenna.
                    v = c.txAllowed ? (c.drive & 15) << 28 | 1 << 19 : 1 << 18;
                    break;
                case 3: addr = 0x0A; v = 0x40 | clampGain(mox ? -12 : c.lnaGain); break;
                case 5: addr = 0x0E; v = 0xC0 << 8; break;           // hardware drops LNA gain while transmitting
                case 6: addr = 0x17; v = 20 << 8 | 40; break;        // PTT hang 20 ms, TX buffer 40 ms
                case 7: addr = 0x0F; v = 0; break;                   // CWX mode off, in case other software left it on
                default: addr = 0x10; v = 75 << 24; break;           // 300 ms hang for a key in the jack
            }
        }
        p[o] = (byte) (addr << 1 | (mox ? 1 : 0));
        put32(p, o + 1, v);
    }

    private static int clampGain(int db) { return Math.max(0, Math.min(60, db + 12)); }

    static void put32(byte[] p, int o, int v) { p[o] = (byte) (v >> 24); p[o + 1] = (byte) (v >> 16); p[o + 2] = (byte) (v >> 8); p[o + 3] = (byte) v; }
    static int get32(byte[] p, int o) { return (p[o] & 255) << 24 | (p[o + 1] & 255) << 16 | (p[o + 2] & 255) << 8 | (p[o + 3] & 255); }

    /** Decodes a radio-to-host packet. Returns samples stored at off (126), or 0 if it is not receive data. */
    public static int parse(byte[] p, int len, Status s, double[] re, double[] im, int off) {
        if (len != SIZE || (p[0] & 255) != 0xEF || (p[1] & 255) != 0xFE || p[2] != 1 || p[3] != 6) return 0;
        int n = 0;
        for (int f = 0; f < 2; f++) {
            int o = 8 + f * 512;
            if (p[o] != 0x7F || p[o + 1] != 0x7F || p[o + 2] != 0x7F) return 0;
            status(p, o + 3, s);
            for (int i = 0, d = o + 8; i < 63; i++, d += 8) {
                int a = p[d] << 16 | (p[d + 1] & 255) << 8 | (p[d + 2] & 255);
                int b = p[d + 3] << 16 | (p[d + 4] & 255) << 8 | (p[d + 5] & 255);
                re[off + n] = a / 8388608.0;
                im[off + n] = -b / 8388608.0;
                n++;
            }
        }
        return n;
    }

    private static void status(byte[] p, int o, Status s) {
        int c0 = p[o] & 255, d = get32(p, o + 1);
        s.ptt = (c0 & 1) != 0;
        if ((c0 & 0x80) != 0) return; // reply to a register request
        s.key = (c0 & 4) != 0;
        switch (c0 >> 3) {
            case 0: s.txInhibited = (d >> 25 & 1) == 0; if ((d >> 24 & 1) != 0) s.overload = true; s.gateware = d & 255; break;
            case 1: s.temperature = smooth(s.temperature, d >>> 16 & 0xFFF, 8); s.forward = smooth(s.forward, d & 0xFFF, 2); break;
            case 2: s.reverse = smooth(s.reverse, d >>> 16 & 0xFFF, 2); s.current = smooth(s.current, d & 0xFFF, 8); break;
            default: break;
        }
    }

    private static int smooth(int old, int v, int k) { return old == 0 ? v : old + (int) Math.rint((v - old) / (double) k); }
}
