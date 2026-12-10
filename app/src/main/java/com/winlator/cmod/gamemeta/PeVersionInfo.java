package com.winlator.cmod.gamemeta;

import java.io.File;
import java.io.RandomAccessFile;

/** Membaca ProductName / FileDescription dari resource versi (.rsrc) sebuah file exe Windows. */
public class PeVersionInfo {
    private static final int MAX_RSRC = 24 * 1024 * 1024;

    public static String productName(File exe) {
        byte[] rsrc = readRsrc(exe);
        if (rsrc == null) return null;
        String value = find(rsrc, "ProductName");
        if (value == null || value.trim().isEmpty()) value = find(rsrc, "FileDescription");
        return value;
    }

    private static byte[] readRsrc(File exe) {
        try (RandomAccessFile f = new RandomAccessFile(exe, "r")) {
            if (f.length() < 1024) return null;
            byte[] dos = new byte[64];
            f.readFully(dos);
            if (dos[0] != 'M' || dos[1] != 'Z') return null;
            int peOff = le32(dos, 0x3C);
            if (peOff <= 0 || peOff > f.length() - 256) return null;

            byte[] hdr = new byte[24];
            f.seek(peOff);
            f.readFully(hdr);
            if (hdr[0] != 'P' || hdr[1] != 'E') return null;
            int numSections = le16(hdr, 6);
            int optSize = le16(hdr, 20);

            f.seek(peOff + 24 + optSize);
            byte[] sec = new byte[40];
            for (int i = 0; i < numSections && i < 96; i++) {
                f.readFully(sec);
                int end = 0;
                while (end < 8 && sec[end] != 0) end++;
                String name = new String(sec, 0, end, "US-ASCII");
                if (name.equals(".rsrc")) {
                    int rawSize = le32(sec, 16);
                    int rawPtr = le32(sec, 20);
                    if (rawSize <= 0 || rawPtr <= 0 || rawPtr >= f.length()) return null;
                    int size = (int)Math.min(Math.min(rawSize, MAX_RSRC), f.length() - rawPtr);
                    byte[] data = new byte[size];
                    f.seek(rawPtr);
                    f.readFully(data);
                    return data;
                }
            }
        }
        catch (Exception e) {}
        return null;
    }

    // Cari "<key>\0" dalam UTF-16LE, lewati padding nol, lalu baca nilai sampai terminator.
    private static String find(byte[] d, String key) {
        byte[] pat = new byte[(key.length() + 1) * 2];
        for (int i = 0; i < key.length(); i++) pat[i * 2] = (byte)key.charAt(i);

        int idx = indexOf(d, pat);
        if (idx < 0) return null;
        int p = idx + pat.length;
        while (p + 1 < d.length && d[p] == 0 && d[p + 1] == 0) p += 2;

        StringBuilder sb = new StringBuilder();
        while (p + 1 < d.length && sb.length() < 200) {
            int ch = (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8);
            if (ch == 0) break;
            sb.append((char)ch);
            p += 2;
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static int indexOf(byte[] d, byte[] pat) {
        outer:
        for (int i = 0; i <= d.length - pat.length; i++) {
            for (int j = 0; j < pat.length; j++) if (d[i + j] != pat[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static int le16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }

    private static int le32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }
}
