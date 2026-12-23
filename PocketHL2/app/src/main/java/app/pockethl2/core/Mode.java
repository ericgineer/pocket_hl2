package app.pockethl2.core;

public enum Mode {
    LSB, USB, CWL, CWU, AM, SAM, FM, DIGL, DIGU;

    public boolean cw() { return this == CWL || this == CWU; }
    /** +1 when audio sits above the dial, -1 when below, 0 when both sides are used. */
    public int side() {
        switch (this) {
            case USB: case CWU: case DIGU: return 1;
            case LSB: case CWL: case DIGL: return -1;
            default: return 0;
        }
    }
    public String label() { return this == CWU ? "CW" : this == CWL ? "CW-R" : this == DIGU ? "DIG-U" : this == DIGL ? "DIG-L" : name(); }

    /** Selectable receive bandwidths in Hz, narrow to wide. */
    public int[] widths() {
        switch (this) {
            case CWL: case CWU: return new int[]{100, 250, 400, 500, 800};
            case AM: case SAM: return new int[]{4000, 6000, 8000, 10000, 16000};
            case FM: return new int[]{8000, 11000, 16000};
            case DIGL: case DIGU: return new int[]{500, 1000, 2000, 3000, 4000};
            default: return new int[]{1800, 2100, 2400, 2700, 3000, 3600};
        }
    }
    public int defaultWidth() {
        switch (this) {
            case CWL: case CWU: return 500;
            case AM: case SAM: return 6000;
            case FM: return 11000;
            case DIGL: case DIGU: return 3000;
            default: return 2700;
        }
    }
    public int defaultStep() { return cw() ? 10 : this == AM || this == SAM || this == FM ? 1000 : 100; }
}
