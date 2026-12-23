package android.graphics;
public class Bitmap { public enum Config { ARGB_8888 } public java.awt.image.BufferedImage b; public static Bitmap createBitmap(int w, int h, Config c) { Bitmap x = new Bitmap(); x.b = new java.awt.image.BufferedImage(w, h, 2); return x; } public void setPixels(int[] p, int o, int st, int x, int y, int w, int h) { b.setRGB(x, y, w, h, p, o, st); } }
