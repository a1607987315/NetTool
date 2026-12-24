package com.nolan.nettool;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import java.util.concurrent.*;
import java.security.KeyPair;

/** Concurrent TCP port probe with banner verification. Pure Java.
 *  A bare TCP connect is NOT trusted (VPN/proxy TUN can fake it):
 *  a port only counts as a real service when the peer sends data. */
public final class PortProbe {
    public static final String DEFAULT_PORTS="23,3000,2323,5555,8080,8000,9000,10000,37215,52869";
    public static final int MAX_PORTS=64;

    public enum Kind { TELNET, ADB, ADB_AUTH, HTTP, DATA, SILENT, CLOSED }

    public static final class Result {
        public final int port; public final Kind kind;
        public final String banner; public final long ms;
        public Result(int port,Kind kind,String banner,long ms){
            this.port=port; this.kind=kind; this.banner=banner==null?"":banner; this.ms=ms;
        }
        public String label(){
            switch(kind){
                case TELNET: return "Telnet/shell 有回显";
                case ADB: return "ADB 已开可连";
                case ADB_AUTH: return "ADB 已开，需盒子授权确认";
                case HTTP: return "HTTP 服务";
                case DATA: return "有数据回显（未知协议）";
                case SILENT: return "仅TCP通无回显（疑似代理假连接/未开服务）";
                default: return "不通";
            }
        }
        public String line(){
            String s=port+"  "+label()+"  "+ms+"ms";
            if(banner.length()>0) s+="  「"+banner+"」";
            return s;
        }
    }

    /** Parse "23, 3000 2323;5555" -> deduped valid ports, order kept, capped. */
    public static List<Integer> parsePorts(String s){
        List<Integer> out=new ArrayList<Integer>();
        if(s==null) return out;
        for(String tok:s.split("[,;\\s]+")){
            if(tok.length()==0) continue;
            try{
                int p=Integer.parseInt(tok.trim());
                if(p>=1&&p<=65535&&!out.contains(p)){
                    out.add(p);
                    if(out.size()>=MAX_PORTS) break;
                }
            }catch(NumberFormatException ignored){}
        }
        return out;
    }

    /** Classify peer bytes. Empty/null -> SILENT (never trust bare TCP). */
    public static Kind classify(byte[] data){
        if(data==null||data.length==0) return Kind.SILENT;
        // ADB message header: cmd + magic(cmd^0xffffffff), little endian
        if(data.length>=24){
            ByteBuffer b=ByteBuffer.wrap(data,0,24); b.order(ByteOrder.LITTLE_ENDIAN);
            int cmd=b.getInt(); b.getInt(); b.getInt(); int len=b.getInt(); b.getInt(); int magic=b.getInt();
            if(magic==(cmd^0xffffffff)&&len>=0&&len<=4*1024*1024){
                if(cmd==AdbClient.CMD_AUTH) return Kind.ADB_AUTH;
                if(cmd==AdbClient.CMD_CNXN||cmd==AdbClient.CMD_OKAY||
                   cmd==AdbClient.CMD_OPEN||cmd==AdbClient.CMD_WRTE||cmd==AdbClient.CMD_CLSE)
                    return Kind.ADB;
            }
        }
        String text=new String(data,0,Math.min(data.length,512),
            java.nio.charset.Charset.forName("UTF-8"));
        String low=text.toLowerCase(Locale.US);
        if(low.startsWith("http/")||low.contains("http/1.")||low.contains("<html")||
           low.contains("server:")&&low.contains("content-"))
            return Kind.HTTP;
        if(low.contains("device::")||low.contains("host::")) return Kind.ADB;
        // Telnet IAC negotiation bytes
        for(byte by:data){ if((by&0xff)==255) return Kind.TELNET; }
        if(low.contains("login")||low.contains("password")||low.contains("busybox")||
           low.contains("telnet")||low.contains("shell")||low.contains("welcome")||
           text.contains("# ")||text.contains("$ ")||text.trim().endsWith("#")||text.trim().endsWith("$"))
            return Kind.TELNET;
        return Kind.DATA;
    }

    /** Printable one-line banner snippet, control/IAC bytes stripped. */
    public static String snippet(byte[] data){
        if(data==null) return "";
        StringBuilder sb=new StringBuilder();
        for(int i=0;i<data.length&&sb.length()<60;i++){
            int c=data[i]&0xff;
            if(c==255){ i+=2; continue; } // skip IAC cmd+opt
            if(c>=32&&c<127) sb.append((char)c);
            else if(c=='\n'||c=='\r'||c=='\t'){ if(sb.length()>0&&sb.charAt(sb.length()-1)!=' ') sb.append(' '); }
            else if(c>=0x80) sb.append((char)c);
        }
        return sb.toString().trim();
    }

    private static byte[] readSome(Socket s,InputStream in,int waitMs) throws IOException{
        s.setSoTimeout(waitMs);
        byte[] buf=new byte[1024];
        try{
            int r=in.read(buf);
            if(r<0) return null; // EOF: peer closed
            return Arrays.copyOf(buf,r);
        }catch(SocketTimeoutException e){
            return new byte[0];
        }
    }


    /** True for ports conventionally used by wireless ADB. */
    public static boolean isAdbPort(int port){ return port>=5555&&port<=5565; }

    /** Parse one ADB message from bytes; returns {cmd,arg0,payloadString} or null. */
    public static Object[] parseAdb(byte[] data){
        if(data==null||data.length<24) return null;
        ByteBuffer b=ByteBuffer.wrap(data,0,24); b.order(ByteOrder.LITTLE_ENDIAN);
        int cmd=b.getInt(),arg0=b.getInt(); b.getInt();
        int len=b.getInt(); b.getInt(); int magic=b.getInt();
        if(magic!=(cmd^0xffffffff)||len<0||len>4*1024*1024) return null;
        int avail=Math.min(len,data.length-24);
        byte[] payload=Arrays.copyOfRange(data,24,24+avail);
        return new Object[]{cmd,arg0,payload};
    }

    /** Extract model/version info from an ADB CNXN banner payload. */
    public static String adbBannerInfo(byte[] payload){
        if(payload==null) return "";
        String t=new String(payload,java.nio.charset.Charset.forName("UTF-8"))
            .replace("\0","").trim();
        StringBuilder sb=new StringBuilder();
        for(String key:new String[]{"ro.product.model","ro.product.name",
                "ro.build.version.release","ro.build.version.sdk"}){
            int i=t.indexOf(key+"=");
            if(i>=0){
                int j=t.indexOf(';',i); if(j<0)j=t.length();
                if(sb.length()>0)sb.append(" ");
                sb.append(t.substring(i+key.length()+1,j).trim());
            }
        }
        return sb.length()>0?sb.toString():(t.length()>60?t.substring(0,60):t);
    }

    private static byte[] readAdbMsg(Socket s,InputStream in,int waitMs) throws IOException{
        s.setSoTimeout(waitMs);
        byte[] head=new byte[24]; int off=0;
        try{
            while(off<24){int r=in.read(head,off,24-off); if(r<0)return null; off+=r;}
        }catch(SocketTimeoutException e){ return new byte[0]; }
        Object[] m=parseAdb(head);
        if(m==null) return head; // not ADB: return raw for classify()
        int len=ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).getInt(12);
        byte[] full=Arrays.copyOf(head,24+len); off=24;
        s.setSoTimeout(1500);
        try{
            while(off<full.length){int r=in.read(full,off,full.length-off); if(r<0)break; off+=r;}
        }catch(SocketTimeoutException ignored){}
        return Arrays.copyOf(full,off);
    }

    /** ADB handshake probe on an already-connected socket.
     *  CNXN reply = open & authorized (banner has model); AUTH token =
     *  open but this phone's key is not trusted yet. With a keyPair we try
     *  signing once; a second AUTH means the box must confirm authorization.
     *  We never send the public key here, so probing pops no dialog. */
    static Result adbHandshake(Socket s,InputStream in,OutputStream out,int port,
                               KeyPair key,long t0) throws IOException{
        out.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000001,256*1024,
            "host::\0".getBytes("UTF-8"))); out.flush();
        byte[] data=readAdbMsg(s,in,1200);
        if(data==null) return new Result(port,Kind.CLOSED,"ADB未开/连接被关",System.currentTimeMillis()-t0);
        if(data.length==0) return new Result(port,Kind.SILENT,"",System.currentTimeMillis()-t0);
        Object[] m=parseAdb(data);
        if(m==null){ // port answered but it is not ADB
            Kind k=classify(data);
            return new Result(port,k==Kind.SILENT?Kind.DATA:k,snippet(data),System.currentTimeMillis()-t0);
        }
        int cmd=(Integer)m[0];
        if(cmd==AdbClient.CMD_CNXN)
            return new Result(port,Kind.ADB,adbBannerInfo((byte[])m[2]),System.currentTimeMillis()-t0);
        if(cmd==AdbClient.CMD_AUTH){
            if(key!=null){
                try{
                    byte[] sig=AdbCrypto.signToken(key,(byte[])m[2]);
                    out.write(AdbClient.buildMessage(AdbClient.CMD_AUTH,2,0,sig)); out.flush();
                    byte[] d2=readAdbMsg(s,in,1200);
                    Object[] m2=d2==null?null:parseAdb(d2);
                    if(m2!=null&&(Integer)m2[0]==AdbClient.CMD_CNXN)
                        return new Result(port,Kind.ADB,adbBannerInfo((byte[])m2[2]),System.currentTimeMillis()-t0);
                }catch(Exception ignored){}
            }
            return new Result(port,Kind.ADB_AUTH,"点连接后在盒子屏幕确认授权",System.currentTimeMillis()-t0);
        }
        return new Result(port,Kind.ADB,"",System.currentTimeMillis()-t0);
    }

    /** Probe one port: connect, then wait for banner; nudge with newline,
     *  HTTP HEAD, and an ADB CNXN so quiet services reveal themselves. */
    public static Result probeOne(String host,int port){ return probeOne(host,port,null); }
    public static Result probeOne(String host,int port,KeyPair key){
        long t0=System.currentTimeMillis();
        Socket s=new Socket();
        try{
            s.connect(new InetSocketAddress(host,port),900);
            s.setTcpNoDelay(true);
            InputStream in=s.getInputStream(); OutputStream out=s.getOutputStream();
            if(isAdbPort(port)) return adbHandshake(s,in,out,port,key,t0);
            byte[] data=readSome(s,in,650);
            if(data==null) return new Result(port,Kind.CLOSED,"",System.currentTimeMillis()-t0);
            if(data.length==0){
                out.write("\r\n".getBytes("UTF-8")); out.flush();
                data=readSome(s,in,550);
            }
            if(data!=null&&data.length==0){
                out.write("HEAD / HTTP/1.0\r\nHost: probe\r\n\r\n".getBytes("UTF-8")); out.flush();
                data=readSome(s,in,550);
            }
            if(data!=null&&data.length==0){
                return adbHandshake(s,in,out,port,key,t0);
            }
            if(data==null) return new Result(port,Kind.CLOSED,"",System.currentTimeMillis()-t0);
            Kind k=classify(data);
            return new Result(port,k,snippet(data),System.currentTimeMillis()-t0);
        }catch(Exception e){
            return new Result(port,Kind.CLOSED,"",System.currentTimeMillis()-t0);
        }finally{
            try{s.close();}catch(Exception ignored){}
        }
    }

    public interface Listener{ void onResult(Result r); }

    /** Concurrent scan; results delivered as they finish, sorted list returned. */
    public static List<Result> scan(String host,List<Integer> ports,Listener l){
        return scan(host,ports,null,l);
    }
    public static List<Result> scan(final String host,List<Integer> ports,final KeyPair key,final Listener l){
        ExecutorService pool=Executors.newFixedThreadPool(Math.min(16,Math.max(1,ports.size())));
        List<Future<Result>> futs=new ArrayList<Future<Result>>();
        for(final int p:ports){
            futs.add(pool.submit(new Callable<Result>(){
                public Result call(){
                    Result r=probeOne(host,p,key);
                    if(l!=null) l.onResult(r);
                    return r;
                }}));
        }
        List<Result> out=new ArrayList<Result>();
        for(Future<Result> f:futs){
            try{ out.add(f.get(15,TimeUnit.SECONDS)); }
            catch(Exception e){ /* per-port result already bounded by timeouts */ }
        }
        pool.shutdownNow();
        Collections.sort(out,new Comparator<Result>(){
            public int compare(Result a,Result b){
                int ra=rank(a.kind),rb=rank(b.kind);
                return ra!=rb?ra-rb:a.port-b.port;
            }});
        return out;
    }
    private static int rank(Kind k){
        switch(k){
            case TELNET: return 0; case ADB: return 1; case ADB_AUTH: return 2; case HTTP: return 3;
            case DATA: return 4; case SILENT: return 5; default: return 6;
        }
    }
}
