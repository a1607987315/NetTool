package com.nolan.nettool;

import java.util.*;

/** Path validation / shell command construction for APK install. Pure Java, unit-testable. */
public final class ApkInstall {
    private ApkInstall(){}

    /** Trim, strip surrounding quotes, expand common relative prefixes. */
    public static String normalize(String raw, boolean remote){
        if(raw==null) return "";
        String p=raw.trim();
        if(p.length()>=2 && ((p.startsWith("\"")&&p.endsWith("\"")) || (p.startsWith("'")&&p.endsWith("'"))))
            p=p.substring(1,p.length()-1).trim();
        if(p.startsWith("~/")) p=(remote?"/data/local/tmp/":"/sdcard/")+p.substring(2);
        else if(!remote && !p.startsWith("/")){
            // phone-local shortcuts: Download/x.apk -> /sdcard/Download/x.apk
            p="/sdcard/"+p;
        } else if(remote && !p.startsWith("/")){
            p="/data/local/tmp/"+p;
        }
        return p;
    }

    /** Returns error message, or null if path looks like an absolute .apk path. */
    public static String validate(String path){
        if(path==null||path.trim().length()==0) return "路径为空";
        for(int i=0;i<path.length();i++){
            char c=path.charAt(i);
            if(c=='\n'||c=='\r'||c==0) return "路径含换行/非法字符";
        }
        if(!path.startsWith("/")) return "请填绝对路径，如 /sdcard/Download/xxx.apk";
        if(!path.toLowerCase(Locale.US).endsWith(".apk")) return "路径应以 .apk 结尾";
        if(path.endsWith("/")) return "路径不能以 / 结尾";
        return null;
    }

    public static String fileName(String path){
        int k=path.lastIndexOf('/');
        String n=k>=0?path.substring(k+1):path;
        return n.length()==0?"nettool.apk":n;
    }

    /** Safe ASCII-only remote tmp destination (old adbd sync chokes on UTF-8 names). */
    public static String remoteTmpPath(String localPath){
        String raw=fileName(localPath);
        String n=raw.replaceAll("[^A-Za-z0-9._-]","_").replaceAll("_+","_");
        if(n.startsWith("_")||n.startsWith(".")) n="nettool"+n;
        if(n.replaceAll("[^A-Za-z0-9]","").length()<4)
            n="nettool-"+Integer.toHexString(raw.hashCode()&0xffff)+".apk";
        if(!n.toLowerCase(Locale.US).endsWith(".apk")) n=n+".apk";
        return "/data/local/tmp/"+n;
    }

    public static String shellQuote(String s){
        return "'"+s.replace("'","'\\''")+"'";
    }

    public static String pmInstallCommand(String remotePath){
        return "pm install -r "+shellQuote(remotePath)+" 2>&1; echo [pm-exit:$?]";
    }

    public static boolean installSucceeded(String output){
        return output!=null && output.contains("Success");
    }

    /** Most-recent-first history, deduped, capped. Stored newline-joined. */
    public static List<String> addHistory(String stored,String path,int cap){
        List<String> list=new ArrayList<String>();
        if(path!=null&&path.length()>0) list.add(path);
        if(stored!=null) for(String x:stored.split("\n")){
            String t=x.trim();
            if(t.length()>0&&!list.contains(t)&&list.size()<cap) list.add(t);
        }
        return list;
    }
    public static String joinHistory(List<String> list){
        StringBuilder sb=new StringBuilder();
        for(String x:list){ if(sb.length()>0)sb.append("\n"); sb.append(x); }
        return sb.toString();
    }
}
