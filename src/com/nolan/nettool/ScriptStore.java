package com.nolan.nettool;

import java.util.ArrayList;
import java.util.List;

/** Saved shell scripts: model, serialization for SharedPreferences, and command building. Pure Java. */
public final class ScriptStore {
    public static final class Script {
        public String name;
        public String content;
        public Script(String n, String c) { name = n == null ? "" : n; content = c == null ? "" : c; }
    }

    public static List<Script> defaults() {
        List<Script> l = new ArrayList<Script>();
        l.add(new Script("开ADB5555", "setprop service.adb.tcp.port 5555\nstop adbd\nstart adbd"));
        l.add(new Script("查IP", "ifconfig\nip addr"));
        l.add(new Script("查进程", "ps"));
        l.add(new Script("重启adbd", "stop adbd\nstart adbd"));
        l.add(new Script("看logcat尾部", "logcat -d -t 200"));
        return l;
    }

    // Length-prefixed format so any name/content (newlines, quotes, unicode) round-trips:
    // <count>\n then per script: <nameLen> <contentLen>\n<name><content>
    public static String serialize(List<Script> list) {
        StringBuilder sb = new StringBuilder();
        sb.append(list.size()).append('\n');
        for (Script s : list) {
            sb.append(s.name.length()).append(' ').append(s.content.length()).append('\n');
            sb.append(s.name).append(s.content);
        }
        return sb.toString();
    }

    public static List<Script> deserialize(String data) {
        List<Script> l = new ArrayList<Script>();
        if (data == null || data.length() == 0) return l;
        try {
            int nl = data.indexOf('\n');
            int count = Integer.parseInt(data.substring(0, nl).trim());
            int pos = nl + 1;
            for (int i = 0; i < count; i++) {
                int eol = data.indexOf('\n', pos);
                String[] parts = data.substring(pos, eol).trim().split(" ");
                int nameLen = Integer.parseInt(parts[0]);
                int contentLen = Integer.parseInt(parts[1]);
                pos = eol + 1;
                String name = data.substring(pos, pos + nameLen); pos += nameLen;
                String content = data.substring(pos, pos + contentLen); pos += contentLen;
                l.add(new Script(name, content));
            }
        } catch (Exception e) {
            return new ArrayList<Script>();
        }
        return l;
    }

    /** Lines to send over Telnet, one by one. Skips blank lines and the shebang. */
    public static List<String> telnetLines(String content) {
        List<String> out = new ArrayList<String>();
        if (content == null) return out;
        String[] lines = content.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i == 0 && line.startsWith("#!")) continue;
            if (line.trim().length() == 0) continue;
            out.add(line);
        }
        return out;
    }

    /** One ADB shell command running the whole script: sh -c '<script>' with single-quote escaping. */
    public static String adbCommand(String content) {
        String body = content == null ? "" : content.replace("\r\n", "\n").replace('\r', '\n');
        if (body.startsWith("#!")) {
            int nl = body.indexOf('\n');
            body = nl >= 0 ? body.substring(nl + 1) : "";
        }
        return "sh -c '" + body.replace("'", "'\\''") + "'";
    }

    /** Safe file name for export/share, e.g. "开ADB5555.sh". */
    public static String fileName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("[\\\\/:*?\"<>|\\s]+", "_");
        if (n.length() == 0) n = "script";
        if (!n.toLowerCase().endsWith(".sh")) n += ".sh";
        return n;
    }

    /** Script name from an imported file name: strip directory and .sh/.txt extension. */
    public static String nameFromFile(String fileName) {
        String n = fileName == null ? "" : fileName;
        int slash = Math.max(n.lastIndexOf('/'), n.lastIndexOf('\\'));
        if (slash >= 0) n = n.substring(slash + 1);
        String low = n.toLowerCase();
        if (low.endsWith(".sh")) n = n.substring(0, n.length() - 3);
        else if (low.endsWith(".txt")) n = n.substring(0, n.length() - 4);
        n = n.trim();
        return n.length() == 0 ? "导入脚本" : n;
    }
}
