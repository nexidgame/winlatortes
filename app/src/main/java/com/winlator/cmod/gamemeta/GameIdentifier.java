package com.winlator.cmod.gamemeta;

import com.winlator.cmod.container.Shortcut;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mengenali game dari sebuah shortcut. Urutan petunjuk (paling akurat dulu):
 * 1. steam_appid.txt / appmanifest_*.acf (Steam)   2. goggame-*.info (GOG)
 * 3. ProductName di exe   4. nama folder game   5. nama file exe / shortcut
 */
public class GameIdentifier {
    public static class Hint {
        public int steamAppId;
        public String steamName;               // nama resmi dari appmanifest bila ada
        public String source = "";
        public String userName;                // nama yang diketik pengguna di dialog shortcut (petunjuk paling kuat)
        public String exeName;                 // mis. speed.exe (untuk membedakan versi game)
        public final List<String> names = new ArrayList<>();   // kandidat nama, urut dari yang paling tepercaya

        void addName(String n) {
            if (n == null) return;
            n = n.trim();
            if (n.length() < 2) return;
            for (String x : names) if (x.equalsIgnoreCase(n)) return;
            names.add(n);
        }
    }

    private static final Set<String> GENERIC_DIRS = new HashSet<>(Arrays.asList(
            "bin", "bin32", "bin64", "binaries", "win64", "win32", "x64", "x86", "game", "games", "release",
            "shipping", "retail", "program files", "program files (x86)", "steamapps", "common", "drive_c",
            "windows", "system32", "data", "content", "app", "application", "client", "launcher", "engine",
            "build", "dist", "install", "installed", "users", "xuser", "downloads", "download", "desktop",
            "documents", "storage", "emulated", "0", "sdcard", "pc", "apps", "wine"));

    private static final Pattern WIN_EXE = Pattern.compile("([A-Za-z]):\\\\([^\"]*?\\.exe)", Pattern.CASE_INSENSITIVE);

    private static class WinPath {
        char drive;
        List<String> dirs = new ArrayList<>();
        String exeName;
    }

    public static Hint identify(Shortcut sc) {
        Hint hint = new Hint();
        String typed = sc.getExtra("nameHint");
        if (typed != null && !typed.trim().isEmpty()) {
            hint.userName = typed.trim();
            hint.addName(hint.userName);
        }
        WinPath wp = parseWinPath(sc.path);
        if (wp != null) hint.exeName = wp.exeName;
        File exe = wp != null ? resolveExe(sc, wp) : null;

        if (exe != null) {
            scanAncestors(exe, hint);
            String product = PeVersionInfo.productName(exe);
            if (isUsableName(product)) {
                hint.addName(cleanName(product));
                if (hint.source.isEmpty()) hint.source = "exe";
            }
        }
        if (wp != null) {
            hint.addName(folderName(wp.dirs));
            hint.addName(cleanName(stripExe(wp.exeName)));
        }
        hint.addName(cleanName(sc.name));
        if (hint.source.isEmpty()) hint.source = "name";
        return hint;
    }

    // ---------------------------------------------------------------
    // Path Windows -> File Linux (lewat dosdevices, tidak peka huruf besar/kecil)
    // ---------------------------------------------------------------
    private static WinPath parseWinPath(String path) {
        if (path == null) return null;
        Matcher m = WIN_EXE.matcher(path.replace("\\\\", "\\"));
        if (!m.find()) return null;
        WinPath wp = new WinPath();
        wp.drive = Character.toLowerCase(m.group(1).charAt(0));
        String[] segs = m.group(2).split("\\\\");
        for (int i = 0; i < segs.length; i++) {
            if (segs[i].isEmpty()) continue;
            if (i == segs.length - 1) wp.exeName = segs[i];
            else wp.dirs.add(segs[i]);
        }
        return wp.exeName == null ? null : wp;
    }

    private static File resolveExe(Shortcut sc, WinPath wp) {
        try {
            File root = sc.container.getRootDir();
            File base = new File(root, ".wine/dosdevices/" + wp.drive + ":");
            if (!base.exists() && wp.drive == 'c') base = new File(root, ".wine/drive_c");
            if (!base.exists()) return null;

            File cur = base;
            for (String seg : wp.dirs) {
                cur = childIgnoreCase(cur, seg);
                if (cur == null) return null;
            }
            cur = childIgnoreCase(cur, wp.exeName);
            return cur != null && cur.isFile() ? cur : null;
        }
        catch (Exception e) {
            return null;
        }
    }

    private static File childIgnoreCase(File dir, String name) {
        File direct = new File(dir, name);
        if (direct.exists()) return direct;
        File[] files = dir.listFiles();
        if (files == null) return null;
        for (File f : files) if (f.getName().equalsIgnoreCase(name)) return f;
        return null;
    }

    // ---------------------------------------------------------------
    // Petunjuk dari file di folder game
    // ---------------------------------------------------------------
    private static void scanAncestors(File exe, Hint hint) {
        File dir = exe.getParentFile();
        String prevName = null;
        for (int depth = 0; dir != null && depth < 7; depth++) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    String n = f.getName().toLowerCase(Locale.ROOT);
                    if (n.equals("steam_appid.txt") && hint.steamAppId == 0) {
                        int id = parseInt(firstLine(f));
                        if (id > 0) { hint.steamAppId = id; hint.source = "steam_appid.txt"; }
                    }
                    else if (n.startsWith("goggame-") && n.endsWith(".info")) {
                        try {
                            JSONObject o = new JSONObject(readAll(f, 64 * 1024));
                            String name = o.optString("name", "");
                            if (!name.isEmpty()) {
                                hint.addName(cleanName(name));
                                if (hint.source.isEmpty()) hint.source = "gog";
                            }
                        }
                        catch (Exception e) {}
                    }
                }
            }

            // steamapps/common/<installdir>/... -> cocokkan installdir dengan appmanifest_*.acf
            File parent = dir.getParentFile();
            if (prevName != null && dir.getName().equalsIgnoreCase("common") && parent != null
                    && parent.getName().equalsIgnoreCase("steamapps")) {
                readSteamManifest(parent, prevName, hint);
            }
            prevName = dir.getName();
            dir = parent;
        }
    }

    private static void readSteamManifest(File steamapps, String installDir, Hint hint) {
        File[] files = steamapps.listFiles();
        if (files == null) return;
        Pattern kv = Pattern.compile("\"(\\w+)\"\\s+\"([^\"]*)\"");
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (!n.startsWith("appmanifest_") || !n.endsWith(".acf")) continue;
            try {
                String appId = null, name = null, dirName = null;
                for (String line : readAll(f, 256 * 1024).split("\n")) {
                    Matcher m = kv.matcher(line);
                    if (!m.find()) continue;
                    String key = m.group(1);
                    if (key.equals("appid") && appId == null) appId = m.group(2);
                    else if (key.equals("name") && name == null) name = m.group(2);
                    else if (key.equals("installdir") && dirName == null) dirName = m.group(2);
                }
                if (dirName != null && dirName.equalsIgnoreCase(installDir)) {
                    int id = parseInt(appId);
                    if (id > 0) {
                        hint.steamAppId = id;
                        hint.steamName = name;
                        hint.source = "steam_manifest";
                        if (name != null) hint.addName(cleanName(name));
                        return;
                    }
                }
            }
            catch (Exception e) {}
        }
    }

    // ---------------------------------------------------------------
    // Pembersihan nama
    // ---------------------------------------------------------------
    private static boolean isUsableName(String s) {
        if (s == null) return false;
        String t = s.trim();
        if (t.length() < 2 || t.length() > 100) return false;
        String l = t.toLowerCase(Locale.ROOT);
        if (l.contains("microsoft") || l.contains("windows") || l.contains("unity player")) return false;
        String[] bad = {"unity", "unreal engine", "setup", "installer", "launcher", "game", "application", "unknown", "wine", "product name"};
        for (String b : bad) if (l.equals(b)) return false;
        return true;
    }

    private static String stripExe(String name) {
        if (name == null) return "";
        String n = name.replaceAll("(?i)\\.exe$", "");
        return n.replaceAll("(?i)[-_ ]?(win64|win32|x64|x86)?[-_ ]?(shipping|retail)$", "");
    }

    private static String folderName(List<String> dirs) {
        int checked = 0;
        for (int i = dirs.size() - 1; i >= 0 && checked < 4; i--, checked++) {
            String d = dirs.get(i);
            if (GENERIC_DIRS.contains(d.toLowerCase(Locale.ROOT))) continue;
            String c = cleanName(d);
            if (c.length() >= 2) return c;
        }
        return null;
    }

    public static String cleanName(String s) {
        if (s == null) return "";
        s = s.replaceAll("\\[[^\\]]*\\]|\\([^)]*\\)", " ");
        s = s.replaceAll("[\u2122\u00AE\u00A9]", "");
        s = s.replace('_', ' ').replace('-', ' ');
        s = s.replaceAll("(?i)\\bv?\\d+(\\.\\d+){1,3}\\b", " ");
        s = s.replaceAll("(?i)\\b(x64|x86|win64|win32|shipping|retail|gog|repack|fitgirl|dodi|codex|skidrow|setup|portable)\\b", " ");
        s = s.replace('.', ' ');
        s = s.replaceAll("(?<=[a-z])(?=[A-Z])", " ");
        s = s.replaceAll("(?<=[A-Za-z])(?=\\d)", " ");
        s = s.replaceAll("\\s+", " ").trim();
        return s;
    }

    // ---------------------------------------------------------------
    // Util berkas
    // ---------------------------------------------------------------
    private static String firstLine(File f) {
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            return r.readLine();
        }
        catch (Exception e) {
            return null;
        }
    }

    private static String readAll(File f, int max) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null && sb.length() < max) sb.append(line).append('\n');
        }
        return sb.toString();
    }

    private static int parseInt(String s) {
        if (s == null) return 0;
        try { return Integer.parseInt(s.trim()); }
        catch (NumberFormatException e) { return 0; }
    }
}
