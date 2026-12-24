package com.nolan.nettool;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.drawable.*;
import android.net.Uri;
import android.database.Cursor;
import android.provider.OpenableColumns;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.*;
import java.security.*;
import java.security.spec.*;
import java.util.*;

public class MainActivity extends Activity {
    private static final int BG=0xFFF2F5F8, CARD=0xFFFFFFFF, TEXT=0xFF26323D, BLUE=0xFF198CFF,
        GREY=0xFFE4EBF1, MUTED=0xFF6B7A89, GREEN=0xFF2E9E5B, RED=0xFFD64545, DARK=0xFF10202E;
    private EditText ipEt, portEt, cmdEt;
    private TextView statusTv, outputTv;
    private ScrollView scroll;
    private Button telnetTab, adbTab, connectBtn;
    private LinearLayout quickRow;
    private boolean adbMode=false;
    private volatile boolean connecting=false;
    private volatile int connectGen=0;
    private TelnetClient telnet;
    private AdbClient adb;
    private Handler handler=new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private int historyIdx=0;
    private Uri pickedApk=null;
    private List<ScriptStore.Script> scripts=new ArrayList<ScriptStore.Script>();
    private int selectedScript=-1;
    private LinearLayout scriptRow;
    private TextView scriptSelTv;

    private String appVersion(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionName;}
        catch(Exception e){return "?";}
    }
    private int appVersionCode(){
        try{return getPackageManager().getPackageInfo(getPackageName(),0).versionCode;}
        catch(Exception e){return 0;}
    }
    private int dp(int v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    private GradientDrawable rounded(int color,int radius){
        GradientDrawable g=new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    private void setBg(View v,int color){ v.setBackground(rounded(color,16)); }
    private LinearLayout.LayoutParams margins(LinearLayout.LayoutParams lp,int t,int b){
        lp.setMargins(0,dp(t),0,dp(b)); return lp;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("nettool",MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG); col.setPadding(dp(16),dp(14),dp(16),dp(96));

        LinearLayout titleRow=new LinearLayout(this); titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=tv("NetTool",26,true); title.setSingleLine(true);
        titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView verTv=tv("v"+appVersion(),13,true); verTv.setSingleLine(true); verTv.setTextColor(BLUE);
        verTv.setBackground(rounded(GREY,10)); verTv.setPadding(dp(14),dp(8),dp(14),dp(8));
        verTv.setMinHeight(dp(40)); verTv.setGravity(Gravity.CENTER);
        verTv.setContentDescription("版本号，点此检查更新");
        if(Build.VERSION.SDK_INT>=26) verTv.setTooltipText("点此检查更新");
        verTv.setOnClickListener(new View.OnClickListener(){public void onClick(View v){updateDialog();}});
        titleRow.addView(verTv,new LinearLayout.LayoutParams(-2,-2));
        col.addView(titleRow);
        TextView hint=tv("Telnet 登录开 adbd，再切 ADB 连同一 IP",13,false);
        hint.setTextColor(MUTED); hint.setSingleLine(true); col.addView(hint);

        // segmented mode switch
        LinearLayout tabs=new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(rounded(GREY,18)); tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        telnetTab=btn("Telnet",new View.OnClickListener(){public void onClick(View v){setMode(false);}});
        adbTab=btn("ADB",new View.OnClickListener(){public void onClick(View v){setMode(true);}});
        tabs.addView(telnetTab,new LinearLayout.LayoutParams(0,dp(40),1));
        tabs.addView(adbTab,new LinearLayout.LayoutParams(0,dp(40),1));
        col.addView(tabs,margins(new LinearLayout.LayoutParams(-1,-2),6,8));

        // connection card
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(CARD,24)); card.setElevation(dp(3));
        card.setPadding(dp(14),dp(14),dp(14),dp(12));
        LinearLayout addr=new LinearLayout(this); addr.setOrientation(LinearLayout.HORIZONTAL);
        ipEt=edit(prefs.getString("ip","192.168.10."),"机顶盒 IP");
        ipEt.setInputType(InputType.TYPE_CLASS_TEXT);
        portEt=edit("23","端口");
        portEt.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams ipLp=new LinearLayout.LayoutParams(0,dp(48),3);
        ipLp.setMargins(0,0,dp(8),0); addr.addView(ipEt,ipLp);
        addr.addView(portEt,new LinearLayout.LayoutParams(0,dp(48),1));
        card.addView(addr);

        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        connectBtn=btn("连接",new View.OnClickListener(){public void onClick(View v){toggleConnect();}});
        Button hist=btn("历史",new View.OnClickListener(){public void onClick(View v){cycleHistory();}});
        Button probe=btn("探测",new View.OnClickListener(){public void onClick(View v){probeDialog();}});
        Button toAdb=btn("切ADB",new View.OnClickListener(){public void onClick(View v){
            setMode(true); if(adb==null||!adb.connected) toggleConnect();
        }});
        addWeighted(row,connectBtn); addWeighted(row,hist); addWeighted(row,probe); addWeighted(row,toAdb);
        card.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),6,0));
        statusTv=tv("未连接",13,false); statusTv.setSingleLine(true); statusTv.setTextColor(MUTED);
        card.addView(statusTv);
        col.addView(card);

        quickRow=new LinearLayout(this); quickRow.setOrientation(LinearLayout.HORIZONTAL);
        col.addView(quickRow,margins(new LinearLayout.LayoutParams(-1,-2),8,2));
        buildQuickButtons();

        loadScripts();
        scriptSelTv=tv("脚本（点选后执行）",13,true); scriptSelTv.setSingleLine(true); col.addView(scriptSelTv);
        HorizontalScrollView hs=new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        scriptRow=new LinearLayout(this); scriptRow.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(scriptRow); col.addView(hs);
        LinearLayout srow=new LinearLayout(this); srow.setOrientation(LinearLayout.HORIZONTAL);
        Button runBtn=btn("执行",new View.OnClickListener(){public void onClick(View v){runSelectedScript();}});
        setBg(runBtn,BLUE); runBtn.setTextColor(Color.WHITE);
        addWeighted(srow,runBtn);
        addWeighted(srow,btn("新建",new View.OnClickListener(){public void onClick(View v){editScript(-1,"","");}}));
        addWeighted(srow,btn("导入",new View.OnClickListener(){public void onClick(View v){pickScript();}}));
        addWeighted(srow,btn("编辑",new View.OnClickListener(){public void onClick(View v){
            if(selectedScript>=0&&selectedScript<scripts.size())
                editScript(selectedScript,scripts.get(selectedScript).name,scripts.get(selectedScript).content);
            else append("[先点选一条脚本]\n");}}));
        addWeighted(srow,btn("更多",new View.OnClickListener(){public void onClick(View v){
            new AlertDialog.Builder(MainActivity.this).setTitle("脚本操作")
            .setItems(new String[]{"删除","导出","分享"},new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    if(w==0)deleteSelectedScript(); else if(w==1)exportSelectedScript(); else shareSelectedScript();}}).show();}}));
        col.addView(srow,margins(new LinearLayout.LayoutParams(-1,-2),6,0));
        buildScriptButtons();
        handler.postDelayed(adbKeepalive,20000);

        scroll=new ScrollView(this); scroll.setBackground(rounded(DARK,22)); scroll.setElevation(dp(3));
        outputTv=new TextView(this); outputTv.setTextColor(0xFFE8F2F8); outputTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,13);
        outputTv.setPadding(dp(12),dp(10),dp(12),dp(10));
        outputTv.setTypeface(android.graphics.Typeface.MONOSPACE);
        outputTv.setTextIsSelectable(true);
        scroll.addView(outputTv);
        scroll.setMinimumHeight(dp(240)); col.addView(scroll,margins(new LinearLayout.LayoutParams(-1,0,1),8,0));

        LinearLayout cmdRow=new LinearLayout(this); cmdRow.setOrientation(LinearLayout.HORIZONTAL);
        cmdEt=edit("","输入命令，如 id / getprop ro.product.model");
        cmdEt.setImeOptions(EditorInfo.IME_ACTION_SEND);
        cmdEt.setOnEditorActionListener(new TextView.OnEditorActionListener(){
            public boolean onEditorAction(TextView v,int id,KeyEvent e){
                sendCmd(cmdEt.getText().toString()); return true;}});
        Button send=btn("发送",new View.OnClickListener(){public void onClick(View v){sendCmd(cmdEt.getText().toString());}});
        setBg(send,BLUE); send.setTextColor(Color.WHITE);
        LinearLayout.LayoutParams cmdLp=new LinearLayout.LayoutParams(0,dp(48),3);
        cmdLp.setMargins(0,0,dp(8),0); cmdRow.addView(cmdEt,cmdLp);
        cmdRow.addView(send,new LinearLayout.LayoutParams(0,dp(48),1));
        col.addView(cmdRow,margins(new LinearLayout.LayoutParams(-1,-2),6,0));

        LinearLayout row2=new LinearLayout(this); row2.setOrientation(LinearLayout.HORIZONTAL);
        addWeighted(row2,btn("logcat",new View.OnClickListener(){public void onClick(View v){
            if(adbMode) sendCmd("logcat -d -t 200"); else append("[提示] logcat 在 ADB 页用\n");}}));
        addWeighted(row2,btn("装APK",new View.OnClickListener(){public void onClick(View v){installApkMenu();}}));
        addWeighted(row2,btn("ADB密码",new View.OnClickListener(){public void onClick(View v){zteCalcDialog();}}));
        addWeighted(row2,btn("清屏",new View.OnClickListener(){public void onClick(View v){outputTv.setText("");}}));
        col.addView(row2,margins(new LinearLayout.LayoutParams(-1,dp(44)),6,0));


        // Flyme-style floating bottom navigation (shortcuts, functions unchanged)
        FrameLayout root=new FrameLayout(this); root.setBackgroundColor(BG);
        root.addView(col,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout nav=new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackground(rounded(CARD,30)); nav.setElevation(dp(8));
        nav.setPadding(dp(8),dp(6),dp(8),dp(6)); nav.setGravity(Gravity.CENTER_VERTICAL);
        String[][] navDefs={{"⌂","Telnet"},{"▦","ADB"},{"</>","脚本"},{"◎","探测"},{"⚙","设置"}};
        for(int i=0;i<navDefs.length;i++){
            final int idx=i;
            TextView item=tv(navDefs[i][0]+"\n"+navDefs[i][1],12,true);
            item.setGravity(Gravity.CENTER); item.setPadding(dp(4),dp(6),dp(4),dp(6));
            item.setBackground(rounded(i==0?GREY:Color.TRANSPARENT,22));
            item.setTextColor(i==0?BLUE:TEXT);
            item.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
                if(idx==0)setMode(false); else if(idx==1)setMode(true);
                else if(idx==2)runSelectedScript(); else if(idx==3)probeDialog(); else updateDialog();
            }});
            nav.addView(item,new LinearLayout.LayoutParams(0,-2,1));
        }
        FrameLayout.LayoutParams navLp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        navLp.setMargins(dp(16),0,dp(16),dp(14));
        root.addView(nav,navLp);
        setContentView(root);
        setMode(false);
        if(prefs.getBoolean("auto_update",true))
            handler.postDelayed(new Runnable(){public void run(){checkUpdate(false);}},2000);
        append("NetTool "+appVersion()+"。不知道盒子 Telnet 是哪个端口先点「探测」扫常见端口（23/3000/2323/5555…），以收到回显为准，点结果自动填端口。连接收到回显才算连上，无响应会报错。登录后点「开ADB」，再切 ADB（默认5555）。ADB 连上后点「装APK」可选文件、填手机本地路径或盒子路径自动安装。\n");
    }

    private void zteCalcDialog(){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(16),dp(8),dp(16),dp(8));
        final EditText macEt=edit(prefs.getString("zte_mac",""),"MAC 地址，如 AA:BB:CC:DD:EE:FF");
        final EditText randEt=edit("","随机码（带C自动选20180207档）");
        final TextView result=tv("",20,true);
        box.addView(macEt); box.addView(randEt); box.addView(result);
        new AlertDialog.Builder(this).setTitle("中兴 ADB 动态密码").setView(box)
            .setPositiveButton("计算",null)
            .setNegativeButton("关闭",null).show()
            .getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener(){
                public void onClick(View v){
                    try{
                        String mac=macEt.getText().toString(), rand=randEt.getText().toString().trim();
                        if(mac.trim().length()==0||rand.length()==0){result.setText("MAC 和随机码都要填");return;}
                        prefs.edit().putString("zte_mac",ZteAdbCalc.normalizeMac(mac)).apply();
                        int pwd=ZteAdbCalc.calc(mac,rand);
                        result.setText("动态密码："+pwd+"\n（"+ZteAdbCalc.tier(rand)+" 档，填到盒子选授权时间后打开ADB）");
                        append("[中兴ADB密码] 已计算，填到盒子动态密码框\n");
                    }catch(Exception e){result.setText("计算失败："+e.getMessage());}
                }});
    }
    private void addWeighted(LinearLayout row,View v){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(44),1);
        if(row.getChildCount()>0) lp.setMargins(dp(6),0,0,0);
        row.addView(v,lp);
    }
    private LinearLayout.LayoutParams weight(){return new LinearLayout.LayoutParams(0,dp(48),1);}
    private TextView tv(String s,int size,boolean bold){
        TextView t=new TextView(this); t.setText(s); t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,size); t.setTextColor(TEXT);
        if(bold)t.setTypeface(null,android.graphics.Typeface.BOLD);
        t.setPadding(dp(2),dp(2),dp(2),dp(2)); return t;
    }
    private EditText edit(String val,String hint){
        EditText e=new EditText(this); e.setText(val); e.setHint(hint); e.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,15);
        e.setTextColor(TEXT); e.setHintTextColor(MUTED); e.setSingleLine(true);
        GradientDrawable g=rounded(0xFFF2F5F8,16); g.setStroke(dp(1),GREY); e.setBackground(g);
        e.setPadding(dp(12),dp(8),dp(12),dp(8)); return e;
    }
    private Button btn(String s,View.OnClickListener l){
        Button b=new Button(this); b.setText(s);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,14); b.setTextColor(TEXT);
        b.setAllCaps(false); b.setSingleLine(true); b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setPadding(dp(4),0,dp(4),0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setOnClickListener(l);
        StateListDrawable st=new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_pressed},rounded(0xFFCFDEEC,16));
        st.addState(new int[]{},rounded(GREY,16));
        b.setBackground(st);
        return b;
    }
    private void paintTabs(){
        telnetTab.setBackground(rounded(!adbMode?BLUE:Color.TRANSPARENT,10));
        telnetTab.setTextColor(!adbMode?Color.WHITE:TEXT);
        adbTab.setBackground(rounded(adbMode?BLUE:Color.TRANSPARENT,10));
        adbTab.setTextColor(adbMode?Color.WHITE:TEXT);
    }
    private void setMode(boolean adbM){
        adbMode=adbM; paintTabs();
        portEt.setText(adbMode?"5555":"23");
        buildQuickButtons(); updateConnectLabel();
    }
    private void buildQuickButtons(){
        quickRow.removeAllViews();
        String[][] defs = adbMode ? new String[][]{
            {"id","id"},{"型号","getprop ro.product.model"},{"重启adbd","stop adbd; start adbd"}
        } : new String[][]{
            {"开ADB","setprop service.adb.tcp.port 5555; stop adbd; start adbd"},
            {"查IP","ifconfig"},
            {"开adbd2","/system/bin/adbd &"}
        };
        for(int i=0;i<defs.length;i++){
            final int idx=i; final String key=(adbMode?"q_adb_":"q_tel_")+i;
            final String label=defs[i][0];
            final String cmd=prefs.getString(key,defs[i][1]);
            Button b=btn(label,new View.OnClickListener(){public void onClick(View v){
                String c=prefs.getString(key,defs[idx][1]); cmdEt.setText(c); sendCmd(c);}});
            b.setOnLongClickListener(new View.OnLongClickListener(){public boolean onLongClick(View v){
                editQuick(key,label,prefs.getString(key,defs[idx][1])); return true;}});
            addWeighted(quickRow,b);
        }
    }
    private void editQuick(final String key,String label,String cur){
        final EditText e=new EditText(this); e.setText(cur);
        new AlertDialog.Builder(this).setTitle("编辑快捷命令："+label).setView(e)
            .setPositiveButton("保存",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    prefs.edit().putString(key,e.getText().toString()).apply();
                    append("[已保存快捷命令]\n");}})
            .setNegativeButton("取消",null).show();
    }
    private boolean isConnected(){
        return adbMode ? (adb!=null&&adb.connected) : (telnet!=null&&telnet.isConnected());
    }
    private void updateConnectLabel(){
        connectBtn.setText(connecting?"取消":isConnected()?"断开":"连接");
        setBg(connectBtn,isConnected()?GREEN:BLUE); connectBtn.setTextColor(Color.WHITE);
    }
    private void append(final String s){
        handler.post(new Runnable(){public void run(){
            outputTv.append(s);
            scroll.post(new Runnable(){public void run(){scroll.fullScroll(View.FOCUS_DOWN);}});
        }});
    }
    private void setStatus(final String s){
        handler.post(new Runnable(){public void run(){
            statusTv.setText(s);
            boolean fail=s.contains("失败")||s.contains("无响应")||s.contains("已断开");
            statusTv.setTextColor(fail?RED:isConnected()?GREEN:MUTED);
            updateConnectLabel();}});
    }
    /** ADB keepalive: ping every 20s while connected & idle; dead link turns status red. */
    private final Runnable adbKeepalive=new Runnable(){public void run(){
        final AdbClient a=adb;
        if(a!=null&&a.connected&&!a.isBusy()){
            new Thread(new Runnable(){public void run(){
                if(!a.ping()&&adb==a&&!a.connected)
                    setStatus("ADB 已断开（保活无响应），点连接重连");
            }}).start();
        }
        handler.postDelayed(this,20000);
    }};
    private void saveHistory(String ip){
        String h=prefs.getString("history","");
        List<String> list=new ArrayList<String>();
        list.add(ip);
        for(String x:h.split("\n")) if(x.length()>0&&!x.equals(ip)&&list.size()<8) list.add(x);
        StringBuilder sb=new StringBuilder();
        for(String x:list){if(sb.length()>0)sb.append("\n");sb.append(x);}
        prefs.edit().putString("history",sb.toString()).putString("ip",ip).apply();
    }
    private void cycleHistory(){
        String h=prefs.getString("history","");
        if(h.length()==0){append("[无历史地址]\n");return;}
        String[] arr=h.split("\n");
        ipEt.setText(arr[historyIdx%arr.length]); historyIdx++;
    }
    private void toggleConnect(){
        if(connecting){ // cancel in-flight attempt
            connectGen++; connecting=false;
            if(telnet!=null)telnet.close(); if(adb!=null)adb.close();
            setStatus("已取消连接"); return;
        }
        if(isConnected()){
            if(adbMode){if(adb!=null)adb.close();}else{if(telnet!=null)telnet.close();}
            setStatus("已断开"); return;
        }
        final String ip=ipEt.getText().toString().trim();
        int p; try{p=Integer.parseInt(portEt.getText().toString().trim());}catch(Exception e){p=adbMode?5555:23;}
        final int port=p;
        final boolean mode=adbMode;
        final int gen=++connectGen;
        connecting=true;
        saveHistory(ip);
        setStatus("连接中 "+ip+":"+port+" …");
        new Thread(new Runnable(){public void run(){
            try{
                if(mode){
                    adb=new AdbClient(loadOrCreateKey(),new AdbClient.Listener(){
                        public void onLog(String s){append("[ADB] "+s+"\n");}});
                    final AdbClient a=adb;
                    adb.setStateListener(new AdbClient.StateListener(){
                        public void onState(boolean c,String why){
                            if(adb!=a) return;
                            if(c) setStatus("ADB 已连接 "+a.host()+":"+a.port());
                            else setStatus("ADB 已断开："+why+"（再发命令会自动重连）");
                        }});
                    adb.connect(ip,port);
                    if(gen==connectGen) setStatus("ADB 已连接 "+ip+":"+port);
                }else{
                    telnet=new TelnetClient(new TelnetClient.Listener(){
                        public void onData(String s){append(s);}
                        public void onClosed(String why){
                            if(gen==connectGen) setStatus("Telnet "+why);}});
                    telnet.setStateListener(new TelnetClient.StateListener(){
                        public void onState(String st){
                            if(gen==connectGen)
                                setStatus(st+" "+ip+":"+port+" …");}});
                    telnet.connect(ip,port); // returns only after peer data verified
                    if(gen==connectGen){
                        setStatus("Telnet 已连接 "+ip+":"+port+"（登录后点「开ADB」）");
                        append("\n[Telnet 已连接 "+ip+":"+port+"]\n");
                    }
                }
            }catch(Exception e){
                if(gen==connectGen){
                    append("[连接失败] "+e.getMessage()+"\n");
                    setStatus("连接失败: "+e.getMessage());
                }
            }
            if(gen==connectGen) connecting=false;
            handler.post(new Runnable(){public void run(){updateConnectLabel();}});
        }}).start();
    }
    // ---- port probe ----
    private void probeDialog(){
        final String ip=ipEt.getText().toString().trim();
        if(ip.length()==0||ip.endsWith(".")){append("[探测] 先填完整盒子 IP\n");return;}
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        TextView tip=tv("扫 "+ip+" 常见端口，以收到回显为准（代理假通不算）。5555 做 ADB 握手：已开可连/需授权/非ADB/未开。点结果填入端口。",12,false);
        tip.setTextColor(MUTED); box.addView(tip);
        final EditText portsEt=new EditText(this);
        portsEt.setText(prefs.getString("probe_ports",PortProbe.DEFAULT_PORTS));
        portsEt.setHint("端口列表，逗号分隔，可改");
        portsEt.setSingleLine(true); portsEt.setTextSize(14);
        box.addView(portsEt);
        final TextView prog=tv("点「开始探测」",12,false); prog.setTextColor(MUTED); box.addView(prog);
        final List<PortProbe.Result> results=Collections.synchronizedList(new ArrayList<PortProbe.Result>());
        final ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,new ArrayList<String>());
        final ListView lv=new ListView(this); lv.setAdapter(adapter);
        box.addView(lv,new LinearLayout.LayoutParams(-1,dp(320)));
        final AlertDialog dlg=new AlertDialog.Builder(this)
            .setTitle("探测端口 "+ip).setView(box)
            .setPositiveButton("开始探测",null)
            .setNegativeButton("关闭",null).create();
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener(){
            public void onItemClick(AdapterView<?> parent,View v,int pos,long id){
                PortProbe.Result r;
                synchronized(results){ if(pos>=results.size())return; r=results.get(pos); }
                boolean adbKind=r.kind==PortProbe.Kind.ADB||r.kind==PortProbe.Kind.ADB_AUTH;
                setMode(adbKind);
                portEt.setText(String.valueOf(r.port));
                append("[探测] 已填 "+ip+":"+r.port+" "+r.label()+(r.banner.length()>0?" 「"+r.banner+"」":"")+"\n");
                dlg.dismiss();
            }});
        dlg.show();
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener(){
            public void onClick(View v){
                final List<Integer> ports=PortProbe.parsePorts(portsEt.getText().toString());
                if(ports.isEmpty()){prog.setText("端口列表为空，填如 23,3000,5555");return;}
                prefs.edit().putString("probe_ports",portsEt.getText().toString().trim()).apply();
                saveHistory(ip);
                synchronized(results){results.clear();}
                adapter.clear(); adapter.notifyDataSetChanged();
                prog.setText("探测中 "+ip+" 共 "+ports.size()+" 个端口…");
                append("[探测] "+ip+" 端口 "+ports+"\n");
                new Thread(new Runnable(){public void run(){
                    KeyPair key=null;
                    try{key=loadOrCreateKey();}catch(Exception ignored){}
                    final List<PortProbe.Result> all=PortProbe.scan(ip,ports,key,
                        new PortProbe.Listener(){public void onResult(final PortProbe.Result r){
                            handler.post(new Runnable(){public void run(){
                                synchronized(results){results.add(r);}
                                adapter.add(r.line()); adapter.notifyDataSetChanged();
                                prog.setText("探测中… 已回 "+adapter.getCount()+"/"+ports.size());
                            }});}});
                    handler.post(new Runnable(){public void run(){
                        synchronized(results){results.clear();results.addAll(all);}
                        adapter.clear();
                        for(PortProbe.Result r:all) adapter.add(r.line());
                        adapter.notifyDataSetChanged();
                        int tel=0,adbOk=0,adbAuth=0;
                        for(PortProbe.Result r:all){
                            if(r.kind==PortProbe.Kind.TELNET)tel++;
                            if(r.kind==PortProbe.Kind.ADB)adbOk++;
                            if(r.kind==PortProbe.Kind.ADB_AUTH)adbAuth++;
                        }
                        prog.setText("完成：Telnet "+tel+" 个，ADB可连 "+adbOk+" 个，ADB需授权 "+adbAuth+" 个。点一行填入。");
                        for(PortProbe.Result r:all) append("[探测] "+r.line()+"\n");
                    }});
                }}).start();
            }});
    }
    private void sendCmd(final String cmd){
        if(cmd==null||cmd.trim().length()==0) return;
        append("\n$ "+cmd+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                if(adbMode){
                    if(adb==null){append("[ADB 未连接] 先点连接\n");return;}
                    append(adb.exec(cmd)); // dead link: auto-reconnect once + resend inside
                }else{
                    if(telnet==null||!telnet.isConnected()){append("[Telnet 未连接]\n");return;}
                    telnet.send(cmd+"\r\n");
                }
            }catch(Exception e){
                append("[发送失败] "+e+"\n");
                if(adbMode&&adb!=null&&!adb.connected)
                    setStatus("ADB 已断开：发送失败 "+e.getMessage());
            }
        }}).start();
    }
    // ---- scripts ----
    private void loadScripts(){
        if(!prefs.contains("scripts")){
            scripts=ScriptStore.defaults(); saveScripts();
        }else scripts=ScriptStore.deserialize(prefs.getString("scripts",""));
        if(!scripts.isEmpty()) selectedScript=0;
    }
    private void saveScripts(){
        prefs.edit().putString("scripts",ScriptStore.serialize(scripts)).apply();
    }
    private void buildScriptButtons(){
        if(scriptRow==null) return;
        scriptRow.removeAllViews();
        for(int i=0;i<scripts.size();i++){
            final int idx=i;
            Button b=btn(scripts.get(i).name,new View.OnClickListener(){
                public void onClick(View v){selectedScript=idx; buildScriptButtons();}});
            b.setOnLongClickListener(new View.OnLongClickListener(){
                public boolean onLongClick(View v){selectedScript=idx; buildScriptButtons(); runSelectedScript(); return true;}});
            if(i==selectedScript){b.setTag("sel"); setBg(b,BLUE); b.setTextColor(Color.WHITE);}
            b.setMaxWidth(dp(150)); LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,dp(40));
            lp.setMargins(0,0,dp(6),0); scriptRow.addView(b,lp);
        }
        if(scripts.isEmpty()){
            TextView t=tv("（暂无脚本，点「新建」或「导入」）",13,false); scriptRow.addView(t);
        }
        scriptSelTv.setText(selectedScript>=0&&selectedScript<scripts.size()
            ? "脚本：已选「"+scripts.get(selectedScript).name+"」（长按直接执行）"
            : "脚本（点选后执行）");
    }
    private void editScript(final int idx,String name,String content){
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        final EditText nameEt=new EditText(this); nameEt.setText(name); nameEt.setHint("脚本名称");
        nameEt.setSingleLine(true); nameEt.setTextSize(16);
        final EditText bodyEt=new EditText(this); bodyEt.setText(content);
        bodyEt.setHint("脚本内容，每行一条命令"); bodyEt.setTextSize(14);
        bodyEt.setGravity(Gravity.TOP); bodyEt.setMinHeight(dp(180));
        bodyEt.setTypeface(android.graphics.Typeface.MONOSPACE);
        box.addView(nameEt); box.addView(bodyEt);
        ScrollView sv=new ScrollView(this); sv.addView(box);
        new AlertDialog.Builder(this)
            .setTitle(idx>=0?"编辑脚本":"新建脚本").setView(sv)
            .setPositiveButton("保存",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    String n=nameEt.getText().toString().trim();
                    if(n.length()==0) n="未命名脚本";
                    ScriptStore.Script sc=new ScriptStore.Script(n,bodyEt.getText().toString());
                    if(idx>=0&&idx<scripts.size()){scripts.set(idx,sc); selectedScript=idx;}
                    else{scripts.add(sc); selectedScript=scripts.size()-1;}
                    saveScripts(); buildScriptButtons();
                    append("[脚本已保存："+n+"]\n");
                }})
            .setNegativeButton("取消",null).show();
    }
    private void deleteSelectedScript(){
        if(selectedScript<0||selectedScript>=scripts.size()){append("[先点选一条脚本]\n");return;}
        final int idx=selectedScript;
        new AlertDialog.Builder(this).setTitle("删除脚本")
            .setMessage("删除「"+scripts.get(idx).name+"」？")
            .setPositiveButton("删除",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    String n=scripts.get(idx).name; scripts.remove(idx);
                    selectedScript=scripts.isEmpty()?-1:Math.min(idx,scripts.size()-1);
                    saveScripts(); buildScriptButtons();
                    append("[脚本已删除："+n+"]\n");}})
            .setNegativeButton("取消",null).show();
    }
    private void runSelectedScript(){
        if(selectedScript<0||selectedScript>=scripts.size()){append("[先点选一条脚本]\n");return;}
        final ScriptStore.Script sc=scripts.get(selectedScript);
        final boolean useAdb=adbMode?(adb!=null&&adb.connected):!(telnet!=null&&telnet.isConnected())&&(adb!=null&&adb.connected);
        final boolean useTelnet=!useAdb&&(telnet!=null&&telnet.isConnected());
        if(!useAdb&&!useTelnet){
            append("[未连接] 先连 Telnet 或 ADB 再执行脚本「"+sc.name+"」\n");
            setStatus("未连接，先连接再执行脚本"); return;
        }
        append("\n[执行脚本："+sc.name+" via "+(useAdb?"ADB":"Telnet")+"]\n");
        new Thread(new Runnable(){public void run(){
            try{
                if(useAdb){
                    append(adb.exec(ScriptStore.adbCommand(sc.content)));
                    append("[脚本完成："+sc.name+"]\n");
                }else{
                    List<String> lines=ScriptStore.telnetLines(sc.content);
                    for(String line:lines){
                        append("$ "+line+"\n");
                        telnet.send(line+"\r\n");
                        Thread.sleep(300);
                    }
                    append("[脚本已逐行发送："+sc.name+"，共 "+lines.size()+" 行]\n");
                }
            }catch(Exception e){append("[脚本执行失败] "+e+"\n");}
        }}).start();
    }
    private void pickScript(){
        Intent i=new Intent(Intent.ACTION_GET_CONTENT); i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(i,43);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
    }
    private String displayName(Uri uri){
        Cursor c=null;
        try{
            c=getContentResolver().query(uri,null,null,null,null);
            if(c!=null&&c.moveToFirst()){
                int k=c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if(k>=0&&c.getString(k)!=null) return c.getString(k);
            }
        }catch(Exception ignored){} finally{if(c!=null)c.close();}
        String seg=uri.getLastPathSegment();
        return seg==null?"script.sh":seg;
    }
    private void importScript(final Uri uri){
        new Thread(new Runnable(){public void run(){
            try{
                InputStream in=getContentResolver().openInputStream(uri);
                ByteArrayOutputStream o=new ByteArrayOutputStream(); byte[] buf=new byte[8192]; int r;
                while((r=in.read(buf))>0){o.write(buf,0,r); if(o.size()>512*1024) throw new IOException("文件超过 512KB");}
                in.close();
                final String text=new String(o.toByteArray(),"UTF-8");
                final String name=ScriptStore.nameFromFile(displayName(uri));
                handler.post(new Runnable(){public void run(){
                    append("[已导入文件，确认后保存为脚本]\n");
                    editScript(-1,name,text);}});
            }catch(Exception e){append("[导入失败] "+e+"\n");}
        }}).start();
    }
    private ScriptStore.Script selectedOrHint(){
        if(selectedScript<0||selectedScript>=scripts.size()){append("[先点选一条脚本]\n");return null;}
        return scripts.get(selectedScript);
    }
    private void exportSelectedScript(){
        ScriptStore.Script sc=selectedOrHint(); if(sc==null)return;
        Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TITLE,ScriptStore.fileName(sc.name));
        try{startActivityForResult(i,44);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
    }
    private void shareSelectedScript(){
        ScriptStore.Script sc=selectedOrHint(); if(sc==null)return;
        try{
            File dir=new File(getCacheDir(),"scripts"); dir.mkdirs();
            String fn=ScriptStore.fileName(sc.name);
            File f=new File(dir,fn);
            FileOutputStream o=new FileOutputStream(f);
            o.write(sc.content.getBytes("UTF-8")); o.close();
            Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/"+Uri.encode(fn));
            Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
            i.putExtra(Intent.EXTRA_STREAM,uri);
            i.putExtra(Intent.EXTRA_SUBJECT,sc.name);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i,"分享脚本"));
        }catch(Exception e){append("[分享失败] "+e+"\n");}
    }
    private boolean adbReadyForInstall(){
        boolean adbOk=adb!=null&&(adb.connected||adb.host()!=null);
        boolean telOk=telnet!=null&&telnet.isConnected();
        if(!adbOk&&!telOk){
            append("[提示] 先连盒子 ADB（默认5555）或 Telnet，再装 APK\n");
            if(!adbMode)setMode(true);
            return false;
        }
        return true;
    }
    private void installApkMenu(){
        if(!adbReadyForInstall())return;
        new AlertDialog.Builder(this).setTitle("装 APK 到盒子")
        .setItems(new String[]{"选文件（推荐）","输入手机本地路径","输入盒子已有路径"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
            if(w==0)pickApk(); else pathInstallDialog(w==2);}}).show();
    }
    private void pickApk(){
        if(!adbReadyForInstall())return;
        Intent i=new Intent(Intent.ACTION_GET_CONTENT); i.setType("*/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        try{startActivityForResult(i,42);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
    }
    private void pathInstallDialog(final boolean remote){
        final String key=remote?"apk_remote_hist":"apk_local_hist";
        String hist=prefs.getString(key,"");
        String last=hist.length()>0?hist.split("\n")[0]:(remote?"/data/local/tmp/":"/sdcard/Download/");
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        TextView tip=tv(remote?"盒子上已有的 APK 路径，直接 pm install -r"
            :"手机本地 APK 路径，读取后推送到盒子并自动安装。Android 11+ 分区存储可能读不到，失败请改用「选文件」",12,false);
        tip.setTextColor(MUTED); box.addView(tip);
        final EditText pathEt=new EditText(this); pathEt.setText(last);
        pathEt.setHint(remote?"/data/local/tmp/xxx.apk":"/sdcard/Download/xxx.apk");
        pathEt.setSingleLine(true); pathEt.setTextSize(15);
        pathEt.setSelection(pathEt.getText().length());
        box.addView(pathEt);
        LinearLayout shortcuts=new LinearLayout(this); shortcuts.setOrientation(LinearLayout.HORIZONTAL);
        String[] dirs=remote?new String[]{"/data/local/tmp/","/sdcard/Download/","/sdcard/"}
                            :new String[]{"/sdcard/Download/","/sdcard/","/storage/emulated/0/Download/"};
        for(final String dir:dirs){
            Button b=btn(dir.replace("/storage/emulated/0/","内部/"),new View.OnClickListener(){
                public void onClick(View v){pathEt.setText(dir);pathEt.setSelection(dir.length());}});
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,11);
            addWeighted(shortcuts,b);
        }
        Button histBtn=btn("历史",new View.OnClickListener(){public void onClick(View v){
            final String h=prefs.getString(key,"");
            if(h.length()==0){append("[无路径历史]\n");return;}
            final String[] arr=h.split("\n");
            new AlertDialog.Builder(MainActivity.this).setTitle("路径历史")
            .setItems(arr,new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    pathEt.setText(arr[w]);pathEt.setSelection(arr[w].length());}}).show();
        }});
        histBtn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,11);
        addWeighted(shortcuts,histBtn);
        box.addView(shortcuts);
        new AlertDialog.Builder(this).setTitle(remote?"盒子路径安装":"手机路径安装")
        .setView(box)
        .setPositiveButton("安装",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                String path=ApkInstall.normalize(pathEt.getText().toString(),remote);
                String err=ApkInstall.validate(path);
                if(err!=null){append("[路径不合法] "+err+"："+path+"\n");return;}
                prefs.edit().putString(key,ApkInstall.joinHistory(
                    ApkInstall.addHistory(prefs.getString(key,""),path,8))).apply();
                if(remote)installRemotePath(path); else installLocalPath(path);
            }})
        .setNegativeButton("取消",null).show();
    }
    private void installRemotePath(final String path){
        if(!adbReadyForInstall())return;
        append("[盒子路径安装] "+path+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                String out=adb.exec(ApkInstall.pmInstallCommand(path));
                append(out);
                append(ApkInstall.installSucceeded(out)?"[安装成功] "+path+"\n"
                    :"[安装未成功] 看上面 pm 输出；路径不存在或签名冲突都会失败\n");
            }catch(Exception e){append("[装APK失败] "+e+"\n");}
        }}).start();
    }
    private void installLocalPath(final String path){
        if(!adbReadyForInstall())return;
        // Android 10 and below: direct /sdcard read needs runtime storage permission.
        if(Build.VERSION.SDK_INT<33 && checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE)
                !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            append("[需要存储权限] 已请求授权，允许后重新点装APK填路径；或直接用「选文件」免权限\n");
            requestPermissions(new String[]{android.Manifest.permission.READ_EXTERNAL_STORAGE},51);
            return;
        }
        append("[手机路径安装] "+path+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                File f=new File(path);
                if(!f.exists()||!f.isFile()){
                    append("[读不到文件] "+path+" 不存在。Android 11+ 分区存储下路径直读常被拦，请改用「装APK→选文件」\n");return;
                }
                if(!f.canRead()){
                    append("[读不到文件] "+path+" 无读取权限（分区存储限制），请改用「装APK→选文件」\n");return;
                }
                InputStream in=new FileInputStream(f);
                installFromStream(in,path,f.length());
            }catch(SecurityException e){
                append("[读不到文件] "+e+"。分区存储限制，请改用「装APK→选文件」\n");
            }catch(Exception e){append("[装APK失败] "+e+"；路径读不到时改用选文件\n");}
        }}).start();
    }
    /**
     * Install APK: HTTP pull first (phone serves, box wget — old adbd sync/shell
     * push breaks too easily), fall back to ADB sync push. Works via ADB shell
     * or Telnet shell, whichever is connected.
     */
    private void installFromStream(InputStream in,String label,long size) throws Exception{
        String remote=ApkInstall.remoteTmpPath(label);
        byte[] data;
        try{
            ByteArrayOutputStream bos=new ByteArrayOutputStream(size>0?(int)Math.min(size,1<<26):1<<20);
            byte[] buf=new byte[65536]; int r;
            while((r=in.read(buf))>0){
                bos.write(buf,0,r);
                if(bos.size()>256L*1024*1024) throw new IOException("APK 太大（>256MB）");
            }
            data=bos.toByteArray();
        }finally{ try{in.close();}catch(Exception ignored){} }
        append("[上传] "+label+" ("+(data.length/1024)+"KB) -> "+remote+"\n");
        boolean delivered=false;
        // 1) HTTP pull
        HttpPush http=new HttpPush(data,ApkInstall.fileName(remote),new HttpPush.Listener(){
            public void onProgress(int pct,long sent,long total){
                append("[http] 发送 "+pct+"% ("+(sent/1024)+"/"+(total/1024)+"KB)\n");}
            public void onLog(String s){ append(s+"\n"); }});
        try{
            String url=http.start();
            if(url==null){
                append("[http] 找不到手机局域网 IP，跳过 HTTP 推送\n");
            }else{
                String cmd=HttpPush.downloadCommand(url,remote);
                String dlOut="";
                if(adb!=null&&(adb.connected||adb.host()!=null)){
                    try{ dlOut=adb.exec(cmd); append(dlOut); }
                    catch(Exception e){
                        append("[http] ADB 下载命令异常: "+e.getMessage()+"（看文件是否已下完）\n");
                    }
                    String ls="";
                    try{ ls=adb.exec("ls -l "+ApkInstall.shellQuote(remote)+" 2>&1"); }catch(Exception ignored){}
                    delivered=HttpPush.downloadOk(dlOut,data.length,ls)
                        && http.awaitServed(3000);
                    if(!delivered) append("[http] 下载未确认完成 ls="+ls.trim()+"\n");
                }else if(telnet!=null&&telnet.isConnected()){
                    append("[http] 经 Telnet 让盒子下载…\n");
                    telnet.send(cmd+"\r\n");
                    delivered=http.awaitServed(120000);
                    if(delivered) Thread.sleep(1000); // let wget flush/close file
                }
            }
        }catch(Exception e){
            append("[http] 推送失败: "+e.getMessage()+"\n");
        }finally{ http.stop(); }
        // 2) ADB sync/shell push fallback
        if(!delivered){
            if(adb==null||adb.host()==null)
                throw new IOException("HTTP 推送未成功且 ADB 未连接，无法回退 sync 推送");
            append("[上传] HTTP 未成功，回退 ADB sync 推送…\n");
            adb.push(new ByteArrayInputStream(data),remote,data.length);
        }
        // 3) pm install
        append("[安装中] pm install -r "+remote+"\n");
        if(adb!=null&&(adb.connected||adb.host()!=null)){
            String out=adb.exec(ApkInstall.pmInstallCommand(remote));
            append(out);
            append(ApkInstall.installSucceeded(out)?"[安装成功] "+ApkInstall.fileName(label)+"\n"
                :"[安装未成功] 看上面 pm 输出（签名冲突/版本降级/空间不足等）\n");
        }else if(telnet!=null&&telnet.isConnected()){
            telnet.send(ApkInstall.pmInstallCommand(remote)+"\r\n");
            append("[已经 Telnet 发出安装命令，看终端输出 Success/Failure]\n");
        }else throw new IOException("文件已送达但 ADB/Telnet 都断了，手动 pm install -r "+remote);
    }
    private long querySize(Uri uri){
        Cursor c=null;
        try{
            c=getContentResolver().query(uri,null,null,null,null);
            if(c!=null&&c.moveToFirst()){
                int k=c.getColumnIndex(OpenableColumns.SIZE);
                if(k>=0&&!c.isNull(k)) return c.getLong(k);
            }
        }catch(Exception ignored){} finally{if(c!=null)c.close();}
        return -1;
    }
    @Override protected void onActivityResult(int req,int res,Intent data){
        super.onActivityResult(req,res,data);
        if(req==43&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            importScript(data.getData()); return;
        }
        if(req==44&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            final ScriptStore.Script sc=selectedOrHint(); if(sc==null)return;
            final Uri dest=data.getData();
            new Thread(new Runnable(){public void run(){
                try{
                    OutputStream o=getContentResolver().openOutputStream(dest);
                    o.write(sc.content.getBytes("UTF-8")); o.close();
                    append("[脚本已导出："+ScriptStore.fileName(sc.name)+"]\n");
                }catch(Exception e){append("[导出失败] "+e+"\n");}
            }}).start();
            return;
        }
        if(req==42&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            pickedApk=data.getData();
            final String name=displayName(pickedApk);
            final long size=querySize(pickedApk);
            append("[已选文件，上传并安装…] "+name+"\n");
            new Thread(new Runnable(){public void run(){
                try{
                    InputStream in=getContentResolver().openInputStream(pickedApk);
                    installFromStream(in,name,size);
                }catch(Exception e){append("[装APK失败] "+e+"\n");}
            }}).start();
        }
    }
    private KeyPair loadOrCreateKey() throws Exception{
        File priv=new File(getFilesDir(),"adbkey"), pub=new File(getFilesDir(),"adbkey.pub");
        KeyFactory kf=KeyFactory.getInstance("RSA");
        if(priv.exists()&&pub.exists()){
            byte[] pb=readFile(priv), ub=readFile(pub);
            return new KeyPair(kf.generatePublic(new X509EncodedKeySpec(ub)),
                               kf.generatePrivate(new PKCS8EncodedKeySpec(pb)));
        }
        KeyPairGenerator g=KeyPairGenerator.getInstance("RSA"); g.initialize(2048);
        KeyPair kp=g.generateKeyPair();
        writeFile(priv,kp.getPrivate().getEncoded());
        writeFile(pub,kp.getPublic().getEncoded());
        append("[已生成本机 ADB 密钥，首次连盒子请在盒子屏幕确认授权]\n");
        return kp;
    }
    private byte[] readFile(File f) throws Exception{
        FileInputStream in=new FileInputStream(f); ByteArrayOutputStream o=new ByteArrayOutputStream();
        byte[] buf=new byte[4096];int r;while((r=in.read(buf))>0)o.write(buf,0,r);in.close();return o.toByteArray();
    }
    private void writeFile(File f,byte[] b) throws Exception{
        FileOutputStream o=new FileOutputStream(f);o.write(b);o.close();
    }
    // ---- online update (GitHub Releases update.json) ----
    private volatile boolean updateBusy=false;
    private void updateDialog(){
        final boolean auto=prefs.getBoolean("auto_update",true);
        new AlertDialog.Builder(this).setTitle("在线更新（当前 v"+appVersion()+"）")
            .setItems(new String[]{"检查更新",auto?"关闭自动检查（当前：开）":"打开自动检查（当前：关）"},
            new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
                if(w==0) checkUpdate(true);
                else{
                    prefs.edit().putBoolean("auto_update",!auto).apply();
                    append("[更新] 自动检查已"+(!auto?"打开，启动时检查":"关闭，点右上角版本号手动检查")+"\n");
                }}}).show();
    }
    private void checkUpdate(final boolean manual){
        if(updateBusy){ if(manual)append("[更新] 正在检查/下载中…\n"); return; }
        updateBusy=true;
        if(manual)append("[更新] 检查中…\n");
        new Thread(new Runnable(){public void run(){
            try{
                final Updater.Info info=Updater.fetch(Updater.UPDATE_URL);
                if(Updater.isNewer(info,appVersionCode())){
                    handler.post(new Runnable(){public void run(){
                        new AlertDialog.Builder(MainActivity.this)
                            .setTitle("有新版本 v"+info.versionName)
                            .setMessage("当前 v"+appVersion()+"，新版 v"+info.versionName+"。下载后校验再安装？")
                            .setPositiveButton("下载安装",new DialogInterface.OnClickListener(){
                                public void onClick(DialogInterface d,int w){downloadUpdate(info);}})
                            .setNegativeButton("稍后",new DialogInterface.OnClickListener(){
                                public void onClick(DialogInterface d,int w){updateBusy=false;}})
                            .setOnCancelListener(new DialogInterface.OnCancelListener(){
                                public void onCancel(DialogInterface d){updateBusy=false;}})
                            .show();}});
                }else{
                    updateBusy=false;
                    if(manual)append("[更新] 已是最新 v"+appVersion()+"\n");
                }
            }catch(Exception e){
                updateBusy=false;
                append("[更新] 检查失败: "+e.getMessage()+"（网络/代理问题可稍后手动重试）\n");
            }
        }}).start();
    }
    private void downloadUpdate(final Updater.Info info){
        append("[更新] 下载 v"+info.versionName+" …\n");
        new Thread(new Runnable(){public void run(){
            try{
                File dir=new File(getCacheDir(),"update"); dir.mkdirs();
                final File apk=new File(dir,"NetTool-"+info.versionName+".apk");
                String sha=Updater.download(info.apkUrl,apk,new Updater.Progress(){
                    public void onProgress(int pct,long done,long total){
                        append("[更新] 下载 "+pct+"% ("+(done/1024)+"/"+(total/1024)+"KB)\n");}});
                if(!sha.equals(info.sha256))
                    throw new IOException("sha256 校验不通过，已中止安装");
                append("[更新] sha256 校验通过\n");
                verifyApk(apk);
                handler.post(new Runnable(){public void run(){launchInstall(apk);}});
            }catch(Exception e){
                append("[更新] 下载/校验失败: "+e.getMessage()+"\n");
            }finally{ updateBusy=false; }
        }}).start();
    }
    /** Package name + signing certificate must match the installed app. */
    private void verifyApk(File apk) throws Exception{
        android.content.pm.PackageManager pm=getPackageManager();
        int flags=Build.VERSION.SDK_INT>=28
            ? android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES
            : android.content.pm.PackageManager.GET_SIGNATURES;
        android.content.pm.PackageInfo pi=pm.getPackageArchiveInfo(apk.getAbsolutePath(),flags);
        if(pi==null) throw new IOException("APK 解析失败");
        if(!getPackageName().equals(pi.packageName))
            throw new IOException("包名不对: "+pi.packageName);
        String mine=signDigest(pm.getPackageInfo(getPackageName(),flags));
        String theirs=signDigest(pi);
        if(mine.length()==0||!mine.equals(theirs))
            throw new IOException("签名与当前版本不一致，已中止安装");
        append("[更新] 包名+签名校验通过\n");
    }
    private String signDigest(android.content.pm.PackageInfo pi){
        try{
            byte[] cert=null;
            if(Build.VERSION.SDK_INT>=28&&pi.signingInfo!=null){
                android.content.pm.Signature[] s=pi.signingInfo.getApkContentsSigners();
                if(s!=null&&s.length>0) cert=s[0].toByteArray();
            }else if(pi.signatures!=null&&pi.signatures.length>0){
                cert=pi.signatures[0].toByteArray();
            }
            return cert==null?"":Updater.sha256Hex(cert);
        }catch(Exception e){return "";}
    }
    private void launchInstall(File apk){
        if(Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
            append("[更新] 需要允许 NetTool 安装未知应用，跳设置打开后重新点右上角版本号\n");
            try{
                Intent i=new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:"+getPackageName()));
                startActivity(i);
            }catch(Exception e){append("[更新] 打开设置失败: "+e+"\n");}
            return;
        }
        Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/"+Uri.encode(apk.getName()));
        Intent i=new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri,"application/vnd.android.package-archive");
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_ACTIVITY_NEW_TASK);
        try{ startActivity(i); append("[更新] 已拉起安装器，点安装覆盖升级\n"); }
        catch(Exception e){ append("[更新] 拉起安装器失败: "+e+"\n"); }
    }
    @Override protected void onDestroy(){
        handler.removeCallbacks(adbKeepalive);
        if(telnet!=null)telnet.close(); if(adb!=null)adb.close(); super.onDestroy();
    }
}
