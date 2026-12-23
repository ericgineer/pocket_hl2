package app.pockethl2.core;

import java.util.HashMap;
import java.util.Map;

/** Generates a click-free CW envelope from typed text or an on-screen key. */
public final class CwKeyer {
    private static final Map<Character, String> M = new HashMap<>();
    static {
        String[] t = ("A.- B-... C-.-. D-.. E. F..-. G--. H.... I.. J.--- K-.- L.-.. M-- N-. O--- P.--. Q--.- R.-. S... T- U..- V...- W.-- X-..- Y-.-- Z--.. "
            + "0----- 1.---- 2..--- 3...-- 4....- 5..... 6-.... 7--... 8---.. 9----. /-..-. ?..--.. ,--..-- =-...- +.-.-. @.--.-.").split(" ");
        for (String s : t) M.put(s.charAt(0), s.substring(1));
        M.put('.', ".-.-.-"); M.put('-', "-....-");
    }
    private final double rate;
    private final double[] rise;
    private final StringBuilder text = new StringBuilder();
    private String sym = "";
    private int symPos, remain;
    private boolean elemOn, inGap;
    private int ramp;
    private volatile boolean key;
    public volatile int wpm = 18;

    public CwKeyer(double rate) {
        this.rate = rate;
        rise = new double[(int) (rate * 0.006)];
        for (int i = 0; i < rise.length; i++) rise[i] = 0.5 - 0.5 * Math.cos(Math.PI * (i + 0.5) / rise.length);
    }

    public synchronized void send(String s) { text.append(s.toUpperCase(java.util.Locale.US)); }
    public synchronized void stop() { text.setLength(0); sym = ""; symPos = 0; remain = 0; elemOn = false; inGap = false; }
    public void key(boolean down) { key = down; }
    public synchronized boolean busy() { return key || text.length() > 0 || symPos < sym.length() || remain > 0 || ramp > 0; }
    public synchronized String pending() { return text.toString(); }

    /** Fills out with an envelope between 0 and 1. */
    public synchronized void fill(double[] out, int n) {
        for (int i = 0; i < n; i++) {
            if (remain <= 0) nextElement();
            boolean on = key || (elemOn && remain > 0);
            if (remain > 0) remain--;
            if (on && ramp < rise.length) ramp++;
            else if (!on && ramp > 0) ramp--;
            out[i] = ramp == 0 ? 0 : rise[ramp - 1];
        }
    }

    private void nextElement() {
        int dit = (int) (rate * 1.2 / wpm);
        if (elemOn) { elemOn = false; remain = dit; return; }
        if (symPos < sym.length()) { elemOn = true; remain = sym.charAt(symPos++) == '-' ? 3 * dit : dit; return; }
        if (!sym.isEmpty()) { sym = ""; symPos = 0; remain = 2 * dit; return; } // one dit already sent: 3 in total
        while (text.length() > 0) {
            char c = text.charAt(0);
            text.deleteCharAt(0);
            if (c == ' ') { remain = 4 * dit; return; } // 7 in total
            String s = M.get(c);
            if (s != null) { sym = s; symPos = 1; elemOn = true; remain = s.charAt(0) == '-' ? 3 * dit : dit; return; }
        }
    }
}
