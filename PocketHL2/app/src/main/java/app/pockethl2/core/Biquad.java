package app.pockethl2.core;

final class Biquad {
    private double b0 = 1, b1, b2, a1, a2, z1, z2;

    static Biquad highPass(double f, double rate) {
        double w = 2 * Math.PI * f / rate, c = Math.cos(w), al = Math.sin(w) / 1.41421356, a0 = 1 + al;
        Biquad q = new Biquad();
        q.b0 = (1 + c) / 2 / a0; q.b1 = -(1 + c) / a0; q.b2 = q.b0; q.a1 = -2 * c / a0; q.a2 = (1 - al) / a0;
        return q;
    }

    static Biquad highShelf(double f, double gainDb, double rate) {
        double A = Math.pow(10, gainDb / 40), w = 2 * Math.PI * f / rate, c = Math.cos(w), al = Math.sin(w) / 1.41421356, s = 2 * Math.sqrt(A) * al;
        double a0 = (A + 1) - (A - 1) * c + s;
        Biquad q = new Biquad();
        q.b0 = A * ((A + 1) + (A - 1) * c + s) / a0;
        q.b1 = -2 * A * ((A - 1) + (A + 1) * c) / a0;
        q.b2 = A * ((A + 1) + (A - 1) * c - s) / a0;
        q.a1 = 2 * ((A - 1) - (A + 1) * c) / a0;
        q.a2 = ((A + 1) - (A - 1) * c - s) / a0;
        return q;
    }

    double run(double x) {
        double y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
}
