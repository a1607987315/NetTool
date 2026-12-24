package com.nolan.nettool;

import java.io.*;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;

/**
 * One-shot HTTP file server on the phone: box pulls the APK with wget/curl.
 * Avoids flaky ADB sync:/shell-cat push on old adbd. Random token path,
 * single file, auto-stops after serving or timeout.
 */
public final class HttpPush {
    public interface Listener { void onProgress(int pct,long sent,long total); void onLog(String s); }

    private final byte[] data; private final String fileName;
    private final Listener listener;
    private ServerSocket server; private Thread thread;
    private volatile boolean stopped=false;
    private volatile long servedBytes=-1;
    public String token; // for tests

    public HttpPush(byte[] data,String fileName,Listener l){
        this.data=data; this.fileName=fileName; this.listener=l;
    }
    private void log(String s){ if(listener!=null) listener.onLog(s); }

    /** Start listening; returns URL the box should wget, or null if no LAN IP. */
    public String start() throws IOException{
        String ip=localIp();
        if(ip==null) return null;
        token=randomToken();
        server=new ServerSocket(0,4,InetAddress.getByName("0.0.0.0"));
        server.setSoTimeout(180000);
        final int port=server.getLocalPort();
        thread=new Thread(new Runnable(){public void run(){ serveLoop(); }});
        thread.setDaemon(true); thread.start();
        String url="http://"+ip+":"+port+"/"+token+"/"+fileName;
        log("[http] 手机临时服务 "+url+" ("+(data.length/1024)+"KB)，盒子 wget 拉取…");
        return url;
    }

    private void serveLoop(){
        while(!stopped){
            Socket s=null;
            try{
                s=server.accept();
                s.setSoTimeout(30000);
                handle(s.getInputStream(),s.getOutputStream());
                if(servedBytes==data.length) break; // done, one file only
            }catch(SocketTimeoutException e){
                log("[http] 等盒子下载超时，关闭临时服务"); break;
            }catch(IOException e){
                if(!stopped) log("[http] 服务异常: "+e.getMessage());
                break;
            }finally{ try{if(s!=null)s.close();}catch(Exception ignored){} }
        }
        stop();
    }

    /** Package-private for offline pipe tests. */
    public void handle(InputStream in,OutputStream out) throws IOException{
        String requestLine=readLine(in);
        // drain headers
        String line; int guard=0;
        while((line=readLine(in))!=null && line.length()>0 && ++guard<64){ }
        String path="";
        if(requestLine!=null){
            String[] parts=requestLine.split(" ");
            if(parts.length>=2) path=parts[1];
        }
        if(!path.startsWith("/"+token+"/")){
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes("UTF-8"));
            out.flush(); log("[http] 拒绝非 token 请求: "+path); return;
        }
        String head="HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\n"
            +"Content-Length: "+data.length+"\r\nConnection: close\r\n\r\n";
        out.write(head.getBytes("UTF-8"));
        long sent=0; int lastPct=-1;
        while(sent<data.length){
            int n=(int)Math.min(65536,data.length-sent);
            out.write(data,(int)sent,n); sent+=n;
            int pct=data.length==0?100:(int)(sent*100/data.length);
            if(listener!=null&&pct!=lastPct&&(pct%5==0||pct==100)){
                lastPct=pct; listener.onProgress(pct,sent,data.length);
            }
        }
        out.flush();
        servedBytes=sent;
        log("[http] 已发送 "+sent+" bytes 给盒子");
    }

    private static String readLine(InputStream in) throws IOException{
        ByteArrayOutputStream o=new ByteArrayOutputStream();
        int c; boolean any=false;
        while((c=in.read())>=0){
            any=true;
            if(c=='\n') break;
            if(c!='\r') o.write(c);
            if(o.size()>8192) break;
        }
        if(!any&&o.size()==0) return null;
        return new String(o.toByteArray(),"UTF-8");
    }

    /** Wait until file fully served or timeout. */
    public boolean awaitServed(long timeoutMs){
        long end=System.currentTimeMillis()+timeoutMs;
        while(System.currentTimeMillis()<end){
            if(servedBytes==data.length) return true;
            if(stopped) return servedBytes==data.length;
            try{Thread.sleep(200);}catch(InterruptedException e){return false;}
        }
        return servedBytes==data.length;
    }
    public long servedBytes(){ return servedBytes; }

    public void stop(){
        stopped=true;
        try{if(server!=null)server.close();}catch(Exception ignored){}
    }

    static String randomToken(){
        byte[] b=new byte[8]; new SecureRandom().nextBytes(b);
        StringBuilder sb=new StringBuilder();
        for(byte x:b) sb.append(String.format("%02x",x&0xff));
        return sb.toString();
    }

    /** Box-side download command: busybox wget -> wget -> curl, first success wins. */
    public static String downloadCommand(String url,String remotePath){
        String u=ApkInstall.shellQuote(url), p=ApkInstall.shellQuote(remotePath);
        return "busybox wget -O "+p+" "+u+" 2>&1 || wget -O "+p+" "+u+" 2>&1"
             +" || curl -L -o "+p+" "+u+" 2>&1; echo [dl-exit:$?]";
    }
    public static boolean downloadOk(String out,long expectedSize,String lsOut){
        if(lsOut!=null&&lsOut.contains(String.valueOf(expectedSize))) return true;
        return out!=null&&out.contains("[dl-exit:0]");
    }

    /** Best LAN IPv4 of this phone (wlan/eth private, skip tun/ppp/docker). */
    public static String localIp(){
        String best=null; int bestScore=-1;
        try{
            Enumeration<NetworkInterface> ifs=NetworkInterface.getNetworkInterfaces();
            while(ifs.hasMoreElements()){
                NetworkInterface ni=ifs.nextElement();
                if(!ni.isUp()||ni.isLoopback()) continue;
                String name=ni.getName().toLowerCase(Locale.US);
                if(name.startsWith("tun")||name.startsWith("ppp")||name.startsWith("docker")
                   ||name.startsWith("rmnet")||name.startsWith("ccmni")) continue;
                Enumeration<InetAddress> addrs=ni.getInetAddresses();
                while(addrs.hasMoreElements()){
                    InetAddress a=addrs.nextElement();
                    if(!(a instanceof Inet4Address)||a.isLoopbackAddress()) continue;
                    String ip=a.getHostAddress();
                    int score=scoreIp(name,ip);
                    if(score>bestScore){bestScore=score;best=ip;}
                }
            }
        }catch(Exception ignored){}
        return best;
    }
    public static int scoreIp(String iface,String ip){
        int s=0;
        if(iface.startsWith("wlan")) s+=40;
        else if(iface.startsWith("eth")) s+=35;
        else if(iface.startsWith("ap")) s+=10;
        if(ip.startsWith("192.168.")) s+=30;
        else if(ip.startsWith("10.")) s+=20;
        else if(ip.startsWith("172.")){
            try{int second=Integer.parseInt(ip.split("\\.")[1]);
                if(second>=16&&second<=31)s+=15;}catch(Exception ignored){}
        } else s-=50; // public/other: unlikely same LAN as box
        if(ip.startsWith("169.254.")) s-=100;
        return s;
    }
}
