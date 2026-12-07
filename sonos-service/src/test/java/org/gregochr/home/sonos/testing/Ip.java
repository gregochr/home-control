package org.gregochr.home.sonos.testing;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** Builds addresses from numbers, so a test can name a refused range without writing a dotted literal. */
public final class Ip {

    private Ip() {
    }

    /** An IPv4 address from its four octets. */
    public static InetAddress v4(int first, int second, int third, int fourth) {
        try {
            return InetAddress.getByAddress(new byte[] {(byte) first, (byte) second, (byte) third, (byte) fourth});
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }

    /** An address in the documentation range 192.0.2.0/24. */
    public static InetAddress doc(int last) {
        return v4(192, 0, 2, last);
    }

    /** An IPv6 documentation address whose last byte is given. */
    public static InetAddress v6(int last) {
        byte[] bytes = new byte[16];
        bytes[0] = 0x20;
        bytes[1] = 0x01;
        bytes[2] = 0x0d;
        bytes[3] = (byte) 0xb8;
        bytes[15] = (byte) last;
        try {
            return InetAddress.getByAddress(bytes);
        } catch (UnknownHostException e) {
            throw new IllegalStateException(e);
        }
    }
}
