package com.nolan.nettool;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyPair;

/** Minimal wireless ADB client: CNXN/AUTH handshake, shell: exec, sync: push. Pure Java. */
public final class AdbClient {
    public static final int CMD_CNXN=0x4e584e43, CMD_AUTH=0x48545541, CMD_OPEN=0x4e45504f,
        CMD_OKAY=0x59414b4f, CMD_CLSE=0x45534c43, CMD_WRTE=0x45545257;
    public static final int AUTH_TOKEN=1, AUTH_SIGNATURE=2, AUTH_RSAPUBLICKEY=3;
    // 0x01000001 = A_VERSION_SKIP_CHECKSUM: peer then sends data_check=0.
    // Old adbd (Android 4.4 boxes) expects classic version + real checksum.
    private static final int VERSION=0x01000000, MAXDATA=4096;
    private int peerMax=4096; public String lastHeaderHex="";
    private String host; private int port;

    public interface Listener { void onLog(String s); }
    private Socket socket; private InputStream in; private OutputStream out;
    private KeyPair keyPair; private Listener listener;
    private int nextLocalId=1;
    public volatile boolean connected=false;
    public String banner="";

    public AdbClient(KeyPair kp, Listener l){ keyPair=kp; listener=l; }
    private void log(String s){ if(listener!=null) listener.onLog(s); }

    static final class Msg{int cmd,arg0,arg1;byte[] data;}

    public static byte[] buildMessage(int cmd,int arg0,int arg1,byte[] data){
        if(data==null) data=new byte[0];
        int sum=0; for(byte b:data) sum+=(b&0xff);
        ByteBuffer buf=ByteBuffer.allocate(24+data.length);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        buf.putInt(cmd);buf.putInt(arg0);buf.putInt(arg1);
        buf.putInt(data.length);buf.putInt(sum);buf.putInt(cmd^0xffffffff);
        buf.put(data); return buf.array();
    }
    private synchronized void send(int cmd,int a0,int a1,byte[] data) throws IOException{
        out.write(buildMessage(cmd,a0,a1,data)); out.flush();
    }
    private Msg readMsg() throws IOException{
        byte[] h=readFully(24);
        ByteBuffer buf=ByteBuffer.wrap(h); buf.order(ByteOrder.LITTLE_ENDIAN);
        Msg m=new Msg(); m.cmd=buf.getInt();m.arg0=buf.getInt();m.arg1=buf.getInt();
        int len=buf.getInt(); int sum=buf.getInt(); int magic=buf.getInt();
        if(magic!=(m.cmd^0xffffffff)) throw new IOException("bad adb magic cmd="+Integer.toHexString(m.cmd)+" magic="+Integer.toHexString(magic)+" len="+len);
        if(len<0||len>4*1024*1024) throw new IOException("bad adb length "+len);
        m.data=readFully(len);
        int s=0; for(byte b:m.data)s+=(b&0xff);
        lastHeaderHex=hex(h);
        // Accept data_check=0 (skip-checksum peers) instead of failing.
        if(s!=sum && sum!=0) throw new IOException("bad adb checksum hdr="+hex(h)+" calc="+s);
        if(sum==0 && s!=0) log("[adb] peer data_check=0 (skip-checksum) hdr="+hex(h));
        return m;
    }
    static String hex(byte[] b){StringBuilder sb=new StringBuilder();for(byte x:b)sb.append(String.format("%02x",x&0xff));return sb.toString();}
    private byte[] readFully(int n) throws IOException{
        byte[] b=new byte[n]; int off=0;
        while(off<n){int r=in.read(b,off,n-off); if(r<0)throw new EOFException("adb closed"); off+=r;}
        return b;
    }

    public void connect(String host,int port) throws Exception{
        this.host=host; this.port=port;
        socket=new Socket(); socket.connect(new InetSocketAddress(host,port),8000);
        socket.setSoTimeout(30000); socket.setTcpNoDelay(true);
        in=socket.getInputStream(); out=socket.getOutputStream();
        handshake();
    }
    /** For offline tests with piped streams. */
    public void connectStreams(InputStream i,OutputStream o) throws Exception{
        in=i; out=o; handshake();
    }
    private void handshake() throws Exception{
        send(CMD_CNXN,VERSION,MAXDATA,"host::\0".getBytes("UTF-8"));
        boolean sentKey=false;
        while(true){
            Msg m=readMsg();
            log("[adb] hdr="+lastHeaderHex+" cmd="+Integer.toHexString(m.cmd)+" arg0="+m.arg0+" arg1="+m.arg1+" len="+m.data.length);
            if(m.cmd==CMD_CNXN){
                if(m.arg1>0) peerMax=m.arg1;
                banner=new String(m.data,"UTF-8");
                connected=true; log("ADB 已连接: "+banner.trim()); return;
            } else if(m.cmd==CMD_AUTH && m.arg0==AUTH_TOKEN){
                if(!sentKey){
                    // try signature first
                    try{
                        byte[] sig=AdbCrypto.signToken(keyPair,m.data);
                        send(CMD_AUTH,AUTH_SIGNATURE,0,sig);
                        log("已发送签名，等待确认…");
                        // peek next: if AUTH again, fall through to key on next loop by marking
                        sentKey=true; // next AUTH token means signature rejected -> send public key
                        continue;
                    }catch(Exception e){ log("签名失败: "+e); }
                }
                log("首次连接，请在目标盒子屏幕上确认授权…");
                send(CMD_AUTH,AUTH_RSAPUBLICKEY,0,AdbCrypto.publicKeyPayload(keyPair,"nettool@nolan"));
                sentKey=false; // after key, server should CNXN; if AUTH again loop will sign
            } else {
                throw new IOException("unexpected adb cmd "+Integer.toHexString(m.cmd));
            }
        }
    }

    /** Run one shell command, collect output until stream closes. Blocking; call off UI thread. */
    public String exec(String command) throws Exception{
        if(!connected) throw new IOException("not connected");
        int local=nextLocalId++;
        send(CMD_OPEN,local,0,("shell:"+command+"\0").getBytes("UTF-8"));
        StringBuilder sb=new StringBuilder(); int remote=0;
        while(true){
            Msg m=readMsg();
            if(m.arg1!=local) continue;
            if(m.cmd==CMD_OKAY){ remote=m.arg0; }
            else if(m.cmd==CMD_WRTE){
                remote=m.arg0;
                sb.append(new String(m.data,"UTF-8"));
                send(CMD_OKAY,local,remote,null);
            } else if(m.cmd==CMD_CLSE){
                try{send(CMD_CLSE,local,remote,null);}catch(Exception ignored){}
                break;
            }
        }
        return sb.toString();
    }

    /** Push a stream to remote path. Tries sync:, falls back to shell cat. Blocking. */
    public void push(InputStream src,String remotePath,long total) throws Exception{
        if(!connected) throw new IOException("not connected");
        byte[] buffered=null;
        if(total>0 && total<=128L*1024*1024){
            ByteArrayOutputStream bos=new ByteArrayOutputStream((int)total);
            byte[] b=new byte[65536]; int r;
            while((r=src.read(b))>0) bos.write(b,0,r);
            buffered=bos.toByteArray();
        }
        try{
            syncPush(buffered!=null?new ByteArrayInputStream(buffered):src,remotePath,total);
            return;
        }catch(Exception e){
            log("[push] sync 失败: "+e.getMessage());
            if(buffered==null) throw e;
            log("[push] 改走 shell cat 推送…");
            if(host!=null && (!connected || socket==null || socket.isClosed())){
                log("[push] 连接已断，重新连接 "+host+":"+port+"…");
                connect(host,port);
            }
            shellPush(buffered,remotePath);
        }
    }

    private int chunkSize(){ return Math.max(512,Math.min(4096,peerMax))-8; }

    private void syncPush(InputStream src,String remotePath,long total) throws Exception{
        int local=nextLocalId++;
        send(CMD_OPEN,local,0,"sync:\0".getBytes("UTF-8"));
        int remote=0; boolean opened=false;
        while(!opened){ Msg m=readMsg(); if(m.arg1!=local) continue;
            if(m.cmd==CMD_OKAY){remote=m.arg0;opened=true;}
            else if(m.cmd==CMD_CLSE) throw new IOException("sync open refused"); }
        byte[] pathBytes=(remotePath+",33188").getBytes("UTF-8"); // 0100644
        ByteArrayOutputStream frame=new ByteArrayOutputStream();
        writeSyncHeader(frame,"SEND",pathBytes.length); frame.write(pathBytes);
        SyncWait w=new SyncWait(local,remote);
        long sent=0; ByteArrayOutputStream result=new ByteArrayOutputStream();
        try{
        w.sendWait(frame.toByteArray());
        byte[] buf=new byte[chunkSize()]; int r; int lastPct=-1;
        while((r=src.read(buf))>0){
            ByteArrayOutputStream f=new ByteArrayOutputStream();
            writeSyncHeader(f,"DATA",r); f.write(buf,0,r);
            w.sendWait(f.toByteArray());
            sent+=r; if(total>0){int pct=(int)(sent*100/total); if(pct!=lastPct&&(pct%5==0||pct==100)){lastPct=pct; log("上传 "+pct+"% ("+(sent/1024)+"/"+(total/1024)+"KB)");}}
        }
        ByteArrayOutputStream done=new ByteArrayOutputStream();
        writeSyncHeader(done,"DONE",(int)(System.currentTimeMillis()/1000));
        send(CMD_WRTE,local,remote,done.toByteArray());
        // read sync result frames (OKAY/FAIL) inside WRTE payloads, acking each
        while(true){
            Msg m=readMsg();
            if(m.cmd==CMD_WRTE){ result.write(m.data); send(CMD_OKAY,local,remote,null);
                String fail=syncFail(result.toByteArray());
                if(fail!=null) throw new IOException("sync FAIL: "+fail);
                if(result.size()>=8 && new String(result.toByteArray(),0,4,"UTF-8").equals("OKAY")) break; }
            else if(m.cmd==CMD_OKAY){ /* ack of DONE */ }
            else if(m.cmd==CMD_CLSE) break;
        }
        }catch(Exception e){ try{send(CMD_CLSE,local,remote,null);}catch(Exception ignored){} throw e; }
        try{send(CMD_CLSE,local,remote,null);}catch(Exception ignored){}
        if(result.size()<4) throw new IOException("sync 无结果 (连接被关)");
        log("上传完成(sync): "+remotePath+" ("+sent+" bytes)");
    }

    /** Returns FAIL message if accumulated sync frames contain FAIL, else null. */
    static String syncFail(byte[] data){
        try{
            if(data.length>=8 && new String(data,0,4,"UTF-8").equals("FAIL")){
                int len=(data[4]&0xff)|((data[5]&0xff)<<8)|((data[6]&0xff)<<16)|((data[7]&0xff)<<24);
                int n=Math.min(len,data.length-8);
                return n>0?new String(data,8,n,"UTF-8"):"(no reason)";
            }
        }catch(Exception ignored){}
        return null;
    }

    private final class SyncWait{
        final int local,remote; final ByteArrayOutputStream inbound=new ByteArrayOutputStream();
        SyncWait(int l,int r){local=l;remote=r;}
        void sendWait(byte[] data) throws Exception{
            send(CMD_WRTE,local,remote,data);
            while(true){ Msg m=readMsg();
                if(m.cmd==CMD_OKAY) return;
                if(m.cmd==CMD_CLSE) throw new IOException("stream closed during push"+failSuffix());
                if(m.cmd==CMD_WRTE){ inbound.write(m.data); send(CMD_OKAY,local,remote,null);
                    String fail=syncFail(inbound.toByteArray());
                    if(fail!=null) throw new IOException("sync FAIL: "+fail); }
            }
        }
        String failSuffix(){ String f=syncFail(inbound.toByteArray()); return f!=null?(" FAIL: "+f):""; }
    }

    /** Fallback: stream bytes into `cat > path` shell. Works when sync: is refused. */
    private void shellPush(byte[] data,String remotePath) throws Exception{
        int local=nextLocalId++;
        String cmd="shell:cat > '"+remotePath.replace("'","'\\''")+"'\0";
        send(CMD_OPEN,local,0,cmd.getBytes("UTF-8"));
        int remote=0; boolean opened=false;
        while(!opened){ Msg m=readMsg(); if(m.arg1!=local) continue;
            if(m.cmd==CMD_OKAY){remote=m.arg0;opened=true;}
            else if(m.cmd==CMD_CLSE) throw new IOException("shell open refused"); }
        int chunk=Math.max(512,Math.min(4096,peerMax));
        long sent=0; int lastPct=-1;
        for(int off=0;off<data.length;off+=chunk){
            int n=Math.min(chunk,data.length-off);
            byte[] part=new byte[n]; System.arraycopy(data,off,part,0,n);
            send(CMD_WRTE,local,remote,part);
            while(true){ Msg m=readMsg();
                if(m.cmd==CMD_OKAY) break;
                if(m.cmd==CMD_CLSE) throw new IOException("shell stream closed during push");
                if(m.cmd==CMD_WRTE) send(CMD_OKAY,local,remote,null); }
            sent+=n; int pct=(int)(sent*100/Math.max(1,data.length));
            if(pct!=lastPct&&(pct%10==0||pct==100)){lastPct=pct; log("上传(shell) "+pct+"%");}
        }
        send(CMD_CLSE,local,remote,null);
        // drain until peer CLSE
        try{ while(true){ Msg m=readMsg(); if(m.cmd==CMD_CLSE) break;
            if(m.cmd==CMD_WRTE) send(CMD_OKAY,local,remote,null); } }catch(Exception ignored){}
        String ls=exec("ls -l '"+remotePath.replace("'","'\\''")+"' 2>&1");
        log("上传完成(shell): "+remotePath+" ("+data.length+" bytes) "+ls.trim());
        if(!ls.contains(String.valueOf(data.length)))
            throw new IOException("shell 推送后大小校验失败: "+ls.trim());
    }
    private static void writeSyncHeader(ByteArrayOutputStream o,String id,int len) throws IOException{
        o.write(id.getBytes("UTF-8"));
        o.write(len&0xff);o.write((len>>8)&0xff);o.write((len>>16)&0xff);o.write((len>>24)&0xff);
    }
    public void close(){ connected=false; try{if(socket!=null)socket.close();}catch(Exception ignored){} }
}
