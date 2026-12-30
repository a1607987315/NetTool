package com.nolan.nettool;

import java.io.*;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.KeyPair;
import java.util.concurrent.locks.ReentrantLock;

/** Minimal wireless ADB client: CNXN/AUTH handshake, shell: exec, sync: push. Pure Java. */
public final class AdbClient {
    public static final int CMD_CNXN=0x4e584e43, CMD_AUTH=0x48545541, CMD_OPEN=0x4e45504f,
        CMD_OKAY=0x59414b4f, CMD_CLSE=0x45534c43, CMD_WRTE=0x45545257;
    public static final int AUTH_TOKEN=1, AUTH_SIGNATURE=2, AUTH_RSAPUBLICKEY=3;
    // 0x01000001 = A_VERSION_SKIP_CHECKSUM: peer then sends data_check=0.
    // Old adbd (Android 4.4 boxes) expects classic version + real checksum.
    private static final int VERSION=0x01000000, MAXDATA=4096;
    private int peerMax=4096; public String lastHeaderHex="";
    private boolean loggedSkipChecksum=false;
    private String host; private int port;

    public interface Listener { void onLog(String s); }
    /** Notified when the link dies (or is re-established) outside explicit close(). */
    public interface StateListener { void onState(boolean connected,String why); }
    private Socket socket; private InputStream in; private OutputStream out;
    private Closeable closer;
    /** Transport seam for offline tests (local sockets are intercepted in dev env). */
    public static final class Conn{
        public final InputStream in; public final OutputStream out; public final Closeable closer;
        public Conn(InputStream i,OutputStream o,Closeable c){in=i;out=o;closer=c;}
    }
    public interface Connector{ Conn open(String host,int port) throws Exception; }
    private Connector connector;
    public void setConnector(Connector c){ connector=c; }
    private KeyPair keyPair; private Listener listener;
    private StateListener stateListener;
    private int nextLocalId=1;
    public volatile boolean connected=false;
    public String banner="";
    /** Serializes exec/push/ping so concurrent taps can't interleave on one socket. */
    private final ReentrantLock opLock=new ReentrantLock();
    private volatile long lastActivityMs=0;
    public long lastActivityMs(){ return lastActivityMs; }
    private volatile boolean busy=false;
    public boolean isBusy(){ return busy; }
    public String host(){ return host; } public int port(){ return port; }

    public AdbClient(KeyPair kp, Listener l){ keyPair=kp; listener=l; }
    public void setStateListener(StateListener l){ stateListener=l; }
    private void log(String s){ if(listener!=null) listener.onLog(s); }
    private void notifyState(boolean c,String why){
        StateListener l=stateListener; if(l!=null) l.onState(c,why);
    }
    /** Link is dead: clear the flag (no more fake "已连接"), close socket, tell UI. */
    private void markDead(String why){
        boolean was=connected; connected=false;
        try{if(socket!=null)socket.close();}catch(Exception ignored){}
        try{if(closer!=null)closer.close();}catch(Exception ignored){}
        socket=null; closer=null;
        if(was){ log("连接已断开: "+why); notifyState(false,why); }
    }

    /** Peer adbd is being restarted (e.g. via Telnet 开ADB): the old
        socket is doomed even if TCP hasn't noticed yet. Drop it now so
        the supervisor reconnects to the new adbd instead of pinging a
        half-dead link. Target host/port are kept for reconnect. */
    public void forceDead(String why){ markDead(why); }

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
        if(magic!=(m.cmd^0xffffffff)) throw new IOException("调试通道数据异常 magic cmd="+Integer.toHexString(m.cmd)+" magic="+Integer.toHexString(magic)+" len="+len);
        if(len<0||len>4*1024*1024) throw new IOException("调试通道数据异常 length "+len);
        m.data=readFully(len);
        int s=0; for(byte b:m.data)s+=(b&0xff);
        lastHeaderHex=hex(h);
        // Accept data_check=0 (skip-checksum peers) instead of failing.
        if(s!=sum && sum!=0) throw new IOException("调试通道数据异常 checksum hdr="+hex(h)+" calc="+s);
        if(sum==0 && s!=0 && !loggedSkipChecksum){ loggedSkipChecksum=true;
            log("[调试通道] peer data_check=0 (skip-checksum)，后续包不再逐条记日志"); }
        return m;
    }
    static String hex(byte[] b){StringBuilder sb=new StringBuilder();for(byte x:b)sb.append(String.format("%02x",x&0xff));return sb.toString();}
    private byte[] readFully(int n) throws IOException{
        byte[] b=new byte[n]; int off=0;
        while(off<n){int r=in.read(b,off,n-off); if(r<0)throw new EOFException("调试通道已关闭"); off+=r;}
        return b;
    }

    public void connect(String host,int port) throws Exception{ connect(host,port,60000,true); }
    /** handshakeTimeoutMs bounds the CNXN/AUTH wait. Manual first connect
        gets 60s (user may need to tap 允许 on the TV); supervisor
        reconnects use a short timeout so a restarting adbd that accepts
        TCP but never answers cannot stall recovery for 2 minutes.
        clearTargetOnFail=false keeps host/port after a failed reconnect
        attempt — clearing it was why one refused attempt during an
        adbd restart permanently killed auto-reconnect. */
    public void connect(String host,int port,int handshakeTimeoutMs,boolean clearTargetOnFail) throws Exception{
        try{ connectInner(host,port,handshakeTimeoutMs); }
        catch(Exception e){
            // A failed MANUAL attempt must not leave host set: the UI
            // treats host!=null as "connected (auto-reconnectable)".
            if(clearTargetOnFail) this.host=null;
            connected=false; throw e;
        }
    }
    private void connectInner(String host,int port,int handshakeTimeoutMs) throws Exception{
        this.host=host; this.port=port; loggedSkipChecksum=false;
        try{if(socket!=null)socket.close();}catch(Exception ignored){}
        try{if(closer!=null)closer.close();}catch(Exception ignored){}
        socket=null; closer=null; connected=false;
        if(connector!=null){
            Conn c=connector.open(host,port);
            in=c.in; out=c.out; closer=c.closer;
        }else{
            socket=new Socket(); socket.connect(new InetSocketAddress(host,port),5000);
            socket.setSoTimeout(handshakeTimeoutMs>0?handshakeTimeoutMs:60000);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            in=socket.getInputStream(); out=socket.getOutputStream();
        }
        try{ handshake(); if(socket!=null) socket.setSoTimeout(120000); }
        catch(Exception e){ connected=false;
            try{if(socket!=null)socket.close();}catch(Exception ignored){}
            try{if(closer!=null)closer.close();}catch(Exception ignored){}
            socket=null; closer=null; throw e; }
        notifyState(true,"调试通道 已连接 "+host+":"+port);
    }
    /** Reconnect to the last host:port once, keeping the target even
        when this attempt fails (adbd may still be restarting), so the
        supervisor can keep retrying. Returns false if no target known. */
    public boolean reconnect() throws Exception{
        if(host==null) return false;
        log("自动重连 "+host+":"+port+" …");
        connect(host,port,12000,false);
        return true;
    }
    /** Supervisor reconnect: only when no exec/push is in flight, so the
        socket is never swapped under a running command. Returns false
        when busy (caller retries on the next tick). */
    public boolean reconnectIfIdle() throws Exception{
        if(host==null) return false;
        if(!opLock.tryLock()) return false;
        try{
            if(connected) return true;
            busy=true;
            try{ return reconnect(); } finally{ busy=false; }
        } finally{ opLock.unlock(); }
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
            log("[调试通道] hdr="+lastHeaderHex+" cmd="+Integer.toHexString(m.cmd)+" arg0="+m.arg0+" arg1="+m.arg1+" len="+m.data.length);
            if(m.cmd==CMD_CNXN){
                if(m.arg1>0) peerMax=m.arg1;
                banner=new String(m.data,"UTF-8");
                connected=true; lastActivityMs=System.currentTimeMillis();
                log("调试通道 已连接: "+banner.trim()); return;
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
                throw new IOException("调试通道意外数据 cmd "+Integer.toHexString(m.cmd));
            }
        }
    }

    /** Failure before the command could run (OPEN send / waiting OKAY): safe to resend after reconnect. */
    static final class ExecFailure extends IOException{
        final boolean safeRetry;
        ExecFailure(String msg,boolean safe){ super(msg); safeRetry=safe; }
        ExecFailure(Throwable cause,boolean safe){ super(String.valueOf(cause)); safeRetry=safe; initCause(cause); }
    }

    /**
     * Run one shell command (own stream per command), collect output until CLSE.
     * On a dead link (Broken pipe/EOF before OKAY) mark disconnected, auto-reconnect
     * once and resend. Failure after output started is NOT resent (may have run).
     * Blocking; call off UI thread. Serialized against push/ping.
     */
    public String exec(String command) throws Exception{ return execTimeout(command,0); }
    /** exec with a short socket timeout (guard/health probes): a stuck
        command must not hold opLock for the default 120s while every
        other tap queues behind it and the page looks dead. On timeout
        the stream is desynced, so markDead runs and the next exec
        reconnects. timeoutMs<=0 keeps the default. */
    public String execTimeout(String command,int timeoutMs) throws Exception{
        opLock.lock();
        try{
            busy=true;
            try{
                if(!connected){
                    if(host==null) throw new IOException("not connected");
                    reconnect();
                }
                try{
                    applyTimeout(timeoutMs);
                    return execOnce(command);
                }catch(ExecFailure e){
                    markDead(e.getMessage());
                    if(!e.safeRetry || host==null) throw e;
                    log("发送失败（"+e.getMessage()+"），重连后重发…");
                    reconnect();
                    try{ applyTimeout(timeoutMs); return execOnce(command); }
                    catch(ExecFailure e2){ markDead(e2.getMessage()); throw e2; }
                }
            }finally{
                try{ applyTimeout(0); }catch(Exception ignored){}
                busy=false;
            }
        } finally{ opLock.unlock(); }
    }
    private void applyTimeout(int timeoutMs) throws IOException{
        if(socket!=null) socket.setSoTimeout(timeoutMs>0?timeoutMs:120000);
    }

    private String execOnce(String command) throws Exception{
        int local=nextLocalId++;
        try{ send(CMD_OPEN,local,0,("shell:"+command+"\0").getBytes("UTF-8")); }
        catch(IOException e){ throw new ExecFailure(e,true); }
        StringBuilder sb=new StringBuilder(); int remote=0; boolean opened=false;
        boolean truncated=false;
        while(true){
            Msg m;
            try{ m=readMsg(); }
            catch(IOException e){ throw new ExecFailure(e,!opened&&sb.length()==0); }
            if(m.arg1!=local){
                // stale stream from an earlier command: ack/close it so the
                // peer window never fills up and stalls the live stream
                try{
                    if(m.cmd==CMD_WRTE) send(CMD_OKAY,m.arg1,m.arg0,null);
                    else if(m.cmd==CMD_CLSE) send(CMD_CLSE,m.arg1,m.arg0,null);
                }catch(Exception ignored){}
                continue;
            }
            if(m.cmd==CMD_OKAY){ remote=m.arg0; opened=true; }
            else if(m.cmd==CMD_WRTE){
                remote=m.arg0; opened=true;
                // cap collected output (logcat/dumpsys floods) but keep
                // acking and draining so the link stays healthy
                if(sb.length()<12*1024*1024) sb.append(new String(m.data,"UTF-8"));
                else truncated=true;
                try{ send(CMD_OKAY,local,remote,null); }
                catch(IOException e){ throw new ExecFailure(e,false); }
            } else if(m.cmd==CMD_CLSE){
                try{send(CMD_CLSE,local,remote,null);}catch(Exception ignored){}
                if(!opened) throw new ExecFailure("shell open refused (CLSE before OKAY)",true);
                break;
            }
        }
        if(truncated) sb.append("\n[输出过大，已截断显示，连接未断]\n");
        lastActivityMs=System.currentTimeMillis();
        return sb.toString();
    }

    /** Keepalive probe: true if link answers. A single abort/Broken pipe
        mid-ping used to mark the link dead for good; echo is idempotent,
        so retry once — the second exec reconnects first if needed. */
    public boolean ping(){
        if(busy) return connected;
        try{
            // Short timeout: a silently-dead link must be detected in
            // seconds, not after the 120s default while holding opLock
            // and queueing every tap behind the ping. On failure exec
            // marks dead / reconnects+resends once; the supervisor in
            // MainActivity keeps retrying after that.
            if(execTimeout("echo __nettool_ping__",6000).contains("__nettool_ping__"))
                return true;
        }catch(Exception ignored){}
        return connected;
    }

    /** Push a stream to remote path. Tries sync:, falls back to shell cat. Blocking. */
    public void push(InputStream src,String remotePath,long total) throws Exception{
        opLock.lock();
        try{ busy=true; pushLocked(src,remotePath,total);
            lastActivityMs=System.currentTimeMillis(); }
        catch(IOException e){ markDead(e.getMessage()); throw e; }
        finally{ busy=false; opLock.unlock(); }
    }
    private void pushLocked(InputStream src,String remotePath,long total) throws Exception{
        if(!connected){
            if(host==null) throw new IOException("not connected");
            reconnect();
        }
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
            String em=String.valueOf(e.getMessage());
            boolean linkDead=!connected||(host!=null&&socket==null&&connector==null)
                ||(socket!=null&&socket.isClosed())
                ||em.contains("Broken pipe")||em.contains("closed")||em.contains("abort")
                ||em.contains("reset")||em.contains("EOF");
            if(linkDead){
                markDead(em);
                if(host==null) throw e;
                reconnect();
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
    public void close(){ connected=false; host=null; // explicit disconnect: forget target
        try{if(socket!=null)socket.close();}catch(Exception ignored){}
        try{if(closer!=null)closer.close();}catch(Exception ignored){}
        socket=null; closer=null; }
}
