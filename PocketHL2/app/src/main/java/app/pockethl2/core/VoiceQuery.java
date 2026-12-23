package app.pockethl2.core;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Turns a spoken request such as "play 40 meters" or "14.285" into something to tune to. */
public final class VoiceQuery {
    public BandPlan.Band band; public Memory memory; public long hz = -1;

    public static VoiceQuery parse(String q, List<Memory> saved) {
        VoiceQuery v = new VoiceQuery();
        if (q == null) return v;
        String s = q.toLowerCase(Locale.US).trim();
        Matcher m = Pattern.compile("(\\d+)\\s*-?\\s*(m|meter|meters|metre|metres)\\b").matcher(s);
        if (m.find()) for (BandPlan.Band b : BandPlan.BANDS) if (b.ham && b.name.equals(m.group(1))) { v.band = b; return v; }
        for (Memory x : saved) if (s.contains(x.name.toLowerCase(Locale.US)) || (s.length() > 2 && x.name.toLowerCase(Locale.US).contains(s))) { v.memory = x; return v; }
        for (BandPlan.Band b : BandPlan.BANDS) if (!b.ham && Pattern.compile("\\b" + b.name.toLowerCase(Locale.US) + "\\b").matcher(s).find()) { v.band = b; return v; }
        m = Pattern.compile("\\d[\\d ., ]*").matcher(s);
        if (m.find()) {
            String n = m.group().trim().replaceAll("[ ,]+", ".").replaceAll("\\.+$", "");
            v.hz = parseHz(n);
        }
        return v;
    }

    /** Accepts 14.285, 14285, 14.285.5 or 14285000. Returns -1 when outside the radio's range. */
    public static long parseHz(String s) {
        try {
            s = s.trim().replace(',', '.');
            int i = s.indexOf('.'), j = s.lastIndexOf('.');
            if (i != j) s = s.substring(0, i + 1) + s.substring(i + 1).replace(".", "");
            double v = Double.parseDouble(s), hz = v < 100 ? v * 1e6 : v < 100000 ? v * 1e3 : v;
            return hz >= 10000 && hz <= 38000000 ? Math.round(hz) : -1;
        } catch (RuntimeException x) { return -1; }
    }
}
