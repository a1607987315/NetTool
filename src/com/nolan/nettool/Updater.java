package com.nolan.nettool;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.regex.*;

/** Online update via GitHub Releases update.json (pure Java, no Android deps for offline tests). */
public class Updater {
    public static final String UPDATE_URL =
        "https://github.com/a1607987315/NetTool/releases/latest/download/update.json";

    public static class Info {
        public int versionCode;
        public String versionName = "";
        public String apkUrl = "";
        public String sha256 = "";
        public String changelog = "";
    }

    public interface Progress { void onProgress(int pct, long done, long total); }

    /** Parse update.json fields: versionCode, versionName, apkUrl, sha256. */
    public static Info parse(String json) throws IOException {
        if (json == null) throw new IOException("update.json 为空");
        Info i = new Info();
        Matcher m = Pattern.compile("\"versionCode\"\\s*:\\s*(\\d+)").matcher(json);
        if (!m.find()) throw new IOException("update.json 缺 versionCode");
        i.versionCode = Integer.parseInt(m.group(1));
        i.versionName = strField(json, "versionName");
        i.apkUrl = strField(json, "apkUrl");
        i.sha256 = strField(json, "sha256").toLowerCase();
        String cl = optStrField(json, "changelog");
        i.changelog = cl == null ? "" : cl.trim();
        if (!i.apkUrl.startsWith("https://")) throw new IOException("apkUrl 不是 https: " + i.apkUrl);
        if (!i.sha256.matches("[0-9a-f]{64}")) throw new IOException("sha256 格式不对");
        return i;
    }

public static String strField(String json, String key)
 throws IOException {
        String v = optStrField(json, key);
        if (v == null) throw new IOException("update.json 缺 " + key);
        return v;
    }

    /** Optional string field; null when absent. Handles JSON escapes. */
    public static String optStrField(String json, String key)
 throws IOException {
        Matcher m = Pattern.compile(
                "\"" + key + "\"\\s*:\\s*\"").matcher(json);
        if (!m.find()) return null;
        StringBuilder sb = new StringBuilder();
        int i = m.end();
        while (i < json.length()) {
            char c = json.charAt(i++);
            if (c == '"') return sb.toString();
            if (c == '\\' && i < json.length()) {
                char e = json.charAt(i++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'u':
                        if (i + 4 <= json.length()) {
                            try {
                                sb.append((char) Integer.parseInt(
                                        json.substring(i, i + 4), 16));
                            } catch (NumberFormatException ex) {
                                throw new IOException("update.json 的 " + key + " 转义不对");
                            }
                            i += 4;
                        }
                        break;
                    default: sb.append(e); break;
                }
            } else {
                sb.append(c);
            }
        }
        throw new IOException("update.json 的 " + key + " 没结束");
    }

    public static boolean isNewer(Info i, int curVersionCode) {
        return i != null && i.versionCode > curVersionCode;
    }

    public static Info fetch(String url) throws IOException {
        HttpURLConnection c = open(url);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("检查更新 HTTP " + code);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            InputStream in = c.getInputStream(); byte[] buf = new byte[4096]; int r;
            while ((r = in.read(buf)) > 0) {
                o.write(buf, 0, r);
                if (o.size() > 65536) throw new IOException("update.json 太大");
            }
            in.close();
            return parse(new String(o.toByteArray(), "UTF-8"));
        } finally { c.disconnect(); }
    }

    /** Download APK to dest, return its sha256 hex. Follows GitHub redirects. */
    public static String download(String url, File dest, Progress prog) throws IOException {
        HttpURLConnection c = open(url);
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new IOException("下载 APK HTTP " + code);
            long total = c.getContentLengthLong();
            MessageDigest md;
            try { md = MessageDigest.getInstance("SHA-256"); }
            catch (Exception e) { throw new IOException(e); }
            InputStream in = c.getInputStream();
            FileOutputStream out = new FileOutputStream(dest);
            byte[] buf = new byte[65536]; int r; long done = 0; int lastPct = -1;
            try {
                while ((r = in.read(buf)) > 0) {
                    out.write(buf, 0, r); md.update(buf, 0, r); done += r;
                    if (done > 256L * 1024 * 1024) throw new IOException("APK 太大（>256MB）");
                    if (prog != null && total > 0) {
                        int pct = (int) (done * 100 / total);
                        if (pct != lastPct && pct % 10 == 0) { lastPct = pct; prog.onProgress(pct, done, total); }
                    }
                }
            } finally { out.close(); in.close(); }
            if (prog != null) prog.onProgress(100, done, total > 0 ? total : done);
            return hex(md.digest());
        } finally { c.disconnect(); }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "NetTool-Android");
        return c;
    }

    public static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    public static String sha256Hex(byte[] data) {
        try { return hex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch (Exception e) { return ""; }
    }
}
