package com.nolan.nettool;

import android.app.*;
import android.content.*;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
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
    private View[] pages=new View[4]; private Button[] navBtns=new Button[4]; private int curPage=0;
    private byte[] pendingPull=null; private String pendingPullName=""; private String pushDestDir="/sdcard/Download/";
    private ArrayAdapter<String> appAdapter; private List<String> appPkgs=new ArrayList<String>(); private boolean appSystem=false;
    private volatile boolean guardOn=false; private String guardPkg="", guardComp="";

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
    private void setBg(View v,int color){ v.setBackground(rounded(color,12)); }
    private LinearLayout.LayoutParams margins(LinearLayout.LayoutParams lp,int t,int b){
        lp.setMargins(0,dp(t),0,dp(b)); return lp;
    }

    @Override protected void onCreate(Bundle b){
        super.onCreate(b);
        prefs=getSharedPreferences("nettool",MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        LinearLayout col=new LinearLayout(this); col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(BG); col.setPadding(dp(12),dp(10),dp(12),dp(8));

        LinearLayout titleRow=new LinearLayout(this); titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView title=tv("Telnet / ADB 工具",20,true); title.setSingleLine(true);
        titleRow.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView verTv=tv("v"+appVersion(),13,true); verTv.setSingleLine(true); verTv.setTextColor(BLUE);
        verTv.setBackground(rounded(GREY,10)); verTv.setPadding(dp(14),dp(8),dp(14),dp(8));
        verTv.setMinHeight(dp(40)); verTv.setGravity(Gravity.CENTER);
        verTv.setContentDescription("版本号，点此检查更新");
        if(Build.VERSION.SDK_INT>=26) verTv.setTooltipText("点此检查更新");
        verTv.setOnClickListener(new View.OnClickListener(){public void onClick(View v){updateDialog();}});
        titleRow.addView(verTv,new LinearLayout.LayoutParams(-2,-2));
        col.addView(titleRow);
        TextView hint=tv("Telnet 登录开 adbd，再切 ADB 连同一 IP",12,false);
        hint.setTextColor(MUTED); hint.setSingleLine(true); col.addView(hint);

        // segmented mode switch
        LinearLayout tabs=new LinearLayout(this); tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setBackground(rounded(GREY,14)); tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        telnetTab=btn("Telnet",new View.OnClickListener(){public void onClick(View v){setMode(false);}});
        adbTab=btn("ADB",new View.OnClickListener(){public void onClick(View v){setMode(true);}});
        tabs.addView(telnetTab,new LinearLayout.LayoutParams(0,dp(40),1));
        tabs.addView(adbTab,new LinearLayout.LayoutParams(0,dp(40),1));
        col.addView(tabs,margins(new LinearLayout.LayoutParams(-1,-2),6,8));

        // connection card
        LinearLayout card=new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(CARD,16)); card.setElevation(dp(2));
        card.setPadding(dp(10),dp(10),dp(10),dp(8));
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

        scroll=new ScrollView(this); scroll.setBackground(rounded(DARK,14));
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
        addWeighted(row2,btn("系统日志",new View.OnClickListener(){public void onClick(View v){systemLogDialog();}}));
        addWeighted(row2,btn("装APK",new View.OnClickListener(){public void onClick(View v){installApkMenu();}}));
        addWeighted(row2,btn("ADB密码",new View.OnClickListener(){public void onClick(View v){zteCalcDialog();}}));
        addWeighted(row2,btn("清屏",new View.OnClickListener(){public void onClick(View v){outputTv.setText("");}}));
        col.addView(row2,margins(new LinearLayout.LayoutParams(-1,dp(44)),6,0));
        LinearLayout row3=new LinearLayout(this); row3.setOrientation(LinearLayout.HORIZONTAL);
        addWeighted(row3,btn("截图",new View.OnClickListener(){public void onClick(View v){screenshot();}}));
        addWeighted(row3,btn("扫局域网",new View.OnClickListener(){public void onClick(View v){scanDialog();}}));
        addWeighted(row3,btn("设备摘要",new View.OnClickListener(){public void onClick(View v){deviceSummary();}}));
        addWeighted(row3,btn("桌面安装",new View.OnClickListener(){public void onClick(View v){desktopDialog();}}));
        col.addView(row3,margins(new LinearLayout.LayoutParams(-1,dp(44)),6,0));

        pages[0]=col; pages[1]=buildRemotePage(); pages[2]=buildAppsPage(); pages[3]=buildToolsPage();
        FrameLayout root=new FrameLayout(this); root.setBackgroundColor(BG);
        for(View pg:pages){ pg.setVisibility(View.GONE); root.addView(pg,new FrameLayout.LayoutParams(-1,-1)); }
        col.setPadding(dp(12),dp(10),dp(12),dp(84));
        // liquid glass floating capsule nav (translucent, overlay, does not squeeze terminal)
        LinearLayout nav=new LinearLayout(this); nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setPadding(dp(6),dp(6),dp(6),dp(6));
        GradientDrawable glass=new GradientDrawable(); glass.setColor(0xCCFFFFFF);
        glass.setCornerRadius(dp(28)); glass.setStroke(dp(1),0x66FFFFFF);
        nav.setBackground(glass); nav.setElevation(dp(10));
        String[] navNames={"终端","遥控","应用","工具"};
        for(int i=0;i<4;i++){ final int idx=i;
            Button nb=btn(navNames[i],new View.OnClickListener(){public void onClick(View v){showPage(idx);}});
            navBtns[i]=nb;
            LinearLayout.LayoutParams nlp=new LinearLayout.LayoutParams(0,dp(44),1);
            if(i>0)nlp.setMargins(dp(4),0,0,0);
            nav.addView(nb,nlp);
        }
        FrameLayout.LayoutParams navLp=new FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM);
        navLp.setMargins(dp(18),0,dp(18),dp(14));
        root.addView(nav,navLp);
        setContentView(root);
        showPage(0);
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
        GradientDrawable g=rounded(CARD,12); g.setStroke(dp(1),GREY); e.setBackground(g);
        e.setPadding(dp(12),dp(8),dp(12),dp(8)); return e;
    }
    private Button btn(String s,View.OnClickListener l){
        Button b=new Button(this); b.setText(s);
        b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,14); b.setTextColor(TEXT);
        b.setAllCaps(false); b.setSingleLine(true); b.setEllipsize(android.text.TextUtils.TruncateAt.END);
        b.setPadding(dp(4),0,dp(4),0); b.setMinWidth(0); b.setMinimumWidth(0);
        b.setOnClickListener(l);
        StateListDrawable st=new StateListDrawable();
        st.addState(new int[]{android.R.attr.state_pressed},rounded(0xFFCFDEEC,12));
        st.addState(new int[]{},rounded(GREY,12));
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
        if(req==45&&res==RESULT_OK&&data!=null&&data.getData()!=null){ pushPickedFile(data.getData()); return; }
        if(req==46&&res==RESULT_OK&&data!=null&&data.getData()!=null){
            final Uri dest=data.getData(); final byte[] bytes=pendingPull; pendingPull=null;
            new Thread(new Runnable(){public void run(){
                try{ OutputStream o=getContentResolver().openOutputStream(dest);
                    o.write(bytes); o.close(); append("[已保存] "+pendingPullName+" ("+(bytes.length/1024)+"KB)\n");
                }catch(Exception e){append("[保存失败] "+e+"\n");}}}).start();
            return; }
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
                            .setMessage("当前 v"+appVersion()+"，新版 v"+info.versionName+"。"+(info.changelog.length()>0?"\n\n更新说明：\n"+info.changelog:"")+"\n\n下载后校验再安装？")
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
    // ---- pages / liquid nav ----
    private void showPage(int idx){
        curPage=idx;
        for(int i=0;i<4;i++){
            if(pages[i]!=null) pages[i].setVisibility(i==idx?View.VISIBLE:View.GONE);
            if(navBtns[i]!=null){
                navBtns[i].setBackground(rounded(i==idx?BLUE:0x33FFFFFF,22));
                navBtns[i].setTextColor(i==idx?Color.WHITE:TEXT);
            }
        }
        if(idx==2&&appPkgs.isEmpty()) loadApps();
    }
    private LinearLayout pageCol(String title){
        LinearLayout c=new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL);
        c.setBackgroundColor(BG); c.setPadding(dp(14),dp(14),dp(14),dp(84));
        TextView t=tv(title,20,true); c.addView(t);
        TextView st=tv("先在终端页连上盒子 ADB（默认5555）",12,false); st.setTextColor(MUTED); c.addView(st);
        return c;
    }
    private boolean adbReady(){
        if(adb!=null&&(adb.connected||adb.host()!=null)) return true;
        append("[提示] 先连盒子 ADB 再用此功能\n"); showPage(0); return false;
    }
    private void shellAsync(final String cmd,final String label){
        new Thread(new Runnable(){public void run(){
            try{
                if(adb!=null&&(adb.connected||adb.host()!=null)){
                    String out=adb.exec(cmd);
                    append("["+label+"] "+(out.trim().length()>0?out.trim():"已发送")+"\n");
                }else if(telnet!=null&&telnet.isConnected()){
                    telnet.send(cmd+"\r\n"); append("["+label+"] 已经 Telnet 发送\n");
                }else append("[未连接] 先连 ADB 或 Telnet\n");
            }catch(Exception e){append("["+label+" 失败] "+e+"\n");}
        }}).start();
    }
    private Button keyBtn(String label,final int code){
        Button b=btn(label,new View.OnClickListener(){public void onClick(View v){
            shellAsync("input keyevent "+code,label);}});
        return b;
    }
    private View buildRemotePage(){
        LinearLayout c=pageCol("遥控器");
        String[][] rows={
            {"电源:26","主页:3","返回:4","菜单:82"},
            {"音量+:24","静音:164","音量-:25","设置:176"},
            {"频道+:166","上:19","频道-:167","播放/暂停:85"},
            {"左:21","确定:23","右:22","快进:90"},
            {"快退:89","下:20","停止:86","上一曲:88"}
        };
        for(String[] r:rows){
            LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
            for(String cell:r){
                String[] kv=cell.split(":");
                Button b=keyBtn(kv[0],Integer.parseInt(kv[1]));
                LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(56),1);
                if(row.getChildCount()>0)lp.setMargins(dp(8),0,0,0);
                row.addView(b,lp);
            }
            c.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),10,0));
        }
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        addWeighted(row,btn("截图看画面",new View.OnClickListener(){public void onClick(View v){screenshot();}}));
        addWeighted(row,btn("重启盒子",new View.OnClickListener(){public void onClick(View v){rebootDialog();}}));
        c.addView(row,margins(new LinearLayout.LayoutParams(-1,dp(52)),14,0));
        TextView tip=tv("按键经 ADB input keyevent 发送，盒子没遥控器时用。",12,false);
        tip.setTextColor(MUTED); c.addView(tip);
        ScrollView sv=new ScrollView(this); sv.addView(c); return sv;
    }
    private View buildAppsPage(){
        LinearLayout c=pageCol("应用管理");
        LinearLayout row=new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
        final EditText filter=edit("","搜索包名");
        filter.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int d){}
            public void onTextChanged(CharSequence s,int a,int b,int d){ refreshAppList(s.toString()); }
            public void afterTextChanged(android.text.Editable s){}});
        LinearLayout.LayoutParams flp=new LinearLayout.LayoutParams(0,dp(48),2);
        flp.setMargins(0,0,dp(8),0); row.addView(filter,flp);
        final Button toggle=btn("用户应用",new View.OnClickListener(){public void onClick(View v){
            appSystem=!appSystem; ((Button)v).setText(appSystem?"系统应用":"用户应用"); loadApps();}});
        row.addView(toggle,new LinearLayout.LayoutParams(0,dp(48),1));
        Button refresh=btn("刷新",new View.OnClickListener(){public void onClick(View v){loadApps();}});
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(0,dp(48),1);
        rlp.setMargins(dp(8),0,0,0); row.addView(refresh,rlp);
        c.addView(row,margins(new LinearLayout.LayoutParams(-1,-2),8,8));
        appAdapter=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,new ArrayList<String>());
        ListView lv=new ListView(this); lv.setAdapter(appAdapter);
        lv.setBackground(rounded(CARD,16));
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener(){
            public void onItemClick(AdapterView<?> parent,View v,int pos,long id){
                appActionDialog(appAdapter.getItem(pos));}});
        c.addView(lv,new LinearLayout.LayoutParams(-1,0,1));
        return c;
    }
    private void refreshAppList(final String q){
        handler.post(new Runnable(){public void run(){
            if(appAdapter==null)return;
            appAdapter.clear();
            for(String pkg:appPkgs) if(q==null||q.length()==0||pkg.contains(q)) appAdapter.add(pkg);
            appAdapter.notifyDataSetChanged();
        }});
    }
    private void loadApps(){
        if(adb==null||!(adb.connected||adb.host()!=null)) return;
        new Thread(new Runnable(){public void run(){
            try{
                String out=adb.exec("pm list packages "+(appSystem?"-s":"-3"));
                List<String> list=new ArrayList<String>();
                for(String line:out.split("\n")){
                    line=line.trim();
                    if(line.startsWith("package:")) list.add(line.substring(8).trim());
                }
                Collections.sort(list);
                appPkgs=list; refreshAppList("");
                append("[应用] 已加载 "+list.size()+" 个"+(appSystem?"系统":"用户")+"应用\n");
            }catch(Exception e){append("[应用列表失败] "+e+"\n");}
        }}).start();
    }
    private void appActionDialog(final String pkg){
        if(pkg==null)return;
        new AlertDialog.Builder(this).setTitle(pkg)
        .setItems(new String[]{"启动","冻结（disable）","解冻（enable）","卸载","查看路径/版本"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
            if(w==0) shellAsync("monkey -p "+pkg+" -c android.intent.category.LAUNCHER 1","启动 "+pkg);
            else if(w==1) shellAsync("pm disable-user --user 0 "+pkg,"冻结 "+pkg);
            else if(w==2) shellAsync("pm enable "+pkg,"解冻 "+pkg);
            else if(w==3){
                new AlertDialog.Builder(MainActivity.this).setTitle("卸载 "+pkg+"？")
                .setPositiveButton("卸载",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){
                        shellAsync("pm uninstall "+pkg,"卸载 "+pkg);
                        handler.postDelayed(new Runnable(){public void run(){loadApps();}},2500);}})
                .setNegativeButton("取消",null).show();
            }
            else shellAsync("pm path "+pkg+"; dumpsys package "+pkg+" | grep -m1 versionName","信息 "+pkg);
        }}).show();
    }
    private View buildToolsPage(){
        LinearLayout c=pageCol("工具");
        String[][] items={
            {"截图","截盒子画面到手机，可保存/分享"},
            {"扫局域网找盒子","扫描网段 5555 端口，点选填 IP"},
            {"设备摘要","型号/版本/分辨率/存储一页看全"},
            {"文件推送/拉取","手机文件推到盒子，或从盒子拉文件"},
            {"桌面安装","常用电视桌面/市场一键下载安装到盒子"},
            {"重启快捷","重启 / 重启到 recovery"},
            {"装 APK","选文件或路径安装到盒子"},
            {"系统日志","查看盒子 logcat，可筛选错误/分享"},
            {"桌面守护","定时检查并拉起指定桌面（手机保持连接）"},
            {"电视精简","预装应用勾选冻结/卸载，可恢复"},
            {"恢复已卸载","把精简掉的预装应用装回"},
            {"传输通道体检","ADB/Telnet/HTTP/sync 等通道一次测完"},
            {"自启管理","禁止应用开机自启/后台运行"},
            {"桌面应急","黑屏/桌面丢了：拉起、设默认、停用原厂"}
        };
        for(int i=0;i<items.length;i++){
            final int idx=i;
            Button b=btn(items[i][0]+"  ·  "+items[i][1],new View.OnClickListener(){
                public void onClick(View v){
                    if(idx==0)screenshot(); else if(idx==1)scanDialog();
                    else if(idx==2)deviceSummary(); else if(idx==3)filesDialog();
                    else if(idx==4)desktopDialog(); else if(idx==5)rebootDialog();
                    else if(idx==6)installApkMenu(); else if(idx==7)systemLogDialog();
                    else if(idx==8)desktopGuardDialog(); else if(idx==9)slimDialog();
                    else if(idx==10)restoreDialog(); else if(idx==11)channelTest();
                    else if(idx==12)autostartDialog(); else desktopEmergencyDialog();
                }});
            b.setGravity(Gravity.CENTER_VERTICAL|Gravity.LEFT); b.setPadding(dp(16),0,dp(12),0);
            c.addView(b,margins(new LinearLayout.LayoutParams(-1,dp(56)),8,0));
        }
        ScrollView sv=new ScrollView(this); sv.addView(c); return sv;
    }
    // ---- screenshot ----
    private void screenshot(){
        if(!adbReady())return;
        append("[截图] 截取中…\n");
        new Thread(new Runnable(){public void run(){
            try{
                String out=adb.exec("screencap -p /data/local/tmp/nettool_shot.png 2>&1; base64 /data/local/tmp/nettool_shot.png 2>/dev/null || cat /data/local/tmp/nettool_shot.png | base64");
                String b64=out.replaceAll("[^A-Za-z0-9+/=]","");
                if(b64.length()<100) throw new IOException("截图为空，盒子可能不支持 screencap："+out.trim());
                final byte[] png=android.util.Base64.decode(b64,android.util.Base64.DEFAULT);
                final Bitmap bmp=BitmapFactory.decodeByteArray(png,0,png.length);
                if(bmp==null) throw new IOException("截图数据解析失败");
                handler.post(new Runnable(){public void run(){ showScreenshot(bmp,png); }});
            }catch(Exception e){append("[截图失败] "+e+"\n");}
        }}).start();
    }
    private void showScreenshot(final Bitmap bmp,final byte[] png){
        ImageView iv=new ImageView(this); iv.setImageBitmap(bmp);
        iv.setAdjustViewBounds(true); iv.setMaxHeight(dp(420));
        new AlertDialog.Builder(this).setTitle("盒子截图 "+bmp.getWidth()+"x"+bmp.getHeight())
        .setView(iv)
        .setPositiveButton("保存到相册",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){ saveScreenshot(png); }})
        .setNeutralButton("分享",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                try{
                    File dir=new File(getCacheDir(),"scripts"); dir.mkdirs();
                    File f=new File(dir,"nettool_shot.png");
                    FileOutputStream o=new FileOutputStream(f); o.write(png); o.close();
                    Uri uri=Uri.parse("content://"+ScriptProvider.AUTHORITY+"/nettool_shot.png");
                    Intent i=new Intent(Intent.ACTION_SEND); i.setType("image/png");
                    i.putExtra(Intent.EXTRA_STREAM,uri);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(i,"分享截图"));
                }catch(Exception e){append("[分享失败] "+e+"\n");}
            }})
        .setNegativeButton("关闭",null).show();
    }
    private void saveScreenshot(byte[] png){
        try{
            String name="nettool_"+System.currentTimeMillis()+".png";
            ContentValues cv=new ContentValues();
            cv.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME,name);
            cv.put(android.provider.MediaStore.Images.Media.MIME_TYPE,"image/png");
            if(Build.VERSION.SDK_INT>=29)
                cv.put("relative_path","Pictures/NetTool");
            Uri uri=getContentResolver().insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI,cv);
            OutputStream o=getContentResolver().openOutputStream(uri);
            o.write(png); o.close();
            append("[截图已保存到相册] "+name+"\n");
        }catch(Exception e){append("[保存截图失败] "+e+"\n");}
    }
    // ---- LAN scan ----
    private String localPrefix(){
        String ip=ipEt.getText().toString().trim();
        String[] parts=ip.split("\\.");
        if(parts.length==4&&parts[3].length()>0) return parts[0]+"."+parts[1]+"."+parts[2]+".";
        try{
            Enumeration<java.net.NetworkInterface> en=java.net.NetworkInterface.getNetworkInterfaces();
            while(en.hasMoreElements()){
                Enumeration<java.net.InetAddress> addrs=en.nextElement().getInetAddresses();
                while(addrs.hasMoreElements()){
                    java.net.InetAddress a=addrs.nextElement();
                    if(a instanceof java.net.Inet4Address&&!a.isLoopbackAddress()){
                        String h=a.getHostAddress();
                        return h.substring(0,h.lastIndexOf('.')+1);
                    }
                }
            }
        }catch(Exception ignored){}
        return "192.168.1.";
    }
    private void scanDialog(){
        final String prefix=localPrefix();
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        final TextView prog=tv("扫描 "+prefix+"1-254 的 5555 端口…",12,false);
        prog.setTextColor(MUTED); box.addView(prog);
        final ArrayAdapter<String> adapter=new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,new ArrayList<String>());
        ListView lv=new ListView(this); lv.setAdapter(adapter);
        box.addView(lv,new LinearLayout.LayoutParams(-1,dp(300)));
        final AlertDialog dlg=new AlertDialog.Builder(this).setTitle("局域网盒子（ADB 5555）")
            .setView(box).setNegativeButton("关闭",null).create();
        lv.setOnItemClickListener(new AdapterView.OnItemClickListener(){
            public void onItemClick(AdapterView<?> parent,View v,int pos,long id){
                String ip=adapter.getItem(pos);
                ipEt.setText(ip); setMode(true); portEt.setText("5555");
                saveHistory(ip); dlg.dismiss(); showPage(0);
                append("[扫描] 已填 "+ip+":5555，点连接\n");
            }});
        dlg.show();
        new Thread(new Runnable(){public void run(){
            java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(48);
            final List<java.util.concurrent.Future<?>> futs=new ArrayList<java.util.concurrent.Future<?>>();
            for(int i=1;i<255;i++){
                final String ip=prefix+i;
                futs.add(pool.submit(new Runnable(){public void run(){
                    java.net.Socket s=new java.net.Socket();
                    try{
                        s.connect(new java.net.InetSocketAddress(ip,5555),350);
                        handler.post(new Runnable(){public void run(){
                            adapter.add(ip); adapter.notifyDataSetChanged();
                            prog.setText("已找到 "+adapter.getCount()+" 台，点选填入");}});
                    }catch(Exception ignored){} finally{try{s.close();}catch(Exception ignored){}}
                }}));
            }
            for(java.util.concurrent.Future<?> f:futs){try{f.get();}catch(Exception ignored){}}
            pool.shutdown();
            handler.post(new Runnable(){public void run(){
                prog.setText(adapter.getCount()>0?"扫描完成，找到 "+adapter.getCount()+" 台，点选填入"
                    :"没扫到开 5555 的设备，先 Telnet 开 ADB");}});
        }}).start();
    }
    // ---- device summary / reboot ----
    private void deviceSummary(){
        if(!adbReady())return;
        append("[设备摘要] 读取中…\n");
        new Thread(new Runnable(){public void run(){
            try{
                String cmd="echo 型号: $(getprop ro.product.model); echo 品牌: $(getprop ro.product.brand);"
                    +" echo Android: $(getprop ro.build.version.release) \\(SDK $(getprop ro.build.version.sdk)\\);"
                    +" echo CPU: $(getprop ro.product.cpu.abi); echo 序列号: $(getprop ro.serialno);"
                    +" wm size; wm density; echo ---存储---; df -h /data /sdcard 2>/dev/null; echo ---内存---; free -m 2>/dev/null | head -2";
                final String out=adb.exec(cmd);
                append("[设备摘要]\n"+out+"\n");
                handler.post(new Runnable(){public void run(){
                    new AlertDialog.Builder(MainActivity.this).setTitle("设备摘要")
                    .setMessage(out.trim()).setPositiveButton("好",null).show();}});
            }catch(Exception e){append("[设备摘要失败] "+e+"\n");}
        }}).start();
    }
    private void rebootDialog(){
        new AlertDialog.Builder(this).setTitle("重启盒子")
        .setItems(new String[]{"正常重启","重启到 recovery","重启到 bootloader"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,final int w){
            final String cmd=w==0?"reboot":w==1?"reboot recovery":"reboot bootloader";
            new AlertDialog.Builder(MainActivity.this).setTitle("确认执行 "+cmd+"？")
            .setPositiveButton("执行",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface dd,int ww){ shellAsync(cmd,cmd); }})
            .setNegativeButton("取消",null).show();
        }}).show();
    }
    // ---- files push/pull ----
    private void filesDialog(){
        new AlertDialog.Builder(this).setTitle("文件推送/拉取")
        .setItems(new String[]{"推送手机文件到盒子","从盒子拉取文件","浏览盒子目录"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,int w){
            if(w==0) pushFileDialog(); else if(w==1) pullFileDialog(); else browseDialog();
        }}).show();
    }
    private void pushFileDialog(){
        if(!adbReady())return;
        LinearLayout box=new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(12),dp(8),dp(12),dp(8));
        final EditText dirEt=new EditText(this);
        dirEt.setText(prefs.getString("push_dir","/sdcard/Download/"));
        dirEt.setHint("盒子目标目录"); dirEt.setSingleLine(true);
        box.addView(dirEt);
        new AlertDialog.Builder(this).setTitle("推送到盒子目录").setView(box)
        .setPositiveButton("选文件",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                pushDestDir=dirEt.getText().toString().trim();
                if(!pushDestDir.endsWith("/"))pushDestDir+="/";
                prefs.edit().putString("push_dir",pushDestDir).apply();
                Intent i=new Intent(Intent.ACTION_GET_CONTENT); i.setType("*/*");
                i.addCategory(Intent.CATEGORY_OPENABLE);
                try{startActivityForResult(i,45);}catch(Exception e){append("[无文件选择器] "+e+"\n");}
            }})
        .setNegativeButton("取消",null).show();
    }
    private void pushPickedFile(final Uri uri){
        final String name=displayName(uri);
        append("[推送] "+name+" -> "+pushDestDir+"\n");
        new Thread(new Runnable(){public void run(){
            try{
                InputStream in=getContentResolver().openInputStream(uri);
                adb.push(in,pushDestDir+name,querySize(uri));
                append("[推送完成] "+pushDestDir+name+"\n");
            }catch(Exception e){append("[推送失败] "+e+"\n");}
        }}).start();
    }
    private void pullFileDialog(){
        if(!adbReady())return;
        final EditText pathEt=new EditText(this);
        pathEt.setText(prefs.getString("pull_path","/sdcard/Download/"));
        pathEt.setHint("盒子文件完整路径"); pathEt.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("从盒子拉取文件（建议 20MB 内）").setView(pathEt)
        .setPositiveButton("拉取",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                final String path=pathEt.getText().toString().trim();
                prefs.edit().putString("pull_path",path).apply();
                append("[拉取] "+path+" …\n");
                new Thread(new Runnable(){public void run(){
                    try{
                        String out=adb.exec("base64 '"+path.replace("'","'\\''")+"' 2>/dev/null");
                        String b64=out.replaceAll("[^A-Za-z0-9+/=]","");
                        if(b64.length()==0) throw new IOException("文件为空或不存在");
                        pendingPull=android.util.Base64.decode(b64,android.util.Base64.DEFAULT);
                        pendingPullName=path.substring(path.lastIndexOf('/')+1);
                        append("[拉取完成] "+pendingPullName+" ("+(pendingPull.length/1024)+"KB)，选保存位置\n");
                        handler.post(new Runnable(){public void run(){
                            Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
                            i.putExtra(Intent.EXTRA_TITLE,pendingPullName);
                            try{startActivityForResult(i,46);}
                            catch(Exception e){append("[无文件选择器] "+e+"\n");}}});
                    }catch(Exception e){append("[拉取失败] "+e+"\n");}
                }}).start();
            }})
        .setNegativeButton("取消",null).show();
    }
    private void browseDialog(){
        if(!adbReady())return;
        final EditText dirEt=new EditText(this);
        dirEt.setText(prefs.getString("browse_dir","/sdcard/"));
        dirEt.setSingleLine(true);
        new AlertDialog.Builder(this).setTitle("浏览盒子目录").setView(dirEt)
        .setPositiveButton("列目录",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                final String dir=dirEt.getText().toString().trim();
                prefs.edit().putString("browse_dir",dir).apply();
                shellAsync("ls -la '"+dir.replace("'","'\\''")+"'","目录 "+dir);
                showPage(0);
            }})
        .setNegativeButton("取消",null).show();
    }
    // ---- system log / slim / restore / autostart / guard / emergency / channel test ----
    private List<String> parsePkgs(String out){
        List<String> list=new ArrayList<String>();
        for(String line:out.split("\n")){ line=line.trim();
            if(line.startsWith("package:")){ String p=line.substring(8).trim();
                int sp=p.indexOf(' '); if(sp>0)p=p.substring(0,sp);
                int eq=p.lastIndexOf('='); if(eq>0)p=p.substring(eq+1);
                if(p.length()>0&&!list.contains(p))list.add(p); } }
        Collections.sort(list); return list;
    }
    private boolean corePkg(String p){
        return p.equals("android")||p.startsWith("com.android.systemui")
            ||p.equals("com.android.settings")||p.startsWith("com.android.packageinstaller")
            ||p.equals("com.google.android.packageinstaller")||p.equals("com.android.phone")
            ||p.equals("com.android.shell")||p.equals("com.android.providers.settings")
            ||p.equals("com.android.inputmethod.latin")||p.contains("inputmethod");
    }
    private void showTextDialog(final String title,final String text){
        final TextView t=new TextView(this); t.setText(text.length()>0?text:"（无输出）");
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP,12);
        t.setTypeface(android.graphics.Typeface.MONOSPACE); t.setTextIsSelectable(true);
        t.setPadding(dp(14),dp(10),dp(14),dp(10));
        ScrollView sv=new ScrollView(this); sv.addView(t);
        new AlertDialog.Builder(this).setTitle(title).setView(sv)
        .setPositiveButton("分享",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                Intent i=new Intent(Intent.ACTION_SEND); i.setType("text/plain");
                i.putExtra(Intent.EXTRA_SUBJECT,title); i.putExtra(Intent.EXTRA_TEXT,text);
                try{startActivity(Intent.createChooser(i,"分享"));}catch(Exception e){append("[分享失败] "+e+"\n");}
            }})
        .setNegativeButton("关闭",null).show();
    }
    private void systemLogDialog(){
        if(!adbReady())return;
        new AlertDialog.Builder(this).setTitle("系统日志 logcat")
        .setItems(new String[]{"最近 200 行","最近 500 行","只看错误（*:E）最近 300 行","清空日志缓冲"},
        new DialogInterface.OnClickListener(){public void onClick(DialogInterface d,final int w){
            if(w==3){ shellAsync("logcat -c","清空日志"); return; }
            final String cmd=w==0?"logcat -d -t 200":w==1?"logcat -d -t 500":"logcat -d -t 300 *:E";
            append("[系统日志] 读取中…\n");
            new Thread(new Runnable(){public void run(){
                try{ final String out=adb.exec(cmd);
                    append("[系统日志] "+out.split("\n").length+" 行\n");
                    handler.post(new Runnable(){public void run(){showTextDialog("系统日志",out.trim());}});
                }catch(Exception e){append("[系统日志失败] "+e+"\n");}
            }}).start();
        }}).show();
    }
    private void slimDialog(){
        if(!adbReady())return;
        append("[电视精简] 读取预装应用…\n");
        new Thread(new Runnable(){public void run(){
            try{
                final List<String> pkgs=parsePkgs(adb.exec("pm list packages -s"));
                handler.post(new Runnable(){public void run(){ slimPick(pkgs); }});
            }catch(Exception e){append("[电视精简失败] "+e+"\n");}
        }}).start();
    }
    private void slimPick(final List<String> pkgs){
        if(pkgs.isEmpty()){append("[电视精简] 没读到系统应用\n");return;}
        final String[] arr=pkgs.toArray(new String[0]);
        final boolean[] checked=new boolean[arr.length];
        new AlertDialog.Builder(this).setTitle("电视精简：勾选预装应用（"+arr.length+" 个）")
        .setMultiChoiceItems(arr,checked,new DialogInterface.OnMultiChoiceClickListener(){
            public void onClick(DialogInterface d,int w,boolean c){checked[w]=c;}})
        .setPositiveButton("下一步",new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                final List<String> sel=new ArrayList<String>();
                for(int i=0;i<arr.length;i++) if(checked[i]) sel.add(arr[i]);
                if(sel.isEmpty()){append("[电视精简] 没勾选\n");return;}
                new AlertDialog.Builder(MainActivity.this).setTitle("精简 "+sel.size()+" 个应用")
                .setMessage(sel.toString()+"\n\n冻结：停用不删，随时解冻（推荐）。\n卸载：pm uninstall --user 0，预装包还在系统分区，可在「恢复已卸载」装回。\n系统核心包会自动跳过。")
                .setPositiveButton("冻结（推荐）",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){slimRun(sel,false);}})
                .setNeutralButton("卸载",new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface dd,int ww){
                        new AlertDialog.Builder(MainActivity.this).setTitle("确认卸载 "+sel.size()+" 个？")
                        .setMessage("卸载后可在「恢复已卸载」装回。别卸桌面/输入法/设置。")
                        .setPositiveButton("确认卸载",new DialogInterface.OnClickListener(){
                            public void onClick(DialogInterface ddd,int www){slimRun(sel,true);}})
                        .setNegativeButton("取消",null).show();}})
                .setNegativeButton("取消",null).show();
            }})
        .setNegativeButton("取消",null).show();
    }
    private void slimRun(final List<String> sel,final boolean uninstall){
        new Thread(new Runnable(){public void run(){
            StringBuilder rec=new StringBuilder(prefs.getString("slimmed",""));
            for(String p:sel){
                if(corePkg(p)){append("[精简跳过核心包] "+p+"\n");continue;}
                try{
                    String out=adb.exec(uninstall?"pm uninstall --user 0 "+p:"pm disable-user --user 0 "+p);
                    append("[精简"+(uninstall?"卸载":"冻结")+"] "+p+" "+out.trim()+"\n");
                    if(("\n"+rec).indexOf("\n"+p+"\n")<0) rec.append(p).append("\n");
                }catch(Exception e){append("[精简失败] "+p+" "+e+"\n");}
            }
            prefs.edit().putString("slimmed",rec.toString()).apply();
            append("[电视精简完成] 恢复入口：工具页「恢复已卸载」\n");
        }}).start();
    }
    private void restoreDialog(){
        if(!adbReady())return;
        append("[恢复已卸载] 查找可恢复应用…\n");
        new Thread(new Runnable(){public void run(){
            try{
                List<String> all=parsePkgs(adb.exec("pm list packages -u"));
                List<String> installed=parsePkgs(adb.exec("pm list packages"));
                final List<String> cand=new ArrayList<String>();
                for(String p:all) if(!installed.contains(p)) cand.add(p);
                for(String p:prefs.getString("slimmed","").split("\n"))
                    if(p.trim().length()>0&&!cand.contains(p.trim())) cand.add(p.trim());
                Collections.sort(cand);
                handler.post(new Runnable(){public void run(){
                    if(cand.isEmpty()){append("[恢复已卸载] 没有可恢复的应用\n");return;}
                    final String[] arr=cand.toArray(new String[0]);
                    final boolean[] checked=new boolean[arr.length];
                    new AlertDialog.Builder(MainActivity.this).setTitle("恢复已卸载：勾选要装回的")
                    .setMultiChoiceItems(arr,checked,new DialogInterface.OnMultiChoiceClickListener(){
                        public void onClick(DialogInterface d,int w,boolean c){checked[w]=c;}})
                    .setPositiveButton("恢复",new DialogInterface.OnClickListener(){
                        public void onClick(DialogInterface d,int w){
                            final List<String> sel=new ArrayList<String>();
                            for(int i=0;i<arr.length;i++) if(checked[i]) sel.add(arr[i]);
                            if(sel.isEmpty())return;
                            new Thread(new Runnable(){public void run(){
                                for(String p:sel){
                                    try{
                                        String out=adb.exec("cmd package install-existing "+p
                                            +" 2>&1; pm install-existing "+p+" 2>&1; pm enable "+p+" 2>&1");
                                        append("[恢复] "+p+" "+out.trim().replace("\n"," | ")+"\n");
                                    }catch(Exception e){append("[恢复失败] "+p+" "+e+"\n");}
                                }
                                append("[恢复完成] 回应用页刷新确认\n");
                            }}).start();
                        }})
                    .setNegativeButton("取消",null).show();
                }});
            }catch(Exception e){append("[恢复已卸载失败] "+e+"\n");}
        }}).start();
    }
    private List<String> homeComponents(){
        List<String> comps=new ArrayList<String>();
        try{
            String out=adb.exec("cmd package query-activities --components -a android.intent.action.MAIN -c android.intent.category.HOME 2>&1");
            java.util.regex.Matcher m=java.util.regex.Pattern
                .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(out);
            while(m.find()){ String c=m.group(1)+"/"+m.group(2);
                if(!comps.contains(c)) comps.add(c); }
        }catch(Exception ignored){}
        return comps;
    }
    private String compPkg(String comp){ int i=comp.indexOf('/'); return i>0?comp.substring(0,i):comp; }
    private final Runnable guardTick=new Runnable(){public void run(){
        if(!guardOn)return;
        new Thread(new Runnable(){public void run(){
            try{
                if(adb==null||!(adb.connected||adb.host()!=null)){append("[桌面守护] ADB 未连接，守护暂停\n");return;}
                String focus=adb.exec("dumpsys window windows 2>/dev/null | grep -E 'mCurrentFocus|mFocusedApp' | head -2");
                if(guardPkg.length()>0&&!focus.contains(guardPkg)){
                    String cmd=guardComp.contains("/")
                        ? "am start -n "+guardComp+" 2>&1"
                        : "monkey -p "+guardPkg+" -c android.intent.category.LAUNCHER 1 2>&1";
                    String out=adb.exec(cmd);
                    append("[桌面守护] 当前不是 "+guardPkg+"，已拉起 "+out.trim()+"\n");
                }
            }catch(Exception e){append("[桌面守护] 检查失败 "+e+"\n");}
        }}).start();
        handler.postDelayed(this,15000);
    }};
    private void desktopGuardDialog(){
        if(guardOn){
            new AlertDialog.Builder(this).setTitle("桌面守护运行中")
            .setMessage("守护桌面："+guardPkg+"\n每 15 秒经 ADB 检查，不在前台就拉起。手机要保持 NetTool 打开并连着盒子，盒子上不常驻。")
            .setPositiveButton("停止守护",new DialogInterface.OnClickListener(){
                public void onClick(DialogInterface d,int w){
                    guardOn=false; handler.removeCallbacks(guardTick);
                    append("[桌面守护] 已停止\n");}})
            .setNegativeButton("继续守护",null).show();
            return;
        }
        if(!adbReady())return;
        append("[桌面守护] 读取已装桌面…\n");
        new Thread(new Runnable(){public void run(){
            final List<String> comps=homeComponents();
            handler.post(new Runnable(){public void run(){
                if(comps.isEmpty()){append("[桌面守护] 没读到桌面列表（盒子不支持 query-activities），先装个桌面再试\n");return;}
                new AlertDialog.Builder(MainActivity.this).setTitle("选择要守护的桌面")
                .setItems(comps.toArray(new String[0]),new DialogInterface.OnClickListener(){
                    public void onClick(DialogInterface d,int w){
                        guardComp=comps.get(w); guardPkg=compPkg(guardComp); guardOn=true;
                        prefs.edit().putString("guard_comp",guardComp).apply();
                        append("[桌面守护] 已启动："+guardComp+"，每 15 秒检查拉起，手机保持连接\n");
                        handler.removeCallbacks(guardTick); handler.post(guardTick);
                    }}).show();
            }});
        }}).start();
    }
    private void desktopEmergencyDialog(){
        if(!adbReady())return;
        append("[桌面应急] 读取桌面状态…\n");
        new Thread(new Runnable(){public void run(){
            try{
                final String cur=adb.exec("cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>&1").trim();
                final List<String> comps=homeComponents();
                handler.post(new Runnable(){public void run(){ emergencyPick(cur,comps); }});
            }catch(Exception e){append("[桌面应急失败] "+e+"\n");}
        }}).start();
    }
    private void emergencyPick(final String cur,final List<String> comps){
        append("[桌面应急] 当前默认桌面："+cur+"\n已装桌面："+comps+"\n");
        if(comps.isEmpty()){append("[桌面应急] 没读到桌面，先在工具页装一个桌面\n");return;}
        new AlertDialog.Builder(this).setTitle("桌面应急（当前："+cur+"）")
        .setItems(comps.toArray(new String[0]),new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,final int w){
                final String comp=comps.get(w);
                new AlertDialog.Builder(MainActivity.this).setTitle(comp)
                .setItems(new String[]{"立即拉起这个桌面","设为默认桌面","停用这个桌面（谨慎）","恢复启用这个桌面"},
                new DialogInterface.OnClickListener(){public void onClick(DialogInterface dd,int ww){
                    if(ww==0) shellAsync("am start -n "+comp,"拉起桌面");
                    else if(ww==1) shellAsync("cmd package set-home-activity "+comp
                        +" 2>&1; pm set-home-activity "+comp+" 2>&1; input keyevent 3","设默认桌面");
                    else if(ww==3) shellAsync("pm enable "+compPkg(comp),"恢复桌面");
                    else{
                        if(comps.size()<2){append("[桌面应急] 只有一个桌面，不能停用，会黑屏没桌面\n");return;}
                        new AlertDialog.Builder(MainActivity.this).setTitle("停用 "+compPkg(comp)+"？")
                        .setMessage("停用原厂桌面后主页键会走其他桌面。先确认另一个桌面能正常打开并已设默认。恢复：桌面应急里选它点「恢复启用」，或恢复已卸载。")
                        .setPositiveButton("确认停用",new DialogInterface.OnClickListener(){
                            public void onClick(DialogInterface ddd,int www){
                                shellAsync("pm disable-user --user 0 "+compPkg(comp)+"; input keyevent 3","停用桌面");}})
                        .setNegativeButton("取消",null).show();
                    }
                }}).show();
            }}).show();
    }
    private void autostartDialog(){
        if(!adbReady())return;
        append("[自启管理] 读取开机自启应用…\n");
        new Thread(new Runnable(){public void run(){
            try{
                String out=adb.exec("cmd package query-receivers --components -a android.intent.action.BOOT_COMPLETED 2>&1");
                final List<String> comps=new ArrayList<String>();
                java.util.regex.Matcher m=java.util.regex.Pattern
                    .compile("([a-zA-Z][\\w.]+)/([\\w.$]+)").matcher(out);
                while(m.find()){ String c=m.group(1)+"/"+m.group(2);
                    if(!corePkg(m.group(1))&&!comps.contains(c)) comps.add(c); }
                if(comps.isEmpty()){
                    final List<String> user=parsePkgs(adb.exec("pm list packages -3"));
                    handler.post(new Runnable(){public void run(){ autostartPick(user,null); }});
                }else{
                    handler.post(new Runnable(){public void run(){ autostartPick(comps,comps); }});
                }
            }catch(Exception e){append("[自启管理失败] "+e+"\n");}
        }}).start();
    }
    private void autostartPick(final List<String> items,final List<String> comps){
        if(items.isEmpty()){append("[自启管理] 没有可管理的应用\n");return;}
        append(comps!=null?"[自启管理] 找到 "+items.size()+" 个开机自启组件\n"
            :"[自启管理] 盒子不支持查自启组件，改按用户应用限制后台运行\n");
        new AlertDialog.Builder(this).setTitle("自启管理：点选应用")
        .setItems(items.toArray(new String[0]),new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,final int w){
                final String item=items.get(w); final String pkg=compPkg(item);
                new AlertDialog.Builder(MainActivity.this).setTitle(pkg)
                .setItems(new String[]{"禁止自启/后台","恢复自启/后台"},
                new DialogInterface.OnClickListener(){public void onClick(DialogInterface dd,int ww){
                    if(ww==0){
                        String cmd=(comps!=null?"pm disable "+item+" 2>&1; ":"")
                            +"cmd appops set "+pkg+" RUN_IN_BACKGROUND ignore 2>&1;"
                            +"cmd appops set "+pkg+" RUN_ANY_IN_BACKGROUND ignore 2>&1";
                        shellAsync(cmd,"禁止自启 "+pkg);
                    }else{
                        String cmd=(comps!=null?"pm enable "+item+" 2>&1; ":"")
                            +"cmd appops set "+pkg+" RUN_IN_BACKGROUND allow 2>&1;"
                            +"cmd appops set "+pkg+" RUN_ANY_IN_BACKGROUND allow 2>&1";
                        shellAsync(cmd,"恢复自启 "+pkg);
                    }
                }}).show();
            }}).show();
    }
    private void channelTest(){
        final String ip=ipEt.getText().toString().trim();
        append("[通道体检] 开始，盒子 "+ip+" …\n");
        showPage(0);
        new Thread(new Runnable(){public void run(){
            StringBuilder r=new StringBuilder();
            // 1 ADB shell
            try{ String o=adb.exec("echo __ok__; getprop ro.product.model");
                r.append("1 ADB shell：").append(o.contains("__ok__")?"通":"异常 "+o.trim()).append("\n");
            }catch(Exception e){ r.append("1 ADB shell：不通 ").append(e.getMessage()).append("\n"); }
            // 2 Telnet ports
            StringBuilder tp=new StringBuilder();
            for(int port:new int[]{23,3000,2323}){
                java.net.Socket s=new java.net.Socket();
                try{ s.connect(new java.net.InetSocketAddress(ip,port),1200); tp.append(port).append("开 "); }
                catch(Exception ignored){ tp.append(port).append("关 "); }
                finally{ try{s.close();}catch(Exception ignored){} }
            }
            r.append("2 Telnet 端口：").append(tp).append("\n");
            // 3 HTTP pull
            try{
                byte[] data="nettool-channel-test".getBytes("UTF-8");
                HttpPush http=new HttpPush(data,"nettool_test.txt",null);
                String url=http.start();
                if(url==null) r.append("3 HTTP 拉取：手机无局域网 IP\n");
                else{
                    String o=adb.exec(HttpPush.downloadCommand(url,"/data/local/tmp/nettool_test.txt"));
                    boolean ok=http.awaitServed(3000);
                    http.stop();
                    r.append("3 HTTP 拉取（wget/curl）：").append(ok?"通":"不通 "+o.trim()).append("\n");
                }
            }catch(Exception e){ r.append("3 HTTP 拉取：不通 ").append(e.getMessage()).append("\n"); }
            // 4 sync push
            try{ byte[] data="nettool-sync-test".getBytes("UTF-8");
                adb.push(new ByteArrayInputStream(data),"/data/local/tmp/nettool_sync.txt",data.length);
                r.append("4 ADB sync 推送：通\n");
            }catch(Exception e){ r.append("4 ADB sync 推送：不通 ").append(e.getMessage()).append("\n"); }
            // 5 base64 pull
            try{ String o=adb.exec("base64 /data/local/tmp/nettool_sync.txt 2>/dev/null");
                r.append("5 base64 拉取：").append(o.replaceAll("[^A-Za-z0-9+/=]","").length()>0?"通":"不通").append("\n");
            }catch(Exception e){ r.append("5 base64 拉取：不通 ").append(e.getMessage()).append("\n"); }
            // 6 screencap
            try{ String o=adb.exec("screencap -p /data/local/tmp/nettool_test.png 2>&1; ls -l /data/local/tmp/nettool_test.png");
                r.append("6 截图 screencap：").append(o.contains("nettool_test.png")&&!o.contains("No such")?"通":"不通 "+o.trim()).append("\n");
            }catch(Exception e){ r.append("6 截图：不通 ").append(e.getMessage()).append("\n"); }
            // 7 storage + pm
            try{ String o=adb.exec("touch /data/local/tmp/nettool_w && echo __w__; pm list packages | head -1; df -h /data | tail -1");
                r.append("7 存储可写+pm：").append(o.contains("__w__")?"通":"不通 ").append(o.trim().replace("\n"," | ")).append("\n");
            }catch(Exception e){ r.append("7 存储+pm：不通 ").append(e.getMessage()).append("\n"); }
            final String report=r.toString();
            append("[通道体检结果]\n"+report);
            handler.post(new Runnable(){public void run(){showTextDialog("传输通道体检",report);}});
        }}).start();
    }
    // ---- desktop install ----
    private static final String[][] DESKTOPS={
        {"当贝市场（里面可装当贝桌面）","http://dlap1.dbkan.com/update/dangbeimarket.apk","dangbeimarket.apk"},
        {"沙发管家（里面可装沙发桌面）","http://app.shafa.com/shafa.apk","shafa.apk"},
        {"Leanback 桌面（开源）","github:tsynik/LeanbackLauncher:","leanback.apk"},
        {"FLauncher 桌面（开源 32位）","github:osrosal/flauncher:armeabi","flauncher.apk"}
    };
    private void desktopDialog(){
        if(!adbReady())return;
        String[] names=new String[DESKTOPS.length+1];
        for(int i=0;i<DESKTOPS.length;i++)names[i]=DESKTOPS[i][0];
        names[DESKTOPS.length]="自定义 APK 直链…";
        new AlertDialog.Builder(this).setTitle("桌面安装（下载后装到盒子）")
        .setItems(names,new DialogInterface.OnClickListener(){
            public void onClick(DialogInterface d,int w){
                if(w<DESKTOPS.length) downloadAndInstall(DESKTOPS[w][1],DESKTOPS[w][2],DESKTOPS[w][0]);
                else{
                    final EditText urlEt=new EditText(MainActivity.this);
                    urlEt.setHint("https://…/xxx.apk"); urlEt.setSingleLine(true);
                    new AlertDialog.Builder(MainActivity.this).setTitle("APK 直链").setView(urlEt)
                    .setPositiveButton("下载安装",new DialogInterface.OnClickListener(){
                        public void onClick(DialogInterface dd,int ww){
                            String u=urlEt.getText().toString().trim();
                            downloadAndInstall(u,"desktop.apk","自定义桌面");}})
                    .setNegativeButton("取消",null).show();
                }
            }}).show();
    }
    private String resolveGithubAsset(String spec) throws Exception{
        String[] p=spec.split(":",3); // github:owner/repo:keyword
        String api="https://api.github.com/repos/"+p[1]+"/releases/latest";
        java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(api).openConnection();
        c.setRequestProperty("User-Agent","NetTool"); c.setConnectTimeout(15000); c.setReadTimeout(30000);
        InputStream in=c.getInputStream();
        ByteArrayOutputStream o=new ByteArrayOutputStream(); byte[] buf=new byte[8192]; int r;
        while((r=in.read(buf))>0)o.write(buf,0,r); in.close();
        String json=new String(o.toByteArray(),"UTF-8");
        java.util.regex.Matcher m=java.util.regex.Pattern
            .compile("\"browser_download_url\"\\s*:\\s*\"([^\"]+\\.apk)\"").matcher(json);
        String first=null;
        while(m.find()){
            String u=m.group(1);
            if(first==null)first=u;
            if(p.length<3||p[2].length()==0||u.toLowerCase().contains(p[2].toLowerCase())) return u;
        }
        if(first!=null)return first;
        throw new IOException("该项目最新 Release 没有 APK");
    }
    private void downloadAndInstall(final String url0,final String fileName,final String label){
        append("[桌面] 下载 "+label+" …\n");
        new Thread(new Runnable(){public void run(){
            try{
                String url=url0.startsWith("github:")?resolveGithubAsset(url0):url0;
                byte[] data=downloadBytes(url,label);
                append("[桌面] 下载完成 "+(data.length/1024)+"KB，推送安装到盒子…\n");
                installFromStream(new ByteArrayInputStream(data),fileName,data.length);
                append("[桌面] 装完在盒子上按主页键，选新桌面并点「始终」\n");
            }catch(Exception e){append("[桌面安装失败] "+e+"\n");}
        }}).start();
    }
    private byte[] downloadBytes(String url,String label) throws Exception{
        for(int hop=0;hop<6;hop++){
            java.net.HttpURLConnection c=(java.net.HttpURLConnection)new java.net.URL(url).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent","Mozilla/5.0 (Linux; Android) NetTool");
            c.setConnectTimeout(15000); c.setReadTimeout(60000);
            int code=c.getResponseCode();
            if(code>=300&&code<400){
                String loc=c.getHeaderField("Location");
                if(loc==null)throw new IOException("重定向无地址");
                url=new java.net.URL(new java.net.URL(url),loc).toString();
                continue;
            }
            if(code!=200)throw new IOException("下载 HTTP "+code+" "+url);
            long total=c.getContentLengthLong();
            InputStream in=c.getInputStream();
            ByteArrayOutputStream o=new ByteArrayOutputStream();
            byte[] buf=new byte[65536]; int r; int lastPct=-1;
            while((r=in.read(buf))>0){
                o.write(buf,0,r);
                if(o.size()>200L*1024*1024)throw new IOException("文件太大");
                if(total>0){int pct=(int)(o.size()*100/total);
                    if(pct!=lastPct&&pct%10==0){lastPct=pct;
                        append("[桌面] 下载 "+pct+"% ("+(o.size()/1024)+"/"+(total/1024)+"KB)\n");}}
            }
            in.close();
            if(o.size()<1024)throw new IOException("下载内容异常（"+o.size()+" 字节），链接可能失效");
            return o.toByteArray();
        }
        throw new IOException("重定向次数太多");
    }
    @Override protected void onDestroy(){
        handler.removeCallbacks(adbKeepalive); guardOn=false; handler.removeCallbacks(guardTick);
        if(telnet!=null)telnet.close(); if(adb!=null)adb.close(); super.onDestroy();
    }
}
