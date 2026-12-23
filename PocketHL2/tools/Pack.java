import com.android.apksig.*; import java.io.*; import java.security.*; import java.security.cert.X509Certificate; import java.util.*; import java.util.zip.*;
/** Adds classes.dex to an aapt2 package, aligns it, signs it, and verifies the result. Args: base.apk classes.dex keystore out.apk */
public class Pack {
    static class Cnt extends FilterOutputStream { long n; Cnt(OutputStream o) { super(o); } public void write(int b) throws IOException { out.write(b); n++; } public void write(byte[] b, int o, int l) throws IOException { out.write(b, o, l); n += l; } }
    public static void main(String[] a) throws Exception {
        LinkedHashMap<String, byte[]> m = new LinkedHashMap<>(); Set<String> stored = new HashSet<>();
        try (ZipFile z = new ZipFile(a[0])) { for (ZipEntry e : Collections.list(z.entries())) { m.put(e.getName(), z.getInputStream(e).readAllBytes()); if (e.getMethod() == ZipEntry.STORED) stored.add(e.getName()); } }
        m.put("classes.dex", new FileInputStream(a[1]).readAllBytes()); stored.add("resources.arsc");
        File t = File.createTempFile("pack", ".apk"); Cnt c = new Cnt(new BufferedOutputStream(new FileOutputStream(t))); 
        try (ZipOutputStream o = new ZipOutputStream(c)) { for (Map.Entry<String, byte[]> x : m.entrySet()) { ZipEntry e = new ZipEntry(x.getKey()); e.setTimeLocal(java.time.LocalDateTime.of(1981, 1, 1, 1, 1)); byte[] d = x.getValue();
            if (stored.contains(x.getKey())) { CRC32 q = new CRC32(); q.update(d); e.setMethod(ZipEntry.STORED); e.setSize(d.length); e.setCrc(q.getValue()); o.flush(); long at = c.n + 30 + x.getKey().length(); int pad = (int) ((4 - (at + 4) % 4) % 4); byte[] ex = new byte[4 + pad]; ex[0] = 0x35; ex[1] = (byte) 0xd9; ex[2] = (byte) pad; e.setExtra(ex); }
            o.putNextEntry(e); o.write(d); o.closeEntry(); } }
        KeyStore k = KeyStore.getInstance("PKCS12"); k.load(new FileInputStream(a[2]), "android".toCharArray());
        ApkSigner.SignerConfig s = new ApkSigner.SignerConfig.Builder("key", (PrivateKey) k.getKey("androiddebugkey", "android".toCharArray()), List.of((X509Certificate) k.getCertificate("androiddebugkey"))).build();
        new ApkSigner.Builder(List.of(s)).setInputApk(t).setOutputApk(new File(a[3])).setMinSdkVersion(26).setV1SigningEnabled(false).setV2SigningEnabled(true).setV3SigningEnabled(true).build().sign(); t.delete();
        ApkVerifier.Result r = new ApkVerifier.Builder(new File(a[3])).build().verify(); System.out.println("signature valid: " + r.isVerified() + "  v2 " + r.isVerifiedUsingV2Scheme() + "  v3 " + r.isVerifiedUsingV3Scheme()); for (Object e : r.getErrors()) System.out.println(e); if (!r.isVerified()) System.exit(1);
    }
}
