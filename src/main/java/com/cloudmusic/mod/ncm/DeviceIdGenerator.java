package com.cloudmusic.mod.ncm;

import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Generate a device fingerprint from OS + MAC address for anonymous registration.
 * Simplified — no JNA dependency (skips CPU registry key).
 */
public class DeviceIdGenerator {

    private static final String SALT = "Would you rather watch a tree grow or a knee grow";

    public static String generate() {
        try {
            String fp = collect();
            MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
            sha256.update(SALT.getBytes(StandardCharsets.UTF_8));
            sha256.update(fp.getBytes(StandardCharsets.UTF_8));
            return bytesToHex(sha256.digest()).substring(0, 51);
        } catch (Exception e) {
            // Fallback: random-ish but deterministic
            return bytesToHex(System.getProperty("user.name").getBytes()).substring(0, 51);
        }
    }

    private static String collect() {
        Map<String, String> props = new LinkedHashMap<>();
        props.put("OS", System.getProperty("os.name"));
        props.put("OSVersion", System.getProperty("os.version"));
        props.put("Arch", System.getProperty("os.arch"));
        try {
            java.util.Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                try {
                    byte[] mac = ni.getHardwareAddress();
                    if (!ni.isUp() || mac == null) continue;
                    props.put("MAC#" + ni.getIndex(), macToHex(mac));
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
        StringBuilder sb = new StringBuilder();
        props.forEach((k, v) -> sb.append(k).append("=").append(v).append("\n"));
        return sb.substring(0, Math.max(0, sb.length() - 1));
    }

    private static String macToHex(byte[] mac) {
        StringBuilder sb = new StringBuilder();
        for (byte b : mac) sb.append(String.format("%02X", b));
        return sb.toString();
    }

    private static String bytesToHex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (byte b : data) sb.append(String.format("%02X", b & 0xFF));
        return sb.toString();
    }
}
