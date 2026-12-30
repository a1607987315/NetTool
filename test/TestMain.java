import com.nolan.nettool.*;
import java.io.*; import java.net.*; import java.nio.*; import java.security.*; import java.util.*;
import javax.crypto.Cipher;

public class TestMain{
    static void assertTrue(boolean c,String m){ if(!c) throw new AssertionError(m); System.out.println("OK "+m); }
    static byte[] readAll(InputStream in)throws Exception{ByteArrayOutputStream o=new ByteArrayOutputStream();byte[]b=new byte[4096];int r;while((r=in.read(b))>0)o.write(b,0,r);return o.toByteArray();}
    static byte[] readFully(InputStream in,int n)throws Exception{byte[]b=new byte[n];int o=0;while(o<n){int r=in.read(b,o,n-o);if(r<0)throw new EOFException();o+=r;}return b;}
    static Object[] readMsg(InputStream in)throws Exception{
        ByteBuffer h=ByteBuffer.wrap(readFully(in,24));h.order(ByteOrder.LITTLE_ENDIAN);
        int cmd=h.getInt(),a0=h.getInt(),a1=h.getInt(),len=h.getInt();h.getInt();h.getInt();
        return new Object[]{cmd,a0,a1,readFully(in,len)};
    }
    public static void main(String[] a)throws Exception{
        // --- Telnet IAC filter ---
        TelnetClient.IacFilter f=new TelnetClient.IacFilter();
        byte[] in=new byte[]{(byte)255,(byte)253,1,'h','i',(byte)255,(byte)251,3,(byte)255,(byte)250,1,2,(byte)255,(byte)240,'!'};
        byte[] clean=f.feed(in,0,in.length);
        assertTrue(new String(clean,"UTF-8").equals("hi!"),"telnet IAC strip -> hi!");
        assertTrue(f.replies.size()==6,"telnet IAC replies WONT/DONT ("+f.replies.size()+" bytes)");

        // --- ADB mock server ---
        KeyPairGenerator g=KeyPairGenerator.getInstance("RSA");g.initialize(2048);
        final KeyPair kp=g.generateKeyPair();
        final PipedInputStream srvIn=new PipedInputStream(65536); final PipedOutputStream cliOut=new PipedOutputStream(srvIn);
        final PipedInputStream cliIn=new PipedInputStream(65536); final PipedOutputStream srvOut=new PipedOutputStream(cliIn);
        final String[] serverLog=new String[1];
        Thread srv=new Thread(new Runnable(){public void run(){
            try{
                InputStream in=srvIn; OutputStream out=srvOut;
                Object[] m=readMsg(in);
                assertTrue((Integer)m[0]==AdbClient.CMD_CNXN,"server got CNXN");
                // send AUTH token
                byte[] token=new byte[20]; new Random(42).nextBytes(token);
                out.write(AdbClient.buildMessage(AdbClient.CMD_AUTH,1,0,token));out.flush();
                m=readMsg(in);
                assertTrue((Integer)m[0]==AdbClient.CMD_AUTH&&(Integer)m[1]==2,"server got AUTH signature");
                // verify signature decrypts to DigestInfo+token
                Cipher c=Cipher.getInstance("RSA/ECB/PKCS1Padding");
                c.init(Cipher.DECRYPT_MODE,kp.getPublic());
                byte[] dec=c.doFinal((byte[])m[3]);
                assertTrue(dec.length==35&&dec[14]==0x14,"signature DigestInfo prefix");
                assertTrue(Arrays.equals(Arrays.copyOfRange(dec,15,35),token),"signature token matches");
                // reject signature -> client should send public key
                out.write(AdbClient.buildMessage(AdbClient.CMD_AUTH,1,0,token));out.flush();
                m=readMsg(in);
                assertTrue((Integer)m[1]==3,"server got AUTH public key");
                String payload=new String((byte[])m[3],"UTF-8");
                assertTrue(payload.contains("nettool@nolan"),"public key payload name");
                String b64=payload.split(" ")[0];
                byte[] blob=Base64.getDecoder().decode(b64);
                assertTrue(blob.length==524,"android pubkey blob 524 bytes");
                // accept
                out.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000001,262144,"device::ro.product.model=MockBox\0".getBytes("UTF-8")));out.flush();
                // shell exec
                m=readMsg(in);
                assertTrue((Integer)m[0]==AdbClient.CMD_OPEN,"server got OPEN shell");
                String dest=new String((byte[])m[3],"UTF-8");
                assertTrue(dest.startsWith("shell:id"),"shell destination: "+dest.trim());
                int local=(Integer)m[1];
                out.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,7,local,null));out.flush();
                out.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,7,local,"uid=0(root)\n".getBytes("UTF-8")));out.flush();
                m=readMsg(in); assertTrue((Integer)m[0]==AdbClient.CMD_OKAY,"client acked WRTE");
                out.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,7,local,null));out.flush();
                serverLog[0]="done";
            }catch(Throwable e){e.printStackTrace();serverLog[0]="fail:"+e;}
        }}); srv.start();

        AdbClient client=new AdbClient(kp,new AdbClient.Listener(){public void onLog(String s){System.out.println("[client] "+s);}});
        client.connectStreams(cliIn,cliOut);
        assertTrue(client.connected&&client.banner.contains("MockBox"),"client CNXN banner");
        String out=client.exec("id");
        assertTrue(out.contains("uid=0"),"shell output: "+out.trim());
        client.close(); srv.join(5000);
        assertTrue("done".equals(serverLog[0]),"mock adb server completed");

        // --- Telnet live socket ---
        final PipedInputStream tSrvIn=new PipedInputStream(65536); final PipedOutputStream tCliOut=new PipedOutputStream(tSrvIn);
        final PipedInputStream tCliIn=new PipedInputStream(65536); final PipedOutputStream tSrvOut=new PipedOutputStream(tCliIn);
        Thread tsrv=new Thread(new Runnable(){public void run(){
            try{OutputStream o=tSrvOut;InputStream i=tSrvIn;
                o.write(new byte[]{(byte)255,(byte)253,1});o.write("login: ".getBytes("UTF-8"));o.flush();
                byte[] buf=new byte[64];int r=i.read(buf); // negotiation reply + maybe cmd
                o.write("welcome\r\n".getBytes("UTF-8"));o.flush();
                Thread.sleep(300);o.close();
            }catch(Exception e){e.printStackTrace();}
        }});tsrv.start();
        final StringBuilder got=new StringBuilder();
        TelnetClient tc=new TelnetClient(new TelnetClient.Listener(){
            public void onData(String s){synchronized(got){got.append(s);}}
            public void onClosed(String w){}});
        tc.start(tCliIn,tCliOut);
        Thread.sleep(200); tc.send("root\r\n"); Thread.sleep(600);
        synchronized(got){assertTrue(got.toString().contains("login:")&&got.toString().contains("welcome"),"telnet live data: "+got.toString().replace("\r","").replace("\n","|"));}
        tc.close();

        // --- Telnet verify: silent peer must NOT report connected ---
        {
            final PipedInputStream sIn=new PipedInputStream(65536); final PipedOutputStream cOut=new PipedOutputStream(sIn);
            final PipedInputStream cIn=new PipedInputStream(65536); final PipedOutputStream sOut=new PipedOutputStream(cIn);
            final StringBuilder probe=new StringBuilder();
            Thread silent=new Thread(new Runnable(){public void run(){
                try{byte[] b=new byte[64];int r;while((r=sIn.read(b))>0){synchronized(probe){probe.append(new String(b,0,r,"UTF-8"));}}}catch(Exception ignored){}
            }}); silent.setDaemon(true); silent.start();
            TelnetClient tc2=new TelnetClient(new TelnetClient.Listener(){
                public void onData(String s){} public void onClosed(String w){}});
            long t0=System.currentTimeMillis(); String err=null;
            try{ tc2.connectVerified(cIn,cOut,300,300); }catch(Exception e){ err=e.getMessage(); }
            long dt=System.currentTimeMillis()-t0;
            assertTrue(err!=null&&err.contains("端口无响应"),"silent telnet fails verify: "+err);
            assertTrue(!tc2.isConnected()&&!tc2.verified,"silent telnet not connected");
            assertTrue(dt>=550&&dt<3000,"verify waited first+probe ("+dt+"ms)");
            Thread.sleep(100);
            synchronized(probe){assertTrue(probe.toString().contains("\r\n"),"probe newline sent");}
            try{sOut.close();}catch(Exception ignored){}
        }
        // --- Telnet verify: data only after probe -> connected ---
        {
            final PipedInputStream sIn=new PipedInputStream(65536); final PipedOutputStream cOut=new PipedOutputStream(sIn);
            final PipedInputStream cIn=new PipedInputStream(65536); final PipedOutputStream sOut=new PipedOutputStream(cIn);
            Thread lazy=new Thread(new Runnable(){public void run(){
                try{byte[] b=new byte[64];int r=sIn.read(b); // wait probe
                    if(r>0){sOut.write("login: ".getBytes("UTF-8"));sOut.flush();}
                    Thread.sleep(500);sOut.close();}catch(Exception ignored){}
            }}); lazy.setDaemon(true); lazy.start();
            final StringBuilder got2=new StringBuilder();
            TelnetClient tc3=new TelnetClient(new TelnetClient.Listener(){
                public void onData(String s){synchronized(got2){got2.append(s);}} public void onClosed(String w){}});
            tc3.connectVerified(cIn,cOut,300,1000);
            assertTrue(tc3.isConnected()&&tc3.verified,"probe-then-data telnet connected");
            Thread.sleep(150);
            synchronized(got2){assertTrue(got2.toString().contains("login:"),"probe-then-data banner received");}
            tc3.close();
        }
        // --- Telnet verify: immediate banner -> connected fast ---
        {
            final PipedInputStream sIn=new PipedInputStream(65536); final PipedOutputStream cOut=new PipedOutputStream(sIn);
            final PipedInputStream cIn=new PipedInputStream(65536); final PipedOutputStream sOut=new PipedOutputStream(cIn);
            sOut.write("BusyBox login: ".getBytes("UTF-8")); sOut.flush();
            TelnetClient tc4=new TelnetClient(new TelnetClient.Listener(){
                public void onData(String s){} public void onClosed(String w){}});
            long t0=System.currentTimeMillis();
            tc4.connectVerified(cIn,cOut,3000,2000);
            assertTrue(tc4.isConnected()&&System.currentTimeMillis()-t0<1500,"immediate banner connected fast");
            tc4.close(); try{sOut.close();}catch(Exception ignored){}
        }
        // --- Telnet verify: EOF before data -> fail fast, no hang ---
        {
            final PipedInputStream sIn=new PipedInputStream(65536); final PipedOutputStream cOut=new PipedOutputStream(sIn);
            final PipedInputStream cIn=new PipedInputStream(65536); final PipedOutputStream sOut=new PipedOutputStream(cIn);
            sOut.close();
            TelnetClient tc5=new TelnetClient(new TelnetClient.Listener(){
                public void onData(String s){} public void onClosed(String w){}});
            long t0=System.currentTimeMillis(); String err=null;
            try{ tc5.connectVerified(cIn,cOut,3000,2000); }catch(Exception e){ err=e.getMessage(); }
            assertTrue(err!=null&&err.contains("端口无响应")&&System.currentTimeMillis()-t0<2000,"EOF telnet fails fast: "+err);
            assertTrue(!tc5.isConnected(),"EOF telnet not connected");
        }

        // --- Scripts: storage round-trip ---
        List<ScriptStore.Script> defs=ScriptStore.defaults();
        assertTrue(defs.size()==5,"preset scripts 5");
        assertTrue(defs.get(0).name.equals("开ADB5555")&&defs.get(4).name.equals("看logcat尾部"),"preset names");
        List<ScriptStore.Script> tricky=new ArrayList<ScriptStore.Script>();
        tricky.add(new ScriptStore.Script("名字 带空格\n换行","echo 'hi'\necho \"x $HOME\"\n# comment\n"));
        tricky.add(new ScriptStore.Script("",""));
        tricky.add(new ScriptStore.Script("emoji-脚本","printf 'a\\nb'"));
        List<ScriptStore.Script> back=ScriptStore.deserialize(ScriptStore.serialize(tricky));
        assertTrue(back.size()==3,"script round-trip count");
        assertTrue(back.get(0).name.equals(tricky.get(0).name)&&back.get(0).content.equals(tricky.get(0).content),"script round-trip tricky content");
        assertTrue(back.get(2).content.equals(tricky.get(2).content),"script round-trip backslash");
        assertTrue(ScriptStore.deserialize("").isEmpty()&&ScriptStore.deserialize("garbage").isEmpty(),"script deserialize empty/garbage");
        assertTrue(ScriptStore.deserialize(ScriptStore.serialize(new ArrayList<ScriptStore.Script>())).isEmpty(),"script round-trip empty list");

        // --- Scripts: telnet lines ---
        List<String> lines=ScriptStore.telnetLines("#!/bin/sh\r\n\r\nid\r\necho hi\n  \nps\n");
        assertTrue(lines.size()==3&&lines.get(0).equals("id")&&lines.get(2).equals("ps"),"telnet lines skip shebang/blank: "+lines);

        // --- Scripts: adb command quoting, verify by running local sh ---
        String script="#!/bin/sh\necho 'single'\necho \"double $((1+2))\"\nfor i in 1 2; do echo n=$i; done";
        String cmd=ScriptStore.adbCommand(script);
        assertTrue(cmd.startsWith("sh -c '")&&cmd.endsWith("'"),"adb command shape: "+cmd);
        assertTrue(!cmd.contains("#!"),"adb command strips shebang");
        Process proc=new ProcessBuilder("sh","-c",cmd.substring(0,0)+cmd).start();
        // cmd itself is a shell command line; run it via sh -c <cmd>
        String pout=new String(readAll(proc.getInputStream()),"UTF-8");
        proc.waitFor();
        assertTrue(pout.contains("single")&&pout.contains("double 3")&&pout.contains("n=2"),"adb command executes in sh: "+pout.replace("\n","|"));
        String quoteCmd=ScriptStore.adbCommand("echo \"it's\"");
        Process proc2=new ProcessBuilder("sh","-c",quoteCmd).start();
        String pout2=new String(readAll(proc2.getInputStream()),"UTF-8"); proc2.waitFor();
        assertTrue(pout2.trim().equals("it's"),"adb command single-quote escape: "+pout2.trim());

        // --- Scripts: file names ---
        assertTrue(ScriptStore.fileName("开ADB5555").equals("开ADB5555.sh"),"export file name");
        assertTrue(ScriptStore.fileName("a/b c").equals("a_b_c.sh"),"export file name sanitize");
        assertTrue(ScriptStore.nameFromFile("/sdcard/Download/my script.sh").equals("my script"),"import name from .sh");
        assertTrue(ScriptStore.nameFromFile("notes.txt").equals("notes"),"import name from .txt");
        
        // --- APK install paths ---
        assertTrue(ApkInstall.normalize("/sdcard/Download/a.apk",false).equals("/sdcard/Download/a.apk"),"apk local abs path");
        assertTrue(ApkInstall.normalize("Download/a.apk",false).equals("/sdcard/Download/a.apk"),"apk local relative -> /sdcard");
        assertTrue(ApkInstall.normalize("\"/sdcard/Download/my app.apk\"",false).equals("/sdcard/Download/my app.apk"),"apk strip quotes");
        assertTrue(ApkInstall.normalize("a.apk",true).equals("/data/local/tmp/a.apk"),"apk remote relative -> tmp");
        assertTrue(ApkInstall.normalize("~/a.apk",true).equals("/data/local/tmp/a.apk"),"apk remote ~/");
        assertTrue(ApkInstall.validate("/sdcard/Download/a.apk")==null,"apk validate ok");
        assertTrue(ApkInstall.validate("/sdcard/Download/A.APK")==null,"apk validate uppercase ext");
        assertTrue(ApkInstall.validate("")!=null,"apk validate empty");
        assertTrue(ApkInstall.validate("Download/a.apk")!=null,"apk validate relative rejected");
        assertTrue(ApkInstall.validate("/sdcard/Download/a.zip")!=null,"apk validate non-apk rejected");
        assertTrue(ApkInstall.validate("/sdcard/a.apk\nrm -rf /")!=null,"apk validate newline rejected");
        assertTrue(ApkInstall.remoteTmpPath("/sdcard/Download/my app (1).apk").equals("/data/local/tmp/my_app_1_.apk"),"apk remote tmp sanitize: "+ApkInstall.remoteTmpPath("/sdcard/Download/my app (1).apk"));
        assertTrue(ApkInstall.pmInstallCommand("/data/local/tmp/a.apk").equals("pm install -r '/data/local/tmp/a.apk' 2>&1; echo [pm-exit:$?]"),"pm command");
        String trickyPath="/data/local/tmp/it's.apk";
        String pmCmd=ApkInstall.pmInstallCommand(trickyPath);
        Process pp=new ProcessBuilder("sh","-c","printf '%s' "+ApkInstall.shellQuote(trickyPath)).start();
        String pq=new String(readAll(pp.getInputStream()),"UTF-8"); pp.waitFor();
        assertTrue(pq.equals(trickyPath),"pm path quote escape: "+pq+" cmd="+pmCmd);
        assertTrue(ApkInstall.installSucceeded("Success\n[pm-exit:0]"),"install success detect");
        assertTrue(!ApkInstall.installSucceeded("Failure [INSTALL_FAILED]"),"install failure detect");
        List<String> hist=ApkInstall.addHistory("/sdcard/Download/a.apk\n/sdcard/b.apk","/sdcard/Download/a.apk",8);
        assertTrue(hist.size()==2&&hist.get(0).endsWith("a.apk"),"apk history dedupe front");
        List<String> hist2=ApkInstall.addHistory(ApkInstall.joinHistory(hist),"/sdcard/c.apk",2);
        assertTrue(hist2.size()==2&&hist2.get(0).equals("/sdcard/c.apk"),"apk history cap");
        // --- Port probe: parse + classify ---
        assertTrue(PortProbe.parsePorts("23,3000 2323;5555,23,0,99999,abc").equals(
            Arrays.asList(23,3000,2323,5555)),"probe parse ports dedupe/validate");
        assertTrue(PortProbe.parsePorts("").isEmpty()&&PortProbe.parsePorts(null).isEmpty(),"probe parse empty");
        assertTrue(PortProbe.classify(new byte[0])==PortProbe.Kind.SILENT,"probe silent no data");
        assertTrue(PortProbe.classify("BusyBox v1.36\r\nlogin: ".getBytes("UTF-8"))==PortProbe.Kind.TELNET,"probe classify telnet login");
        assertTrue(PortProbe.classify(new byte[]{(byte)255,(byte)253,1,(byte)255,(byte)251,3})==PortProbe.Kind.TELNET,"probe classify telnet IAC");
        assertTrue(PortProbe.classify("HTTP/1.1 200 OK\r\nServer: nginx\r\n\r\n".getBytes("UTF-8"))==PortProbe.Kind.HTTP,"probe classify http");
        assertTrue(PortProbe.classify("hello random service".getBytes("UTF-8"))==PortProbe.Kind.DATA,"probe classify data");
        byte[] cnxn=AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000001,262144,
            "device::ro.product.name=box;ro.product.model=B860;ro.build.version.release=4.4.2;\0".getBytes("UTF-8"));
        assertTrue(PortProbe.classify(cnxn)==PortProbe.Kind.ADB,"probe classify adb cnxn open");
        byte[] auth=AdbClient.buildMessage(AdbClient.CMD_AUTH,1,0,new byte[20]);
        assertTrue(PortProbe.classify(auth)==PortProbe.Kind.ADB_AUTH,"probe classify adb auth needed");
        Object[] parsed=PortProbe.parseAdb(cnxn);
        assertTrue(parsed!=null&&(Integer)parsed[0]==AdbClient.CMD_CNXN,"probe parseAdb cnxn");
        assertTrue(PortProbe.parseAdb("not adb at all, plain text here".getBytes("UTF-8"))==null,"probe parseAdb non-adb null");
        String info=PortProbe.adbBannerInfo((byte[])parsed[2]);
        assertTrue(info.contains("B860")&&info.contains("4.4.2"),"probe adb banner model/version: "+info);
        assertTrue(PortProbe.isAdbPort(5555)&&!PortProbe.isAdbPort(23)&&!PortProbe.isAdbPort(3000),"probe adb port range");
        assertTrue(new PortProbe.Result(5555,PortProbe.Kind.ADB,"B860",12).line().contains("ADB 已开可连"),"probe label adb open");
        assertTrue(new PortProbe.Result(5555,PortProbe.Kind.ADB_AUTH,"",12).line().contains("需盒子授权"),"probe label adb auth");
        assertTrue(new PortProbe.Result(23,PortProbe.Kind.SILENT,"",12).line().contains("无回显"),"probe label silent fake");
        assertTrue(PortProbe.snippet("login: \r\n".getBytes("UTF-8")).equals("login:"),"probe snippet");

        // --- ADB sync push: old adbd (maxdata 4096), sync OK ---
        {
            final byte[] fileData=new byte[52000]; new Random(7).nextBytes(fileData);
            final ByteArrayOutputStream received=new ByteArrayOutputStream();
            final String[] slog=new String[1];
            final PipedInputStream sIn=new PipedInputStream(262144); final PipedOutputStream cOut=new PipedOutputStream(sIn);
            final PipedInputStream cIn=new PipedInputStream(262144); final PipedOutputStream sOut=new PipedOutputStream(cIn);
            Thread srv2=new Thread(new Runnable(){public void run(){
                try{
                    Object[] m=readMsg(sIn); // CNXN
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000000,4096,"device::ro.product.model=OldBox\0".getBytes("UTF-8")));sOut.flush();
                    m=readMsg(sIn); // OPEN sync:
                    assertTrue(new String((byte[])m[3],"UTF-8").startsWith("sync:"),"sync open dest");
                    int local=(Integer)m[1];
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,9,local,null));sOut.flush();
                    ByteArrayOutputStream syncBuf=new ByteArrayOutputStream();
                    boolean done=false;
                    while(!done){
                        m=readMsg(sIn);
                        if((Integer)m[0]==AdbClient.CMD_WRTE){
                            byte[] d=(byte[])m[3];
                            assertTrue(d.length<=4096,"sync WRTE <=4096 ("+d.length+")");
                            syncBuf.write(d);
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,9,local,null));sOut.flush();
                            // parse frames
                            byte[] all=syncBuf.toByteArray(); int off=0;
                            while(all.length-off>=8){
                                String id=new String(all,off,4,"UTF-8");
                                int len=(all[off+4]&0xff)|((all[off+5]&0xff)<<8)|((all[off+6]&0xff)<<16)|((all[off+7]&0xff)<<24);
                                if(id.equals("DONE")){ done=true; off+=8; break; }
                                if(all.length-off<8+len) break;
                                if(id.equals("SEND")){
                                    String sp=new String(all,off+8,len,"UTF-8");
                                    assertTrue(sp.equals("/data/local/tmp/NetTool.apk,33188"),"sync SEND path,mode: "+sp);
                                } else if(id.equals("DATA")){
                                    assertTrue(len<=4088,"sync DATA chunk <=4088 ("+len+")");
                                    received.write(all,off+8,len);
                                }
                                off+=8+len;
                            }
                            syncBuf.reset(); if(off<all.length) syncBuf.write(all,off,all.length-off);
                        } else if((Integer)m[0]==AdbClient.CMD_CLSE){ break; }
                    }
                    byte[] ok=new byte[8]; System.arraycopy("OKAY".getBytes("UTF-8"),0,ok,0,4);
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,9,local,ok));sOut.flush();
                    try{ readMsg(sIn); readMsg(sIn); }catch(Exception ignored){}
                    slog[0]="done";
                }catch(Throwable e){e.printStackTrace();slog[0]="fail:"+e;}
            }}); srv2.start();
            AdbClient c2=new AdbClient(kp,new AdbClient.Listener(){public void onLog(String x){System.out.println("[sync] "+x);}});
            c2.connectStreams(cIn,cOut);
            c2.push(new ByteArrayInputStream(fileData),"/data/local/tmp/NetTool.apk",fileData.length);
            srv2.join(10000);
            assertTrue("done".equals(slog[0]),"mock sync server completed: "+slog[0]);
            assertTrue(Arrays.equals(received.toByteArray(),fileData),"sync received bytes identical "+received.size());
            c2.close();
        }
        // --- ADB sync FAIL -> shell cat fallback ---
        {
            final byte[] fileData=new byte[20000]; new Random(9).nextBytes(fileData);
            final ByteArrayOutputStream received=new ByteArrayOutputStream();
            final String[] slog=new String[1];
            final PipedInputStream sIn=new PipedInputStream(262144); final PipedOutputStream cOut=new PipedOutputStream(sIn);
            final PipedInputStream cIn=new PipedInputStream(262144); final PipedOutputStream sOut=new PipedOutputStream(cIn);
            Thread srv3=new Thread(new Runnable(){public void run(){
                try{
                    Object[] m=readMsg(sIn);
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000000,4096,"device::ro.product.model=OldBox\0".getBytes("UTF-8")));sOut.flush();
                    // OPEN sync -> OKAY, then SEND WRTE -> FAIL + CLSE
                    m=readMsg(sIn); int local=(Integer)m[1];
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,9,local,null));sOut.flush();
                    m=readMsg(sIn); // SEND
                    String reason="Permission denied";
                    ByteArrayOutputStream fb=new ByteArrayOutputStream();
                    fb.write("FAIL".getBytes("UTF-8"));
                    fb.write(reason.length());fb.write(0);fb.write(0);fb.write(0);
                    fb.write(reason.getBytes("UTF-8"));
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,9,local,fb.toByteArray()));sOut.flush();
                    // client acks FAIL, sends CLSE (from catch)
                    m=readMsg(sIn); // OKAY ack
                    m=readMsg(sIn); // CLSE
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,9,local,null));sOut.flush();
                    // OPEN shell:cat
                    m=readMsg(sIn);
                    String dest=new String((byte[])m[3],"UTF-8");
                    assertTrue(dest.startsWith("shell:cat > '/data/local/tmp/"),"fallback shell cat dest: "+dest.trim());
                    int local2=(Integer)m[1];
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,10,local2,null));sOut.flush();
                    while(true){
                        m=readMsg(sIn);
                        if((Integer)m[0]==AdbClient.CMD_WRTE){
                            byte[] d=(byte[])m[3];
                            assertTrue(d.length<=4096,"shell WRTE <=4096");
                            received.write(d);
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,10,local2,null));sOut.flush();
                        } else if((Integer)m[0]==AdbClient.CMD_CLSE) break;
                    }
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,10,local2,null));sOut.flush();
                    // exec ls -l
                    m=readMsg(sIn);
                    String dest2=new String((byte[])m[3],"UTF-8");
                    assertTrue(dest2.contains("ls -l"),"fallback verify ls: "+dest2.trim());
                    int local3=(Integer)m[1];
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,11,local3,null));sOut.flush();
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,11,local3,("-rw-r--r-- 1 root root "+fileData.length+" file.apk\n").getBytes("UTF-8")));sOut.flush();
                    m=readMsg(sIn); // ack
                    sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,11,local3,null));sOut.flush();
                    slog[0]="done";
                }catch(Throwable e){e.printStackTrace();slog[0]="fail:"+e;}
            }}); srv3.start();
            AdbClient c3=new AdbClient(kp,new AdbClient.Listener(){public void onLog(String x){System.out.println("[fallback] "+x);}});
            c3.connectStreams(cIn,cOut);
            String remote=ApkInstall.remoteTmpPath("/sdcard/Download/野草助手-v2.5.21.apk");
            assertTrue(remote.matches("/data/local/tmp/[A-Za-z0-9._-]+"),"remote tmp ASCII only: "+remote);
            c3.push(new ByteArrayInputStream(fileData),remote,fileData.length);
            srv3.join(10000);
            assertTrue("done".equals(slog[0]),"mock fallback server completed: "+slog[0]);
            assertTrue(Arrays.equals(received.toByteArray(),fileData),"fallback received bytes identical "+received.size());
            c3.close();
        }
        assertTrue(ApkInstall.remoteTmpPath("/sdcard/Download/NetTool.apk").equals("/data/local/tmp/NetTool.apk"),"remote tmp plain name kept");

        // --- ADB dead link: exec Broken pipe/EOF -> markDead, auto-reconnect, resend ---
        {
            final int[] connCount={0};
            final List<Boolean> states=Collections.synchronizedList(new ArrayList<Boolean>());
            AdbClient c4=new AdbClient(kp,new AdbClient.Listener(){public void onLog(String x){System.out.println("[reconnect] "+x);}});
            c4.setStateListener(new AdbClient.StateListener(){
                public void onState(boolean c,String why){states.add(c);}});
            c4.setConnector(new AdbClient.Connector(){
                public AdbClient.Conn open(String host,int port) throws Exception{
                    final int n=++connCount[0];
                    final PipedInputStream sIn=new PipedInputStream(65536);
                    final PipedOutputStream cOut=new PipedOutputStream(sIn);
                    final PipedInputStream cIn=new PipedInputStream(65536);
                    final PipedOutputStream sOut=new PipedOutputStream(cIn);
                    Thread srv=new Thread(new Runnable(){public void run(){
                        try{
                            Object[] m=readMsg(sIn); // CNXN
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000000,4096,
                                "device::ro.product.model=OldBox\0".getBytes("UTF-8")));sOut.flush();
                            if(n==1){
                                // link dies right after CNXN (fake-connected like real box)
                                sOut.close(); cOut.close(); return;
                            }
                            m=readMsg(sIn); // OPEN shell:id (resent)
                            String dest=new String((byte[])m[3],"UTF-8");
                            assertTrue(dest.startsWith("shell:id"),"resent shell dest: "+dest.trim());
                            int local=(Integer)m[1];
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,7,local,null));sOut.flush();
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,7,local,"uid=0(root)\n".getBytes("UTF-8")));sOut.flush();
                            readMsg(sIn); // ack
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,7,local,null));sOut.flush();
                            readMsg(sIn); // client CLSE reply
                            // ping stream
                            m=readMsg(sIn);
                            int local2=(Integer)m[1];
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,8,local2,null));sOut.flush();
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,8,local2,"__nettool_ping__\n".getBytes("UTF-8")));sOut.flush();
                            readMsg(sIn);
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,8,local2,null));sOut.flush();
                        }catch(Throwable e){e.printStackTrace();}
                    }}); srv.setDaemon(true); srv.start();
                    return new AdbClient.Conn(cIn,cOut,new Closeable(){
                        public void close(){try{cOut.close();}catch(Exception ignored){}
                            try{cIn.close();}catch(Exception ignored){}}});
                }});
            c4.connect("192.168.100.90",5555);
            assertTrue(c4.connected,"reconnect-test initial connected");
            String out4=c4.exec("id");
            assertTrue(out4.contains("uid=0"),"exec auto-reconnect+resend output: "+out4.trim());
            assertTrue(connCount[0]==2,"exactly one reconnect ("+connCount[0]+")");
            assertTrue(c4.connected,"connected after reconnect");
            assertTrue(states.equals(Arrays.asList(true,false,true)),"state sequence green->red->green: "+states);
            assertTrue(c4.ping(),"keepalive ping ok");
            c4.close();
            assertTrue(!c4.connected,"close clears connected");
        }
        // --- ADB shell CLSE before OKAY -> reconnect + resend ---
        {
            final int[] connCount={0};
            AdbClient c5=new AdbClient(kp,new AdbClient.Listener(){public void onLog(String x){System.out.println("[clse] "+x);}});
            c5.setConnector(new AdbClient.Connector(){
                public AdbClient.Conn open(String host,int port) throws Exception{
                    final int n=++connCount[0];
                    final PipedInputStream sIn=new PipedInputStream(65536);
                    final PipedOutputStream cOut=new PipedOutputStream(sIn);
                    final PipedInputStream cIn=new PipedInputStream(65536);
                    final PipedOutputStream sOut=new PipedOutputStream(cIn);
                    Thread srv=new Thread(new Runnable(){public void run(){
                        try{
                            readMsg(sIn);
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000000,4096,
                                "device::\0".getBytes("UTF-8")));sOut.flush();
                            Object[] m=readMsg(sIn); int local=(Integer)m[1];
                            if(n==1){
                                sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,0,local,null));sOut.flush();
                                Thread.sleep(200); sOut.close(); return;
                            }
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_OKAY,7,local,null));sOut.flush();
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_WRTE,7,local,"MBAO2V2\n".getBytes("UTF-8")));sOut.flush();
                            readMsg(sIn);
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_CLSE,7,local,null));sOut.flush();
                        }catch(Throwable e){e.printStackTrace();}
                    }}); srv.setDaemon(true); srv.start();
                    return new AdbClient.Conn(cIn,cOut,null);
                }});
            c5.connect("192.168.100.90",5555);
            String out5=c5.exec("getprop ro.product.model");
            assertTrue(out5.contains("MBAO2V2")&&connCount[0]==2,"CLSE-before-OKAY reconnect resend: "+out5.trim());
            c5.close();
        }
        // --- ADB supervisor: failed reconnect keeps target, next retry succeeds ---
        {
            final int[] connCount={0};
            AdbClient c6=new AdbClient(kp,new AdbClient.Listener(){public void onLog(String x){System.out.println("[supervisor] "+x);}});
            c6.setConnector(new AdbClient.Connector(){
                public AdbClient.Conn open(String host,int port) throws Exception{
                    final int n=++connCount[0];
                    if(n==2) throw new java.net.ConnectException("Connection refused (adbd restarting)");
                    final PipedInputStream sIn=new PipedInputStream(65536);
                    final PipedOutputStream cOut=new PipedOutputStream(sIn);
                    final PipedInputStream cIn=new PipedInputStream(65536);
                    final PipedOutputStream sOut=new PipedOutputStream(cIn);
                    Thread srv=new Thread(new Runnable(){public void run(){
                        try{
                            readMsg(sIn);
                            sOut.write(AdbClient.buildMessage(AdbClient.CMD_CNXN,0x01000000,4096,
                                "device::\0".getBytes("UTF-8")));sOut.flush();
                            if(n==1){ Thread.sleep(100); sOut.close(); cOut.close(); }
                        }catch(Throwable e){e.printStackTrace();}
                    }}); srv.setDaemon(true); srv.start();
                    return new AdbClient.Conn(cIn,cOut,null);
                }});
            c6.connect("192.168.100.90",5555,60000,false);
            assertTrue(c6.connected,"supervisor-test initial connected");
            c6.forceDead("adbd 重启");
            assertTrue(!c6.connected&&c6.host()!=null,"forceDead keeps target");
            boolean threw=false;
            try{ c6.reconnectIfIdle(); }catch(Exception e){ threw=true; }
            assertTrue(threw&&!c6.connected,"reconnect during adbd restart fails");
            assertTrue(c6.host()!=null,"failed reconnect keeps target for next retry");
            assertTrue(c6.reconnectIfIdle()&&c6.connected&&connCount[0]==3,
                "supervisor retry reconnects once adbd is back");
            c6.close();
            assertTrue(c6.host()==null,"explicit close forgets target");
        }
        // --- HttpPush: command, scoring, ok-check, serve via pipes ---
        {
            String dlCmd=HttpPush.downloadCommand("http://192.168.100.90:12345/ab12/app.apk","/data/local/tmp/app.apk");
            assertTrue(dlCmd.contains("busybox wget -O '/data/local/tmp/app.apk' 'http://192.168.100.90:12345/ab12/app.apk'"),"http dl cmd busybox first");
            assertTrue(dlCmd.contains("|| wget -O")&&dlCmd.contains("|| curl -L -o")&&dlCmd.contains("[dl-exit:$?]"),"http dl cmd fallbacks");
            assertTrue(HttpPush.scoreIp("wlan0","192.168.100.90")>HttpPush.scoreIp("rmnet0","10.0.0.2"),"http ip score wlan>cellular");
            assertTrue(HttpPush.scoreIp("wlan0","169.254.1.2")<0,"http ip link-local rejected");
            assertTrue(HttpPush.downloadOk("[dl-exit:0]",12345,""),"http dl ok exit0");
            assertTrue(HttpPush.downloadOk("",12345,"-rw-r--r-- 12345 app.apk"),"http dl ok size match");
            assertTrue(!HttpPush.downloadOk("[dl-exit:1]",12345,"-rw-r--r-- 999 app.apk"),"http dl not ok");
            final byte[] apk=new byte[100000]; new Random(3).nextBytes(apk);
            final int[] lastPct={-1};
            HttpPush hp=new HttpPush(apk,"app.apk",new HttpPush.Listener(){
                public void onProgress(int pct,long sent,long total){lastPct[0]=pct;}
                public void onLog(String s){System.out.println("[http-test] "+s);}});
            hp.token="testtoken123";
            String req="GET /testtoken123/app.apk HTTP/1.1\r\nHost: phone\r\nUser-Agent: Wget\r\n\r\n";
            ByteArrayOutputStream resp=new ByteArrayOutputStream();
            hp.handle(new ByteArrayInputStream(req.getBytes("UTF-8")),resp);
            byte[] all=resp.toByteArray();
            String head=new String(all,0,Math.min(200,all.length),"UTF-8");
            assertTrue(head.startsWith("HTTP/1.1 200 OK")&&head.contains("Content-Length: 100000"),"http serve 200+length");
            int sep=head.indexOf("\r\n\r\n");
            assertTrue(Arrays.equals(Arrays.copyOfRange(all,sep+4,all.length),apk),"http serve bytes identical");
            assertTrue(hp.servedBytes()==100000&&hp.awaitServed(100)&&lastPct[0]==100,"http served complete pct100");
            // wrong token -> 404, nothing served
            HttpPush hp2=new HttpPush(apk,"app.apk",null); hp2.token="righttoken";
            ByteArrayOutputStream resp2=new ByteArrayOutputStream();
            hp2.handle(new ByteArrayInputStream("GET /wrong/app.apk HTTP/1.1\r\n\r\n".getBytes("UTF-8")),resp2);
            assertTrue(new String(resp2.toByteArray(),"UTF-8").contains("404")&&hp2.servedBytes()==-1,"http wrong token 404");
        }
        // --- Updater: update.json parse / newer / sha256 ---
        {
            String json="{\"versionCode\": 13, \"versionName\": \"2.2\", \"apkUrl\": \"https://github.com/a1607987315/NetTool/releases/latest/download/NetTool.apk\", \"sha256\": \"96787aa38c8bb822dac9e7c30bde68c718f62ff9dd2c3442cc8518c145683af2\"}";
            Updater.Info uinfo=Updater.parse(json);
            assertTrue(uinfo.versionCode==13&&uinfo.versionName.equals("2.2")&&uinfo.apkUrl.endsWith("NetTool.apk"),"updater parse fields");
            assertTrue(Updater.isNewer(uinfo,12)&&!Updater.isNewer(uinfo,13)&&!Updater.isNewer(uinfo,14),"updater isNewer");
            assertTrue(Updater.sha256Hex("abc".getBytes("UTF-8"))
                .equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"),"updater sha256 abc");
            boolean bad=false;
            try{Updater.parse("{\"versionCode\":13,\"versionName\":\"2.2\",\"apkUrl\":\"http://x/y.apk\",\"sha256\":\"abc\"}");}
            catch(Exception e){bad=true;}
            assertTrue(bad,"updater rejects http/bad sha");
        }
        System.out.println("ALL TESTS PASSED");
    }
}
