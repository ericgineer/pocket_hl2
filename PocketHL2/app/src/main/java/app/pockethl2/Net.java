package app.pockethl2;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import app.pockethl2.core.Protocol;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Finds the radio on any interface and opens sockets on the right one. This matters because Android
 * sends ordinary traffic to mobile data or Wi-Fi, never to a USB Ethernet link that has no internet.
 */
final class Net {
    private static final class Port { InterfaceAddress a; NetworkInterface nif; Network net; }
    private final ConnectivityManager cm;

    Net(Context c) { cm = c.getSystemService(ConnectivityManager.class); }

    private List<Port> ports() {
        List<Port> l = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback() || n.isPointToPoint()) continue;
                for (InterfaceAddress a : n.getInterfaceAddresses()) {
                    if (!(a.getAddress() instanceof Inet4Address)) continue;
                    Port p = new Port(); p.a = a; p.nif = n; p.net = networkOf(n.getName());
                    if (n.getName().startsWith("eth") || n.getName().startsWith("usb")) l.add(0, p); else l.add(p);
                }
            }
        } catch (Exception ignored) { }
        return l;
    }

    @SuppressWarnings("deprecation")
    private Network networkOf(String name) {
        for (Network n : cm.getAllNetworks()) { LinkProperties p = cm.getLinkProperties(n); if (p != null && name.equals(p.getInterfaceName())) return n; }
        return null; // a tethered link is not a "network" to Android; binding to its address is enough
    }

    private DatagramSocket open(Port p) throws Exception {
        DatagramSocket s = new DatagramSocket(null);
        s.setReuseAddress(true);
        if (p != null) {
            if (p.net != null) p.net.bindSocket(s);
            s.bind(new InetSocketAddress(p.a.getAddress(), 0));
        } else s.bind(null);
        return s;
    }

    DatagramSocket socketFor(InetAddress ip) throws Exception {
        for (Port p : ports()) if (same(p.a.getAddress().getAddress(), ip.getAddress(), p.a.getNetworkPrefixLength())) return open(p);
        for (Port p : ports()) if (p.nif.getName().startsWith("eth")) return open(p);
        return open(null);
    }

    private static boolean same(byte[] a, byte[] b, int bits) {
        if (a.length != b.length) return false;
        for (int i = 0; i < bits; i++) if (((a[i / 8] ^ b[i / 8]) & (0x80 >> (i % 8))) != 0) return false;
        return true;
    }

    List<Protocol.Found> discover() {
        Map<String, Protocol.Found> hit = new LinkedHashMap<>();
        byte[] q = Protocol.discovery();
        for (Port p : ports()) {
            try (DatagramSocket s = open(p)) {
                s.setBroadcast(true); s.setSoTimeout(150);
                List<InetAddress> to = new ArrayList<>();
                if (p.a.getBroadcast() != null) to.add(p.a.getBroadcast());
                to.add(InetAddress.getByAddress(new byte[]{-1, -1, -1, -1}));
                byte[] b = new byte[256];
                long end = System.currentTimeMillis() + 1300, next = 0;
                while (System.currentTimeMillis() < end) {
                    if (System.currentTimeMillis() > next) {
                        next = System.currentTimeMillis() + 400;
                        for (InetAddress a : to) try { s.send(new DatagramPacket(q, q.length, a, Protocol.PORT)); } catch (Exception ignored) { }
                    }
                    DatagramPacket d = new DatagramPacket(b, b.length);
                    try { s.receive(d); } catch (SocketTimeoutException e) { continue; }
                    Protocol.Found f = Protocol.parseDiscovery(b, d.getLength());
                    if (f != null) { f.ip = d.getAddress().getHostAddress(); hit.put(f.mac, f); }
                }
            } catch (Exception ignored) { }
            if (!hit.isEmpty()) break;
        }
        return new ArrayList<>(hit.values());
    }

    /** Says what is wrong in terms of what the user can do about it. */
    String explain() {
        boolean wired = false, wiredIp = false;
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) if (n.getName().startsWith("eth") || n.getName().startsWith("usb")) {
                wired = true;
                for (InterfaceAddress a : n.getInterfaceAddresses()) if (a.getAddress() instanceof Inet4Address) wiredIp = true;
            }
        } catch (Exception ignored) { }
        if (wiredIp) return "The Ethernet adapter is working, but no radio answered. Turn the radio off, wait two seconds, turn it on, and search again after ten seconds.";
        if (wired) return "The Ethernet adapter is plugged in but has no address yet. Turn on Ethernet tethering, then power the radio off and on.";
        return "No radio answered, and the phone has no working Ethernet link. Plug in the adapter, turn on Ethernet tethering, then power the radio off and on. Over Wi-Fi, the phone and radio must be on the same network.";
    }
}
