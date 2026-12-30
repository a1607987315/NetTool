package com.nolan.nettool;

import java.io.*;
import java.net.*;

/** Telnet client with basic IAC negotiation handling. Pure Java.
 *  A TCP connect alone is NOT success (VPN/TUN proxies can fake it):
 *  connect() only returns after the peer sends some data. */
public final class TelnetClient {
    public interface Listener{ void onData(String s); void onClosed(String why); }
    public interface StateListener{ void onState(String s); }
    public static final String NO_RESPONSE="端口无响应，疑似未开唤醒通道或被代理拦截";
    static final int FIRST_WAIT_MS=3000, PROBE_WAIT_MS=2000;

    private Socket socket; private InputStream in; private OutputStream out;
    private volatile boolean running=false;
    public volatile boolean verified=false;
    private volatile boolean gotData=false, closedFlag=false;
    private final Object lock=new Object();
    private Listener listener; private StateListener stateListener;
    public TelnetClient(Listener l){listener=l;}
    public void setStateListener(StateListener l){stateListener=l;}
    private void state(String s){ if(stateListener!=null) stateListener.onState(s); }

    /** Strip IAC sequences from a chunk, collecting negotiation replies. Stateful across chunks via carry. */
    public static final class IacFilter{
        private int state=0; //0 data 1 iac 2 opt 3 sb 4 sb-iac
        private int cmd=0;
        public final ByteArrayOutputStream replies=new ByteArrayOutputStream();
        public byte[] feed(byte[] in,int off,int len){
            ByteArrayOutputStream outb=new ByteArrayOutputStream();
            replies.reset();
            for(int i=off;i<off+len;i++){
                int b=in[i]&0xff;
                switch(state){
                    case 0:
                        if(b==255) state=1; else outb.write(b); break;
                    case 1:
                        if(b==255){outb.write(255);state=0;}
                        else if(b==250){state=3;}
                        else if(b>=251&&b<=254){cmd=b;state=2;}
                        else state=0; // NOP etc
                        break;
                    case 2: // option byte
                        // DO->WONT, WILL->DONT, DONT/WONT no reply
                        if(cmd==253){replies.write(255);replies.write(252);replies.write(b);}
                        else if(cmd==251){replies.write(255);replies.write(254);replies.write(b);}
                        state=0; break;
                    case 3: if(b==255) state=4; break;
                    case 4: state=(b==240)?0:3; break;
                }
            }
            return outb.toByteArray();
        }
    }

    public void connect(final String host,final int port) throws Exception{
        state("连接中");
        socket=new Socket(); socket.connect(new InetSocketAddress(host,port),8000);
        socket.setTcpNoDelay(true); socket.setKeepAlive(true);
        connectVerified(socket.getInputStream(),socket.getOutputStream(),FIRST_WAIT_MS,PROBE_WAIT_MS);
    }

    /** Start reader and verify peer actually talks: wait firstMs for any data,
     *  then probe with a newline and wait probeMs more. Throws NO_RESPONSE otherwise. */
    public void connectVerified(InputStream input,OutputStream output,int firstMs,int probeMs) throws Exception{
        start(input,output);
        state("验证中");
        if(awaitData(firstMs)){ verified=true; return; }
        if(!closedFlag && running){
            try{ send("\r\n"); }catch(Exception ignored){}
            if(awaitData(probeMs)){ verified=true; return; }
        }
        close();
        throw new IOException(NO_RESPONSE);
    }
    private boolean awaitData(int ms){
        long deadline=System.currentTimeMillis()+ms;
        synchronized(lock){
            while(!gotData && !closedFlag && running){
                long left=deadline-System.currentTimeMillis();
                if(left<=0) break;
                try{ lock.wait(left); }catch(InterruptedException e){ Thread.currentThread().interrupt(); break; }
            }
            return gotData;
        }
    }

    public void start(InputStream input,OutputStream output){
        in=input; out=output; running=true; verified=false; gotData=false; closedFlag=false;
        final InputStream rin=input;
        Thread t=new Thread(new Runnable(){public void run(){
            IacFilter f=new IacFilter(); byte[] buf=new byte[4096];
            String why="连接已关闭";
            try{
                int r;
                while(running&&(r=rin.read(buf))>0){
                    synchronized(lock){ gotData=true; lock.notifyAll(); }
                    byte[] clean=f.feed(buf,0,r);
                    if(f.replies.size()>0){ out.write(f.replies.toByteArray()); out.flush(); }
                    if(clean.length>0 && listener!=null)
                        listener.onData(new String(clean,"UTF-8"));
                }
            }catch(Exception e){
                why="断开: "+e.getMessage();
            }
            boolean wasVerified=verified;
            verified=false; running=false;
            synchronized(lock){ closedFlag=true; lock.notifyAll(); }
            // During verification connect() itself reports the failure; don't double-report.
            if(wasVerified && listener!=null) listener.onClosed(why);
        }}); t.setDaemon(true); t.start();
    }
    public boolean isConnected(){return verified&&running&&!closedFlag;}
    public void send(String s) throws Exception{
        if(out==null||!running) throw new IOException("not connected");
        out.write(s.getBytes("UTF-8")); out.flush();
    }
    public void close(){
        running=false; verified=false;
        synchronized(lock){ closedFlag=true; lock.notifyAll(); }
        try{if(socket!=null)socket.close();}catch(Exception ignored){}
        try{if(in!=null)in.close();}catch(Exception ignored){}
        try{if(out!=null)out.close();}catch(Exception ignored){}
    }
}
