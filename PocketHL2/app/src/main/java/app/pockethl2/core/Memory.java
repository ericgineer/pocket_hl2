package app.pockethl2.core;

public final class Memory {
    public String name; public long hz; public Mode mode;
    public Memory(String n, long hz, Mode m) { name = n; this.hz = hz; mode = m; }

    public static java.util.List<Memory> defaults() {
        java.util.List<Memory> l = new java.util.concurrent.CopyOnWriteArrayList<>();
        l.add(new Memory("WWV 5 MHz", 5000000, Mode.AM));
        l.add(new Memory("WWV 10 MHz", 10000000, Mode.AM));
        l.add(new Memory("WWV 15 MHz", 15000000, Mode.AM));
        l.add(new Memory("CHU Canada", 7850000, Mode.USB));
        l.add(new Memory("75 m AM window", 3885000, Mode.AM));
        l.add(new Memory("40 m AM window", 7290000, Mode.AM));
        l.add(new Memory("20 m 14.300 nets", 14300000, Mode.USB));
        l.add(new Memory("10 m calling", 28400000, Mode.USB));
        return l;
    }
}
